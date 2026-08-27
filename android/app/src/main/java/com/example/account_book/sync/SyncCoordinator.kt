package com.example.account_book.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun interface PushTask {
    suspend fun run(): PushBatchResult
}

internal class SyncCoordinator(
    private val pullTask: PullTask = PullTask.NONE,
    private val pushTask: PushTask,
) {
    private val mutex = Mutex()
    private var active: CompletableDeferred<SyncCycleResult>? = null

    suspend fun trigger(source: SyncTrigger): PushBatchResult {
        return synchronize(source).push
    }

    suspend fun synchronize(source: SyncTrigger): SyncCycleResult {
        val joined = mutex.withLock {
            active?.let { return@withLock Flight(it, false) }
            Flight(CompletableDeferred<SyncCycleResult>().also { active = it }, true)
        }
        if (joined.leader) {
            try {
                joined.result.complete(SyncCycleResult(pushTask.run(), pullTask.run()))
            } catch (failure: Throwable) {
                joined.result.completeExceptionally(failure)
            } finally {
                mutex.withLock {
                    if (active === joined.result) active = null
                }
            }
        }
        return joined.result.await()
    }

    override fun toString(): String = "SyncCoordinator(redacted)"

    private class Flight(
        val result: CompletableDeferred<SyncCycleResult>,
        val leader: Boolean,
    )
}

internal class SyncCycleResult(
    val push: PushBatchResult,
    val pull: PullBatchResult,
) {
    override fun toString(): String = "SyncCycleResult(redacted)"
}
