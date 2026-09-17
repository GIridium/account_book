package com.example.account_book.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PartialEntitySnapshotTest {
    @Test
    fun concurrentTriggersShareOnePushAndPullCycle() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var pushRuns = 0
        var pullRuns = 0
        val push = PushBatchResult(1, 0, 0, 0)
        val pull = PullBatchResult(
            transactions = PullEntityResult.Completed(MergeSummary(1, 0, 0, 0, 0)),
            budgets = PullEntityResult.Failed("INVALID_RESPONSE"),
        )
        val coordinator = SyncCoordinator(
            pushTask = PushTask { pushRuns += 1; push },
            pullTask = PullTask {
                pullRuns += 1
                entered.complete(Unit)
                release.await()
                pull
            },
        )

        val first = async { coordinator.synchronize(SyncTrigger.AUTHENTICATED) }
        entered.await()
        val second = async { coordinator.synchronize(SyncTrigger.MANUAL_REFRESH) }
        release.complete(Unit)

        val firstResult = first.await()
        assertSame(firstResult, second.await())
        assertSame(push, firstResult.push)
        assertSame(pull, firstResult.pull)
        org.junit.Assert.assertTrue(firstResult.finalState is com.example.account_book.ui.sync.SyncUiState.PartialFailure)
        assertEquals(1, pushRuns)
        assertEquals(1, pullRuns)
    }
}
