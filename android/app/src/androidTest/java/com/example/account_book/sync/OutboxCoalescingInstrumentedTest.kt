package com.example.account_book.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.TransactionRepository
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.security.SecurityAliases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OutboxCoalescingInstrumentedTest {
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
    fun createUpdateAndConsecutiveUpdatesCoalesceWithoutChangingEarliestIdentity() = runBlocking {
        val fixture = fixture(USER_A, ids(1, 2, 3, 4, 5, 6, 7, 8))
        val created = fixture.repository.create(draft("1.00"))
        val create = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.repository.update(created.localId, 0L, change("2.00"))
        fixture.repository.update(created.localId, 0L, change("3.00"))
        val mergedCreate = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertFrozenIdentity(create, mergedCreate)
        assertEquals(SyncOperationType.CREATE, mergedCreate.operationType)
        assertNotEquals(create.normalizedTargetState, mergedCreate.normalizedTargetState)

        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(created.localId)).copy(
                remoteId = 44L,
                serverVersion = 7L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.database.syncOperations().deleteByOperationId(create.operationId)
        fixture.repository.update(created.localId, 7L, change("4.00"))
        val firstUpdate = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.repository.update(created.localId, 7L, change("5.00"))
        val mergedUpdate = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertFrozenIdentity(firstUpdate, mergedUpdate)
        assertEquals(SyncOperationType.UPDATE, mergedUpdate.operationType)
        assertNotEquals(firstUpdate.normalizedTargetState, mergedUpdate.normalizedTargetState)
    }

    @Test
    fun deleteCollapsesUnsentCreateOrReplacesUnsentUpdateButNeverMutatesAttemptedContent() = runBlocking {
        val fixture = fixture(USER_B, ids(21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32))
        val local = fixture.repository.create(draft("1.00"))
        fixture.repository.delete(local.localId, 0L)
        assertNull(fixture.repository.find(local.localId))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findByBook(PERSONAL))

        val synced = fixture.repository.create(draft("2.00"))
        val create = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(synced.localId)).copy(
                remoteId = 55L,
                serverVersion = 9L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.database.syncOperations().deleteByOperationId(create.operationId)
        fixture.repository.update(synced.localId, 9L, change("3.00"))
        val update = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.repository.delete(synced.localId, 9L)
        val mergedDelete = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertEquals(update.operationId, mergedDelete.operationId)
        assertEquals(update.sequence, mergedDelete.sequence)
        assertEquals(update.expectedVersion, mergedDelete.expectedVersion)
        assertNotEquals(update.mutationId, mergedDelete.mutationId)
        assertEquals(SyncOperationType.DELETE, mergedDelete.operationType)

        fixture.database.syncOperations().update(
            mergedDelete.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT),
        )
        val frozen = requireNotNull(fixture.database.syncOperations().findByOperationId(mergedDelete.operationId))
        assertNotNull(captureFailure { fixture.repository.delete(synced.localId, 9L) })
        assertEquals(frozen, fixture.database.syncOperations().findByOperationId(frozen.operationId))
    }

    @Test
    fun dispatcherAtomicallyFreezesAttemptAndOnlyRetryMetadataChanges() = runBlocking {
        val fixture = fixture(USER_C, ids(41, 42, 43, 44))
        fixture.repository.create(draft("8.00"))
        val before = fixture.database.syncOperations().findByBook(PERSONAL).single()
        val dispatcher = OutboxDispatcher(
            fixture.component,
            RetryPolicy(1_000L, 8_000L, 250) { 500 },
        )

        val start = CompletableDeferred<Unit>()
        val claims = List(20) { async { start.await(); dispatcher.freezeNextReady(10_000L) } }
        start.complete(Unit)
        val claimResults = claims.awaitAll()
        val frozen = requireNotNull(claimResults.single { it != null })
        assertEquals(SyncAttemptState.MAY_HAVE_BEEN_SENT, frozen.attemptState)
        assertEquals(before.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT), frozen)
        assertEquals(1, claimResults.count { it != null })
        assertNull(dispatcher.freezeNextReady(10_000L))
        dispatcher.recordRetryableFailure(frozen.operationId, 10_000L, "NETWORK")
        val failed = requireNotNull(fixture.database.syncOperations().findByOperationId(frozen.operationId))
        assertFrozenRequest(frozen, failed)
        assertEquals(SyncOperationStatus.RETRYABLE_FAILURE, failed.status)
        assertEquals(1, failed.retryCount)
        assertEquals(11_000L, failed.nextAttemptAt)
        assertNull(dispatcher.freezeNextReady(10_999L))
        assertNotNull(dispatcher.freezeNextReady(11_000L))

        fixture.component.blockNewReferencesAndStopScope()
        fixture.component.clearReferences()
        assertNotNull(captureFailure { dispatcher.freezeNextReady(20_000L) })
    }

    @Test
    fun attemptedUpdateIsFrozenAndDeleteIsSequencedAfterIt() = runBlocking {
        val fixture = fixture(USER_D, ids(51, 52, 53, 54, 55, 56, 57, 58))
        val created = fixture.repository.create(draft("9.00"))
        val create = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(created.localId)).copy(
                remoteId = 66L,
                serverVersion = 11L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.database.syncOperations().deleteByOperationId(create.operationId)
        fixture.repository.update(created.localId, 11L, change("10.00"))
        val update = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.database.syncOperations().update(update.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT))
        val frozenUpdate = requireNotNull(fixture.database.syncOperations().findByOperationId(update.operationId))

        fixture.repository.delete(created.localId, 11L)
        val operations = fixture.database.syncOperations().findByBook(PERSONAL)
        assertEquals(listOf(SyncOperationType.UPDATE, SyncOperationType.DELETE), operations.map { it.operationType })
        assertEquals(frozenUpdate, operations.first())
        assertEquals(frozenUpdate.sequence + 1L, operations.last().sequence)
        assertNotEquals(frozenUpdate.operationId, operations.last().operationId)
        assertNotEquals(frozenUpdate.mutationId, operations.last().mutationId)
    }

    private suspend fun fixture(userId: String, uuidFactory: () -> UUID): Fixture {
        val taskRuntime = runtime ?: UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID).also { runtime = it }
        users += userId
        val handle = taskRuntime.manager.open(userId)
        val database = handle.database()
        database.categories().insert(CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L))
        val component = component(userId, handle)
        return Fixture(component, TransactionRepository(component, uuidFactory), database)
    }

    private fun component(userId: String, handle: UserDatabaseHandle) = UserSessionComponent(
        canonicalUserId = userId,
        databaseHandle = handle,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ).also(components::add)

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

    private fun assertFrozenIdentity(before: com.example.account_book.data.user.entity.SyncOperationEntity, after: com.example.account_book.data.user.entity.SyncOperationEntity) {
        assertEquals(before.operationId, after.operationId)
        assertEquals(before.sequence, after.sequence)
        assertEquals(before.mutationId, after.mutationId)
        assertEquals(before.expectedVersion, after.expectedVersion)
    }

    private fun assertFrozenRequest(before: com.example.account_book.data.user.entity.SyncOperationEntity, after: com.example.account_book.data.user.entity.SyncOperationEntity) {
        assertEquals(before.operationId, after.operationId)
        assertEquals(before.sequence, after.sequence)
        assertEquals(before.mutationId, after.mutationId)
        assertEquals(before.expectedVersion, after.expectedVersion)
        assertEquals(before.operationType, after.operationType)
        assertEquals(before.normalizedTargetState, after.normalizedTargetState)
        assertEquals(before.entityType, after.entityType)
        assertEquals(before.entityLocalId, after.entityLocalId)
        assertEquals(before.bookKey, after.bookKey)
        assertEquals(before.knownRemoteId, after.knownRemoteId)
        assertEquals(before.deleteRemoteIdEvidence, after.deleteRemoteIdEvidence)
    }

    private suspend fun captureFailure(block: suspend () -> Unit): Throwable? = try { block(); null } catch (failure: Throwable) { failure }
    private fun ids(vararg suffixes: Int): () -> UUID { val queue = ArrayDeque(suffixes.map(::uuid)); return { queue.removeFirst() } }
    private fun uuid(suffix: Int) = UUID.fromString("00000000-0000-4000-8000-${suffix.toString().padStart(12, '0')}")
    private fun taskResources() = context.getDatabasePath("probe").parentFile?.listFiles().orEmpty().filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }.map(File::getName).sorted()
    private fun taskAliases(): List<String> = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList().filter { it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX + "task12_") }.sorted()

    private class Fixture(val component: UserSessionComponent, val repository: TransactionRepository, val database: UserDatabase)

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE = "account_book_db"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000401"
        const val USER_A = "00000000-0000-4000-8000-000000000402"
        const val USER_B = "00000000-0000-4000-8000-000000000403"
        const val USER_C = "00000000-0000-4000-8000-000000000404"
        const val USER_D = "00000000-0000-4000-8000-000000000405"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        val DATE: LocalDate = LocalDate.of(2026, 8, 26)
    }
}
