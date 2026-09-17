package com.example.account_book.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.BudgetDeleteResponseDto
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SnapshotMergeInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val users = linkedSetOf<String>()
    private var runtime: UserDatabaseInstrumentationRuntime? = null
    private var component: UserSessionComponent? = null
    private var authentication = PullAuthenticationState(USER_A, 1L)
    private var conflictSequence = 0L

    @Before
    fun openEncryptedUserDatabase() = runBlocking {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
        assertEquals(emptyList<String>(), taskResources())
        val fixture = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
        runtime = fixture
        users += USER_A
        val handle = fixture.manager.open(USER_A)
        component = UserSessionComponent(USER_A, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        handle.database().categories().insert(category())
    }

    @After
    fun clearEncryptedUserDatabase() = runBlocking {
        component?.blockNewReferencesAndStopScope()
        runtime?.clearInstrumentationResources(users)
        component = null
        runtime = null
        assertEquals(emptyList<String>(), taskResources())
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
    }

    @Test
    fun frozenUpdateWithQueuedEditPreservesLatestEntityAndQueueOnEqualSnapshot() = runBlocking {
        val database = database()
        val local = localTransaction(
            LOCAL_UPDATE,
            42L,
            CLIENT_2,
            UserSyncState.PENDING_UPDATE,
            4L,
        ).copy(amountCents = 99_999L)
        database.transactions().insert(local)
        val frozen = operation(local, SyncOperationType.UPDATE, 4L, false, null).copy(
            attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
            status = SyncOperationStatus.RETRYABLE_FAILURE,
            retryCount = 1,
            nextAttemptAt = Long.MAX_VALUE,
        )
        val successor = operation(local, SyncOperationType.UPDATE, 4L, false, null).copy(
            operationId = UUID.fromString("00000000-0000-4000-8000-0000000002aa"),
            mutationId = UUID.fromString("00000000-0000-4000-8000-0000000002bb"),
            normalizedTargetState = "successor-target",
        )
        database.syncOperations().insert(frozen)
        database.syncOperations().insert(successor)

        val summary = merger().mergeTransactions(
            transactionEnvelope(
                listOf(
                    transaction(42L, CLIENT_2, 4L, 12_345L),
                    transaction(41L, CLIENT_1, 1L, 77_777L),
                ),
            ),
        )

        assertEquals(1, summary.preserved)
        assertEquals(1, summary.inserted)
        assertEquals(local, database.transactions().findByLocalId(local.localId))
        assertEquals(
            77_777L,
            database.transactions().findByBook(PERSONAL)
                .single { it.clientTransactionId == UUID.fromString(CLIENT_1) }
                .amountCents,
        )
        val queued = database.syncOperations().findForEntity(
            SyncEntityType.TRANSACTION,
            local.localId.toString(),
            PERSONAL,
        )
        assertEquals(listOf(frozen.operationId, successor.operationId), queued.map { it.operationId })
        assertEquals(listOf(frozen.mutationId, successor.mutationId), queued.map { it.mutationId })
        assertEquals(listOf(4L, 4L), queued.map { it.expectedVersion })
        assertEquals(listOf("controlled-target", "successor-target"), queued.map { it.normalizedTargetState })

        val illegalThird = successor.copy(
            operationId = UUID.fromString("00000000-0000-4000-8000-0000000002cc"),
            mutationId = UUID.fromString("00000000-0000-4000-8000-0000000002dd"),
            normalizedTargetState = "illegal-third-target",
        )
        database.syncOperations().insert(illegalThird)
        val invalidMerge = runCatching {
            merger().mergeTransactions(
                transactionEnvelope(
                    listOf(
                        transaction(42L, CLIENT_2, 4L, 12_345L),
                        transaction(47L, CLIENT_3, 1L, 88_888L),
                    ),
                ),
            )
        }
        assertTrue(invalidMerge.isFailure)
        assertFalse(database.transactions().findByBook(PERSONAL).any { it.remoteId == 47L })
    }

    @Test
    fun ownFrozenUpdateSnapshotPreservesLatestEntityAndQueueWithoutConflict() = runBlocking {
        val database = database()
        val successorMutation = UUID.fromString("00000000-0000-4000-8000-0000000003bb")
        val local = localTransaction(LOCAL_UPDATE, 42L, CLIENT_2, UserSyncState.PENDING_UPDATE, 4L).copy(
            amountCents = 99_999L,
            lastMutationId = successorMutation,
        )
        database.transactions().insert(local)
        val frozen = operation(local, SyncOperationType.UPDATE, 4L, false, null).copy(
            normalizedTargetState = transactionTarget(12_345L),
            attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
            status = SyncOperationStatus.RETRYABLE_FAILURE,
            nextAttemptAt = Long.MAX_VALUE,
        )
        val successor = operation(local, SyncOperationType.UPDATE, 4L, false, null).copy(
            operationId = UUID.fromString("00000000-0000-4000-8000-0000000003aa"),
            mutationId = successorMutation,
            normalizedTargetState = transactionTarget(99_999L),
        )
        database.syncOperations().insert(frozen)
        database.syncOperations().insert(successor)

        val summary = merger().mergeTransactions(
            transactionEnvelope(listOf(transaction(42L, CLIENT_2, 5L, 12_345L))),
        )

        assertEquals(0, summary.conflicts)
        assertEquals(1, summary.preserved)
        assertEquals(local, database.transactions().findByLocalId(local.localId))
        assertTrue(database.conflicts().findByBook(PERSONAL).isEmpty())
        val queued = database.syncOperations().findForEntity(
            SyncEntityType.TRANSACTION,
            local.localId.toString(),
            PERSONAL,
        )
        assertEquals(listOf(frozen.operationId, successor.operationId), queued.map { it.operationId })
        assertEquals(listOf(frozen.mutationId, successor.mutationId), queued.map { it.mutationId })
        assertEquals(listOf(4L, 4L), queued.map { it.expectedVersion })
        assertEquals(listOf(transactionTarget(12_345L), transactionTarget(99_999L)), queued.map { it.normalizedTargetState })

        val conflictSummary = merger().mergeTransactions(
            transactionEnvelope(
                listOf(
                    transaction(
                        42L,
                        CLIENT_2,
                        5L,
                        88_888L,
                        lastMutationId = REMOTE_MUTATION_ID,
                    ),
                ),
            ),
        )
        assertEquals(1, conflictSummary.conflicts)
        assertEquals(UserSyncState.CONFLICT, database.transactions().findByLocalId(local.localId)?.syncState)
        val conflictedQueue = database.syncOperations().findForEntity(
            SyncEntityType.TRANSACTION,
            local.localId.toString(),
            PERSONAL,
        )
        assertEquals(listOf(frozen.operationId, successor.operationId), conflictedQueue.map { it.operationId })
        assertEquals(listOf(frozen.mutationId, successor.mutationId), conflictedQueue.map { it.mutationId })
        assertEquals(listOf(transactionTarget(12_345L), transactionTarget(99_999L)), conflictedQueue.map { it.normalizedTargetState })
        assertEquals(SyncOperationStatus.BLOCKED_CONFLICT, conflictedQueue.first().status)
        assertEquals(SyncOperationStatus.PENDING, conflictedQueue.last().status)
    }

    @Test
    fun pendingBudgetUpdateUsesCompositeOutboxIdentity() = runBlocking {
        val database = database()
        val successorMutation = UUID.fromString("00000000-0000-4000-8000-0000000004bb")
        val local = localBudget(CATEGORY, UserSyncState.PENDING_UPDATE, 4L).copy(
            limitCents = 60_000L,
            lastMutationId = successorMutation,
        )
        database.budgets().insert(local)
        val frozen = SyncOperationEntity(
            operationId = UUID.fromString("00000000-0000-4000-8000-0000000004a1"),
            entityType = SyncEntityType.BUDGET,
            entityLocalId = "$PERSONAL|$CATEGORY",
            knownRemoteId = null,
            bookKey = PERSONAL,
            categoryCode = CATEGORY,
            operationType = SyncOperationType.UPDATE,
            mutationId = UUID.fromString(MUTATION_ID),
            expectedVersion = 4L,
            normalizedTargetState = NormalizedBudgetTarget.state(PERSONAL, CATEGORY, 50_000L),
            attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
            status = SyncOperationStatus.RETRYABLE_FAILURE,
            retryCount = 1,
            nextAttemptAt = Long.MAX_VALUE,
            lastErrorCategory = null,
            safeErrorCategory = "TRANSPORT_FAILURE",
            deleteWasConfirmedSynced = false,
            deleteRemoteIdEvidence = null,
        )
        val successor = frozen.copy(
            sequence = 0L,
            operationId = UUID.fromString("00000000-0000-4000-8000-0000000004a2"),
            mutationId = successorMutation,
            normalizedTargetState = NormalizedBudgetTarget.state(PERSONAL, CATEGORY, 60_000L),
            attemptState = SyncAttemptState.NEVER_ATTEMPTED,
            status = SyncOperationStatus.PENDING,
            retryCount = 0,
            nextAttemptAt = null,
            safeErrorCategory = null,
        )
        database.syncOperations().insert(frozen)
        database.syncOperations().insert(successor)

        val summary = merger().mergeBudgets(budgetEnvelope(listOf(budget(5L, 50_000L))))

        assertEquals(0, summary.conflicts)
        assertEquals(1, summary.preserved)
        assertEquals(local, database.budgets().find(PERSONAL, CATEGORY))
        val queued = database.syncOperations().findForEntity(
            SyncEntityType.BUDGET,
            "$PERSONAL|$CATEGORY",
            PERSONAL,
        )
        assertEquals(listOf(frozen.mutationId, successor.mutationId), queued.map { it.mutationId })
        assertEquals(listOf(4L, 4L), queued.map { it.expectedVersion })
    }

    @Test
    fun completeSnapshotsInsertAndUpdateWithoutCreatingOutbox() = runBlocking {
        val database = database()
        val merger = merger()
        val inserted = merger.mergeTransactions(transactionEnvelope(listOf(transaction(41L, CLIENT_1, 1L, 12_345L))))
        val budgetInserted = merger.mergeBudgets(budgetEnvelope(listOf(budget(1L, 50_000L))))
        val updated = merger.mergeTransactions(transactionEnvelope(listOf(transaction(41L, CLIENT_1, 2L, 22_345L))))
        val budgetUpdated = merger.mergeBudgets(budgetEnvelope(listOf(budget(2L, 60_000L))))

        assertEquals(1, inserted.inserted)
        assertEquals(1, budgetInserted.inserted)
        assertEquals(1, updated.updated)
        assertEquals(1, budgetUpdated.updated)
        assertEquals(22_345L, database.transactions().findByBook(PERSONAL).single().amountCents)
        assertEquals(60_000L, database.budgets().findByBook(PERSONAL).single().limitCents)
        assertEquals(emptyList<SyncOperationEntity>(), database.syncOperations().findAllBySequence())
    }

    @Test
    fun sameBudgetVersionAcceptsChangedDerivedSpentWithoutChangingVersionedContent() = runBlocking {
        val database = database()
        database.budgets().insert(localBudget(CATEGORY, UserSyncState.SYNCED, 1L))

        val summary = merger().mergeBudgets(
            budgetEnvelope(listOf(budget(1L, 50_000L).copy(spentCents = 2_500L))),
        )

        assertEquals(1, summary.updated)
        val merged = requireNotNull(database.budgets().find(PERSONAL, CATEGORY))
        assertEquals(1L, merged.serverVersion)
        assertEquals(50_000L, merged.limitCents)
        assertEquals(UUID.fromString(MUTATION_ID), merged.lastMutationId)
        assertEquals(2_500L, merged.spentCents)
        assertEquals(emptyList<SyncOperationEntity>(), database.syncOperations().findAllBySequence())
    }

    @Test
    fun pendingAndConflictBranchesArePreservedAndStrictMissingDeleteCompletes() = runBlocking {
        assertPendingAndConflictPreservation(manual = false)
    }

    @Test
    fun manualRefreshPreservesPendingAndConflictBranches() = runBlocking {
        assertPendingAndConflictPreservation(manual = true)
    }

    private suspend fun assertPendingAndConflictPreservation(manual: Boolean) {
        val database = database()
        val create = localTransaction(LOCAL_CREATE, null, CLIENT_1, UserSyncState.PENDING_CREATE, 0L)
        val update = localTransaction(LOCAL_UPDATE, 42L, CLIENT_2, UserSyncState.PENDING_UPDATE, 4L)
        val delete = localTransaction(LOCAL_DELETE, 43L, CLIENT_3, UserSyncState.PENDING_DELETE, 5L)
        val unprovenDelete = localTransaction(LOCAL_UNPROVEN_DELETE, 44L, CLIENT_4, UserSyncState.PENDING_DELETE, 5L)
        val conflict = localTransaction(LOCAL_CONFLICT, 45L, CLIENT_5, UserSyncState.CONFLICT, 2L)
        listOf(create, update, delete, unprovenDelete, conflict).forEach { database.transactions().insert(it) }
        database.syncOperations().insert(operation(create, SyncOperationType.CREATE, 0L, false, null))
        database.syncOperations().insert(operation(update, SyncOperationType.UPDATE, 4L, false, null))
        database.syncOperations().insert(operation(delete, SyncOperationType.DELETE, 5L, true, 43L))
        database.syncOperations().insert(operation(unprovenDelete, SyncOperationType.DELETE, 5L, false, null))

        suspend fun merge() = merger().mergeTransactions(
            transactionEnvelope(
                listOf(
                    transaction(42L, CLIENT_2, 4L, update.amountCents),
                    transaction(45L, CLIENT_5, 2L, conflict.amountCents),
                ),
            ),
        )
        val summary = if (manual) {
            val coordinator = SyncCoordinator(
                pushTask = PushTask { PushBatchResult(0, 0, 0, 0) },
                pullTask = PullTask { PullBatchResult(PullEntityResult.Completed(merge()), PullEntityResult.Skipped) },
            )
            (coordinator.synchronize(SyncTrigger.MANUAL_REFRESH).pull.transactions as PullEntityResult.Completed).summary
        } else merge()

        assertEquals(UserSyncState.PENDING_CREATE, database.transactions().findByLocalId(create.localId)?.syncState)
        assertEquals(UserSyncState.PENDING_UPDATE, database.transactions().findByLocalId(update.localId)?.syncState)
        assertEquals(UserSyncState.CONFLICT, database.transactions().findByLocalId(conflict.localId)?.syncState)
        assertNull(database.transactions().findByLocalId(delete.localId))
        assertNull(database.syncOperations().findByOperationId(operationId(delete.localId)))
        assertNotNull(database.transactions().findByLocalId(unprovenDelete.localId))
        assertNotNull(database.syncOperations().findByOperationId(operationId(unprovenDelete.localId)))
        assertEquals(1, summary.deleted)
    }

    @Test
    fun completeBudgetSnapshotMissingCompletesOnlyTheFrozenConfirmedDelete() = runBlocking {
        val database = database()
        val confirmed = localBudget(CATEGORY, UserSyncState.PENDING_DELETE, 5L)
        val unproven = localBudget(SECOND_CATEGORY, UserSyncState.PENDING_DELETE, 6L)
        database.categories().insert(CategoryEntity(SECOND_CATEGORY, "Transport", CategoryType.EXPENSE, null, true, 1L))
        database.budgets().insert(confirmed)
        database.budgets().insert(unproven)
        val confirmedOperation = budgetDeleteOperation(confirmed, confirmed = true)
        val unprovenOperation = budgetDeleteOperation(unproven, confirmed = false)
        database.syncOperations().insert(confirmedOperation)
        database.syncOperations().insert(unprovenOperation)

        val summary = merger().mergeBudgets(budgetEnvelope(emptyList()))

        assertEquals(1, summary.deleted)
        assertNull(database.budgets().find(PERSONAL, CATEGORY))
        assertNull(database.syncOperations().findByOperationId(confirmedOperation.operationId))
        assertNotNull(database.budgets().find(PERSONAL, SECOND_CATEGORY))
        assertNotNull(database.syncOperations().findByOperationId(unprovenOperation.operationId))
    }

    @Test
    fun presentInvalidAndDuplicateBudgetSnapshotsNeverCompletePendingDelete() = runBlocking {
        val database = database()
        val pending = localBudget(CATEGORY, UserSyncState.PENDING_DELETE, 5L)
        database.budgets().insert(pending)
        val operation = budgetDeleteOperation(pending, confirmed = true)
        database.syncOperations().insert(operation)

        val present = merger().mergeBudgets(budgetEnvelope(listOf(budget(5L, pending.limitCents))))
        assertEquals(0, present.deleted)
        assertNotNull(database.budgets().find(PERSONAL, CATEGORY))
        assertNotNull(database.syncOperations().findByOperationId(operation.operationId))

        val component = requireNotNull(component)
        val invalidPull = PullEngine(
            component = component,
            businessApi = PullFakeApi(
                budgetResponse = Response.success(
                    listOf(budget(5L, pending.limitCents), budget(6L, pending.limitCents)),
                ),
            ),
            validator = CompleteSnapshotValidator(),
            merger = merger(),
            currentAuthentication = { authentication },
        ).pullCompleteSnapshots()

        assertTrue(invalidPull.budgets is PullEntityResult.Failed)
        assertNotNull(database.budgets().find(PERSONAL, CATEGORY))
        assertNotNull(database.syncOperations().findByOperationId(operation.operationId))
    }

    @Test
    fun budgetSnapshotDeleteRollsBackEntityAndOutboxTogether() = runBlocking {
        val database = database()
        val pending = localBudget(CATEGORY, UserSyncState.PENDING_DELETE, 5L)
        database.budgets().insert(pending)
        val operation = budgetDeleteOperation(pending, confirmed = true)
        database.syncOperations().insert(operation)
        val failing = merger(SnapshotMergeObserver { throw IllegalStateException("CONTROLLED_MERGE_FAILURE") })

        assertTrue(runCatching { failing.mergeBudgets(budgetEnvelope(emptyList())) }.isFailure)
        assertNotNull(database.budgets().find(PERSONAL, CATEGORY))
        assertNotNull(database.syncOperations().findByOperationId(operation.operationId))
    }

    @Test
    fun advancedAndMissingPendingUpdatesBecomeIsolatedConflicts() = runBlocking {
        val database = database()
        val advanced = localTransaction(LOCAL_UPDATE, 42L, CLIENT_2, UserSyncState.PENDING_UPDATE, 4L)
        val missing = localTransaction(LOCAL_MISSING_UPDATE, 46L, CLIENT_6, UserSyncState.PENDING_UPDATE, 3L)
        database.transactions().insert(advanced)
        database.transactions().insert(missing)
        val advancedOperation = operation(advanced, SyncOperationType.UPDATE, 4L, false, null)
        val missingOperation = operation(missing, SyncOperationType.UPDATE, 3L, false, null)
        database.syncOperations().insert(advancedOperation)
        database.syncOperations().insert(missingOperation)

        val summary = merger().mergeTransactions(
            transactionEnvelope(listOf(transaction(42L, CLIENT_2, 5L, 77_000L))),
        )

        assertEquals(2, summary.conflicts)
        assertEquals(UserSyncState.CONFLICT, database.transactions().findByLocalId(advanced.localId)?.syncState)
        assertEquals(UserSyncState.CONFLICT, database.transactions().findByLocalId(missing.localId)?.syncState)
        assertEquals(SyncOperationStatus.BLOCKED_CONFLICT, database.syncOperations().findByOperationId(advancedOperation.operationId)?.status)
        assertEquals(SyncOperationStatus.BLOCKED_CONFLICT, database.syncOperations().findByOperationId(missingOperation.operationId)?.status)
        assertEquals(2, database.conflicts().findByBook(PERSONAL).size)
    }

    @Test
    fun mergeFailureRollsBackAndAuthenticationSwitchRejectsLateSnapshot() = runBlocking {
        val database = database()
        var writes = 0
        val failing = merger(SnapshotMergeObserver {
            writes += 1
            if (writes == 1) throw IllegalStateException("CONTROLLED_MERGE_FAILURE")
        })
        val envelope = transactionEnvelope(
            listOf(
                transaction(41L, CLIENT_1, 1L, 10_000L),
                transaction(42L, CLIENT_2, 1L, 20_000L),
            ),
        )
        assertTrue(runCatching { failing.mergeTransactions(envelope) }.isFailure)
        assertEquals(emptyList<TransactionEntity>(), database.transactions().findByBook(PERSONAL))

        authentication = PullAuthenticationState(USER_B, 2L)
        assertTrue(runCatching { merger().mergeTransactions(envelope) }.isFailure)
        assertEquals(emptyList<TransactionEntity>(), database.transactions().findByBook(PERSONAL))
    }

    @Test
    fun transactionCanCommitWhenBudgetPullFailsAndTransportFailureWritesNothing() = runBlocking {
        val database = database()
        val component = requireNotNull(component)
        val validator = CompleteSnapshotValidator()
        val merger = merger()
        val engine = PullEngine(
            component = component,
            businessApi = PullFakeApi(
                transactionResponse = Response.success(listOf(transaction(41L, CLIENT_1, 1L, 12_345L))),
                budgetResponse = errorResponse(503),
            ),
            validator = validator,
            merger = merger,
            currentAuthentication = { authentication },
        )
        val result = engine.pullCompleteSnapshots()

        assertTrue(result.transactions is PullEntityResult.Completed)
        assertTrue(result.budgets is PullEntityResult.Failed)
        assertEquals(1, database.transactions().findByBook(PERSONAL).size)
        assertEquals(emptyList<BudgetEntity>(), database.budgets().findByBook(PERSONAL))

        val transport = PullEngine(
            component,
            PullFakeApi(transactionFailure = IOException("controlled")),
            validator,
            merger,
        ) { authentication }
        val failed = transport.pullCompleteSnapshots()
        assertTrue(failed.transactions is PullEntityResult.Failed)
        assertEquals(1, database.transactions().findByBook(PERSONAL).size)
        assertEquals(emptyList<SyncOperationEntity>(), database.syncOperations().findAllBySequence())
    }

    @Test
    fun invalidSnapshotAndLateAuthenticationChangeProduceNoPartialWrite() = runBlocking {
        val database = database()
        val component = requireNotNull(component)
        val validator = CompleteSnapshotValidator()
        val merger = merger()
        val invalid = PullEngine(
            component,
            PullFakeApi(
                transactionResponse = Response.success(
                    listOf(
                        transaction(41L, CLIENT_1, 1L, 12_345L),
                        transaction(41L, CLIENT_2, 1L, 22_345L),
                    ),
                ),
            ),
            validator,
            merger,
        ) { authentication }
        val rejected = invalid.pullCompleteSnapshots()
        assertTrue(rejected.transactions is PullEntityResult.Failed)
        assertEquals(emptyList<TransactionEntity>(), database.transactions().findByBook(PERSONAL))

        val late = PullEngine(
            component,
            PullFakeApi(
                transactionResponse = Response.success(listOf(transaction(42L, CLIENT_2, 1L, 22_345L))),
                transactionHook = { authentication = PullAuthenticationState(USER_B, 2L) },
            ),
            validator,
            merger,
        ) { authentication }
        val lateResult = late.pullCompleteSnapshots()
        assertTrue(lateResult.transactions is PullEntityResult.Failed)
        assertTrue(lateResult.budgets is PullEntityResult.Failed)
        assertEquals(emptyList<TransactionEntity>(), database.transactions().findByBook(PERSONAL))
        assertEquals(emptyList<BudgetEntity>(), database.budgets().findByBook(PERSONAL))
    }

    private fun merger(observer: SnapshotMergeObserver = SnapshotMergeObserver.NONE) = SnapshotMerger(
        component = requireNotNull(component),
        currentAuthentication = { authentication },
        observer = observer,
        uuidFactory = { UUID(0x4000L, ++conflictSequence) },
        clock = { 1_785_600_000_000L },
    )

    private fun transactionEnvelope(items: List<TransactionResponseDto>): TransactionSnapshotEnvelope {
        val component = requireNotNull(component)
        val handle = component.databaseHandle()
        val request = SnapshotRequestIdentity(USER_A, 1L, SyncEntityType.TRANSACTION, PERSONAL)
        val prepared = CompleteSnapshotValidator().validateTransactions(items, request, mapOf(CATEGORY to CategoryType.EXPENSE))
        return TransactionSnapshotEnvelope(
            prepared,
            CompleteTransactionSnapshotEvidence(
                request,
                component,
                handle,
                prepared.items.mapTo(linkedSetOf()) { it.remoteId },
            ),
        )
    }

    private fun budgetEnvelope(items: List<BudgetResponseDto>): BudgetSnapshotEnvelope {
        val component = requireNotNull(component)
        val handle = component.databaseHandle()
        val request = SnapshotRequestIdentity(USER_A, 1L, SyncEntityType.BUDGET, PERSONAL)
        val prepared = CompleteSnapshotValidator().validateBudgets(items, request, setOf(CATEGORY))
        return BudgetSnapshotEnvelope(
            prepared,
            CompleteBudgetSnapshotEvidence(
                request,
                component,
                handle,
                prepared.items.mapTo(linkedSetOf()) { it.categoryCode },
            ),
        )
    }

    private fun database(): UserDatabase = requireNotNull(component).databaseHandle().database()

    private fun category() = CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L)

    private fun transaction(
        id: Long,
        clientId: String,
        version: Long,
        amountCents: Long,
        lastMutationId: String = MUTATION_ID,
    ) = TransactionResponseDto(
        id = id,
        bookKey = PERSONAL,
        clientTransactionId = UUID.fromString(clientId),
        amountCents = amountCents,
        categoryCode = CATEGORY,
        categoryName = "Food",
        type = "EXPENSE",
        remark = null,
        merchant = null,
        date = "2026-08-27",
        createdAt = "2026-08-27T00:00:00Z",
        version = version,
        lastMutationId = UUID.fromString(lastMutationId),
    )

    private fun budget(version: Long, limitCents: Long) = BudgetResponseDto(
        bookKey = PERSONAL,
        categoryCode = CATEGORY,
        limitCents = limitCents,
        spentCents = 1_000L,
        version = version,
        lastMutationId = UUID.fromString(MUTATION_ID),
    )

    private fun localTransaction(
        localId: String,
        remoteId: Long?,
        clientId: String,
        state: UserSyncState,
        version: Long,
    ) = TransactionEntity(
        localId = UUID.fromString(localId),
        remoteId = remoteId,
        bookKey = PERSONAL,
        clientTransactionId = UUID.fromString(clientId),
        amountCents = 12_345L,
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = null,
        merchant = null,
        occurredAt = LocalDate.of(2026, 8, 27).toEpochDay(),
        createdAt = 1_777_776_000_000L,
        serverVersion = version,
        lastMutationId = UUID.fromString(MUTATION_ID),
        syncState = state,
    )

    private fun localBudget(
        categoryCode: String,
        state: UserSyncState,
        version: Long,
    ) = BudgetEntity(
        bookKey = PERSONAL,
        categoryCode = categoryCode,
        limitCents = 50_000L,
        spentCents = 1_000L,
        serverVersion = version,
        lastMutationId = UUID.fromString(MUTATION_ID),
        syncState = state,
    )

    private fun budgetDeleteOperation(entity: BudgetEntity, confirmed: Boolean) = SyncOperationEntity(
        operationId = operationId(UUID.nameUUIDFromBytes(entity.categoryCode.toByteArray())),
        entityType = SyncEntityType.BUDGET,
        entityLocalId = "$PERSONAL|${entity.categoryCode}",
        knownRemoteId = null,
        bookKey = PERSONAL,
        categoryCode = entity.categoryCode,
        operationType = SyncOperationType.DELETE,
        mutationId = UUID.fromString(MUTATION_ID),
        expectedVersion = entity.serverVersion,
        normalizedTargetState = budgetDeleteTarget(entity.categoryCode, confirmed),
        attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        status = SyncOperationStatus.RETRYABLE_FAILURE,
        retryCount = 1,
        nextAttemptAt = 1L,
        lastErrorCategory = "TRANSPORT_FAILURE",
        safeErrorCategory = "TRANSPORT_FAILURE",
        deleteWasConfirmedSynced = confirmed,
        deleteRemoteIdEvidence = null,
    )

    private fun budgetDeleteTarget(categoryCode: String, confirmed: Boolean): String =
        "budget-delete-v1" + field("bookKey", PERSONAL) + field("categoryCode", categoryCode) +
            field("confirmedSynced", confirmed.toString())

    private fun transactionTarget(amountCents: Long): String =
        "transaction-v1" +
            field("bookKey", PERSONAL) +
            field("amount", "${amountCents / 100}.${(amountCents % 100).toString().padStart(2, '0')}") +
            field("categoryCode", CATEGORY) +
            field("type", CategoryType.EXPENSE.name) +
            field("remark", "") +
            field("merchant", "") +
            field("date", "2026-08-27")

    private fun field(name: String, value: String): String = "|$name=${value.length}:$value"

    private fun operation(
        entity: TransactionEntity,
        type: SyncOperationType,
        expectedVersion: Long,
        confirmed: Boolean,
        deleteEvidence: Long?,
    ) = SyncOperationEntity(
        operationId = operationId(entity.localId),
        entityType = SyncEntityType.TRANSACTION,
        entityLocalId = entity.localId.toString(),
        knownRemoteId = entity.remoteId,
        bookKey = PERSONAL,
        categoryCode = CATEGORY,
        operationType = type,
        mutationId = UUID.fromString(MUTATION_ID),
        expectedVersion = expectedVersion,
        normalizedTargetState = "controlled-target",
        attemptState = SyncAttemptState.NEVER_ATTEMPTED,
        status = SyncOperationStatus.PENDING,
        retryCount = 0,
        nextAttemptAt = null,
        lastErrorCategory = null,
        safeErrorCategory = null,
        deleteWasConfirmedSynced = confirmed,
        deleteRemoteIdEvidence = deleteEvidence,
    )

    private fun operationId(localId: UUID): UUID = UUID(localId.mostSignificantBits, localId.leastSignificantBits xor 0x55L)

    private fun taskResources(): List<String> = context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
        .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }
        .map(File::getName)
        .sorted()

    private class PullFakeApi(
        private val transactionResponse: Response<List<TransactionResponseDto>> = Response.success(emptyList()),
        private val budgetResponse: Response<List<BudgetResponseDto>> = Response.success(emptyList()),
        private val transactionFailure: Throwable? = null,
        private val transactionHook: () -> Unit = {},
    ) : BusinessApi {
        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> {
            transactionFailure?.let { throw it }
            transactionHook()
            return transactionResponse
        }

        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> = budgetResponse
        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = error("unused")
        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> = error("unused")
        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> = error("unused")
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> = error("unused")
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = error("unused")
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = error("unused")
        override suspend fun getCategories(): Response<List<CategoryResponseDto>> = error("unused")
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE = "account_book_db"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000810"
        const val USER_A = "2581101"
        const val USER_B = "2581102"
        const val CLIENT_1 = "00000000-0000-4000-8000-000000000821"
        const val CLIENT_2 = "00000000-0000-4000-8000-000000000822"
        const val CLIENT_3 = "00000000-0000-4000-8000-000000000823"
        const val CLIENT_4 = "00000000-0000-4000-8000-000000000824"
        const val CLIENT_5 = "00000000-0000-4000-8000-000000000825"
        const val CLIENT_6 = "00000000-0000-4000-8000-000000000826"
        const val LOCAL_CREATE = "00000000-0000-4000-8000-000000000831"
        const val LOCAL_UPDATE = "00000000-0000-4000-8000-000000000832"
        const val LOCAL_DELETE = "00000000-0000-4000-8000-000000000833"
        const val LOCAL_UNPROVEN_DELETE = "00000000-0000-4000-8000-000000000834"
        const val LOCAL_CONFLICT = "00000000-0000-4000-8000-000000000835"
        const val LOCAL_MISSING_UPDATE = "00000000-0000-4000-8000-000000000836"
        const val MUTATION_ID = "00000000-0000-4000-8000-000000000841"
        const val REMOTE_MUTATION_ID = "00000000-0000-4000-8000-000000000842"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        const val SECOND_CATEGORY = "expense.transport"
    }
}

private fun <T> errorResponse(code: Int): Response<T> = Response.error(
    code,
    "{}".toResponseBody("application/json".toMediaType()),
)
