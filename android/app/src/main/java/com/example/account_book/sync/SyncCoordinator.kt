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
    private var active: CompletableDeferred<SyncCycleResult>? = null
    private var online = initiallyOnline
    private var localWriteEpoch = 0L
    @Volatile private var acceptingEvents = true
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
            check(acceptingEvents) { "SYNC_COORDINATOR_REVOKED" }
            check(online) { "SYNC_OFFLINE" }
            if (source === SyncTrigger.LOCAL_WRITE) {
                localWriteEpoch = Math.addExact(localWriteEpoch, 1L)
            }
            active?.let { return@withLock Flight(it, false) }
            mutableState.value = SyncUiState.Syncing
            Flight(CompletableDeferred<SyncCycleResult>().also { active = it }, true)
        }
        if (joined.leader) {
            runFlightUntilQuiet(joined.result)
        }
        return joined.result.await()
    }

    private suspend fun runFlightUntilQuiet(flight: CompletableDeferred<SyncCycleResult>) {
        while (true) {
            val coveredLocalWriteEpoch = mutex.withLock {
                if (!acceptingEvents || active !== flight) return
                localWriteEpoch
            }
            val result = try {
                SyncCycleResult(pushTask.run(), pullTask.run())
            } catch (failure: Throwable) {
                mutex.withLock {
                    if (active !== flight) return
                    active = null
                    flight.completeExceptionally(failure)
                    publishFailureLocked(failure)
                }
                return
            }
            val shouldRepeat = mutex.withLock {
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
                    active = null
                    flight.complete(result)
                    if (online) publishResultLocked(result)
                    false
                }
            }
            if (!shouldRepeat) return
        }
    }

    suspend fun setOnline(isOnline: Boolean): Boolean = mutex.withLock {
        if (!acceptingEvents) return@withLock false
        val recovered = !online && isOnline
        online = isOnline
        if (!isOnline) mutableState.value = SyncUiState.Offline
        else if (mutableState.value === SyncUiState.Offline) mutableState.value = persistentState()
        recovered
    }

    suspend fun refreshPersistentState() = mutex.withLock {
        if (acceptingEvents && online && active == null) mutableState.value = persistentState()
    }

    suspend fun requireReauthentication() = mutex.withLock {
        if (!acceptingEvents) return@withLock
        mutableState.value = SyncUiState.ReauthenticationRequired
        scope.launch { onReauthenticationRequired() }
    }

    suspend fun close() = mutex.withLock {
        acceptingEvents = false
        active?.cancel()
        active = null
        mutableState.value = SyncUiState.Idle
    }

    fun revoke() {
        acceptingEvents = false
        active?.cancel()
        active = null
        mutableState.value = SyncUiState.Idle
    }

    private suspend fun publishResultLocked(result: SyncCycleResult) {
        if (!acceptingEvents) return
        if (!authenticationAvailable()) {
            mutableState.value = SyncUiState.ReauthenticationRequired
            scope.launch { onReauthenticationRequired() }
            return
        }
        val persisted = persistentSummary()
        val next = classify(result, persisted)
        mutableState.value = next
        if (next === SyncUiState.Success) {
            successSequence = Math.addExact(successSequence, 1L)
            val event = SyncUiEvent.Completed(successSequence)
            mutableEvents.tryEmit(event)
            val expected = successSequence
            scope.launch {
                delay(successDurationMillis)
                mutex.withLock {
                    if (acceptingEvents && online && successSequence == expected && mutableState.value === SyncUiState.Success) {
                        mutableState.value = persistentState()
                    }
                }
            }
        }
    }

    private suspend fun publishFailureLocked(failure: Throwable) {
        if (!acceptingEvents) return
        val reauthentication = failure.message in REAUTHENTICATION_FAILURES
        if (reauthentication) {
            mutableState.value = SyncUiState.ReauthenticationRequired
            scope.launch { onReauthenticationRequired() }
        } else {
            mutableState.value = if (online) persistentState().takeUnless { it === SyncUiState.Idle }
                ?: SyncUiState.Failed else SyncUiState.Offline
        }
    }

    private suspend fun persistentState(): SyncUiState {
        val persisted = persistentSummary()
        return when {
            persisted.unresolvedConflicts > 0 -> SyncUiState.Conflict(persisted.unresolvedConflicts)
            persisted.retryableOrPermanentFailures > 0 -> SyncUiState.Failed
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
        val pushFailures = result.push.retryableFailures + result.push.permanentFailures
        if ((transactionComplete || budgetComplete || result.push.completed > 0) && (pullFailures > 0 || pushFailures > 0)) {
            return SyncUiState.PartialFailure
        }
        if (pullFailures > 0 || pushFailures > 0 || persisted.retryableOrPermanentFailures > 0) {
            return SyncUiState.Failed
        }
        return if (transactionComplete && budgetComplete) SyncUiState.Success else SyncUiState.Idle
    }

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
    override fun toString(): String = "SyncCycleResult(redacted)"
}
