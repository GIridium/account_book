package com.example.account_book.di

import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.TransactionRepository
import com.example.account_book.data.user.BudgetRepository
import com.example.account_book.data.user.CategoryRepository
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.sync.CompleteSnapshotValidator
import com.example.account_book.sync.ConflictRepository
import com.example.account_book.sync.OutboxDispatcher
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.sync.PullEngine
import com.example.account_book.sync.PullTask
import com.example.account_book.sync.PushEngine
import com.example.account_book.sync.PushTask
import com.example.account_book.sync.RetryPolicy
import com.example.account_book.sync.SnapshotMerger
import com.example.account_book.sync.SyncCoordinator
import com.example.account_book.sync.SyncTrigger
import com.example.account_book.ui.sync.PersistentSyncSummary
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlin.random.Random

internal class UserSessionComponent(
    private val canonicalUserId: String,
    databaseHandle: UserDatabaseHandle,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var acceptingReferences = true
    private var handle: UserDatabaseHandle? = databaseHandle
    private var transactions: TransactionRepository? = null
    private var budgets: BudgetRepository? = null
    private var categories: CategoryRepository? = null
    private var runtime: PersonalBookRuntime? = null

    init {
        check(databaseHandle.userId == canonicalUserId) { "USER_COMPONENT_OWNER_MISMATCH" }
    }

    fun databaseHandle(): UserDatabaseHandle = synchronized(lock) {
        check(acceptingReferences) { "USER_SESSION_COMPONENT_REVOKED" }
        val current = checkNotNull(handle) { "USER_SESSION_COMPONENT_CLEARED" }
        check(current.userId == canonicalUserId && current.isActive()) { "USER_SESSION_COMPONENT_REVOKED" }
        current
    }

    fun transactionRepository(): TransactionRepository = synchronized(lock) {
        databaseHandle()
        transactions ?: TransactionRepository(this).also { transactions = it }
    }

    fun personalBookRuntime(businessApi: BusinessApi, authenticatedUserId: () -> String?): PersonalBookRuntime = synchronized(lock) {
        personalBookRuntime(
            businessApi = businessApi,
            currentAuthentication = {
                authenticatedUserId()?.let { PullAuthenticationState(it, 1L) }
            },
            isOnline = { true },
            onReauthenticationRequired = {},
        )
    }

    fun personalBookRuntime(
        businessApi: BusinessApi,
        currentAuthentication: () -> PullAuthenticationState?,
        isOnline: () -> Boolean,
        onReauthenticationRequired: suspend () -> Unit,
    ): PersonalBookRuntime = synchronized(lock) {
        databaseHandle()
        runtime ?: run {
            val categoryRepository = categories ?: CategoryRepository(
                this,
                businessApi,
                { currentAuthentication()?.canonicalUserId },
            ).also { categories = it }
            val dispatcher = OutboxDispatcher(
                this,
                RetryPolicy(1_000L, 60_000L, 100) { Random.nextInt(0, 1_001) },
            )
            val validator = CompleteSnapshotValidator()
            val conflicts = ConflictRepository(
                dispatcher = dispatcher,
                component = this,
                businessApi = businessApi,
                validator = validator,
                currentAuthentication = currentAuthentication,
                isOnline = isOnline,
            )
            val push = PushEngine(
                component = this,
                businessApi = businessApi,
                dispatcher = dispatcher,
                conflicts = conflicts,
                authenticatedUserId = { currentAuthentication()?.canonicalUserId },
                currentAuthentication = currentAuthentication,
            )
            val merger = SnapshotMerger(this, currentAuthentication)
            val pull = PullEngine(this, businessApi, validator, merger, currentAuthentication)
            lateinit var coordinator: SyncCoordinator
            coordinator = SyncCoordinator(
                pullTask = PullTask { pull.pullCompleteSnapshots() },
                pushTask = PushTask {
                    val catalog = categoryRepository.refresh()
                    if (catalog.state == CategoryRefreshState.UNAVAILABLE) {
                        throw com.example.account_book.sync.SyncRefreshFailure(catalog.failureCategory ?: "CATALOG_REJECTED")
                    }
                    val result = push.pushAvailable()
                    com.example.account_book.sync.PushBatchResult(
                        result.completed, result.conflicts, result.retryableFailures, result.permanentFailures,
                        result.failureCategories + if (catalog.state == CategoryRefreshState.FRESH) emptySet()
                            else setOf(catalog.failureCategory ?: "CATALOG_REJECTED"),
                        categoryState = catalog.state,
                    )
                },
                persistentSummary = {
                    val database = databaseHandle().database()
                    val unresolved = database.conflicts().findByBook("personal")
                        .count { it.resolutionStatus == ConflictResolutionStatus.UNRESOLVED }
                    val failures = database.syncOperations().findByBook("personal").count {
                        it.status == SyncOperationStatus.RETRYABLE_FAILURE ||
                            it.status == SyncOperationStatus.PERMANENT_FAILURE
                    }
                    PersistentSyncSummary(unresolved, failures)
                },
                scope = scope,
                onReauthenticationRequired = onReauthenticationRequired,
                authenticationAvailable = {
                    currentAuthentication()?.canonicalUserId == canonicalUserId
                },
                initiallyOnline = isOnline(),
            )
            PersonalBookRuntime(
                canonicalUserId,
                transactionRepository(),
                budgets ?: BudgetRepository(this).also { budgets = it },
                categoryRepository,
                PersonalSyncRuntime(coordinator, conflicts, scope),
            )
        }.also { runtime = it }
    }

    fun blockNewReferencesAndStopScope() = synchronized(lock) {
        if (!acceptingReferences) return@synchronized
        acceptingReferences = false
        runtime?.sync?.revoke()
        scope.cancel()
    }

    suspend fun blockNewReferencesAndAwaitScope() {
        val job = synchronized(lock) {
            if (acceptingReferences) {
                acceptingReferences = false
                runtime?.sync?.revoke()
            }
            scope.coroutineContext[Job]
        }
        job?.cancelAndJoin()
    }

    fun clearReferences() = synchronized(lock) {
        check(!acceptingReferences) { "USER_SESSION_COMPONENT_ACTIVE" }
        transactions = null
        budgets = null
        categories = null
        runtime = null
        handle = null
    }

    internal fun ownerMatches(userId: String): Boolean = canonicalUserId == userId
    internal fun canonicalOwner(): String { databaseHandle(); return canonicalUserId }

    override fun toString(): String = "UserSessionComponent(redacted)"
}

internal class PersonalBookRuntime internal constructor(
    val canonicalOwner: String,
    val transactions: TransactionRepository,
    val budgets: BudgetRepository,
    val categories: CategoryRepository,
    val sync: PersonalSyncRuntime,
) { override fun toString() = "PersonalBookRuntime(redacted)" }

internal class PersonalSyncRuntime internal constructor(
    private val coordinator: SyncCoordinator,
    val conflicts: ConflictRepository,
    private val scope: CoroutineScope,
) {
    val state: StateFlow<SyncUiState> = coordinator.state
    val events: SharedFlow<SyncUiEvent> = coordinator.events

    fun request(source: SyncTrigger) {
        scope.launch { runCatching { coordinator.synchronize(source) } }
    }

    // The component owns the flight; cancellation of a screen must not cancel its leader.
    suspend fun refresh(): Pair<CategoryRefreshState?, String?> = scope.asyncRefresh().await()

    private fun CoroutineScope.asyncRefresh() = async {
        try {
            val result = coordinator.synchronize(SyncTrigger.MANUAL_REFRESH)
            val categories = result.push.failureCategories + listOf(result.pull.transactions, result.pull.budgets)
                .filterIsInstance<com.example.account_book.sync.PullEntityResult.Failed>().map { it.safeCategory }
            result.push.categoryState to com.example.account_book.sync.refreshFailureMessage(result.finalState, categories)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val categories = (failure as? com.example.account_book.sync.SyncRefreshFailure)?.let { setOf(it.category) } ?: emptySet()
            val failedState = state.value.let {
                if (it === SyncUiState.Success || it === SyncUiState.Idle || it === SyncUiState.Syncing) SyncUiState.Failed(false) else it
            }
            val categoryState = if (failure is com.example.account_book.sync.SyncRefreshFailure) CategoryRefreshState.UNAVAILABLE else null
            categoryState to com.example.account_book.sync.refreshFailureMessage(failedState, categories)
        }
    }

    fun networkChanged(online: Boolean) {
        scope.launch {
            val recovered = coordinator.setOnline(online)
            if (recovered) runCatching { coordinator.synchronize(SyncTrigger.NETWORK_RECOVERED) }
        }
    }

    fun refreshPersistentState() { scope.launch { coordinator.refreshPersistentState() } }
    fun requireReauthentication() { scope.launch { coordinator.requireReauthentication() } }
    fun revoke() = coordinator.revoke()
    override fun toString(): String = "PersonalSyncRuntime(redacted)"
}
