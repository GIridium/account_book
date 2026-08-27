package com.example.account_book.sync

import androidx.room.withTransaction
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.di.UserSessionComponent
import java.util.UUID

internal class OutboxDispatcher(
    private val component: UserSessionComponent,
    private val retryPolicy: RetryPolicy,
) {
    suspend fun ready(nowMillis: Long): List<SyncOperationEntity> = withCurrentDatabase { database ->
        selectReady(database.syncOperations().findAllBySequence(), nowMillis)
    }

    suspend fun freezeNextReady(nowMillis: Long): SyncOperationEntity? = withCurrentDatabase { database ->
        database.withTransaction {
            val candidate = selectReady(database.syncOperations().findAllBySequence(), nowMillis).firstOrNull()
                ?: return@withTransaction null
            check(database.syncOperations().freezeForAttempt(candidate.operationId, nowMillis) == 1) {
                "OUTBOX_FREEZE_RACE"
            }
            requireNotNull(database.syncOperations().findByOperationId(candidate.operationId))
        }
    }

    suspend fun recordRetryableFailure(operationId: UUID, nowMillis: Long, safeErrorCategory: String) =
        withCurrentDatabase { database ->
            requireSafeCategory(safeErrorCategory)
            database.withTransaction {
                val current = requireNotNull(database.syncOperations().findByOperationId(operationId))
                check(current.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT) { "OUTBOX_NOT_FROZEN" }
                val nextAttemptAt = retryPolicy.nextAttemptAt(nowMillis, current.retryCount + 1)
                check(
                    database.syncOperations().recordRetryableFailure(
                        operationId,
                        nextAttemptAt,
                        safeErrorCategory,
                    ) == 1,
                ) { "OUTBOX_RETRY_METADATA_RACE" }
            }
        }

    suspend fun recordTerminalFailure(
        operationId: UUID,
        status: SyncOperationStatus,
        safeErrorCategory: String,
    ) = withCurrentDatabase { database ->
        check(status == SyncOperationStatus.BLOCKED_CONFLICT || status == SyncOperationStatus.PERMANENT_FAILURE) {
            "INVALID_TERMINAL_STATUS"
        }
        requireSafeCategory(safeErrorCategory)
        database.withTransaction {
            check(database.syncOperations().recordTerminalFailure(operationId, status, safeErrorCategory) == 1) {
                "OUTBOX_TERMINAL_METADATA_RACE"
            }
        }
    }

    internal suspend fun <T> completeFrozen(
        operation: SyncOperationEntity,
        block: suspend (UserDatabase, SyncOperationEntity) -> T,
    ): T = transactionForFrozen(operation) { database, current ->
        val result = block(database, current)
        check(database.syncOperations().deleteByOperationId(current.operationId) == 1) {
            "OUTBOX_COMPLETION_RACE"
        }
        result
    }

    internal suspend fun <T> transactionForFrozen(
        operation: SyncOperationEntity,
        block: suspend (UserDatabase, SyncOperationEntity) -> T,
    ): T = withCurrentDatabase { database ->
        database.withTransaction {
            val current = requireNotNull(database.syncOperations().findByOperationId(operation.operationId))
            check(current == operation) { "OUTBOX_FROZEN_OPERATION_CHANGED" }
            block(database, current)
        }
    }

    private suspend fun <T> withCurrentDatabase(block: suspend (com.example.account_book.data.user.UserDatabase) -> T): T {
        val handle = component.databaseHandle()
        val result = block(handle.database())
        check(handle.isActive() && component.databaseHandle() === handle) { "USER_SESSION_CHANGED" }
        return result
    }

    private fun requireSafeCategory(category: String) {
        require(category.matches(SAFE_ERROR_CATEGORY)) { "UNSAFE_ERROR_CATEGORY" }
    }

    override fun toString(): String = "OutboxDispatcher(redacted)"

    companion object {
        private val SAFE_ERROR_CATEGORY = Regex("[A-Z][A-Z0-9_]{0,31}")

        internal fun selectReady(
            operations: List<SyncOperationEntity>,
            nowMillis: Long,
        ): List<SyncOperationEntity> {
            require(nowMillis >= 0L) { "INVALID_DISPATCH_TIME" }
            return operations.sortedBy { it.sequence }
                .groupBy { EntityKey(it.entityType.name, it.entityLocalId, it.bookKey) }
                .values
                .mapNotNull { entityOperations -> entityOperations.firstOrNull()?.takeIf { it.isReady(nowMillis) } }
                .sortedBy { it.sequence }
        }

        private fun SyncOperationEntity.isReady(nowMillis: Long): Boolean = when {
            attemptState == SyncAttemptState.NEVER_ATTEMPTED && status == SyncOperationStatus.PENDING -> true
            attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                status == SyncOperationStatus.RETRYABLE_FAILURE &&
                nextAttemptAt != null && nextAttemptAt <= nowMillis -> true
            else -> false
        }
    }

    private class EntityKey(
        private val entityType: String,
        private val entityLocalId: String,
        private val bookKey: String,
    ) {
        override fun equals(other: Any?): Boolean = other is EntityKey &&
            entityType == other.entityType && entityLocalId == other.entityLocalId && bookKey == other.bookKey

        override fun hashCode(): Int = 31 * (31 * entityType.hashCode() + entityLocalId.hashCode()) + bookKey.hashCode()
        override fun toString(): String = "EntityKey(redacted)"
    }
}
