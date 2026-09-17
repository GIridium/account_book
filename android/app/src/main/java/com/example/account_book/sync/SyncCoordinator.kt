package com.example.account_book.sync

import com.example.account_book.ui.sync.PersistentSyncSummary
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun interface PushTask {
    suspend fun run(): PushBatchResult
}

internal class SyncCoordinator(
    private val pullTask: PullTask = PullTask.NONE,
    private val persistentSummary: suspend () -> PersistentSyncSummary = {
        PersistentSyncSummary(0, 0)
    },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val successDurationMillis: Long = 1_500L,
    private val onReauthenticationRequired: suspend () -> Unit = {},
    private val authenticationAvailable: () -> Boolean = { true },
    initiallyOnline: Boolean = true,
    private val pushTask: PushTask,
) {
    private val mutex = Mutex()
    private val publicationGuard = Any()
    private var active: CompletableDeferred<SyncCycleResult>? = null
    private var online = initiallyOnline
    private var localWriteEpoch = 0L
    private var acceptingEvents = true
    private var lifecycleGeneration = 0L
    private var successSequence = 0L
    private val mutableState = MutableStateFlow<SyncUiState>(
        if (initiallyOnline) SyncUiState.Idle else SyncUiState.Offline,
    )
    private val mutableEvents = MutableSharedFlow<SyncUiEvent>(extraBufferCapacity = 1)

    val state: StateFlow<SyncUiState> = mutableState.asStateFlow()
    val events: SharedFlow<SyncUiEvent> = mutableEvents.asSharedFlow()

    suspend fun trigger(source: SyncTrigger): PushBatchResult {
        return synchronize(source).push
    }

    suspend fun synchronize(source: SyncTrigger): SyncCycleResult {
        val joined = mutex.withLock {
            synchronized(publicationGuard) {
                check(acceptingEvents) { "SYNC_COORDINATOR_REVOKED" }
                check(online) { "SYNC_OFFLINE" }
                if (source === SyncTrigger.LOCAL_WRITE) {
                    localWriteEpoch = Math.addExact(localWriteEpoch, 1L)
                }
                active?.let { return@synchronized Flight(it, false) }
                mutableState.value = SyncUiState.Syncing
                Flight(CompletableDeferred<SyncCycleResult>().also { active = it }, true)
            }
        }
        if (joined.leader) {
            runFlightUntilQuiet(joined.result)
        }
        return joined.result.await()
    }

    private suspend fun runFlightUntilQuiet(flight: CompletableDeferred<SyncCycleResult>) {
        while (true) {
            val coveredLocalWriteEpoch = mutex.withLock {
                synchronized(publicationGuard) {
                    if (!acceptingEvents || active !== flight) return
                    localWriteEpoch
                }
            }
            val result = try {
                SyncCycleResult(pushTask.run(), pullTask.run())
            } catch (failure: Throwable) {
                mutex.withLock {
                    val shouldPublish = synchronized(publicationGuard) {
                        if (!acceptingEvents || active !== flight) return
                        active = null
                        true
                    }
                    try {
                        if (shouldPublish) publishFailureLocked(failure)
                    } finally {
                        flight.completeExceptionally(failure)
                    }
                }
                return
            }
            val shouldRepeat = mutex.withLock {
                var shouldPublish = false
                val repeat = synchronized(publicationGuard) {
                    if (!acceptingEvents || active !== flight) return
                    if (localWriteEpoch > coveredLocalWriteEpoch) {
                        if (online) {
                            true
                        } else {
                            active = null
                            flight.completeExceptionally(IllegalStateException("SYNC_OFFLINE"))
                            mutableState.value = SyncUiState.Offline
                            false
                        }
                    } else {
                        shouldPublish = online
                        false
                    }
                }
                if (!repeat) {
                    try {
                        if (shouldPublish) publishResultLocked(result)
                        synchronized(publicationGuard) {
                            if (acceptingEvents && active === flight) {
                                result.finalState = mutableState.value
                                active = null
                                flight.complete(result)
                            }
                        }
                    } catch (failure: Throwable) {
                        synchronized(publicationGuard) {
                            if (active === flight) active = null
                            flight.completeExceptionally(failure)
                        }
                    }
                }
                repeat
            }
            if (!shouldRepeat) return
        }
    }

    suspend fun setOnline(isOnline: Boolean): Boolean = mutex.withLock {
        val generation = currentLifecycleGeneration() ?: return@withLock false
        val recovered = !online && isOnline
        online = isOnline
        if (!isOnline) {
            publishIfCurrent(generation) { mutableState.value = SyncUiState.Offline }
        } else if (mutableState.value === SyncUiState.Offline) {
            val next = persistentState()
            publishIfCurrent(generation) {
                if (online && mutableState.value === SyncUiState.Offline) mutableState.value = next
            }
        }
        recovered && isLifecycleCurrent(generation)
    }

    suspend fun refreshPersistentState() = mutex.withLock {
        val generation = synchronized(publicationGuard) {
            lifecycleGeneration.takeIf { acceptingEvents && online && active == null }
        } ?: return@withLock
        val next = persistentState()
        publishIfCurrent(generation) {
            if (online && active == null) mutableState.value = next
        }
    }

    suspend fun requireReauthentication() = mutex.withLock {
        val generation = currentLifecycleGeneration() ?: return@withLock
        if (publishIfCurrent(generation) { mutableState.value = SyncUiState.ReauthenticationRequired }) {
            launchReauthentication(generation)
        }
    }

    suspend fun close() = mutex.withLock {
        revokeLifecycle()?.cancel()
    }

    fun revoke() {
        revokeLifecycle()?.cancel()
    }

    private suspend fun publishResultLocked(result: SyncCycleResult) {
        val generation = currentLifecycleGeneration() ?: return
        if (!authenticationAvailable()) {
            if (publishIfCurrent(generation) { mutableState.value = SyncUiState.ReauthenticationRequired }) {
                launchReauthentication(generation)
            }
            return
        }
        val persisted = persistentSummary()
        val next = classify(result, persisted)
        var expectedSuccessSequence: Long? = null
        val published = publishIfCurrent(generation) {
            mutableState.value = next
            if (next === SyncUiState.Success) {
                successSequence = Math.addExact(successSequence, 1L)
                expectedSuccessSequence = successSequence
                if (result.hasBusinessChanges()) {
                    mutableEvents.tryEmit(SyncUiEvent.Completed(successSequence))
                }
            }
        }
        expectedSuccessSequence?.takeIf { published }?.let { expected ->
            scope.launch {
                delay(successDurationMillis)
                mutex.withLock {
                    if (!isSuccessRestorationCurrent(generation, expected)) return@withLock
                    val nextPersistentState = persistentState()
                    publishIfCurrent(generation) {
                        if (online && successSequence == expected && mutableState.value === SyncUiState.Success) {
                            mutableState.value = nextPersistentState
                        }
                    }
                }
            }
        }
    }

    private suspend fun publishFailureLocked(failure: Throwable) {
        val generation = currentLifecycleGeneration() ?: return
        val reauthentication = failure.message in REAUTHENTICATION_FAILURES
        if (reauthentication) {
            if (publishIfCurrent(generation) { mutableState.value = SyncUiState.ReauthenticationRequired }) {
                launchReauthentication(generation)
            }
        } else {
            val persisted = persistentSummary()
            val next = if (online) persistentState(persisted).takeUnless { it === SyncUiState.Idle }
                ?: SyncUiState.Failed(persisted.retryableOrPermanentFailures > 0) else SyncUiState.Offline
            publishIfCurrent(generation) { mutableState.value = next }
        }
    }

    private fun currentLifecycleGeneration(): Long? = synchronized(publicationGuard) {
        lifecycleGeneration.takeIf { acceptingEvents }
    }

    private fun isLifecycleCurrent(expectedGeneration: Long): Boolean = synchronized(publicationGuard) {
        acceptingEvents && lifecycleGeneration == expectedGeneration
    }

    private inline fun publishIfCurrent(
        expectedGeneration: Long,
        publication: () -> Unit,
    ): Boolean = synchronized(publicationGuard) {
        if (!acceptingEvents || lifecycleGeneration != expectedGeneration) return@synchronized false
        publication()
        true
    }

    private fun revokeLifecycle(): CompletableDeferred<SyncCycleResult>? = synchronized(publicationGuard) {
        if (acceptingEvents) {
            acceptingEvents = false
            lifecycleGeneration = Math.addExact(lifecycleGeneration, 1L)
        }
        val flight = active
        active = null
        mutableState.value = SyncUiState.Idle
        flight
    }

    private fun isSuccessRestorationCurrent(generation: Long, expectedSequence: Long): Boolean =
        synchronized(publicationGuard) {
            acceptingEvents &&
                lifecycleGeneration == generation &&
                online &&
                successSequence == expectedSequence &&
                mutableState.value === SyncUiState.Success
        }

    private fun launchReauthentication(generation: Long) {
        scope.launch {
            if (isLifecycleCurrent(generation)) onReauthenticationRequired()
        }
    }

    private suspend fun persistentState(): SyncUiState = persistentState(persistentSummary())

    private fun persistentState(persisted: PersistentSyncSummary): SyncUiState {
        return when {
            persisted.unresolvedConflicts > 0 -> SyncUiState.Conflict(persisted.unresolvedConflicts)
            persisted.retryableOrPermanentFailures > 0 -> SyncUiState.Failed(true)
            else -> SyncUiState.Idle
        }
    }

    private fun classify(result: SyncCycleResult, persisted: PersistentSyncSummary): SyncUiState {
        if (persisted.unresolvedConflicts > 0 || result.push.conflicts > 0) {
            return SyncUiState.Conflict(maxOf(1, persisted.unresolvedConflicts))
        }
        val transactionComplete = result.pull.transactions is PullEntityResult.Completed
        val budgetComplete = result.pull.budgets is PullEntityResult.Completed
        val pullFailures = listOf(result.pull.transactions, result.pull.budgets).count { it is PullEntityResult.Failed }
        val pushFailures = result.push.retryableFailures + result.push.permanentFailures +
            if (result.push.failureCategories.isEmpty()) 0 else 1
        val hasPersistentIssue = persisted.retryableOrPermanentFailures > 0
        if ((transactionComplete || budgetComplete || result.push.completed > 0) && (pullFailures > 0 || pushFailures > 0)) {
            return SyncUiState.PartialFailure(hasPersistentIssue)
        }
        if (pullFailures > 0 || pushFailures > 0 || persisted.retryableOrPermanentFailures > 0) {
            return SyncUiState.Failed(hasPersistentIssue)
        }
        return if (transactionComplete && budgetComplete) SyncUiState.Success else SyncUiState.Idle
    }

    private fun SyncCycleResult.hasBusinessChanges(): Boolean =
        push.completed > 0 || pull.transactions.hasBusinessChanges() || pull.budgets.hasBusinessChanges()

    private fun PullEntityResult.hasBusinessChanges(): Boolean =
        (this as? PullEntityResult.Completed)?.summary?.let { summary ->
            summary.inserted > 0 || summary.updated > 0 || summary.deleted > 0
        } == true

    override fun toString(): String = "SyncCoordinator(redacted)"

    private class Flight(
        val result: CompletableDeferred<SyncCycleResult>,
        val leader: Boolean,
    )

    private companion object {
        val REAUTHENTICATION_FAILURES = setOf(
            "AUTHENTICATED_IDENTITY_UNAVAILABLE",
            "AUTHENTICATED_IDENTITY_CHANGED",
            "SNAPSHOT_AUTHENTICATION_CHANGED",
        )
    }
}

internal class SyncCycleResult(
    val push: PushBatchResult,
    val pull: PullBatchResult,
) {
    var finalState: SyncUiState = SyncUiState.Idle
        internal set
    override fun toString(): String = "SyncCycleResult(redacted)"
}

internal class SyncRefreshFailure(val category: String) : Exception()

internal fun refreshFailureMessage(state: SyncUiState, categories: Set<String> = emptySet()): String? = when {
    state === SyncUiState.Offline -> "当前无网络，联网后将自动同步。"
    state === SyncUiState.ReauthenticationRequired || "AUTHENTICATION_REQUIRED" in categories -> "请重新登录后同步。"
    state is SyncUiState.Conflict -> "部分修改存在冲突，请前往“数据更新问题”处理。"
    categories.any { it in setOf("TRANSPORT_FAILURE", "SERVICE_FAILURE", "SERVER_FAILURE", "RATE_LIMITED") } -> "暂时无法连接服务，请稍后下拉重试。"
    state === SyncUiState.Success && categories.isEmpty() -> null
    else -> "刷新未完成，请稍后重试。"
}
