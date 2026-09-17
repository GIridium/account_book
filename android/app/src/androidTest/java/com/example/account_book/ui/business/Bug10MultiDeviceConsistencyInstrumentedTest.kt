package com.example.account_book.ui.business

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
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
import com.example.account_book.ui.MainViewModel
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class Bug10MultiDeviceConsistencyInstrumentedTest {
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
    fun cancelledCategoryRefreshLeaderTerminatesFollowersAndAllowsAFreshRequest() = runBlocking {
        val server = ControlledSnapshotApi(gateSnapshots = false)
        val firstRequest = server.controlNextCategoryResponse()
        val fixture = openRuntime(server)

        val leader = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.runtime.categories.refresh()
        }
        withTimeout(10_000L) { firstRequest.entered.await() }
        val follower = async(start = CoroutineStart.UNDISPATCHED) {
            fixture.runtime.categories.refresh()
        }
        assertEquals("Leader and follower must share the first request", 1, server.categoryRequests.get())

        leader.cancel(CancellationException("CONTROLLED_CATEGORY_LEADER_CANCELLATION"))
        val leaderFailure = runCatching { leader.await() }.exceptionOrNull()
        val followerFailure = withTimeout(10_000L) {
            runCatching { follower.await() }.exceptionOrNull()
        }
        assertTrue("Leader cancellation must remain cancellation", leaderFailure is CancellationException)
        assertTrue("Follower must terminate with the cancelled flight", followerFailure is CancellationException)

        val retry = runCatching { withTimeout(10_000L) { fixture.runtime.categories.refresh() } }
        println(
            "BUG10_CATEGORY_CANCELLATION firstFlightRequests=1 totalRequests=${server.categoryRequests.get()} " +
                "leaderCancelled=${leaderFailure is CancellationException} " +
                "followerCancelled=${followerFailure is CancellationException} " +
                "retrySucceeded=${retry.isSuccess}",
        )
        assertEquals("Cancellation must clear the old flight before retry", 2, server.categoryRequests.get())
        assertTrue("Retry after cancellation must succeed", retry.isSuccess)
        assertSame(
            com.example.account_book.data.user.CategoryRefreshState.FRESH,
            retry.getOrThrow().state,
        )
        assertEquals(listOf(CATEGORY_CODE), retry.getOrThrow().categories.map { it.code })
    }

    @Test
    fun authenticatedCyclePreparesCategoriesBeforeAcceptingTransactionAndBudgetSnapshots() = runBlocking {
        val server = ControlledSnapshotApi(gateSnapshots = true)
        val fixture = openRuntime(server)
        val database = fixture.component.databaseHandle().database()

        assertTrue(database.categories().findAll().isEmpty())
        assertTrue(database.transactions().findByBook(PERSONAL_BOOK).isEmpty())
        assertTrue(database.budgets().findByBook(PERSONAL_BOOK).isEmpty())

        fixture.runtime.sync.request(SyncTrigger.AUTHENTICATED)
        assertTrue("Transaction request did not enter the controlled server", server.transactionEntered.await(10, TimeUnit.SECONDS))
        val categoriesWhenTransactionStarted = database.categories().findAll().size
        server.releaseTransactions.countDown()
        assertTrue("Budget request did not enter the controlled server", server.budgetEntered.await(10, TimeUnit.SECONDS))
        val categoriesWhenBudgetStarted = database.categories().findAll().size
        server.releaseBudgets.countDown()

        val terminalState = withTimeout(10_000L) {
            fixture.runtime.sync.state.first { it === SyncUiState.Success || it is SyncUiState.Failed }
        }
        val roomTransactions = database.transactions().findByBook(PERSONAL_BOOK)
        val roomBudgets = database.budgets().findByBook(PERSONAL_BOOK)
        val cycleCategoryRequests = server.categoryRequests.get()

        compose.setContent {
            AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
        }
        compose.onNodeWithText("账目").performClick()
        val transactionVisible = waitForText(TRANSACTION_REMARK)
        compose.onNodeWithText("预算").performClick()
        val budgetVisible = waitForText(BUDGET_ROW_TEXT)

        println(
            "BUG10_RED_A serverTransactionResponses=${server.transactionRequests.get()} " +
                "serverBudgetResponses=${server.budgetRequests.get()} categoryRequestsDuringCycle=$cycleCategoryRequests " +
                "categoriesAtTransaction=$categoriesWhenTransactionStarted categoriesAtBudget=$categoriesWhenBudgetStarted " +
                "roomTransactions=${roomTransactions.size} roomBudgets=${roomBudgets.size} " +
                "terminalState=${terminalState::class.simpleName} transactionUi=$transactionVisible budgetUi=$budgetVisible " +
                "componentOwnerMatches=${fixture.component.canonicalOwner() == USER_ID} " +
                "databaseOwnerMatches=${fixture.component.databaseHandle().userId == USER_ID} generationMatches=${fixture.authentication().recoveryGeneration == GENERATION}",
        )

        assertEquals("Each authenticated cycle must make one category request", 1, cycleCategoryRequests)
        assertEquals("Categories must be ready before Transaction snapshot validation", 1, categoriesWhenTransactionStarted)
        assertEquals("Categories must be ready before Budget snapshot validation", 1, categoriesWhenBudgetStarted)
        assertEquals(1, server.transactionRequests.get())
        assertEquals(1, server.budgetRequests.get())
        assertEquals(1, roomTransactions.size)
        assertEquals(1, roomBudgets.size)
        assertSame(SyncUiState.Success, terminalState)
        assertTrue("A snapshot merged before the UI collector existed must still be visible", transactionVisible && budgetVisible)

        val categoryRequestsBeforeJoin = server.categoryRequests.get()
        val transactionRequestsBeforeJoin = server.transactionRequests.get()
        val budgetRequestsBeforeJoin = server.budgetRequests.get()
        val categoryControl = server.controlNextCategoryResponse()
        val independentlyStartedModel = MainViewModel(fixture.runtime)
        independentlyStartedModel.start()
        withTimeout(10_000L) { categoryControl.entered.await() }
        independentlyStartedModel.reloadFromCurrentUserRoom()
        assertTrue("A queued local reload must not clear an in-progress submitting state", independentlyStartedModel.state.value.submitting)
        fixture.runtime.sync.request(SyncTrigger.FOREGROUND)
        withTimeout(10_000L) { fixture.runtime.sync.state.first { it === SyncUiState.Syncing } }
        categoryControl.release.complete(Unit)
        withTimeout(10_000L) {
            independentlyStartedModel.state.first { !it.submitting && it.categoryState.name == "FRESH" }
        }
        withTimeout(10_000L) {
            fixture.runtime.sync.state.first { it === SyncUiState.Success }
        }
        assertEquals(1, server.categoryRequests.get() - categoryRequestsBeforeJoin)
        assertEquals(1, server.transactionRequests.get() - transactionRequestsBeforeJoin)
        assertEquals(1, server.budgetRequests.get() - budgetRequestsBeforeJoin)
        println(
            "BUG10_CATEGORY_SINGLE_FLIGHT categoryRequestsDuringJoinedStartAndSync=" +
                (server.categoryRequests.get() - categoryRequestsBeforeJoin),
        )

        val cachedCategoryCount = database.categories().findAll().count { it.isActive }
        val categoryRequestsBeforeFailure = server.categoryRequests.get()
        val transactionRequestsBeforeFailure = server.transactionRequests.get()
        val budgetRequestsBeforeFailure = server.budgetRequests.get()
        val failingCategoryControl = server.controlNextCategoryResponse(fail = true)
        fixture.runtime.sync.request(SyncTrigger.FOREGROUND)
        withTimeout(10_000L) { failingCategoryControl.entered.await() }
        withTimeout(10_000L) { fixture.runtime.sync.state.first { it === SyncUiState.Syncing } }
        failingCategoryControl.release.complete(Unit)
        withTimeout(10_000L) { fixture.runtime.sync.state.first { it === SyncUiState.Success } }
        assertEquals(1, server.categoryRequests.get() - categoryRequestsBeforeFailure)
        assertEquals(1, server.transactionRequests.get() - transactionRequestsBeforeFailure)
        assertEquals(1, server.budgetRequests.get() - budgetRequestsBeforeFailure)
        assertEquals(cachedCategoryCount, database.categories().findAll().count { it.isActive })
        println(
            "BUG10_CATEGORY_FAILURE_WITH_CACHE categoryRequestsDuringCycle=" +
                (server.categoryRequests.get() - categoryRequestsBeforeFailure) +
                " cachedCategories=" + database.categories().findAll().count { it.isActive } +
                " terminalState=Success",
        )

        val serverVersionBeforeReload = independentlyStartedModel.state.value.budgets.single().serverVersion
        independentlyStartedModel.deleteBudget("expense.missing", 1L)
        withTimeout(10_000L) {
            independentlyStartedModel.state.first { !it.submitting && it.notice == "操作未完成，请重试" }
        }
        independentlyStartedModel.reloadFromCurrentUserRoom()
        compose.waitForIdle()
        assertEquals("操作未完成，请重试", independentlyStartedModel.state.value.notice)
        assertEquals(serverVersionBeforeReload, independentlyStartedModel.state.value.budgets.single().serverVersion)
    }

    @Test
    fun completedForegroundPullReloadsTheAlreadyOpenTransactionAndBudgetUiFromRoom() = runBlocking {
        val server = ControlledSnapshotApi(gateSnapshots = true)
        val fixture = openRuntime(server)
        val database = fixture.component.databaseHandle().database()

        compose.setContent {
            AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
        }
        assertTrue("Initial category refresh did not complete", server.categoryReturned.await(10, TimeUnit.SECONDS))
        compose.waitForIdle()
        assertTrue(database.transactions().findByBook(PERSONAL_BOOK).isEmpty())
        assertTrue(database.budgets().findByBook(PERSONAL_BOOK).isEmpty())

        val completed = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(10_000L) { fixture.runtime.sync.events.first { it is SyncUiEvent.Completed } }
        }
        fixture.runtime.sync.request(SyncTrigger.FOREGROUND)
        assertTrue("Transaction request did not enter the controlled server", server.transactionEntered.await(10, TimeUnit.SECONDS))
        server.releaseTransactions.countDown()
        assertTrue("Budget request did not enter the controlled server", server.budgetEntered.await(10, TimeUnit.SECONDS))
        server.releaseBudgets.countDown()
        val completedEvent = completed.await()

        val roomTransactions = database.transactions().findByBook(PERSONAL_BOOK)
        val roomBudgets = database.budgets().findByBook(PERSONAL_BOOK)
        compose.onNodeWithText("账目").performClick()
        val transactionVisible = waitForText(TRANSACTION_REMARK)
        compose.onNodeWithText("预算").performClick()
        val budgetVisible = waitForText(BUDGET_ROW_TEXT)

        println(
            "BUG10_RED_B serverTransactionResponses=${server.transactionRequests.get()} " +
                "serverBudgetResponses=${server.budgetRequests.get()} categoryRequests=${server.categoryRequests.get()} " +
                "roomTransactions=${roomTransactions.size} roomBudgets=${roomBudgets.size} " +
                "completed=${completedEvent is SyncUiEvent.Completed} transactionUi=$transactionVisible budgetUi=$budgetVisible " +
                "componentOwnerMatches=${fixture.component.canonicalOwner() == USER_ID} " +
                "databaseOwnerMatches=${fixture.component.databaseHandle().userId == USER_ID} generationMatches=${fixture.authentication().recoveryGeneration == GENERATION}",
        )

        assertEquals(1, server.transactionRequests.get())
        assertEquals(1, server.budgetRequests.get())
        assertEquals(1, roomTransactions.size)
        assertEquals(1, roomBudgets.size)
        assertTrue(completedEvent is SyncUiEvent.Completed)
        assertTrue("Completed Pull must refresh both already-open business screens from Room", transactionVisible && budgetVisible)
    }

    private suspend fun openRuntime(server: ControlledSnapshotApi): RuntimeFixture {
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
        assertEquals(USER_ID, runtime.canonicalOwner)
        assertEquals(USER_ID, userComponent.canonicalOwner())
        assertEquals(USER_ID, handle.userId)
        assertSame(handle, userComponent.databaseHandle())
        return RuntimeFixture(userComponent, runtime, authentication)
    }

    private fun waitForText(text: String): Boolean = runCatching {
        compose.waitUntil(timeoutMillis = 3_000L) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }.isSuccess

    private class RuntimeFixture(
        val component: UserSessionComponent,
        val runtime: com.example.account_book.di.PersonalBookRuntime,
        val authentication: () -> PullAuthenticationState,
    )

    private class ControlledSnapshotApi(
        private val gateSnapshots: Boolean,
    ) : BusinessApi {
        val categoryRequests = AtomicInteger()
        val transactionRequests = AtomicInteger()
        val budgetRequests = AtomicInteger()
        val categoryReturned = CountDownLatch(1)
        val transactionEntered = CountDownLatch(1)
        val budgetEntered = CountDownLatch(1)
        val releaseTransactions = CountDownLatch(if (gateSnapshots) 1 else 0)
        val releaseBudgets = CountDownLatch(if (gateSnapshots) 1 else 0)
        private val nextCategoryControl = AtomicReference<CategoryResponseControl?>()

        fun controlNextCategoryResponse(fail: Boolean = false): CategoryResponseControl =
            CategoryResponseControl(fail).also { control ->
                check(nextCategoryControl.compareAndSet(null, control)) { "CATEGORY_RESPONSE_ALREADY_CONTROLLED" }
            }

        override suspend fun getCategories(): Response<List<CategoryResponseDto>> {
            categoryRequests.incrementAndGet()
            nextCategoryControl.getAndSet(null)?.let { control ->
                control.entered.complete(Unit)
                control.release.await()
                if (control.fail) throw java.io.IOException("CONTROLLED_CATEGORY_FAILURE")
            }
            return Response.success(CATEGORIES).also { categoryReturned.countDown() }
        }

        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> {
            transactionRequests.incrementAndGet()
            transactionEntered.countDown()
            check(releaseTransactions.await(10, TimeUnit.SECONDS)) { "CONTROLLED_TRANSACTION_RESPONSE_TIMEOUT" }
            return Response.success(TRANSACTIONS)
        }

        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> {
            budgetRequests.incrementAndGet()
            budgetEntered.countDown()
            check(releaseBudgets.await(10, TimeUnit.SECONDS)) { "CONTROLLED_BUDGET_RESPONSE_TIMEOUT" }
            return Response.success(BUDGETS)
        }

        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = unexpected()
        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> = unexpected()
        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> = unexpected()
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> = unexpected()
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = unexpected()
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = unexpected()

        private fun <T> unexpected(): T = error("UNEXPECTED_MUTATION_REQUEST")
    }

    private class CategoryResponseControl(val fail: Boolean) {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    private companion object {
        const val USER_ID = "910001"
        const val GENERATION = 17L
        const val PERSONAL_BOOK = "personal"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000001000"
        const val TRANSACTION_REMARK = "bug10-remote-transaction"
        const val BUDGET_ROW_TEXT = "¥45.67 / ¥123.45"
        const val CATEGORY_CODE = "expense.food"

        val TRANSACTION_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000001010")
        val TRANSACTION_MUTATION_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000001011")
        val BUDGET_MUTATION_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000001012")
        val CATEGORIES = listOf(CategoryResponseDto(CATEGORY_CODE, "餐饮", "EXPENSE", null))
        val TRANSACTIONS = listOf(
            TransactionResponseDto(
                id = 10_010L,
                bookKey = PERSONAL_BOOK,
                clientTransactionId = TRANSACTION_ID,
                amountCents = 12_345L,
                categoryCode = CATEGORY_CODE,
                categoryName = "餐饮",
                type = "EXPENSE",
                remark = TRANSACTION_REMARK,
                merchant = null,
                date = "2026-09-02",
                createdAt = "2026-09-02T01:02:03Z",
                version = 1L,
                lastMutationId = TRANSACTION_MUTATION_ID,
            ),
        )
        val BUDGETS = listOf(
            BudgetResponseDto(
                bookKey = PERSONAL_BOOK,
                categoryCode = CATEGORY_CODE,
                limitCents = 12_345L,
                spentCents = 4_567L,
                version = 1L,
                lastMutationId = BUDGET_MUTATION_ID,
            ),
        )
    }
}
