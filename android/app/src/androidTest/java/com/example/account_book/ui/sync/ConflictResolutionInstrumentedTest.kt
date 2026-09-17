package com.example.account_book.ui.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.TransactionLocalDataSource
import com.example.account_book.data.user.TransactionWriteObserver
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.BudgetDeleteResponseDto
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import com.example.account_book.sync.CompleteSnapshotValidator
import com.example.account_book.sync.ConflictRepository
import com.example.account_book.sync.ConflictResolutionAction
import com.example.account_book.sync.ConflictResolutionObserver
import com.example.account_book.sync.ConflictResolutionResult
import com.example.account_book.sync.OutboxDispatcher
import com.example.account_book.sync.NormalizedTransactionTarget
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.sync.PushEngine
import com.example.account_book.sync.RetryPolicy
import com.example.account_book.security.SecurityAliases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ConflictResolutionInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val users = linkedSetOf(USER_A)
    private var runtime: UserDatabaseInstrumentationRuntime? = null
    private var component: UserSessionComponent? = null
    private var authentication = PullAuthenticationState(USER_A, 7L)
    private var online = true

    @Before
    fun openDatabase() = runBlocking {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
        assertEquals(emptyList<String>(), resources())
        assertEquals(emptyList<String>(), aliases())
        runtime = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
        val handle = requireNotNull(runtime).manager.open(USER_A)
        component = UserSessionComponent(USER_A, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        handle.database().categories().insert(CategoryEntity(CATEGORY, "Food", CategoryType.EXPENSE, null, true, 1L))
    }

    @After
    fun clearDatabase() = runBlocking {
        component?.blockNewReferencesAndStopScope()
        runtime?.clearInstrumentationResources(users)
        component = null
        runtime = null
        assertEquals(emptyList<String>(), resources())
        assertEquals(emptyList<String>(), aliases())
        assertFalse(context.getDatabasePath(LEGACY_DATABASE).exists())
    }

    @Test
    fun transactionKeepLocalUsesCurrentVersionAndFreshMutation() = runBlocking {
        val fixture = seedTransactionConflict()
        val api = FakeApi(transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)))
        val repository = repository(api)

        assertSame(ConflictResolutionResult.Completed, repository.resolve(fixture.conflictId, ConflictResolutionAction.KEEP_LOCAL_AND_RETRY))

        val local = requireNotNull(database().transactions().findByLocalId(LOCAL_TRANSACTION))
        val operations = database().syncOperations().findForEntity(SyncEntityType.TRANSACTION, LOCAL_TRANSACTION.toString(), PERSONAL)
        assertEquals(12_345L, local.amountCents)
        assertEquals(9L, local.serverVersion)
        assertEquals(UserSyncState.PENDING_UPDATE, local.syncState)
        assertEquals(1, operations.size)
        assertEquals(9L, operations.single().expectedVersion)
        assertNotEquals(OLD_MUTATION, operations.single().mutationId)
        assertNull(database().conflicts().findById(fixture.conflictId))
    }

    @Test
    fun transactionAcceptServerAtomicallyClearsConflictAndOutbox() = runBlocking {
        val fixture = seedTransactionConflict()
        val repository = repository(FakeApi(transaction = Response.success(transactionResponse(version = 10L, amount = 88_000L))))

        assertSame(ConflictResolutionResult.Completed, repository.resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))

        val local = requireNotNull(database().transactions().findByLocalId(LOCAL_TRANSACTION))
        assertEquals(88_000L, local.amountCents)
        assertEquals(10L, local.serverVersion)
        assertEquals(UserSyncState.SYNCED, local.syncState)
        assertEquals(emptyList<SyncOperationEntity>(), database().syncOperations().findAllBySequence())
        assertNull(database().conflicts().findById(fixture.conflictId))
    }

    @Test
    fun conflictWithQueuedEditKeepLocalUploadsLatestIntent() = runBlocking {
        val oldTarget = change(12_345L, "local-old")
        val fixture = seedTransactionConflict(NormalizedTransactionTarget.update(oldTarget), serverVersion = 3L)
        val latest = change(22_222L, "local-latest")
        localWriter().update(database(), LOCAL_TRANSACTION, 3L, latest)
        val queued = database().syncOperations().findAllBySequence()
        assertEquals(listOf(OLD_OPERATION, SUCCESSOR_OPERATION), queued.map { it.operationId })

        val readApi = FakeApi(transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)))
        assertSame(
            ConflictResolutionResult.Completed,
            repository(readApi).resolve(fixture.conflictId, ConflictResolutionAction.KEEP_LOCAL_AND_RETRY),
        )

        val retry = database().syncOperations().findAllBySequence().single()
        assertEquals(SyncOperationType.UPDATE, retry.operationType)
        assertEquals(NormalizedTransactionTarget.update(latest), retry.normalizedTargetState)
        assertEquals(9L, retry.expectedVersion)
        assertEquals(NEW_MUTATION, retry.mutationId)
        assertNotEquals(OLD_MUTATION, retry.mutationId)
        assertNotEquals(SUCCESSOR_MUTATION, retry.mutationId)
        val pushApi = FakeApi(
            updateTransaction = Response.success(
                transactionResponse(
                    version = 10L,
                    amount = 22_222L,
                    remark = "local-latest",
                    mutationId = NEW_MUTATION,
                ),
            ),
        )
        val result = push(pushApi)

        assertEquals(1, result.completed)
        assertEquals(1, pushApi.updateCalls)
        assertEquals(22_222L, pushApi.lastUpdateRequest?.amountCents)
        assertEquals(9L, pushApi.lastUpdateRequest?.expectedVersion)
        assertEquals(NEW_MUTATION, pushApi.lastUpdateRequest?.mutationId)
        assertEquals(emptyList<SyncOperationEntity>(), database().syncOperations().findAllBySequence())
        val local = requireNotNull(database().transactions().findByLocalId(LOCAL_TRANSACTION))
        assertEquals(22_222L, local.amountCents)
        assertEquals(UserSyncState.SYNCED, local.syncState)
    }

    @Test
    fun conflictWithQueuedDeleteKeepLocalExecutesLatestDelete() = runBlocking {
        val fixture = seedTransactionConflict(
            NormalizedTransactionTarget.update(change(12_345L, "local-old")),
            serverVersion = 3L,
        )
        localWriter().delete(database(), LOCAL_TRANSACTION, 3L)
        assertEquals(UserSyncState.PENDING_DELETE, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.syncState)

        assertSame(
            ConflictResolutionResult.Completed,
            repository(FakeApi(transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L))))
                .resolve(fixture.conflictId, ConflictResolutionAction.KEEP_LOCAL_AND_RETRY),
        )

        val retry = database().syncOperations().findAllBySequence().single()
        assertEquals(SyncOperationType.DELETE, retry.operationType)
        assertEquals(41L, retry.knownRemoteId)
        assertEquals(9L, retry.expectedVersion)
        assertTrue(retry.deleteWasConfirmedSynced)
        assertEquals(41L, retry.deleteRemoteIdEvidence)
        assertEquals(NEW_MUTATION, retry.mutationId)
        val pushApi = FakeApi(deleteTransaction = Response.success(Unit))
        val result = push(pushApi)

        assertEquals(1, result.completed)
        assertEquals(1, pushApi.deleteCalls)
        assertEquals(0, pushApi.updateCalls)
        assertEquals(41L, pushApi.lastDeleteRemoteId)
        assertEquals(9L, pushApi.lastDeleteExpectedVersion)
        assertEquals(NEW_MUTATION, pushApi.lastDeleteMutationId)
        assertNull(database().transactions().findByLocalId(LOCAL_TRANSACTION))
        assertEquals(emptyList<SyncOperationEntity>(), database().syncOperations().findAllBySequence())
    }

    @Test
    fun acceptServerRejectsStaleChoiceThenDiscardsCapturedEntityQueue() = runBlocking {
        val fixture = seedTransactionConflict(
            NormalizedTransactionTarget.update(change(12_345L, "local-old")),
            serverVersion = 3L,
        )
        localWriter().update(database(), LOCAL_TRANSACTION, 3L, change(22_222L, "queued"))
        val staleApi = FakeApi(
            transaction = Response.success(transactionResponse(version = 10L, amount = 88_000L)),
            transactionHook = {
                localWriter(failIfUuidNeeded = true).update(
                    database(),
                    LOCAL_TRANSACTION,
                    3L,
                    change(33_333L, "newer-during-choice"),
                )
            },
        )

        assertSame(
            ConflictResolutionResult.Failed,
            repository(staleApi).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER),
        )
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(2, database().syncOperations().findAllBySequence().size)
        assertEquals(33_333L, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.amountCents)

        val remote = FakeApi(transaction = Response.success(transactionResponse(version = 10L, amount = 88_000L)))
        assertSame(
            ConflictResolutionResult.Failed,
            repository(remote, ConflictResolutionObserver { error("CONTROLLED_FAILURE") })
                .resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER),
        )
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(2, database().syncOperations().findAllBySequence().size)
        assertEquals(33_333L, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.amountCents)

        assertSame(
            ConflictResolutionResult.Completed,
            repository(remote).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER),
        )
        val accepted = requireNotNull(database().transactions().findByLocalId(LOCAL_TRANSACTION))
        assertEquals(88_000L, accepted.amountCents)
        assertEquals(10L, accepted.serverVersion)
        assertEquals(UserSyncState.SYNCED, accepted.syncState)
        assertNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(emptyList<SyncOperationEntity>(), database().syncOperations().findAllBySequence())
    }

    @Test
    fun budgetFullListIsValidatedBeforeRetryOrAccept() = runBlocking {
        val fixture = seedBudgetConflict()
        val valid = budgetResponse(version = 6L, limit = 70_000L)
        val invalidApi = FakeApi(budgets = Response.success(listOf(valid, valid)))
        assertSame(ConflictResolutionResult.Failed, repository(invalidApi).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(50_000L, database().budgets().find(PERSONAL, CATEGORY)?.limitCents)

        val repository = repository(FakeApi(budgets = Response.success(listOf(valid))))
        assertSame(ConflictResolutionResult.Completed, repository.resolve(fixture.conflictId, ConflictResolutionAction.KEEP_LOCAL_AND_RETRY))
        val local = requireNotNull(database().budgets().find(PERSONAL, CATEGORY))
        val operation = database().syncOperations().findForEntity(SyncEntityType.BUDGET, "$PERSONAL|$CATEGORY", PERSONAL).single()
        assertEquals(50_000L, local.limitCents)
        assertEquals(6L, local.serverVersion)
        assertEquals(6L, operation.expectedVersion)
        assertNotEquals(OLD_MUTATION, operation.mutationId)
    }

    @Test
    fun budgetAcceptServerUsesOnlyFullyValidatedListAndCreatesNoOutbox() = runBlocking {
        val fixture = seedBudgetConflict()
        val repository = repository(FakeApi(budgets = Response.success(listOf(budgetResponse(version = 8L, limit = 75_000L)))))

        assertSame(ConflictResolutionResult.Completed, repository.resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))

        val local = requireNotNull(database().budgets().find(PERSONAL, CATEGORY))
        assertEquals(75_000L, local.limitCents)
        assertEquals(8L, local.serverVersion)
        assertEquals(UserSyncState.SYNCED, local.syncState)
        assertNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(emptyList<SyncOperationEntity>(), database().syncOperations().findAllBySequence())
    }

    @Test
    fun invalidRemoteDtoAndReauthenticationPreserveConflictAndLocalState() = runBlocking {
        val fixture = seedTransactionConflict()
        val invalid = transactionResponse(version = 9L, amount = -1L)
        assertSame(
            ConflictResolutionResult.Failed,
            repository(FakeApi(transaction = Response.success(invalid))).resolve(
                fixture.conflictId,
                ConflictResolutionAction.ACCEPT_SERVER,
            ),
        )
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertEquals(12_345L, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.amountCents)

        assertSame(
            ConflictResolutionResult.ReauthenticationRequired,
            repository(FakeApi(transaction = error(401))).resolve(
                fixture.conflictId,
                ConflictResolutionAction.KEEP_LOCAL_AND_RETRY,
            ),
        )
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertNotNull(database().syncOperations().findByOperationId(fixture.operationId))
    }

    @Test
    fun offlineAnd404KeepOriginalStateWithoutGuessing() = runBlocking {
        val fixture = seedTransactionConflict()
        val api = FakeApi(transaction = error(404))
        online = false
        assertSame(ConflictResolutionResult.Offline, repository(api).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))
        assertEquals(0, api.transactionCalls)
        online = true
        assertSame(ConflictResolutionResult.ServerRecordUnavailable, repository(api).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))
        assertEquals(1, api.transactionCalls)
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertNotNull(database().syncOperations().findByOperationId(fixture.operationId))
        assertEquals(UserSyncState.CONFLICT, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.syncState)
    }

    @Test
    fun lateUserSwitchAndConcurrentClicksFailClosed() = runBlocking {
        val fixture = seedTransactionConflict()
        val lateApi = FakeApi(
            transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)),
            transactionHook = { authentication = PullAuthenticationState(USER_B, 8L) },
        )
        assertSame(ConflictResolutionResult.Failed, repository(lateApi).resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        authentication = PullAuthenticationState(USER_A, 7L)
        val api = FakeApi(transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)))
        val repository = repository(api)
        val results = listOf(
            async { repository.resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER) },
            async { repository.resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER) },
        ).awaitAll()
        assertEquals(1, results.count { it === ConflictResolutionResult.Completed })
        assertEquals(1, api.transactionCalls)
    }

    @Test
    fun controlledCommitFailureRollsBackAllThreeRecordsAndDeferDoesNothing() = runBlocking {
        val fixture = seedTransactionConflict()
        val api = FakeApi(transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)))
        val repository = repository(api, ConflictResolutionObserver { error("CONTROLLED_FAILURE") })
        assertSame(ConflictResolutionResult.Failed, repository.resolve(fixture.conflictId, ConflictResolutionAction.ACCEPT_SERVER))
        assertNotNull(database().conflicts().findById(fixture.conflictId))
        assertNotNull(database().syncOperations().findByOperationId(fixture.operationId))
        assertEquals(12_345L, database().transactions().findByLocalId(LOCAL_TRANSACTION)?.amountCents)
        assertSame(ConflictResolutionResult.Deferred, repository.resolve(fixture.conflictId, ConflictResolutionAction.DEFER))
        assertEquals(1, api.transactionCalls)
    }

    @Test
    fun freshRetryMutationCanBecomeANewConflictWithoutAutomaticLoop() = runBlocking {
        val fixture = seedTransactionConflict(
            NormalizedTransactionTarget.update(
                TransactionChange(
                    amount = MoneyCents.fromCents(12_345L),
                    categoryCode = CATEGORY,
                    type = CategoryType.EXPENSE,
                    remark = "local",
                    merchant = null,
                    occurredOn = LocalDate.of(2026, 8, 27),
                ),
            ),
        )
        val api = FakeApi(
            transaction = Response.success(transactionResponse(version = 9L, amount = 99_000L)),
            updateTransaction = error(409),
        )
        val repository = repository(api)
        assertSame(
            ConflictResolutionResult.Completed,
            repository.resolve(fixture.conflictId, ConflictResolutionAction.KEEP_LOCAL_AND_RETRY),
        )
        val retryOperation = database().syncOperations().findAllBySequence().single()
        assertNotEquals(OLD_MUTATION, retryOperation.mutationId)
        val dispatcher = OutboxDispatcher(requireNotNull(component), RetryPolicy(1L, 10L, 0) { 500 })
        val result = PushEngine(
            requireNotNull(component), api, dispatcher, repository, { USER_A },
        ).pushAvailable()

        assertEquals(1, result.conflicts)
        assertEquals(1, database().conflicts().findByBook(PERSONAL).size)
        assertEquals(
            SyncOperationStatus.BLOCKED_CONFLICT,
            database().syncOperations().findByOperationId(retryOperation.operationId)?.status,
        )
    }

    private fun repository(api: BusinessApi, observer: ConflictResolutionObserver = ConflictResolutionObserver.NONE): ConflictRepository {
        val ids = ArrayDeque(listOf(NEW_OPERATION, NEW_MUTATION, UUID.randomUUID()))
        return ConflictRepository(
            dispatcher = OutboxDispatcher(requireNotNull(component), RetryPolicy(1L, 10L, 0) { 500 }),
            uuidFactory = { ids.removeFirst() },
            component = requireNotNull(component),
            businessApi = api,
            validator = CompleteSnapshotValidator(),
            currentAuthentication = { authentication },
            isOnline = { online },
            observer = observer,
        )
    }

    private suspend fun seedTransactionConflict(
        normalizedTargetState: String = NormalizedTransactionTarget.update(change(12_345L, "local")),
        serverVersion: Long = 3L,
    ): Fixture {
        val entity = TransactionEntity(
            LOCAL_TRANSACTION, 41L, PERSONAL, CLIENT_ID, 12_345L, CATEGORY, CategoryType.EXPENSE,
            "local", null, LocalDate.of(2026, 8, 27).toEpochDay(), 1L, serverVersion, OLD_MUTATION, UserSyncState.CONFLICT,
        )
        database().transactions().insert(entity)
        return seedOperationAndConflict(
            SyncEntityType.TRANSACTION,
            LOCAL_TRANSACTION.toString(),
            41L,
            CATEGORY,
            normalizedTargetState,
        )
    }

    private suspend fun seedBudgetConflict(): Fixture {
        database().budgets().insert(BudgetEntity(PERSONAL, CATEGORY, 50_000L, 1_000L, 3L, OLD_MUTATION, UserSyncState.CONFLICT))
        return seedOperationAndConflict(
            SyncEntityType.BUDGET,
            "$PERSONAL|$CATEGORY",
            null,
            CATEGORY,
            com.example.account_book.sync.NormalizedBudgetTarget.state(PERSONAL, CATEGORY, 50_000L),
        )
    }

    private suspend fun seedOperationAndConflict(
        type: SyncEntityType,
        entityId: String,
        remoteId: Long?,
        category: String,
        normalizedTargetState: String,
    ): Fixture {
        val operation = SyncOperationEntity(
            operationId = OLD_OPERATION, entityType = type, entityLocalId = entityId, knownRemoteId = remoteId,
            bookKey = PERSONAL, categoryCode = category, operationType = SyncOperationType.UPDATE,
            mutationId = OLD_MUTATION, expectedVersion = 3L, normalizedTargetState = normalizedTargetState,
            attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT, status = SyncOperationStatus.BLOCKED_CONFLICT,
            retryCount = 0, nextAttemptAt = null, lastErrorCategory = null, safeErrorCategory = "VERSION_CONFLICT",
            deleteWasConfirmedSynced = false, deleteRemoteIdEvidence = null,
        )
        database().syncOperations().insert(operation)
        val conflict = ConflictEntity(
            CONFLICT_ID, PERSONAL, type, entityId, OLD_OPERATION, ConflictType.VERSION_CONFLICT,
            "controlled-local-target", null, null, ConflictResolutionStatus.UNRESOLVED, 1_000L, 1_000L,
        )
        database().conflicts().insert(conflict)
        return Fixture(CONFLICT_ID, OLD_OPERATION)
    }

    private fun transactionResponse(
        version: Long,
        amount: Long,
        remark: String = "server",
        mutationId: UUID = UUID.fromString("00000000-0000-4000-8000-000000000966"),
    ) = TransactionResponseDto(
        41L, PERSONAL, CLIENT_ID, amount, CATEGORY, "Food", "EXPENSE", remark, null,
        "2026-08-27", "2026-08-27T00:00:00Z", version, mutationId,
    )

    private fun budgetResponse(version: Long, limit: Long) = BudgetResponseDto(
        PERSONAL, CATEGORY, limit, 2_000L, version, UUID.fromString("00000000-0000-4000-8000-000000000967"),
    )

    private fun database(): UserDatabase = requireNotNull(component).databaseHandle().database()
    private fun change(amount: Long, remark: String) = TransactionChange(
        amount = MoneyCents.fromCents(amount),
        categoryCode = CATEGORY,
        type = CategoryType.EXPENSE,
        remark = remark,
        merchant = null,
        occurredOn = LocalDate.of(2026, 8, 27),
    )

    private fun localWriter(failIfUuidNeeded: Boolean = false): TransactionLocalDataSource {
        val ids = ArrayDeque(listOf(SUCCESSOR_OPERATION, SUCCESSOR_MUTATION))
        return TransactionLocalDataSource(
            uuidFactory = {
                if (failIfUuidNeeded) error("UNEXPECTED_OUTBOX_APPEND")
                ids.removeFirst()
            },
            observer = TransactionWriteObserver.NONE,
        )
    }

    private suspend fun push(api: BusinessApi) = PushEngine(
        requireNotNull(component),
        api,
        OutboxDispatcher(requireNotNull(component), RetryPolicy(1L, 10L, 0) { 500 }),
        repository(api),
        { USER_A },
        currentAuthentication = { authentication },
    ).pushAvailable()

    private fun resources() = context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
        .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }.map(File::getName).sorted()
    private fun aliases(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList().filter {
            it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX + "task12_")
        }.sorted()
    }

    private class Fixture(val conflictId: UUID, val operationId: UUID)

    private class FakeApi(
        private val transaction: Response<TransactionResponseDto> = error(500),
        private val budgets: Response<List<BudgetResponseDto>> = error(500),
        private val updateTransaction: Response<TransactionResponseDto> = error(500),
        private val deleteTransaction: Response<Unit> = error(500),
        private val transactionHook: suspend () -> Unit = {},
    ) : BusinessApi {
        var transactionCalls = 0
        var updateCalls = 0
        var deleteCalls = 0
        var lastUpdateRequest: UpdateTransactionRequestDto? = null
        var lastDeleteRemoteId: Long? = null
        var lastDeleteMutationId: UUID? = null
        var lastDeleteExpectedVersion: Long? = null
        override suspend fun getTransaction(id: Long): Response<TransactionResponseDto> {
            transactionCalls += 1; transactionHook(); return transaction
        }
        override suspend fun getBudgets(): Response<List<BudgetResponseDto>> = budgets
        override suspend fun getTransactions(): Response<List<TransactionResponseDto>> = error(500)
        override suspend fun createTransaction(request: CreateTransactionRequestDto): Response<TransactionResponseDto> = error(500)
        override suspend fun updateTransaction(id: Long, request: UpdateTransactionRequestDto): Response<TransactionResponseDto> {
            updateCalls += 1
            lastUpdateRequest = request
            return updateTransaction
        }
        override suspend fun deleteTransaction(id: Long, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<Unit> {
            deleteCalls += 1
            lastDeleteRemoteId = id
            lastDeleteMutationId = mutationId
            lastDeleteExpectedVersion = expectedVersion
            return deleteTransaction
        }
        override suspend fun setBudget(request: SetBudgetRequestDto): Response<BudgetResponseDto> = error(500)
        override suspend fun deleteBudget(categoryCode: String, bookKey: String, mutationId: UUID, expectedVersion: Long): Response<BudgetDeleteResponseDto> = error(500)
        override suspend fun getCategories(): Response<List<CategoryResponseDto>> = error(500)
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE = "account_book_db"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000951"
        const val USER_A = "2595201"
        const val USER_B = "2595202"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
        val LOCAL_TRANSACTION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000954")
        val CLIENT_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000955")
        val CONFLICT_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000956")
        val OLD_OPERATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000957")
        val OLD_MUTATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000958")
        val NEW_OPERATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000959")
        val NEW_MUTATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000960")
        val SUCCESSOR_OPERATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000968")
        val SUCCESSOR_MUTATION: UUID = UUID.fromString("00000000-0000-4000-8000-000000000969")
    }
}

private fun <T> error(code: Int): Response<T> = Response.error(
    code,
    "{}".toResponseBody("application/json".toMediaType()),
)
