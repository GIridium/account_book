package com.example.account_book.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.BudgetRepository
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.TransactionRepository
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.BudgetDeleteResponseDto
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import com.example.account_book.security.SecurityAliases
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PushConflictInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val users = linkedSetOf<String>()
    private val components = mutableListOf<UserSessionComponent>()
    private var runtime: UserDatabaseInstrumentationRuntime? = null

    @Before
    fun assertCleanBoundary() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
        assertEquals(emptyList<String>(), taskResources())
        assertEquals(emptyList<String>(), taskAliases())
    }

    @After
    fun cleanup() = runBlocking {
        components.asReversed().forEach {
            runCatching { it.blockNewReferencesAndStopScope() }
            runCatching { it.clearReferences() }
        }
        runtime?.clearInstrumentationResources(users)
        components.clear()
        users.clear()
        runtime = null
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
        assertEquals(emptyList<String>(), taskResources())
        assertEquals(emptyList<String>(), taskAliases())
    }

    @Test
    fun interruptedFrozenCreateResumesBeforeItsQueuedEdit() = runBlocking {
        val fixture = fixture(USER_A, ids(701, 702, 703, 704, 705, 706))
        val created = fixture.transactions.create(draft("1.00"))
        val dispatcher = OutboxDispatcher(fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        val frozen = requireNotNull(dispatcher.freezeNextReady(0L))
        fixture.transactions.update(created.localId, 0L, change("2.00"))
        val api = FakeBusinessApi().apply { updateClientTransactionId = created.clientTransactionId }
        val result = engine(fixture, api).pushAvailable()
        assertEquals(2, result.completed)
        assertEquals(listOf(frozen.mutationId), api.createMutations)
        assertEquals(listOf(1L), api.updateVersions)
        val stored = requireNotNull(fixture.database.transactions().findByLocalId(created.localId))
        assertEquals(200L, stored.amountCents)
        assertEquals(2L, stored.serverVersion)
        assertEquals(UserSyncState.SYNCED, stored.syncState)
        assertTrue(fixture.database.syncOperations().findAllBySequence().isEmpty())
    }

    @Test
    fun interruptedFrozenCreatePreparesAndCompletesItsQueuedDelete() = runBlocking {
        val fixture = fixture(USER_V, ids(710, 711, 712, 713, 714, 715, 716))
        val created = fixture.transactions.create(draft("3.00"))
        val dispatcher = OutboxDispatcher(fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        val frozenCreate = requireNotNull(dispatcher.freezeNextReady(0L))
        fixture.transactions.update(created.localId, 0L, change("4.00"))
        fixture.transactions.delete(created.localId, 0L)
        val queued = fixture.database.syncOperations().findAllBySequence()
        assertEquals(2, queued.size)
        val queuedDelete = queued.last()
        assertEquals(com.example.account_book.data.user.SyncOperationType.DELETE, queuedDelete.operationType)
        val api = FakeBusinessApi()

        val result = engine(fixture, api).pushAvailable()

        assertEquals(2, result.completed)
        assertEquals(listOf(frozenCreate.mutationId), api.createMutations)
        assertEquals(listOf(queuedDelete.mutationId), api.transactionDeleteMutations)
        assertEquals(listOf(41L), api.transactionDeletes)
        assertEquals(listOf(1L), api.transactionDeleteVersions)
        assertNull(fixture.database.transactions().findByLocalId(created.localId))
        assertTrue(fixture.database.syncOperations().findAllBySequence().isEmpty())
    }

    @Test
    fun legacyFrozenCreateUpdateDeleteNormalizesAndCompletesOriginalCreateAndDelete() = runBlocking {
        val chain = legacyCreateUpdateDeleteChain(USER_W, 720)
        val before = chain.fixture.database.syncOperations().findAllBySequence()
        assertEquals(listOf(chain.create, chain.update, chain.delete), before)
        val dispatcher = OutboxDispatcher(chain.fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        dispatcher.recoverInterruptedAttempts(1_000L)
        val normalized = chain.fixture.database.syncOperations().findAllBySequence()
        assertEquals(
            chain.create.copy(
                status = SyncOperationStatus.RETRYABLE_FAILURE,
                nextAttemptAt = 1_000L,
                safeErrorCategory = "INTERRUPTED_ATTEMPT",
            ),
            normalized.first(),
        )
        assertEquals(chain.delete, normalized.last())
        assertNull(chain.fixture.database.syncOperations().findByOperationId(chain.update.operationId))
        val api = FakeBusinessApi()

        val result = engine(chain.fixture, api).pushAvailable()

        assertEquals(2, result.completed)
        assertEquals(listOf(chain.create.mutationId), api.createMutations)
        assertEquals(emptyList<Long>(), api.updateVersions)
        assertEquals(listOf(chain.delete.mutationId), api.transactionDeleteMutations)
        assertEquals(listOf(41L), api.transactionDeletes)
        assertEquals(listOf(1L), api.transactionDeleteVersions)
        assertNull(chain.fixture.database.transactions().findByLocalId(chain.localId))
        assertEquals(emptyList<SyncOperationEntity>(), chain.fixture.database.syncOperations().findAllBySequence())
    }

    @Test
    fun invalidLegacyCreateChainsFailWithoutNormalization() = runBlocking {
        val cases = listOf(
            InvalidLegacyCase(USER_X, 740, "MIDDLE_ALREADY_SENT") { chain ->
                chain.fixture.database.syncOperations().update(
                    chain.update.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT),
                )
            },
            InvalidLegacyCase(USER_Y, 760, "LATEST_MUTATION_MISMATCH") { chain ->
                val entity = requireNotNull(chain.fixture.database.transactions().findByLocalId(chain.localId))
                chain.fixture.database.transactions().update(entity.copy(lastMutationId = uuid(769)))
            },
            InvalidLegacyCase(USER_Z, 780, "EXTRA_FOURTH_OPERATION") { chain ->
                chain.fixture.database.syncOperations().insert(
                    chain.update.copy(
                        sequence = 0,
                        operationId = uuid(788),
                        mutationId = uuid(789),
                    ),
                )
            },
            InvalidLegacyCase(USER_AA, 800, "DELETE_IDENTITY_MISMATCH") { chain ->
                chain.fixture.database.syncOperations().update(
                    chain.delete.copy(
                        entityLocalId = uuid(809).toString(),
                    ),
                )
            },
        )

        cases.forEach { case ->
            val chain = legacyCreateUpdateDeleteChain(case.userId, case.base)
            case.mutate(chain)
            val operationsBefore = chain.fixture.database.syncOperations().findAllBySequence()
            val entityBefore = chain.fixture.database.transactions().findByLocalId(chain.localId)
            val dispatcher = OutboxDispatcher(chain.fixture.component, RetryPolicy(10L, 10L, 0) { 500 })

            val failure = runCatching { dispatcher.recoverInterruptedAttempts(1_000L) }.exceptionOrNull()

            assertEquals(case.name, "LEGACY_CREATE_CHAIN_INVALID", failure?.message)
            assertEquals(case.name, operationsBefore, chain.fixture.database.syncOperations().findAllBySequence())
            assertEquals(case.name, entityBefore, chain.fixture.database.transactions().findByLocalId(chain.localId))
        }
    }

    @Test
    fun legacyCreateChainNormalizationFailureRollsBackDeleteAndRecoveryMetadata() = runBlocking {
        val chain = legacyCreateUpdateDeleteChain(USER_AB, 820)
        val database = chain.fixture.database
        database.conflicts().insert(
            ConflictEntity(
                conflictId = uuid(829),
                bookKey = PERSONAL,
                entityType = SyncEntityType.TRANSACTION,
                entityLocalId = chain.localId.toString(),
                operationId = chain.update.operationId,
                conflictType = ConflictType.VERSION_CONFLICT,
                localState = chain.update.normalizedTargetState,
                remoteState = null,
                serverVersion = null,
                resolutionStatus = ConflictResolutionStatus.RESOLVED_ACCEPT_REMOTE,
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        val operationsBefore = database.syncOperations().findAllBySequence()
        val entityBefore = database.transactions().findByLocalId(chain.localId)
        val dispatcher = OutboxDispatcher(chain.fixture.component, RetryPolicy(10L, 10L, 0) { 500 })

        val failure = runCatching { dispatcher.recoverInterruptedAttempts(1_000L) }

        assertTrue(failure.isFailure)
        assertEquals(operationsBefore, database.syncOperations().findAllBySequence())
        assertEquals(entityBefore, database.transactions().findByLocalId(chain.localId))
        assertNotNull(database.conflicts().findByOperationId(chain.update.operationId))
    }

    @Test
    fun transactionAndBudgetSuccessAtomicallyPublishMetadataAndRemoveOnlyTheirOutbox() = runBlocking {
        val fixture = fixture(USER_A, ids(1, 2, 3, 4, 5, 6, 7, 8))
        val transaction = fixture.transactions.create(draft("12.34"))
        fixture.budgets.create(BudgetDraft(categoryCode = CATEGORY, limitCents = 50_000L))
        val api = FakeBusinessApi()
        val result = engine(fixture, api).pushAvailable()

        assertEquals(2, result.completed)
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findAllBySequence())
        val storedTransaction = requireNotNull(fixture.database.transactions().findByLocalId(transaction.localId))
        assertEquals(41L, storedTransaction.remoteId)
        assertEquals(1L, storedTransaction.serverVersion)
        assertEquals(UserSyncState.SYNCED, storedTransaction.syncState)
        val storedBudget = requireNotNull(fixture.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(1L, storedBudget.serverVersion)
        assertEquals(UserSyncState.SYNCED, storedBudget.syncState)
    }

    @Test
    fun responseLossRetriesTheFrozenCreateWithTheSameMutationIdentity() = runBlocking {
        val fixture = fixture(USER_B, ids(20, 21, 22, 23))
        fixture.transactions.create(draft("9.99"))
        val api = FakeBusinessApi().apply { createFailuresRemaining = 1 }
        var now = 0L
        val engine = engine(fixture, api, clock = { now })

        val first = engine.pushAvailable()
        val afterLoss = fixture.database.syncOperations().findAllBySequence().single()
        assertEquals(1, first.retryableFailures)
        assertEquals(SyncOperationStatus.RETRYABLE_FAILURE, afterLoss.status)
        now = requireNotNull(afterLoss.nextAttemptAt)
        val second = engine.pushAvailable()

        assertEquals(1, second.completed)
        assertEquals(2, api.createMutations.size)
        assertEquals(api.createMutations.first(), api.createMutations.last())
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findAllBySequence())
    }

    @Test
    fun budgetDeleteResponseLossRetriesTheFrozenMutationAnd404Completes() = runBlocking {
        val fixture = fixture(USER_L, ids(180, 181, 182, 183, 184, 185))
        fixture.budgets.create(BudgetDraft(categoryCode = CATEGORY, limitCents = 50_000L))
        val api = FakeBusinessApi()
        var now = 0L
        val engine = engine(fixture, api, clock = { now })
        assertEquals(1, engine.pushAvailable().completed)
        fixture.budgets.delete(CATEGORY, 1L)
        api.budgetDeleteResponseLossesRemaining = 1

        val first = engine.pushAvailable()
        val frozen = fixture.database.syncOperations().findAllBySequence().single()
        assertEquals(1, first.retryableFailures)
        assertTrue(api.budgetDeletedOnServer)
        assertEquals(SyncOperationStatus.RETRYABLE_FAILURE, frozen.status)

        now = requireNotNull(frozen.nextAttemptAt)
        val second = engine.pushAvailable()

        assertEquals(1, second.completed)
        assertEquals(2, api.budgetDeleteMutations.size)
        assertEquals(api.budgetDeleteMutations.first(), api.budgetDeleteMutations.last())
        assertEquals(listOf(CATEGORY, CATEGORY), api.budgetDeleteCategories)
        assertNull(fixture.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findAllBySequence())
    }

    @Test
    fun budgetDelete404RejectsUnconfirmedOrMismatchedFrozenTargets() = runBlocking {
        val unconfirmed = syncedBudgetPendingDelete(USER_M, ids(190, 191, 192, 193, 194, 195))
        val unconfirmedOperation = unconfirmed.database.syncOperations().findAllBySequence().single()
        unconfirmed.database.syncOperations().update(
            unconfirmedOperation.copy(
                normalizedTargetState = unconfirmedOperation.normalizedTargetState.replace(
                    "|confirmedSynced=4:true",
                    "|confirmedSynced=5:false",
                ),
                deleteWasConfirmedSynced = false,
            ),
        )
        val unconfirmedResult = engine(
            unconfirmed,
            FakeBusinessApi().apply { budgetDeleteCode = 404 },
        ).pushAvailable()
        assertEquals(1, unconfirmedResult.permanentFailures)
        assertNotNull(unconfirmed.database.budgets().find(PERSONAL, CATEGORY))
        assertNotNull(unconfirmed.database.syncOperations().findByOperationId(unconfirmedOperation.operationId))

        val mismatched = syncedBudgetPendingDelete(USER_N, ids(200, 201, 202, 203, 204, 205))
        mismatched.database.categories().insert(
            CategoryEntity(SECOND_CATEGORY, "Transport", CategoryType.EXPENSE, null, true, 1L),
        )
        val mismatchedOperation = mismatched.database.syncOperations().findAllBySequence().single()
        mismatched.database.syncOperations().update(
            mismatchedOperation.copy(
                categoryCode = SECOND_CATEGORY,
                normalizedTargetState = NormalizedBudgetTarget.delete(PERSONAL, SECOND_CATEGORY, true),
            ),
        )
        val mismatchedResult = engine(
            mismatched,
            FakeBusinessApi().apply { budgetDeleteCode = 404 },
        ).pushAvailable()
        assertEquals(1, mismatchedResult.permanentFailures)
        assertNotNull(mismatched.database.budgets().find(PERSONAL, CATEGORY))
        assertNotNull(mismatched.database.syncOperations().findByOperationId(mismatchedOperation.operationId))
    }

    @Test
    fun sameUserGenerationChangeRejectsLateBudgetDelete200204And404() = runBlocking {
        listOf(200, 204, 404).forEachIndexed { index, status ->
            val fixture = syncedBudgetPendingDelete(
                listOf(USER_O, USER_P, USER_Q)[index],
                ids(220 + index * 10, 221 + index * 10, 222 + index * 10, 223 + index * 10, 224 + index * 10, 225 + index * 10),
            )
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val api = FakeBusinessApi().apply {
                budgetDeleteCode = status
                budgetDeleteBarrier = suspend {
                    entered.complete(Unit)
                    release.await()
                }
            }
            val pending = async { runCatching { engine(fixture, api).pushAvailable() } }
            entered.await()
            fixture.authentication = PullAuthenticationState(fixture.userId, 2L)
            release.complete(Unit)

            val rejected = pending.await()
            assertTrue(rejected.isSuccess)
            assertEquals(1, rejected.getOrThrow().permanentFailures)
            assertNotNull(fixture.database.budgets().find(PERSONAL, CATEGORY))
            assertEquals(1, fixture.database.syncOperations().findAllBySequence().size)
        }
    }

    @Test
    fun missingGenerationAndUserSwitchKeepBudgetTombstoneAndOutbox() = runBlocking {
        val missing = syncedBudgetPendingDelete(USER_R, ids(260, 261, 262, 263, 264, 265))
        val unavailable = engine(
            missing,
            FakeBusinessApi().apply { budgetDeleteCode = 204 },
            currentAuthentication = { null },
        )
        assertTrue(runCatching { unavailable.pushAvailable() }.isFailure)
        assertNotNull(missing.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(1, missing.database.syncOperations().findAllBySequence().size)

        val switched = syncedBudgetPendingDelete(USER_S, ids(280, 281, 282, 283, 284, 285))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeBusinessApi().apply {
            budgetDeleteCode = 404
            budgetDeleteBarrier = suspend {
                entered.complete(Unit)
                release.await()
            }
        }
        val pending = async { runCatching { engine(switched, api).pushAvailable() } }
        entered.await()
        switched.authentication = PullAuthenticationState(USER_T, 2L)
        release.complete(Unit)

        assertTrue(pending.await().isFailure)
        assertNotNull(switched.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(1, switched.database.syncOperations().findAllBySequence().size)

        val revoked = syncedBudgetPendingDelete(USER_U, ids(300, 301, 302, 303, 304, 305))
        revoked.component.blockNewReferencesAndStopScope()
        assertTrue(
            runCatching {
                engine(revoked, FakeBusinessApi().apply { budgetDeleteCode = 204 }).pushAvailable()
            }.isFailure,
        )
        assertNotNull(revoked.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(1, revoked.database.syncOperations().findAllBySequence().size)
    }

    @Test
    fun update200AndDirectDelete200Or204CommitTheirExactOperations() = runBlocking {
        val fixture = fixture(USER_H, ids(120, 121, 122, 123, 124, 125, 126, 127, 128, 129, 130, 131))
        val transaction = fixture.transactions.create(draft("4.00"))
        fixture.budgets.create(BudgetDraft(categoryCode = CATEGORY, limitCents = 9_000L))
        val api = FakeBusinessApi()
        engine(fixture, api).pushAvailable()
        val stored = requireNotNull(fixture.database.transactions().findByLocalId(transaction.localId))
        api.updateClientTransactionId = stored.clientTransactionId

        fixture.transactions.update(transaction.localId, 1L, change("5.00"))
        val updated = engine(fixture, api).pushAvailable()
        assertEquals(1, updated.completed)
        assertEquals(2L, fixture.database.transactions().findByLocalId(transaction.localId)?.serverVersion)

        fixture.transactions.delete(transaction.localId, 2L)
        fixture.budgets.delete(CATEGORY, 1L)
        api.transactionDeleteCode = 204
        api.budgetDeleteCode = 200
        val deleted = engine(fixture, api).pushAvailable()

        assertEquals(2, deleted.completed)
        assertNull(fixture.database.transactions().findByLocalId(transaction.localId))
        assertNull(fixture.database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findAllBySequence())
    }

    @Test
    fun create404CannotCompleteOrRemoveAnyDeleteEvidence() = runBlocking {
        val fixture = fixture(USER_I, ids(140, 141, 142, 143))
        val transaction = fixture.transactions.create(draft("6.00"))
        val api = FakeBusinessApi().apply { createCode = 404 }

        val result = engine(fixture, api).pushAvailable()

        assertEquals(1, result.permanentFailures)
        assertNotNull(fixture.database.transactions().findByLocalId(transaction.localId))
        val operation = fixture.database.syncOperations().findAllBySequence().single()
        assertEquals(SyncOperationStatus.PERMANENT_FAILURE, operation.status)
    }

    @Test
    fun strictDelete404AndDirectSuccessCompleteOnlyTheCorrespondingDelete() = runBlocking {
        val fixture = fixture(USER_C, ids(40, 41, 42, 43, 44, 45))
        val transaction = fixture.transactions.create(draft("7.00"))
        val create = fixture.database.syncOperations().findAllBySequence().single()
        fixture.database.syncOperations().deleteByOperationId(create.operationId)
        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(transaction.localId)).copy(
                remoteId = 77L,
                serverVersion = 3L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.transactions.delete(transaction.localId, 3L)
        val api = FakeBusinessApi().apply { transactionDeleteCode = 404 }

        val result = engine(fixture, api).pushAvailable()

        assertEquals(1, result.completed)
        assertNull(fixture.database.transactions().findByLocalId(transaction.localId))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findAllBySequence())
        assertEquals(listOf(77L), api.transactionDeletes)
    }

    @Test
    fun delete404WithoutPersistedSyncedEvidenceKeepsEntityAndOperation() = runBlocking {
        val fixture = fixture(USER_D, ids(60, 61, 62, 63, 64, 65))
        val transaction = fixture.transactions.create(draft("8.00"))
        val create = fixture.database.syncOperations().findAllBySequence().single()
        fixture.database.syncOperations().deleteByOperationId(create.operationId)
        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(transaction.localId)).copy(
                remoteId = 88L,
                serverVersion = 4L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.transactions.delete(transaction.localId, 4L)
        val delete = fixture.database.syncOperations().findAllBySequence().single()
        fixture.database.syncOperations().update(
            delete.copy(
                normalizedTargetState = delete.normalizedTargetState.replace(
                    "|confirmedSynced=4:true",
                    "|confirmedSynced=5:false",
                ),
                deleteWasConfirmedSynced = false,
                deleteRemoteIdEvidence = null,
            ),
        )
        val result = engine(fixture, FakeBusinessApi().apply { transactionDeleteCode = 404 }).pushAvailable()

        assertEquals(1, result.permanentFailures)
        assertNotNull(fixture.database.transactions().findByLocalId(transaction.localId))
        val retained = fixture.database.syncOperations().findAllBySequence().single()
        assertEquals(SyncOperationStatus.PERMANENT_FAILURE, retained.status)
    }

    @Test
    fun conflictBlocksOnlyItsEntityAndAnotherEntityStillCompletes() = runBlocking {
        val fixture = fixture(USER_E, ids(80, 81, 82, 83, 84, 85, 86, 87))
        val blocked = fixture.transactions.create(draft("1.00"))
        val completed = fixture.transactions.create(draft("2.00"))
        val api = FakeBusinessApi().apply { conflictAmountCents = 100L }

        val result = engine(fixture, api).pushAvailable()

        assertEquals(1, result.conflicts)
        assertEquals(1, result.completed)
        val remaining = fixture.database.syncOperations().findAllBySequence().single()
        assertEquals(SyncOperationStatus.BLOCKED_CONFLICT, remaining.status)
        assertEquals(blocked.localId.toString(), remaining.entityLocalId)
        assertNotNull(fixture.database.conflicts().findByOperationId(remaining.operationId))
        assertEquals(UserSyncState.PENDING_CREATE, fixture.database.transactions().findByLocalId(blocked.localId)?.syncState)
        assertEquals(UserSyncState.SYNCED, fixture.database.transactions().findByLocalId(completed.localId)?.syncState)
    }

    @Test
    fun lateUserAResponseCannotUpdateOrDeleteUserBData() = runBlocking {
        val fixtureA = fixture(USER_F, ids(100, 101, 102, 103))
        fixtureA.transactions.create(draft("3.00"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeBusinessApi().apply {
            createBarrier = suspend {
                entered.complete(Unit)
                release.await()
            }
        }
        val pending = async { runCatching { engine(fixtureA, api).pushAvailable() } }
        entered.await()

        val taskRuntime = requireNotNull(runtime)
        users += USER_G
        val handleB = taskRuntime.manager.open(USER_G)
        val databaseB = handleB.database()
        val componentB = component(USER_G, handleB)
        release.complete(Unit)
        val result = pending.await()

        assertTrue(result.isFailure)
        assertFalse(fixtureA.handle.isActive())
        assertSame(handleB, componentB.databaseHandle())
        assertEquals(emptyList<Any>(), databaseB.transactions().findByBook(PERSONAL))
        assertEquals(emptyList<Any>(), databaseB.syncOperations().findAllBySequence())
    }

    @Test
    fun lateDelete404AfterUserSwitchCannotDeleteAMatchingUserBLocalId() = runBlocking {
        val fixtureA = fixture(USER_J, ids(160, 161, 162, 163, 164, 165))
        val transaction = fixtureA.transactions.create(draft("10.00"))
        val created = fixtureA.database.syncOperations().findAllBySequence().single()
        fixtureA.database.syncOperations().deleteByOperationId(created.operationId)
        val syncedA = requireNotNull(fixtureA.database.transactions().findByLocalId(transaction.localId)).copy(
            remoteId = 99L,
            serverVersion = 5L,
            syncState = UserSyncState.SYNCED,
        )
        fixtureA.database.transactions().update(syncedA)
        fixtureA.transactions.delete(transaction.localId, 5L)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeBusinessApi().apply {
            transactionDeleteCode = 404
            deleteBarrier = suspend {
                entered.complete(Unit)
                release.await()
            }
        }
        val pending = async { runCatching { engine(fixtureA, api).pushAvailable() } }
        entered.await()

        val taskRuntime = requireNotNull(runtime)
        users += USER_K
        val handleB = taskRuntime.manager.open(USER_K)
        val databaseB = handleB.database()
        databaseB.categories().insert(CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L))
        databaseB.transactions().insert(syncedA.copy(syncState = UserSyncState.SYNCED))
        component(USER_K, handleB)
        release.complete(Unit)
        val result = pending.await()

        assertTrue(result.isFailure)
        assertNotNull(databaseB.transactions().findByLocalId(transaction.localId))
        assertEquals(emptyList<Any>(), databaseB.syncOperations().findAllBySequence())
    }

    private suspend fun legacyCreateUpdateDeleteChain(userId: String, base: Int): LegacyCreateChain {
        val fixture = fixture(
            userId,
            ids(base, base + 1, base + 2, base + 3, base + 4, base + 5),
        )
        val created = fixture.transactions.create(draft("3.00"))
        val dispatcher = OutboxDispatcher(fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        val frozenCreate = requireNotNull(dispatcher.freezeNextReady(0L))
        fixture.transactions.update(created.localId, 0L, change("4.00"))
        val queuedUpdate = fixture.database.syncOperations().findAllBySequence().last()
        val updatedEntity = requireNotNull(fixture.database.transactions().findByLocalId(created.localId))
        val delete = SyncOperationEntity(
            operationId = uuid(base + 6),
            entityType = SyncEntityType.TRANSACTION,
            entityLocalId = created.localId.toString(),
            knownRemoteId = null,
            bookKey = PERSONAL,
            categoryCode = updatedEntity.categoryCode,
            operationType = SyncOperationType.DELETE,
            mutationId = uuid(base + 7),
            expectedVersion = 0L,
            normalizedTargetState = NormalizedTransactionTarget.delete(updatedEntity, confirmedSynced = false),
            attemptState = SyncAttemptState.NEVER_ATTEMPTED,
            status = SyncOperationStatus.PENDING,
            retryCount = 0,
            nextAttemptAt = null,
            lastErrorCategory = null,
            safeErrorCategory = null,
            deleteWasConfirmedSynced = false,
            deleteRemoteIdEvidence = null,
        )
        val deleteSequence = fixture.database.syncOperations().insert(delete)
        check(deleteSequence > queuedUpdate.sequence)
        val storedDelete = delete.copy(sequence = deleteSequence)
        check(
            fixture.database.transactions().update(
                updatedEntity.copy(
                    lastMutationId = storedDelete.mutationId,
                    syncState = UserSyncState.PENDING_DELETE,
                ),
            ) == 1,
        )
        return LegacyCreateChain(fixture, created.localId, frozenCreate, queuedUpdate, storedDelete)
    }

    private suspend fun fixture(userId: String, uuidFactory: () -> UUID): Fixture {
        val taskRuntime = runtime ?: UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID).also { runtime = it }
        users += userId
        val handle = taskRuntime.manager.open(userId)
        val database = handle.database()
        database.categories().insert(CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L))
        val component = component(userId, handle)
        return Fixture(
            component = component,
            handle = handle,
            transactions = TransactionRepository(component, uuidFactory),
            budgets = BudgetRepository(component, uuidFactory),
            database = database,
            userId = userId,
        )
    }

    private fun component(userId: String, handle: UserDatabaseHandle) = UserSessionComponent(
        canonicalUserId = userId,
        databaseHandle = handle,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ).also(components::add)

    private fun engine(
        fixture: Fixture,
        api: BusinessApi,
        clock: () -> Long = { 1_000L },
        currentAuthentication: () -> PullAuthenticationState? = { fixture.authentication },
    ) : PushEngine {
        val dispatcher = OutboxDispatcher(fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        return PushEngine(
            component = fixture.component,
            businessApi = api,
            dispatcher = dispatcher,
            conflicts = ConflictRepository(dispatcher, ids(900, 901, 902), clock),
            authenticatedUserId = { currentAuthentication()?.canonicalUserId },
            currentAuthentication = currentAuthentication,
            clock = clock,
        )
    }

    private suspend fun syncedBudgetPendingDelete(userId: String, uuidFactory: () -> UUID): Fixture {
        val fixture = fixture(userId, uuidFactory)
        fixture.budgets.create(BudgetDraft(categoryCode = CATEGORY, limitCents = 50_000L))
        assertEquals(1, engine(fixture, FakeBusinessApi()).pushAvailable().completed)
        fixture.budgets.delete(CATEGORY, 1L)
        return fixture
    }

    private fun draft(amount: String) = NewTransaction(
        amount = MoneyCents.parse(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = null,
        merchant = null,
        occurredOn = DATE,
    )

    private fun change(amount: String) = TransactionChange(
        amount = MoneyCents.parse(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = null,
        merchant = null,
        occurredOn = DATE,
    )

    private fun ids(vararg suffixes: Int): () -> UUID {
        val queue = ArrayDeque(suffixes.map(::uuid))
        return { queue.removeFirst() }
    }

    private fun uuid(suffix: Int): UUID =
        UUID.fromString("00000000-0000-4000-8000-${suffix.toString().padStart(12, '0')}")

    private fun taskResources() = context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
        .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }
        .map(File::getName)
        .sorted()

    private fun taskAliases(): List<String> = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        .aliases().toList()
        .filter { it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX + "task12_") }
        .sorted()

    private class Fixture(
        val component: UserSessionComponent,
        val handle: UserDatabaseHandle,
        val transactions: TransactionRepository,
        val budgets: BudgetRepository,
        val database: UserDatabase,
        val userId: String,
    ) {
        var authentication = PullAuthenticationState(userId, 1L)
    }

    private class LegacyCreateChain(
        val fixture: Fixture,
        val localId: UUID,
        val create: SyncOperationEntity,
        val update: SyncOperationEntity,
        val delete: SyncOperationEntity,
    )

    private class InvalidLegacyCase(
        val userId: String,
        val base: Int,
        val name: String,
        val mutate: suspend (LegacyCreateChain) -> Unit,
    )

    private class FakeBusinessApi : BusinessApi {
        var createFailuresRemaining = 0
        var createCode = 201
        var conflictAmountCents: Long? = null
        var transactionDeleteCode = 204
        var budgetDeleteCode = 200
        var budgetDeleteResponseLossesRemaining = 0
        var budgetDeletedOnServer = false
        var updateClientTransactionId: UUID = UUID.fromString(UPDATE_CLIENT_ID)
        var createBarrier: (suspend () -> Unit)? = null
        var deleteBarrier: (suspend () -> Unit)? = null
        var budgetDeleteBarrier: (suspend () -> Unit)? = null
        val createMutations = mutableListOf<UUID>()
        val updateVersions = mutableListOf<Long>()
        val transactionDeletes = mutableListOf<Long>()
        val transactionDeleteMutations = mutableListOf<UUID>()
        val transactionDeleteVersions = mutableListOf<Long>()
        val budgetDeleteMutations = mutableListOf<UUID>()
        val budgetDeleteCategories = mutableListOf<String>()

        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> {
            createMutations += request.mutationId
            createBarrier?.invoke()
            if (createFailuresRemaining > 0) {
                createFailuresRemaining -= 1
                throw IOException("controlled")
            }
            if (request.amountCents == conflictAmountCents) return error(409)
            if (createCode == 404) return error(404)
            return Response.success(createCode, transactionResponse(request))
        }

        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> {
            updateVersions += requireNotNull(request.expectedVersion)
            return Response.success(
                TransactionResponseDto(
                    id, request.bookKey, updateClientTransactionId, request.amountCents,
                    request.categoryCode, "Food", "EXPENSE",
                    request.remark, request.merchant, request.date, "2026-08-27T00:00:00Z", 2L, request.mutationId,
                ),
            )
        }

        override suspend fun deleteTransaction(
            id: Long,
            bookKey: String,
            mutationId: UUID,
            expectedVersion: Long,
        ): Response<Unit> {
            transactionDeletes += id
            transactionDeleteMutations += mutationId
            transactionDeleteVersions += expectedVersion
            deleteBarrier?.invoke()
            return if (transactionDeleteCode == 404) error(404) else Response.success<Unit>(transactionDeleteCode, null)
        }

        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = Response.success(
            BudgetResponseDto(request.bookKey, request.categoryCode, request.limitCents, 0L, 1L, request.mutationId),
        )

        override suspend fun deleteBudget(
            categoryCode: String,
            bookKey: String,
            mutationId: UUID,
            expectedVersion: Long,
        ): Response<BudgetDeleteResponseDto> {
            budgetDeleteMutations += mutationId
            budgetDeleteCategories += categoryCode
            budgetDeleteBarrier?.invoke()
            if (budgetDeletedOnServer || budgetDeleteCode == 404) return error(404)
            budgetDeletedOnServer = true
            if (budgetDeleteResponseLossesRemaining > 0) {
                budgetDeleteResponseLossesRemaining -= 1
                throw IOException("controlled")
            }
            return Response.success(budgetDeleteCode, BudgetDeleteResponseDto("deleted"))
        }

        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> = error(500)
        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = error(500)
        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> = error(500)
        override suspend fun getCategories(): Response<List<CategoryResponseDto>> = error(500)

        private fun transactionResponse(request: CreateTransactionRequestDto) = TransactionResponseDto(
            id = 41L,
            bookKey = request.bookKey,
            clientTransactionId = request.clientTransactionId,
            amountCents = request.amountCents,
            categoryCode = request.categoryCode,
            categoryName = "Food",
            type = "EXPENSE",
            remark = request.remark,
            merchant = request.merchant,
            date = request.date,
            createdAt = "2026-08-27T00:00:00Z",
            version = 1L,
            lastMutationId = request.mutationId,
        )

        private fun <T> error(code: Int): Response<T> = Response.error(
            code,
            "{}".toResponseBody("application/json".toMediaType()),
        )
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE = "account_book_db"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000520"
        const val USER_A = "2552101"
        const val USER_B = "2552102"
        const val USER_C = "2552103"
        const val USER_D = "2552104"
        const val USER_E = "2552105"
        const val USER_F = "2552106"
        const val USER_G = "2552107"
        const val USER_H = "2552108"
        const val USER_I = "2552109"
        const val USER_J = "2552110"
        const val USER_K = "2552111"
        const val USER_L = "2552112"
        const val USER_M = "2552113"
        const val USER_N = "2552114"
        const val USER_O = "2552115"
        const val USER_P = "2552116"
        const val USER_Q = "2552117"
        const val USER_R = "2552118"
        const val USER_S = "2552119"
        const val USER_T = "2552120"
        const val USER_U = "2552121"
        const val USER_V = "2552122"
        const val USER_W = "2552123"
        const val USER_X = "2552124"
        const val USER_Y = "2552125"
        const val USER_Z = "2552126"
        const val USER_AA = "2552127"
        const val USER_AB = "2552128"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        const val SECOND_CATEGORY = "expense.transport"
        const val UPDATE_CLIENT_ID = "00000000-0000-4000-8000-000000000700"
        val DATE: LocalDate = LocalDate.of(2026, 8, 27)
    }
}
