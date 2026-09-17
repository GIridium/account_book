package com.example.account_book.ui.business

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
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
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class Bug07OfflineRecoveryInstrumentedTest {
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
    fun offlineLocalWriteRecoversThroughTheCurrentUserPipelineAndClearsSyncIssues() {
        runBlocking {
        val online = AtomicBoolean(false)
        val server = RecoveringServer()
        val fixture = openRuntime(server, online)
        val database = fixture.component.databaseHandle().database()
        database.categories().insert(CategoryEntity(CATEGORY, "餐饮", CategoryType.EXPENSE, null, true, 1L))

        compose.setContent {
            AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
        }
        compose.waitForIdle()
        compose.onNodeWithText(OFFLINE_TEXT).assertIsDisplayed()

        val local = fixture.runtime.transactions.create(
            NewTransaction(
                amount = MoneyCents.fromCents(12_345L),
                categoryCode = CATEGORY,
                type = CategoryType.EXPENSE,
                remark = REMARK,
                merchant = "offline-store",
                occurredOn = DATE,
            ),
        )
        fixture.runtime.sync.request(SyncTrigger.LOCAL_WRITE)

        val pending = requireNotNull(database.transactions().findByLocalId(local.localId))
        val pendingOutbox = database.syncOperations().findAllBySequence().single()
        assertEquals(UserSyncState.PENDING_CREATE, pending.syncState)
        assertEquals(0L, pending.serverVersion)
        assertEquals(SyncOperationStatus.PENDING, pendingOutbox.status)
        assertEquals(0, server.createRequests.get())
        compose.onNodeWithText(OFFLINE_TEXT).assertIsDisplayed()
        compose.onAllNodesWithText("数据更新失败，请重试").assertCountEquals(0)
        compose.onAllNodesWithText("部分数据暂时无法更新").assertCountEquals(0)
        compose.onAllNodesWithText("待同步", substring = true).assertCountEquals(0)

        val completed = async {
            withTimeout(10_000L) { fixture.runtime.sync.events.first { it is SyncUiEvent.Completed } }
        }
        online.set(true)
        fixture.runtime.sync.networkChanged(true)
        assertTrue(completed.await() is SyncUiEvent.Completed)
        withTimeout(10_000L) { fixture.runtime.sync.state.first { it === SyncUiState.Success } }
        withTimeout(4_000L) { fixture.runtime.sync.state.first { it === SyncUiState.Idle } }

        val recovered = requireNotNull(database.transactions().findByLocalId(local.localId))
        val issues = database.syncOperations().findAllBySequence()
        println(
            "BUG07_08_OFFLINE_RECOVERY createRequests=${server.createRequests.get()} pullTransactions=${server.transactionRequests.get()} " +
                "pullBudgets=${server.budgetRequests.get()} roomVersion=${recovered.serverVersion} remoteId=${recovered.remoteId} " +
                "syncState=${recovered.syncState} outbox=${issues.size} coordinator=${fixture.runtime.sync.state.value::class.simpleName} " +
                "ownerMatches=${fixture.component.canonicalOwner() == USER_ID} " +
                "databaseOwnerMatches=${fixture.component.databaseHandle().userId == USER_ID} " +
                "generationMatches=${fixture.authentication().recoveryGeneration == GENERATION}",
        )
        assertEquals(1, server.createRequests.get())
        assertEquals(1, server.transactionRequests.get())
        assertEquals(1, server.budgetRequests.get())
        assertEquals(SERVER_ID, recovered.remoteId)
        assertEquals(1L, recovered.serverVersion)
        assertSame(UserSyncState.SYNCED, recovered.syncState)
        assertTrue(issues.isEmpty())
        assertSame(SyncUiState.Idle, fixture.runtime.sync.state.value)
        assertEquals(USER_ID, fixture.component.canonicalOwner())
        assertEquals(USER_ID, fixture.component.databaseHandle().userId)
        assertEquals(GENERATION, fixture.authentication().recoveryGeneration)

        compose.onAllNodesWithText(OFFLINE_TEXT).assertCountEquals(0)
        compose.onAllNodesWithText("数据更新失败，请重试").assertCountEquals(0)
        compose.onAllNodesWithText("部分数据暂时无法更新").assertCountEquals(0)
        compose.onNodeWithText("我的").performClick()
        compose.onNodeWithText("数据更新问题").performClick()
        compose.waitUntil(10_000L) {
            compose.onAllNodesWithText("当前没有需要处理的数据更新问题").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("当前没有需要处理的数据更新问题").assertIsDisplayed()
        }
    }

    private suspend fun openRuntime(server: RecoveringServer, online: AtomicBoolean): RuntimeFixture {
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
            isOnline = online::get,
            onReauthenticationRequired = {},
        )
        assertEquals(USER_ID, runtime.canonicalOwner)
        assertEquals(USER_ID, userComponent.canonicalOwner())
        assertEquals(USER_ID, handle.userId)
        return RuntimeFixture(userComponent, runtime, authentication)
    }

    private class RuntimeFixture(
        val component: UserSessionComponent,
        val runtime: PersonalBookRuntime,
        val authentication: () -> PullAuthenticationState,
    )

    private class RecoveringServer : BusinessApi {
        val createRequests = AtomicInteger()
        val transactionRequests = AtomicInteger()
        val budgetRequests = AtomicInteger()
        private var transaction: TransactionResponseDto? = null

        override suspend fun getCategories(): Response<List<CategoryResponseDto>> = Response.success(
            listOf(CategoryResponseDto(CATEGORY, "餐饮", "EXPENSE", null)),
        )

        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> {
            createRequests.incrementAndGet()
            return transactionResponse(request).also { transaction = it }.let { Response.success(it) }
        }

        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> {
            transactionRequests.incrementAndGet()
            return Response.success(listOf(requireNotNull(transaction) { "CREATE_MUST_PRECEDE_PULL" }))
        }

        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> {
            budgetRequests.incrementAndGet()
            return Response.success(emptyList())
        }

        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = error("UNEXPECTED_GET_TRANSACTION")
        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> = error("UNEXPECTED_UPDATE")
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> = error("UNEXPECTED_DELETE")
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = error("UNEXPECTED_BUDGET_MUTATION")
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = error("UNEXPECTED_BUDGET_DELETE")

        private fun transactionResponse(request: CreateTransactionRequestDto) = TransactionResponseDto(
            id = SERVER_ID,
            bookKey = request.bookKey,
            clientTransactionId = request.clientTransactionId,
            amountCents = request.amountCents,
            categoryCode = request.categoryCode,
            categoryName = "餐饮",
            type = "EXPENSE",
            remark = request.remark,
            merchant = request.merchant,
            date = request.date,
            createdAt = "2026-09-03T00:00:00Z",
            version = 1L,
            lastMutationId = request.mutationId,
        )
    }

    private companion object {
        const val USER_ID = "920007"
        const val GENERATION = 23L
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000707"
        const val CATEGORY = "expense.food"
        const val REMARK = "offline-recovery"
        const val SERVER_ID = 70_007L
        const val OFFLINE_TEXT = "当前离线，数据已保存在本机，联网后将自动更新。"
        val DATE: LocalDate = LocalDate.of(2026, 9, 3)
    }
}
