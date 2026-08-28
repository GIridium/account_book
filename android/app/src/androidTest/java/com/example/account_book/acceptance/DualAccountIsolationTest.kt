package com.example.account_book.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.TransactionRepository
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.sync.PushBatchResult
import com.example.account_book.sync.PushTask
import com.example.account_book.sync.SyncCoordinator
import com.example.account_book.ui.sync.PersistentSyncSummary
import com.example.account_book.ui.sync.SyncUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DualAccountIsolationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun switchSeparatesDatabaseRepositoryOutboxConflictAndSyncState() = runBlocking {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        val runtime = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
        val components = mutableListOf<UserSessionComponent>()

        try {
            val handleA = runtime.manager.open(USER_A)
            val databaseA = handleA.database()
            seedCategory(databaseA)
            val componentA = component(USER_A, handleA).also(components::add)
            val repositoryA = TransactionRepository(componentA, ids(521, 522, 523, 524))
            val transactionA = repositoryA.create(draft("1.25"))
            val operationA = databaseA.syncOperations().findByBook(PERSONAL).single()
            databaseA.conflicts().insert(conflict(525, transactionA.localId, operationA.operationId, operationA.normalizedTargetState))
            val syncA = coordinator(databaseA)
            syncA.refreshPersistentState()
            assertTrue(syncA.state.value is SyncUiState.Conflict)

            syncA.revoke()
            componentA.blockNewReferencesAndStopScope()
            val handleB = runtime.manager.open(USER_B)
            val databaseB = handleB.database()
            seedCategory(databaseB)
            val componentB = component(USER_B, handleB).also(components::add)
            val repositoryB = TransactionRepository(componentB, ids(531, 532, 533, 534))
            val transactionB = repositoryB.create(draft("2.50"))
            val syncB = coordinator(databaseB)
            syncB.refreshPersistentState()

            assertSame(SyncUiState.Idle, syncA.state.value)
            assertSame(SyncUiState.Idle, syncB.state.value)
            assertNotNull(runCatching { repositoryA.list() }.exceptionOrNull())
            assertEquals(listOf(transactionB.localId), repositoryB.list().map { it.localId })
            assertEquals(1, databaseB.syncOperations().findByBook(PERSONAL).size)
            assertEquals(0, databaseB.conflicts().findByBook(PERSONAL).size)
            assertNotEquals(transactionA.localId, transactionB.localId)

            componentB.blockNewReferencesAndStopScope()
            val reopenedA = runtime.manager.open(USER_A)
            val databaseAAgain = reopenedA.database()
            assertEquals(listOf(transactionA.localId), databaseAAgain.transactions().findByBook(PERSONAL).map { it.localId })
            assertEquals(listOf(operationA.operationId), databaseAAgain.syncOperations().findByBook(PERSONAL).map { it.operationId })
            assertEquals(1, databaseAAgain.conflicts().findByBook(PERSONAL).size)
            assertNotNull(runCatching { repositoryB.list() }.exceptionOrNull())
        } finally {
            components.asReversed().forEach {
                runCatching { it.blockNewReferencesAndStopScope() }
                runCatching { it.clearReferences() }
            }
            runtime.clearInstrumentationResources(setOf(USER_A, USER_B))
        }
    }

    private fun coordinator(database: UserDatabase) = SyncCoordinator(
        persistentSummary = {
            PersistentSyncSummary(
                unresolvedConflicts = database.conflicts().findByBook(PERSONAL).count {
                    it.resolutionStatus == ConflictResolutionStatus.UNRESOLVED
                },
                retryableOrPermanentFailures = 0,
            )
        },
        pushTask = PushTask { PushBatchResult(0, 0, 0, 0) },
    )

    private fun component(userId: String, handle: com.example.account_book.data.user.UserDatabaseHandle) =
        UserSessionComponent(userId, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private suspend fun seedCategory(database: UserDatabase) {
        database.categories().insert(CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L))
    }

    private fun draft(amount: String) = NewTransaction(
        amount = MoneyCents.parse(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = null,
        merchant = null,
        occurredOn = LocalDate.of(2026, 8, 28),
    )

    private fun conflict(suffix: Int, localId: UUID, operationId: UUID, localState: String) = ConflictEntity(
        conflictId = uuid(suffix),
        entityType = SyncEntityType.TRANSACTION,
        entityLocalId = localId.toString(),
        operationId = operationId,
        conflictType = ConflictType.VERSION_CONFLICT,
        localState = localState,
        remoteState = null,
        serverVersion = null,
        resolutionStatus = ConflictResolutionStatus.UNRESOLVED,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun ids(vararg suffixes: Int): () -> UUID {
        val queue = ArrayDeque(suffixes.map(::uuid))
        return { queue.removeFirst() }
    }

    private fun uuid(suffix: Int): UUID =
        UUID.fromString("00000000-0000-4000-8000-${suffix.toString().padStart(12, '0')}")

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000520"
        const val USER_A = "00000000-0000-4000-8000-000000000526"
        const val USER_B = "00000000-0000-4000-8000-000000000527"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
    }
}
