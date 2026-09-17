package com.example.account_book.ui.business

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.BudgetDeleteResponseDto
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.sync.SyncTrigger
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class Bug03SyncFeedbackInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var databaseRuntime: UserDatabaseInstrumentationRuntime? = null
    private var component: UserSessionComponent? = null
    private var componentScope: CoroutineScope? = null

    @After
    fun cleanTestOwnedResources() {
        runBlocking {
            component?.blockNewReferencesAndAwaitScope()
            componentScope?.cancel()
            databaseRuntime?.manager?.close()
            component?.clearReferences()
            databaseRuntime?.clearInstrumentationResources(setOf(USER_ID))
        }
    }

    @Test
    fun emptySnapshotsAreQuietAndCompletedReloadsWithoutASuccessSnackbar() {
        runBlocking {
            val server = ControlledEmptyAccountApi()
            val fixture = openRuntime(server)
            val database = fixture.component.databaseHandle().database()
            compose.setContent {
                AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
            }
            compose.waitForIdle()

            val initial = async {
                withTimeout(10_000L) {
                    fixture.runtime.sync.state.first { it === SyncUiState.Success || it is SyncUiState.Failed }
                }
            }
            fixture.runtime.sync.request(SyncTrigger.AUTHENTICATED)
            val emptyState = initial.await()
            val failureVisible = compose.onAllNodesWithText("数据更新失败，请重试").fetchSemanticsNodes().isNotEmpty()
            val issueEntryVisible = compose.onAllNodesWithText("查看数据更新问题").fetchSemanticsNodes().isNotEmpty()
            println(
                "BUG03_RED emptyCategories=${database.categories().findAll().size} " +
                    "transactions=${database.transactions().findByBook(PERSONAL).size} " +
                    "budgets=${database.budgets().findByBook(PERSONAL).size} state=${emptyState::class.simpleName} " +
                    "failureVisible=$failureVisible issueEntryVisible=$issueEntryVisible " +
                    "outbox=${database.syncOperations().findAllBySequence().size}",
            )
            assertSame("A legal empty account snapshot must be a quiet success", SyncUiState.Success, emptyState)
            compose.onAllNodesWithText("数据更新失败，请重试").assertCountEquals(0)
            compose.onAllNodesWithText("查看数据更新问题").assertCountEquals(0)
            compose.onAllNodesWithText("数据已更新").assertCountEquals(0)

            server.includeCategoryAndTransaction.set(true)
            val completed = async {
                withTimeout(10_000L) { fixture.runtime.sync.events.first { it is SyncUiEvent.Completed } }
            }
            fixture.runtime.sync.request(SyncTrigger.FOREGROUND)
            assertTrue(completed.await() is SyncUiEvent.Completed)
            compose.onNodeWithText("账目").performClick()
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithText(REMOTE_REMARK).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(REMOTE_REMARK).assertIsDisplayed()
            compose.onAllNodesWithText("数据已更新").assertCountEquals(0)
            assertEquals(1, database.transactions().findByBook(PERSONAL).size)
        }
    }

    @Test
    fun unavailableCategoriesBlockEmptyBusinessSnapshotsUntilFreshEmptyCatalogRecoversQuietly() {
        runBlocking {
            val server = ControlledEmptyAccountApi().apply { failCategories.set(true) }
            val fixture = openRuntime(server)
            val database = fixture.component.databaseHandle().database()
            compose.setContent {
                AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
            }
            compose.waitUntil(10_000L) { server.categoryRequests.get() >= 1 }
            val transactionRequestsBefore = server.transactionRequests.get()
            val budgetRequestsBefore = server.budgetRequests.get()
            val completedEvents = AtomicInteger()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.runtime.sync.events.collect { if (it is SyncUiEvent.Completed) completedEvents.incrementAndGet() }
            }

            fixture.runtime.sync.request(SyncTrigger.AUTHENTICATED)
            val unavailableState = withTimeoutOrNull(10_000L) {
                fixture.runtime.sync.state.first { it is SyncUiState.Failed || it === SyncUiState.Success }
            } ?: throw AssertionError(
                "UNAVAILABLE_TERMINAL_TIMEOUT state=${fixture.runtime.sync.state.value::class.simpleName} " +
                    "categoryRequests=${server.categoryRequests.get()}",
            )
            println(
                "BUG03_CATEGORY_UNAVAILABLE state=${unavailableState::class.simpleName} " +
                    "categoryRequests=${server.categoryRequests.get()} " +
                    "transactionRequests=${server.transactionRequests.get() - transactionRequestsBefore} " +
                    "budgetRequests=${server.budgetRequests.get() - budgetRequestsBefore} " +
                    "roomTransactions=${database.transactions().findByBook(PERSONAL).size} " +
                    "roomBudgets=${database.budgets().findByBook(PERSONAL).size} " +
                    "completed=${completedEvents.get()}",
            )
            assertTrue(
                "UNAVAILABLE without cached categories must not publish Success; state=${unavailableState::class.simpleName}, " +
                    "transactionRequests=${server.transactionRequests.get() - transactionRequestsBefore}, " +
                    "budgetRequests=${server.budgetRequests.get() - budgetRequestsBefore}",
                unavailableState is SyncUiState.Failed,
            )
            assertEquals(0, server.transactionRequests.get() - transactionRequestsBefore)
            assertEquals(0, server.budgetRequests.get() - budgetRequestsBefore)
            assertEquals(0, database.transactions().findByBook(PERSONAL).size)
            assertEquals(0, database.budgets().findByBook(PERSONAL).size)
            assertEquals(0, completedEvents.get())
            compose.onNodeWithText("数据暂时无法更新，请稍后重试").assertIsDisplayed()
            compose.onAllNodesWithText("查看数据更新问题").assertCountEquals(0)

            server.failCategories.set(false)
            fixture.runtime.sync.request(SyncTrigger.FOREGROUND)
            val recovered = withTimeoutOrNull(10_000L) {
                fixture.runtime.sync.state.first { it === SyncUiState.Success }
            } ?: throw AssertionError(
                "FRESH_EMPTY_RECOVERY_TIMEOUT state=${fixture.runtime.sync.state.value::class.simpleName} " +
                    "categoryRequests=${server.categoryRequests.get()} transactionRequests=${server.transactionRequests.get()} " +
                    "budgetRequests=${server.budgetRequests.get()}",
            )
            assertSame(SyncUiState.Success, recovered)
            kotlinx.coroutines.yield()
            assertEquals(0, completedEvents.get())
            assertEquals(0, database.transactions().findByBook(PERSONAL).size)
            assertEquals(0, database.budgets().findByBook(PERSONAL).size)
            compose.onAllNodesWithText("数据暂时无法更新，请稍后重试").assertCountEquals(0)
            compose.onAllNodesWithText("数据更新失败，请重试").assertCountEquals(0)
            compose.onAllNodesWithText("查看数据更新问题").assertCountEquals(0)
            compose.onAllNodesWithText("数据已更新").assertCountEquals(0)
            collector.cancelAndJoin()
        }
    }

    private suspend fun openRuntime(server: ControlledEmptyAccountApi): RuntimeFixture {
        val instrumentationRuntime = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
        databaseRuntime = instrumentationRuntime
        val handle = instrumentationRuntime.manager.open(USER_ID)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        componentScope = scope
        val userComponent = UserSessionComponent(USER_ID, handle, scope)
        component = userComponent
        val authentication = { PullAuthenticationState(USER_ID, GENERATION) }
        val runtime = userComponent.personalBookRuntime(
            businessApi = server,
            currentAuthentication = authentication,
            isOnline = { true },
            onReauthenticationRequired = {},
        )
        return RuntimeFixture(userComponent, runtime)
    }

    private class RuntimeFixture(val component: UserSessionComponent, val runtime: PersonalBookRuntime)

    private class ControlledEmptyAccountApi : BusinessApi {
        val includeCategoryAndTransaction = AtomicBoolean(false)
        val failCategories = AtomicBoolean(false)
        val categoryRequests = AtomicInteger()
        val transactionRequests = AtomicInteger()
        val budgetRequests = AtomicInteger()

        override suspend fun getCategories(): Response<List<CategoryResponseDto>> {
            categoryRequests.incrementAndGet()
            if (failCategories.get()) throw IOException("CONTROLLED_CATEGORY_UNAVAILABLE")
            return Response.success(
                if (includeCategoryAndTransaction.get()) listOf(CategoryResponseDto(CATEGORY, "餐饮", "EXPENSE", null)) else emptyList(),
            )
        }

        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> {
            transactionRequests.incrementAndGet()
            return Response.success(if (includeCategoryAndTransaction.get()) listOf(transaction()) else emptyList())
        }

        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> {
            budgetRequests.incrementAndGet()
            return Response.success(emptyList())
        }
        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = error("UNEXPECTED_GET_TRANSACTION")
        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> = error("UNEXPECTED_CREATE")
        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> = error("UNEXPECTED_UPDATE")
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> = error("UNEXPECTED_DELETE")
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = error("UNEXPECTED_BUDGET_MUTATION")
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = error("UNEXPECTED_BUDGET_DELETE")

        private fun transaction() = TransactionResponseDto(
            id = 30_003L,
            bookKey = PERSONAL,
            clientTransactionId = UUID.fromString("00000000-0000-4000-8000-000000003003"),
            amountCents = 12_345L,
            categoryCode = CATEGORY,
            categoryName = "餐饮",
            type = "EXPENSE",
            remark = REMOTE_REMARK,
            merchant = null,
            date = "2026-09-03",
            createdAt = "2026-09-03T00:00:00Z",
            version = 1L,
            lastMutationId = UUID.fromString("00000000-0000-4000-8000-000000003004"),
        )
    }

    private companion object {
        const val USER_ID = "930003"
        const val GENERATION = 29L
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000703"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        const val REMOTE_REMARK = "bug03-completed-reload"
    }
}
