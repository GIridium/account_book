package com.example.account_book.ui.business

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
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
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class Bug11NewTransactionEditInstrumentedTest {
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
    fun editingANewTransactionAcrossCreateConfirmationUsesCurrentRoomVersionWithoutDuplicatingCreate() = runBlocking {
        val server = ControlledBusinessApi()
        val fixture = openRuntime(server)
        val database = fixture.component.databaseHandle().database()

        compose.setContent {
            AccountBookTheme(dynamicColor = false) { PersonalBookRoot(fixture.runtime) }
        }
        compose.onNodeWithText("账目").performClick()
        compose.waitUntil(10_000L) { hasVisibleText("新增账目") }

        val preCreateCategoryGate = server.gateNextCategoryRequest()
        compose.onNodeWithText("新增账目").performClick()
        replaceField("金额", "1.00")
        replaceField("备注", "initial")
        compose.onNodeWithText("保存").performClick()
        withTimeout(10_000L) { preCreateCategoryGate.entered.await() }
        assertEquals(1, database.transactions().findByBook(PERSONAL_BOOK).size)

        compose.onNodeWithText("编辑").performClick()
        compose.waitUntil(10_000L) { hasVisibleText("编辑账目") }
        replaceField("金额", "1.50")
        replaceField("备注", "coalesced-before-create")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(10_000L) { hasVisibleText("coalesced-before-create") }

        val coalescedEntity = requireNotNull(database.transactions().findByBook(PERSONAL_BOOK).singleOrNull())
        val coalescedOperations = database.syncOperations().findByBook(PERSONAL_BOOK)
        assertEquals(UserSyncState.PENDING_CREATE, coalescedEntity.syncState)
        assertEquals(1, coalescedOperations.size)
        assertEquals(SyncOperationType.CREATE, coalescedOperations.single().operationType)
        assertEquals(0L, coalescedOperations.single().expectedVersion)

        preCreateCategoryGate.release.complete(Unit)
        withTimeout(10_000L) { server.createEntered.await() }
        assertEquals(1, server.createRequests.get())
        assertEquals(150, server.createAmountCents.get())
        assertEquals(1, database.syncOperations().findByBook(PERSONAL_BOOK).size)

        compose.waitUntil(10_000L) { hasVisibleText("编辑") }
        compose.onNodeWithText("编辑").performClick()
        compose.waitUntil(10_000L) { hasVisibleText("编辑账目") }
        val afterCreateCategoryGate = server.gateNextCategoryRequest()
        server.releaseCreate.complete(Unit)
        withTimeout(10_000L) { afterCreateCategoryGate.entered.await() }
        compose.waitForIdle()
        assertEquals(1L, database.transactions().findByBook(PERSONAL_BOOK).single().serverVersion)
        assertEquals(REMOTE_ID, database.transactions().findByBook(PERSONAL_BOOK).single().remoteId)

        replaceField("金额", "2.00")
        replaceField("备注", "edited-after-create")
        compose.onNodeWithText("保存").performClick()

        compose.waitUntil(10_000L) {
            hasVisibleText("edited-after-create") || hasVisibleText("操作未完成，请重试")
        }
        val afterSecondSave = requireNotNull(database.transactions().findByBook(PERSONAL_BOOK).singleOrNull())
        val afterSecondSaveOperations = database.syncOperations().findByBook(PERSONAL_BOOK)
        val userVisibleFailure = hasVisibleText("操作未完成，请重试")
        println(
            "BUG11_CREATE_CONFIRMATION createRequests=${server.createRequests.get()} " +
                "updateRequests=${server.updateRequests.get()} capturedEditorVersion=0 " +
                "roomVersion=${afterSecondSave.serverVersion} remoteId=${afterSecondSave.remoteId} " +
                "syncState=${afterSecondSave.syncState} outboxTypes=${afterSecondSaveOperations.map { it.operationType }} " +
                "outboxExpectedVersions=${afterSecondSaveOperations.map { it.expectedVersion }} " +
                "uiFailure=$userVisibleFailure ownerMatches=${fixture.component.canonicalOwner() == USER_ID} " +
                "databaseOwnerMatches=${fixture.component.databaseHandle().userId == USER_ID} " +
                "generationMatches=${fixture.authentication().recoveryGeneration == GENERATION}",
        )

        assertFalse("The stale editor version must not surface as a user-visible failure", userVisibleFailure)
        assertEquals(UserSyncState.PENDING_UPDATE, afterSecondSave.syncState)
        assertEquals(REMOTE_ID, afterSecondSave.remoteId)
        assertEquals(1L, afterSecondSave.serverVersion)
        assertEquals(1, afterSecondSaveOperations.size)
        assertEquals(SyncOperationType.UPDATE, afterSecondSaveOperations.single().operationType)
        assertEquals(1L, afterSecondSaveOperations.single().expectedVersion)
        assertEquals(REMOTE_ID, afterSecondSaveOperations.single().knownRemoteId)

        val afterUpdateCategoryGate = server.gateNextCategoryRequest()
        afterCreateCategoryGate.release.complete(Unit)
        withTimeout(10_000L) { server.updateEntered.await() }
        assertEquals("The editor must submit the Room-confirmed CREATE version, not its captured version", 1, server.updateRequests.get())
        server.releaseUpdate.complete(Unit)
        withTimeout(10_000L) { afterUpdateCategoryGate.entered.await() }
        compose.waitForIdle()
        val serverFinal = requireNotNull(server.serverTransaction.get())
        val roomFinal = requireNotNull(database.transactions().findByBook(PERSONAL_BOOK).singleOrNull())
        assertEquals(1, server.createRequests.get())
        assertEquals(1, server.updateRequests.get())
        assertEquals(1, server.transactionCount())
        assertEquals(200L, serverFinal.amountCents)
        assertEquals("edited-after-create", serverFinal.remark)
        assertEquals(2L, serverFinal.version)
        assertEquals(200L, roomFinal.amountCents)
        assertEquals("edited-after-create", roomFinal.remark)
        assertEquals(2L, roomFinal.serverVersion)
        assertSame(UserSyncState.SYNCED, roomFinal.syncState)
        assertTrue(fixture.component.canonicalOwner() == USER_ID)
        assertTrue(fixture.component.databaseHandle().userId == USER_ID)
        assertEquals(GENERATION, fixture.authentication().recoveryGeneration)
        assertNotNull(roomFinal.remoteId)
    }

    private suspend fun openRuntime(server: ControlledBusinessApi): RuntimeFixture {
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
        return RuntimeFixture(userComponent, runtime, authentication)
    }

    private fun replaceField(label: String, value: String) {
        compose.onNode(hasSetTextAction() and hasText(label)).performTextReplacement(value)
    }

    private fun hasVisibleText(value: String): Boolean =
        compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()

    private class RuntimeFixture(
        val component: UserSessionComponent,
        val runtime: com.example.account_book.di.PersonalBookRuntime,
        val authentication: () -> PullAuthenticationState,
    )

    private class ControlledBusinessApi : BusinessApi {
        val categoryRequests = AtomicInteger()
        val createRequests = AtomicInteger()
        val updateRequests = AtomicInteger()
        val createAmountCents = AtomicInteger()
        val createEntered = CompletableDeferred<Unit>()
        val updateEntered = CompletableDeferred<Unit>()
        val releaseCreate = CompletableDeferred<Unit>()
        val releaseUpdate = CompletableDeferred<Unit>()
        val serverTransaction = AtomicReference<ServerTransaction?>(null)
        private val nextCategoryGate = AtomicReference<CategoryGate?>(null)

        fun gateNextCategoryRequest(): CategoryGate = CategoryGate().also { gate ->
            check(nextCategoryGate.compareAndSet(null, gate)) { "CATEGORY_GATE_ALREADY_SET" }
        }

        override suspend fun getCategories(): Response<List<CategoryResponseDto>> {
            categoryRequests.incrementAndGet()
            nextCategoryGate.getAndSet(null)?.let { gate ->
                gate.entered.complete(Unit)
                gate.release.await()
            }
            return Response.success(listOf(CategoryResponseDto(CATEGORY_CODE, "餐饮", "EXPENSE", null)))
        }

        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> {
            createRequests.incrementAndGet()
            createAmountCents.set(request.amountCents.toInt())
            createEntered.complete(Unit)
            releaseCreate.await()
            val created = ServerTransaction(
                remoteId = REMOTE_ID,
                clientTransactionId = request.clientTransactionId,
                amountCents = request.amountCents,
                categoryCode = request.categoryCode,
                remark = request.remark,
                merchant = request.merchant,
                occurredOn = request.date,
                version = 1L,
                lastMutationId = request.mutationId,
            )
            check(serverTransaction.compareAndSet(null, created)) { "DUPLICATE_CREATE" }
            return Response.success(201, created.response())
        }

        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> {
            updateRequests.incrementAndGet()
            updateEntered.complete(Unit)
            val current = requireNotNull(serverTransaction.get()) { "UPDATE_BEFORE_CREATE" }
            if (id != current.remoteId || request.expectedVersion != current.version) return error(409)
            releaseUpdate.await()
            val updated = current.copy(
                amountCents = request.amountCents,
                categoryCode = request.categoryCode,
                remark = request.remark,
                merchant = request.merchant,
                occurredOn = request.date,
                version = current.version + 1L,
                lastMutationId = request.mutationId,
            )
            check(serverTransaction.compareAndSet(current, updated)) { "SERVER_UPDATE_RACE" }
            return Response.success(updated.response())
        }

        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> =
            Response.success(serverTransaction.get()?.let(::listOf).orEmpty().map { it.response() })

        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> = Response.success(emptyList())
        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> = error(404)
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> = error(404)
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = error(404)
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = error(404)

        fun transactionCount(): Int = if (serverTransaction.get() == null) 0 else 1

        private fun ServerTransaction.response() = TransactionResponseDto(
            id = remoteId,
            bookKey = PERSONAL_BOOK,
            clientTransactionId = clientTransactionId,
            amountCents = amountCents,
            categoryCode = categoryCode,
            categoryName = "餐饮",
            type = CategoryType.EXPENSE.name,
            remark = remark,
            merchant = merchant,
            date = occurredOn,
            createdAt = "2026-09-03T00:00:00Z",
            version = version,
            lastMutationId = lastMutationId,
        )

        private fun <T> error(code: Int): Response<T> = Response.error(code, "{}".toResponseBody("application/json".toMediaType()))
    }

    private class CategoryGate {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    private class ServerTransaction(
        val remoteId: Long,
        val clientTransactionId: UUID,
        val amountCents: Long,
        val categoryCode: String,
        val remark: String?,
        val merchant: String?,
        val occurredOn: String,
        val version: Long,
        val lastMutationId: UUID,
    ) {
        fun copy(
            amountCents: Long = this.amountCents,
            categoryCode: String = this.categoryCode,
            remark: String? = this.remark,
            merchant: String? = this.merchant,
            occurredOn: String = this.occurredOn,
            version: Long = this.version,
            lastMutationId: UUID = this.lastMutationId,
        ) = ServerTransaction(remoteId, clientTransactionId, amountCents, categoryCode, remark, merchant, occurredOn, version, lastMutationId)
    }

    private companion object {
        const val USER_ID = "9111001"
        const val GENERATION = 31L
        const val PERSONAL_BOOK = "personal"
        const val CATEGORY_CODE = "expense.food"
        const val REMOTE_ID = 11_110L
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000001111"
    }
}
