package com.example.account_book.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.BudgetRepository
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.TransactionRepository
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.CategoryEntity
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
        val engine = engine(fixture, api) { now }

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

    private fun engine(fixture: Fixture, api: BusinessApi, clock: () -> Long = { 1_000L }) : PushEngine {
        val dispatcher = OutboxDispatcher(fixture.component, RetryPolicy(10L, 10L, 0) { 500 })
        return PushEngine(
            component = fixture.component,
            businessApi = api,
            dispatcher = dispatcher,
            conflicts = ConflictRepository(dispatcher, ids(900, 901, 902), clock),
            authenticatedUserId = { fixture.userId },
            clock = clock,
        )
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
    )

    private class FakeBusinessApi : BusinessApi {
        var createFailuresRemaining = 0
        var createCode = 201
        var conflictAmountCents: Long? = null
        var transactionDeleteCode = 204
        var budgetDeleteCode = 200
        var updateClientTransactionId: UUID = UUID.fromString(UPDATE_CLIENT_ID)
        var createBarrier: (suspend () -> Unit)? = null
        var deleteBarrier: (suspend () -> Unit)? = null
        val createMutations = mutableListOf<UUID>()
        val transactionDeletes = mutableListOf<Long>()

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

        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> =
            Response.success(
                TransactionResponseDto(
                    id, request.bookKey, updateClientTransactionId, request.amountCents,
                    request.categoryCode, "Food", "EXPENSE",
                    request.remark, request.merchant, request.date, "2026-08-27T00:00:00Z", 2L, request.mutationId,
                ),
            )

        override suspend fun deleteTransaction(
            id: Long,
            bookKey: String,
            mutationId: UUID,
            expectedVersion: Long,
        ): Response<Unit> {
            transactionDeletes += id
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
        ): Response<BudgetDeleteResponseDto> = Response.success(budgetDeleteCode, BudgetDeleteResponseDto("deleted"))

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
        const val USER_A = "00000000-0000-4000-8000-000000000521"
        const val USER_B = "00000000-0000-4000-8000-000000000522"
        const val USER_C = "00000000-0000-4000-8000-000000000523"
        const val USER_D = "00000000-0000-4000-8000-000000000524"
        const val USER_E = "00000000-0000-4000-8000-000000000525"
        const val USER_F = "00000000-0000-4000-8000-000000000526"
        const val USER_G = "00000000-0000-4000-8000-000000000527"
        const val USER_H = "00000000-0000-4000-8000-000000000528"
        const val USER_I = "00000000-0000-4000-8000-000000000529"
        const val USER_J = "00000000-0000-4000-8000-000000000530"
        const val USER_K = "00000000-0000-4000-8000-000000000531"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        const val UPDATE_CLIENT_ID = "00000000-0000-4000-8000-000000000700"
        val DATE: LocalDate = LocalDate.of(2026, 8, 27)
    }
}
