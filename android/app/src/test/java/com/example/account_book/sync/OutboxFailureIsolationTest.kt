package com.example.account_book.sync

import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.entity.SyncOperationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OutboxFailureIsolationTest {
    @Test
    fun retryPolicyUsesBoundedExponentialDelayAndDeterministicJitter() {
        val low = RetryPolicy(1_000L, 8_000L, 250) { 0 }
        val high = RetryPolicy(1_000L, 8_000L, 250) { 1_000 }

        assertEquals(10_750L, low.nextAttemptAt(10_000L, 1))
        assertEquals(11_250L, high.nextAttemptAt(10_000L, 1))
        assertEquals(16_000L, low.nextAttemptAt(10_000L, 20))
        assertEquals(20_000L, high.nextAttemptAt(10_000L, 20))
        assertEquals(Long.MAX_VALUE, high.nextAttemptAt(Long.MAX_VALUE - 1L, 20))
    }

    @Test
    fun blockedEntityDoesNotBlockOtherEntitiesAndSequenceIsStrictPerEntity() {
        val blockedHead = operation(1, "tx-a", status = SyncOperationStatus.BLOCKED_CONFLICT)
        val blockedFollower = operation(2, "tx-a")
        val otherBudget = operation(3, "budget-b", entityType = SyncEntityType.BUDGET)
        val otherTransaction = operation(4, "tx-c")

        val ready = OutboxDispatcher.selectReady(
            listOf(blockedFollower, otherTransaction, otherBudget, blockedHead),
            nowMillis = 1_000L,
        )

        assertEquals(listOf(3L, 4L), ready.map { it.sequence })
    }

    @Test
    fun inFlightAndNotYetDueRetriesAreNotDispatchedAgain() {
        val inFlight = operation(
            sequence = 1,
            entityId = "tx-a",
            attempt = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        )
        val follower = operation(2, "tx-a")
        val futureRetry = operation(
            sequence = 3,
            entityId = "tx-b",
            attempt = SyncAttemptState.MAY_HAVE_BEEN_SENT,
            status = SyncOperationStatus.RETRYABLE_FAILURE,
            nextAttemptAt = 2_000L,
        )
        val dueRetry = operation(
            sequence = 4,
            entityId = "tx-c",
            attempt = SyncAttemptState.MAY_HAVE_BEEN_SENT,
            status = SyncOperationStatus.RETRYABLE_FAILURE,
            nextAttemptAt = 999L,
        )

        val ready = OutboxDispatcher.selectReady(
            listOf(inFlight, follower, futureRetry, dueRetry),
            nowMillis = 1_000L,
        )

        assertEquals(listOf(4L), ready.map { it.sequence })
        assertTrue(ready.single().normalizedTargetState.contains("target-4"))
    }

    private fun operation(
        sequence: Long,
        entityId: String,
        entityType: SyncEntityType = SyncEntityType.TRANSACTION,
        attempt: SyncAttemptState = SyncAttemptState.NEVER_ATTEMPTED,
        status: SyncOperationStatus = SyncOperationStatus.PENDING,
        nextAttemptAt: Long? = null,
    ) = SyncOperationEntity(
        sequence = sequence,
        operationId = uuid(sequence, 1),
        entityType = entityType,
        entityLocalId = entityId,
        knownRemoteId = null,
        bookKey = "personal",
        categoryCode = "expense.food",
        operationType = SyncOperationType.UPDATE,
        mutationId = uuid(sequence, 2),
        expectedVersion = 7L,
        normalizedTargetState = "target-$sequence",
        attemptState = attempt,
        status = status,
        retryCount = 0,
        nextAttemptAt = nextAttemptAt,
        lastErrorCategory = null,
        safeErrorCategory = null,
        deleteWasConfirmedSynced = false,
        deleteRemoteIdEvidence = null,
    )

    private fun uuid(sequence: Long, suffix: Int): UUID = UUID.fromString(
        "00000000-0000-4000-8000-${(sequence * 10 + suffix).toString().padStart(12, '0')}",
    )
}
