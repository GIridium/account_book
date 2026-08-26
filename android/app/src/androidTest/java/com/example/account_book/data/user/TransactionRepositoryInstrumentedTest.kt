package com.example.account_book.data.user

import android.net.TrafficStats
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TransactionRepositoryInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val users = linkedSetOf<String>()
    private val components = mutableListOf<UserSessionComponent>()
    private var runtime: UserDatabaseInstrumentationRuntime? = null

    @Before
    fun assertCleanTask17Boundary() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertEquals(emptyList<String>(), taskDatabaseResources())
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        assertEquals(emptyList<String>(), taskAliases())
    }

    @After
    fun cleanTask17Resources() = runBlocking {
        components.asReversed().forEach { component ->
            runCatching { component.blockNewReferencesAndStopScope() }
            runCatching { component.clearReferences() }
        }
        components.clear()
        runtime?.clearInstrumentationResources(users)
        runtime = null
        users.clear()
        assertEquals(emptyList<String>(), taskDatabaseResources())
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        assertEquals(emptyList<String>(), taskAliases())
    }

    @Test
    fun createUpdateReadPreserveIdsVersionAndCanonicalOutboxOrder() = runBlocking {
        val fixture = fixture(USER_A, ids(171, 172, 173, 174, 175, 176))
        val created = fixture.repository.create(draft("12.34", remark = " lunch ", merchant = " cafe "))
        val createOperation = fixture.database.syncOperations().findByBook(PERSONAL).single()

        assertEquals(uuid(171), created.localId)
        assertEquals(uuid(172), created.clientTransactionId)
        assertNull(created.remoteId)
        assertEquals(0L, created.serverVersion)
        assertEquals(UserSyncState.PENDING_CREATE, created.syncState)
        assertEquals(uuid(173), createOperation.operationId)
        assertEquals(uuid(174), createOperation.mutationId)
        assertEquals(1L, createOperation.sequence)
        assertEquals(EXPECTED_CREATE_TARGET, createOperation.normalizedTargetState)
        assertEquals(created.localId, fixture.repository.find(created.localId)?.localId)

        val merged = fixture.repository.update(
            localId = created.localId,
            expectedVersion = 0L,
            change = change("20.05", remark = " updated ", merchant = " shop "),
        )
        val mergedOperation = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertEquals(created.localId, merged.localId)
        assertEquals(created.clientTransactionId, merged.clientTransactionId)
        assertEquals(createOperation.operationId, mergedOperation.operationId)
        assertEquals(createOperation.mutationId, mergedOperation.mutationId)
        assertEquals(createOperation.sequence, mergedOperation.sequence)
        assertEquals(createOperation.expectedVersion, mergedOperation.expectedVersion)
        assertEquals(SyncOperationType.CREATE, mergedOperation.operationType)
        assertNotEquals(createOperation.normalizedTargetState, mergedOperation.normalizedTargetState)
        fixture.repository.update(created.localId, 0L, change("20.06"))
        val twiceMergedCreate = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertEquals(mergedOperation.operationId, twiceMergedCreate.operationId)
        assertEquals(mergedOperation.mutationId, twiceMergedCreate.mutationId)
        assertEquals(mergedOperation.sequence, twiceMergedCreate.sequence)
        assertNotEquals(mergedOperation.normalizedTargetState, twiceMergedCreate.normalizedTargetState)

        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(created.localId)).copy(
                remoteId = 7001L,
                serverVersion = 4L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        assertEquals(1, fixture.database.syncOperations().deleteByOperationId(createOperation.operationId))
        val updated = fixture.repository.update(created.localId, 4L, change("21.00"))
        val updateOperation = fixture.database.syncOperations().findByBook(PERSONAL).single()
        assertEquals(created.localId, updated.localId)
        assertEquals(created.clientTransactionId, updated.clientTransactionId)
        assertEquals(7001L, updated.remoteId)
        assertEquals(4L, updated.serverVersion)
        assertEquals(UserSyncState.PENDING_UPDATE, updated.syncState)
        assertEquals(uuid(175), updateOperation.operationId)
        assertEquals(uuid(176), updateOperation.mutationId)
        assertEquals(2L, updateOperation.sequence)
        assertTrue(updateOperation.sequence > createOperation.sequence)
        assertNotNull(captureFailure { fixture.repository.update(uuid(199), 0L, change("1.00")) })
        assertNotNull(captureFailure { fixture.repository.update(created.localId, 3L, change("1.00")) })
        assertEquals(1, fixture.repository.list().size)
    }

    @Test
    fun deleteCollapsesNeverAttemptedCreateAndPreservesAttemptedOrSyncedEvidence() = runBlocking {
        val fixture = fixture(
            USER_B,
            ids(181, 182, 183, 184, 185, 186, 187, 188, 189, 190, 191, 192, 193, 194, 195, 196, 197, 198),
        )
        val localOnly = fixture.repository.create(draft("1.00"))
        fixture.repository.delete(localOnly.localId, 0L)
        assertNull(fixture.repository.find(localOnly.localId))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findByBook(PERSONAL))

        val attempted = fixture.repository.create(draft("2.00"))
        val attemptedCreate = fixture.database.syncOperations().findByBook(PERSONAL).single()
        fixture.database.syncOperations().update(
            attemptedCreate.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT),
        )
        fixture.repository.update(attempted.localId, 0L, change("2.50"))
        val attemptedBeforeSecondUpdate = fixture.database.syncOperations().findByBook(PERSONAL)
        fixture.repository.update(attempted.localId, 0L, change("2.75"))
        val attemptedAfterSecondUpdate = fixture.database.syncOperations().findByBook(PERSONAL)
        assertEquals(2, attemptedAfterSecondUpdate.size)
        assertEquals(attemptedBeforeSecondUpdate.first(), attemptedAfterSecondUpdate.first())
        assertEquals(attemptedBeforeSecondUpdate.last().operationId, attemptedAfterSecondUpdate.last().operationId)
        assertEquals(attemptedBeforeSecondUpdate.last().mutationId, attemptedAfterSecondUpdate.last().mutationId)
        assertNotEquals(
            attemptedBeforeSecondUpdate.last().normalizedTargetState,
            attemptedAfterSecondUpdate.last().normalizedTargetState,
        )
        fixture.repository.delete(attempted.localId, 0L)
        val attemptedEntity = requireNotNull(fixture.database.transactions().findByLocalId(attempted.localId))
        val attemptedOperations = fixture.database.syncOperations().findByBook(PERSONAL)
        assertEquals(UserSyncState.PENDING_DELETE, attemptedEntity.syncState)
        assertEquals(
            listOf(SyncOperationType.CREATE, SyncOperationType.UPDATE, SyncOperationType.DELETE),
            attemptedOperations.map { it.operationType },
        )
        assertEquals(attemptedCreate.copy(attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT), attemptedOperations.first())
        assertFalse(attemptedOperations.last().deleteWasConfirmedSynced)
        assertNull(attemptedOperations.last().deleteRemoteIdEvidence)

        val synced = fixture.repository.create(draft("3.00"))
        val syncedCreate = fixture.database.syncOperations().findByBook(PERSONAL).last()
        fixture.database.transactions().update(
            requireNotNull(fixture.database.transactions().findByLocalId(synced.localId)).copy(
                remoteId = 8001L,
                serverVersion = 7L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        fixture.database.syncOperations().deleteByOperationId(syncedCreate.operationId)
        fixture.repository.delete(synced.localId, 7L)
        val delete = fixture.database.syncOperations().findByBook(PERSONAL).last()
        assertEquals(SyncOperationType.DELETE, delete.operationType)
        assertEquals(8001L, delete.knownRemoteId)
        assertTrue(delete.deleteWasConfirmedSynced)
        assertEquals(8001L, delete.deleteRemoteIdEvidence)
        assertEquals(7L, delete.expectedVersion)
        assertEquals(UserSyncState.PENDING_DELETE, fixture.repository.find(synced.localId)?.syncState)
    }

    @Test
    fun entityAndOutboxFailuresRollbackBothDirections() = runBlocking {
        val entityFirstFailure = object : TransactionWriteObserver {
            override fun afterEntityWrite() = throw InjectedFailure()
        }
        val fixture = fixture(USER_C, ids(201, 202, 203, 204), entityFirstFailure)
        assertNotNull(captureFailure { fixture.repository.create(draft("4.00")) })
        assertEquals(emptyList<Any>(), fixture.database.transactions().findByBook(PERSONAL))
        assertEquals(emptyList<Any>(), fixture.database.syncOperations().findByBook(PERSONAL))

        val valid = fixture(USER_D, ids(211, 212, 213, 214, 215, 216))
        val created = valid.repository.create(draft("5.00"))
        val create = valid.database.syncOperations().findByBook(PERSONAL).single()
        valid.database.transactions().update(
            requireNotNull(valid.database.transactions().findByLocalId(created.localId)).copy(
                remoteId = 9001L,
                serverVersion = 2L,
                syncState = UserSyncState.SYNCED,
            ),
        )
        valid.database.syncOperations().deleteByOperationId(create.operationId)
        val outboxFirstFailure = object : TransactionWriteObserver {
            override fun afterOutboxWrite() = throw InjectedFailure()
        }
        val failingDelete = TransactionRepository(valid.component, ids(215, 216), outboxFirstFailure)
        assertNotNull(captureFailure { failingDelete.delete(created.localId, 2L) })
        val unchanged = requireNotNull(valid.database.transactions().findByLocalId(created.localId))
        assertEquals(UserSyncState.SYNCED, unchanged.syncState)
        assertEquals(emptyList<Any>(), valid.database.syncOperations().findByBook(PERSONAL))
    }

    @Test
    fun userSwitchRevokesOldRepositoryAndDaoWithoutCrossUserReads() = runBlocking {
        val sharedRuntime = runtime()
        users += setOf(USER_E, USER_F)
        val handleA = sharedRuntime.manager.open(USER_E)
        insertCategory(handleA.database())
        val componentA = component(USER_E, handleA)
        val repositoryA = TransactionRepository(componentA, ids(221, 222, 223, 224))
        val createdA = repositoryA.create(draft("6.00"))
        val staleDao = handleA.database().transactions()

        componentA.blockNewReferencesAndStopScope()
        componentA.clearReferences()
        val handleB = sharedRuntime.manager.open(USER_F)
        insertCategory(handleB.database())
        val componentB = component(USER_F, handleB)
        val repositoryB = TransactionRepository(componentB, ids(231, 232, 233, 234))

        assertNotNull(captureFailure { repositoryA.find(createdA.localId) })
        assertNotNull(captureFailure { staleDao.findByLocalId(createdA.localId) })
        assertEquals(emptyList<Any>(), repositoryB.list())
        val createdB = repositoryB.create(draft("7.00"))
        assertEquals(createdB.localId, repositoryB.find(createdB.localId)?.localId)
        assertNotEquals(createdA.localId, createdB.localId)
    }

    @Test
    fun sharedBookAndAutomaticNetworkRemainUnavailable() = runBlocking {
        val fixture = fixture(USER_G, ids(241, 242, 243, 244))
        val uid = context.applicationInfo.uid
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val rxBefore = TrafficStats.getUidRxBytes(uid)

        assertNotNull(captureFailure { fixture.repository.create(draft("8.00", bookKey = "shared:1")) })
        assertNotNull(captureFailure { fixture.repository.list("shared:1") })
        assertEquals(emptyList<Any>(), fixture.repository.list())

        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals(txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals(rxBefore, rxAfter)
    }

    private suspend fun fixture(
        userId: String,
        uuidFactory: () -> UUID,
        observer: TransactionWriteObserver = TransactionWriteObserver.NONE,
    ): Fixture {
        val taskRuntime = runtime()
        users += userId
        val handle = taskRuntime.manager.open(userId)
        val database = handle.database()
        insertCategory(database)
        val component = component(userId, handle)
        return Fixture(component, TransactionRepository(component, uuidFactory, observer), database)
    }

    private fun runtime(): UserDatabaseInstrumentationRuntime = runtime ?: UserDatabaseManager.createForInstrumentation(
        context = context,
        installationIdentity = INSTALLATION_ID,
    ).also { runtime = it }

    private fun component(userId: String, handle: UserDatabaseHandle): UserSessionComponent = UserSessionComponent(
        canonicalUserId = userId,
        databaseHandle = handle,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    ).also(components::add)

    private suspend fun insertCategory(database: UserDatabase) {
        database.categories().insert(
            CategoryEntity(
                code = CATEGORY,
                name = "Food",
                type = CategoryType.EXPENSE,
                icon = null,
                isActive = true,
                lastSeenInCatalogAt = 1L,
            ),
        )
    }

    private fun draft(
        amount: String,
        remark: String? = null,
        merchant: String? = null,
        bookKey: String = PERSONAL,
    ) = NewTransaction(
        bookKey = bookKey,
        amount = MoneyCents.parse(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = remark,
        merchant = merchant,
        occurredOn = DATE,
    )

    private fun change(amount: String, remark: String? = null, merchant: String? = null) = TransactionChange(
        bookKey = PERSONAL,
        amount = MoneyCents.parse(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = remark,
        merchant = merchant,
        occurredOn = DATE,
    )

    private suspend fun captureFailure(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (failure: Throwable) {
        failure
    }

    private fun ids(vararg suffixes: Int): () -> UUID {
        val values = ArrayDeque(suffixes.map(::uuid))
        return { check(values.isNotEmpty()) { "TEST_UUIDS_EXHAUSTED" }; values.removeFirst() }
    }

    private fun uuid(suffix: Int): UUID = UUID.fromString("00000000-0000-4000-8000-${suffix.toString().padStart(12, '0')}")

    private fun taskDatabaseResources(): List<String> =
        context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
            .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }
            .map(File::getName)
            .sorted()

    private fun taskAliases(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList()
            .filter { it.startsWith(com.example.account_book.security.SecurityAliases.TEST_ALIAS_PREFIX + "task12_") }
            .sorted()
    }

    private class InjectedFailure : RuntimeException()

    private class Fixture(
        val component: UserSessionComponent,
        val repository: TransactionRepository,
        val database: UserDatabase,
    )

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000160"
        const val USER_A = "00000000-0000-4000-8000-000000000161"
        const val USER_B = "00000000-0000-4000-8000-000000000162"
        const val USER_C = "00000000-0000-4000-8000-000000000163"
        const val USER_D = "00000000-0000-4000-8000-000000000164"
        const val USER_E = "00000000-0000-4000-8000-000000000165"
        const val USER_F = "00000000-0000-4000-8000-000000000166"
        const val USER_G = "00000000-0000-4000-8000-000000000167"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        val DATE: LocalDate = LocalDate.of(2026, 8, 25)
        const val EXPECTED_CREATE_TARGET =
            "transaction-v1|bookKey=8:personal|amount=5:12.34|categoryCode=12:expense.food|type=7:EXPENSE|" +
                "remark=5:lunch|merchant=4:cafe|date=10:2026-08-25"
    }
}
