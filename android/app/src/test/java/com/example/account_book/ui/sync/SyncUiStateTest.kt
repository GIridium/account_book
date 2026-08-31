package com.example.account_book.ui.sync

import com.example.account_book.sync.MergeSummary
import com.example.account_book.sync.PullBatchResult
import com.example.account_book.sync.PullEntityResult
import com.example.account_book.sync.PullTask
import com.example.account_book.sync.PushBatchResult
import com.example.account_book.sync.PushTask
import com.example.account_book.sync.SyncCoordinator
import com.example.account_book.sync.SyncTrigger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncUiStateTest {
    @Test
    fun idleHasNoOnlineBannerAndOfflineBlocksWork() = runBlocking {
        var runs = 0
        val coordinator = SyncCoordinator(initiallyOnline = true, pushTask = PushTask { runs += 1; pushSuccess() })
        assertSame(SyncUiState.Idle, coordinator.state.value)
        coordinator.setOnline(false)
        assertSame(SyncUiState.Offline, coordinator.state.value)
        assertTrue(runCatching { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) }.isFailure)
        assertEquals(0, runs)
    }

    @Test
    fun syncingExistsOnlyDuringRealCycleAndSuccessEventIsNotReplayed() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = SyncCoordinator(
            pullTask = PullTask { entered.complete(Unit); release.await(); pullSuccess() },
            scope = scope,
            successDurationMillis = 60_000L,
            pushTask = PushTask { pushSuccess() },
        )
        val event = async { coordinator.events.first() }
        val cycle = async { coordinator.synchronize(SyncTrigger.AUTHENTICATED) }
        entered.await()
        assertSame(SyncUiState.Syncing, coordinator.state.value)
        release.complete(Unit)
        cycle.await()
        assertSame(SyncUiState.Success, coordinator.state.value)
        assertTrue(event.await() is SyncUiEvent.Completed)
        assertEquals(0, coordinator.events.replayCache.size)
        scope.cancel()
    }

    @Test
    fun transactionSuccessAndBudgetFailureIsPartialFailure() = runBlocking {
        val coordinator = SyncCoordinator(
            pullTask = PullTask {
                PullBatchResult(
                    PullEntityResult.Completed(MergeSummary(1, 0, 0, 0, 0)),
                    PullEntityResult.Failed("CONTROLLED_FAILURE"),
                )
            },
            pushTask = PushTask { pushSuccess() },
        )
        coordinator.synchronize(SyncTrigger.NETWORK_RECOVERED)
        assertSame(SyncUiState.PartialFailure, coordinator.state.value)
    }

    @Test
    fun persistentConflictOverridesSuccessAndRevocationClearsPriorUserState() = runBlocking {
        val coordinator = SyncCoordinator(
            pullTask = PullTask { pullSuccess() },
            persistentSummary = { PersistentSyncSummary(2, 0) },
            pushTask = PushTask { pushSuccess() },
        )
        coordinator.synchronize(SyncTrigger.FOREGROUND)
        assertTrue(coordinator.state.value is SyncUiState.Conflict)
        coordinator.revoke()
        assertSame(SyncUiState.Idle, coordinator.state.value)
        assertTrue(runCatching { coordinator.synchronize(SyncTrigger.FOREGROUND) }.isFailure)
    }

    @Test
    fun authenticationRecoveryWithoutCompletedBusinessSyncIsNeverSuccess() = runBlocking {
        val coordinator = SyncCoordinator(
            pullTask = PullTask {
                PullBatchResult(
                    PullEntityResult.Failed("CONTROLLED_TRANSACTION_FAILURE"),
                    PullEntityResult.Failed("CONTROLLED_BUDGET_FAILURE"),
                )
            },
            pushTask = PushTask { pushSuccess() },
        )

        coordinator.synchronize(SyncTrigger.AUTHENTICATED)

        assertSame(SyncUiState.Failed, coordinator.state.value)
    }

    @Test
    fun missingAuthenticationPublishesReauthenticationAndInvokesGateOnce() = runBlocking {
        val gateCalls = AtomicInteger(0)
        val coordinator = SyncCoordinator(
            pullTask = PullTask { pullSuccess() },
            authenticationAvailable = { false },
            onReauthenticationRequired = { gateCalls.incrementAndGet() },
            pushTask = PushTask { pushSuccess() },
        )

        coordinator.synchronize(SyncTrigger.FOREGROUND)

        assertSame(SyncUiState.ReauthenticationRequired, coordinator.state.value)
        while (gateCalls.get() == 0) kotlinx.coroutines.yield()
        assertEquals(1, gateCalls.get())
    }

    @Test
    fun localWritesAfterPushAreCoveredBySerializedQuietCycleBeforeSuccess() = runBlocking {
        val pullEntered = List(3) { CompletableDeferred<Unit>() }
        val releasePull = List(3) { CompletableDeferred<Unit>() }
        val pushRuns = AtomicInteger(0)
        val pullRuns = AtomicInteger(0)
        val activeStages = AtomicInteger(0)
        val maximumActiveStages = AtomicInteger(0)
        val coordinator = SyncCoordinator(
            pullTask = PullTask {
                val run = pullRuns.getAndIncrement()
                val active = activeStages.incrementAndGet()
                maximumActiveStages.updateAndGet { maxOf(it, active) }
                try {
                    pullEntered[run].complete(Unit)
                    releasePull[run].await()
                    pullSuccess()
                } finally {
                    activeStages.decrementAndGet()
                }
            },
            successDurationMillis = 60_000L,
            pushTask = PushTask {
                val active = activeStages.incrementAndGet()
                maximumActiveStages.updateAndGet { maxOf(it, active) }
                try {
                    pushRuns.incrementAndGet()
                    pushSuccess()
                } finally {
                    activeStages.decrementAndGet()
                }
            },
        )

        val initial = async { coordinator.synchronize(SyncTrigger.AUTHENTICATED) }
        pullEntered[0].await()
        val firstWave = List(3) { async { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) } }
        assertSame(SyncUiState.Syncing, coordinator.state.value)
        releasePull[0].complete(Unit)

        withTimeout(2_000L) { pullEntered[1].await() }
        assertEquals(2, pushRuns.get())
        val secondWave = async { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) }
        releasePull[1].complete(Unit)

        withTimeout(2_000L) { pullEntered[2].await() }
        assertEquals(3, pushRuns.get())
        assertTrue(firstWave.none { it.isCompleted })
        assertTrue(!secondWave.isCompleted)
        assertSame(SyncUiState.Syncing, coordinator.state.value)
        releasePull[2].complete(Unit)

        initial.await()
        firstWave.forEach { it.await() }
        secondWave.await()
        assertEquals(3, pushRuns.get())
        assertEquals(3, pullRuns.get())
        assertEquals(1, maximumActiveStages.get())
        assertSame(SyncUiState.Success, coordinator.state.value)
    }

    @Test
    fun offlineCoordinatorDoesNotRunAnImmediateLocalWriteFollowUp() = runBlocking {
        val firstPullEntered = CompletableDeferred<Unit>()
        val releaseFirstPull = CompletableDeferred<Unit>()
        val pushRuns = AtomicInteger(0)
        val coordinator = SyncCoordinator(
            pullTask = PullTask {
                firstPullEntered.complete(Unit)
                releaseFirstPull.await()
                pullSuccess()
            },
            pushTask = PushTask { pushRuns.incrementAndGet(); pushSuccess() },
        )

        val initial = async { runCatching { coordinator.synchronize(SyncTrigger.AUTHENTICATED) } }
        firstPullEntered.await()
        val localWrite = async { runCatching { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) } }
        coordinator.setOnline(false)
        releaseFirstPull.complete(Unit)

        initial.await()
        localWrite.await()
        assertEquals(1, pushRuns.get())
        assertSame(SyncUiState.Offline, coordinator.state.value)

        assertTrue(runCatching { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) }.isFailure)
        assertEquals(1, pushRuns.get())
    }

    @Test
    fun closeAndRevokeDiscardPendingFollowUpWithoutStartingAnotherCycle() = runBlocking {
        suspend fun assertStopped(stop: suspend (SyncCoordinator) -> Unit) {
            val pullEntered = CompletableDeferred<Unit>()
            val releasePull = CompletableDeferred<Unit>()
            val pushRuns = AtomicInteger(0)
            val coordinator = SyncCoordinator(
                pullTask = PullTask {
                    pullEntered.complete(Unit)
                    releasePull.await()
                    pullSuccess()
                },
                pushTask = PushTask { pushRuns.incrementAndGet(); pushSuccess() },
            )
            val initial = async { runCatching { coordinator.synchronize(SyncTrigger.AUTHENTICATED) } }
            pullEntered.await()
            val localWrite = async { runCatching { coordinator.synchronize(SyncTrigger.LOCAL_WRITE) } }

            stop(coordinator)
            releasePull.complete(Unit)

            initial.await()
            localWrite.await()
            assertEquals(1, pushRuns.get())
            assertSame(SyncUiState.Idle, coordinator.state.value)
        }

        assertStopped { it.close() }
        assertStopped { it.revoke() }
    }

    private fun pushSuccess() = PushBatchResult(0, 0, 0, 0)
    private fun pullSuccess() = PullBatchResult(
        PullEntityResult.Completed(MergeSummary(0, 0, 0, 0, 0)),
        PullEntityResult.Completed(MergeSummary(0, 0, 0, 0, 0)),
    )
}
