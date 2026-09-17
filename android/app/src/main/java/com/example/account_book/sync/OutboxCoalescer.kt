package com.example.account_book.sync

import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.dao.SyncOperationDao
import com.example.account_book.data.user.entity.SyncOperationEntity
import java.util.UUID

internal class OutboxCoalescer(
    private val operations: SyncOperationDao,
) {
    suspend fun mergeUpdate(
        currentState: UserSyncState,
        entityOperations: List<SyncOperationEntity>,
        target: String,
    ): SyncOperationEntity? {
        val candidate = entityOperations.lastOrNull()?.takeIf {
            val typeAllowed = when (currentState) {
                UserSyncState.PENDING_CREATE ->
                    it.operationType == SyncOperationType.CREATE || it.operationType == SyncOperationType.UPDATE
                UserSyncState.PENDING_UPDATE -> it.operationType == SyncOperationType.UPDATE
                else -> false
            }
            typeAllowed && it.isMutableBeforeAttempt()
        } ?: return null
        check(operations.replaceNeverAttemptedTarget(candidate.operationId, target) == 1) {
            "OUTBOX_COALESCE_UPDATE_FAILED"
        }
        return candidate.copy(normalizedTargetState = target)
    }

    suspend fun mergeDelete(
        currentState: UserSyncState,
        entityOperations: List<SyncOperationEntity>,
        mutationIdFactory: () -> UUID,
        target: String,
        confirmedSynced: Boolean,
        remoteIdEvidence: Long?,
    ): OutboxDeleteMerge {
        val create = entityOperations.singleOrNull()?.takeIf {
            currentState == UserSyncState.PENDING_CREATE &&
                it.operationType == SyncOperationType.CREATE &&
                it.isMutableBeforeAttempt()
        }
        if (create != null) {
            check(operations.deleteNeverAttemptedCreate(create.operationId) == 1) {
                "OUTBOX_COALESCE_CREATE_DELETE_FAILED"
            }
            return OutboxDeleteMerge.CollapseLocalCreate
        }

        val update = entityOperations.lastOrNull()?.takeIf { candidate ->
            val followsFrozenCreate = currentState == UserSyncState.PENDING_CREATE &&
                entityOperations.size == 2 &&
                entityOperations.first().let { predecessor ->
                    predecessor.operationType == SyncOperationType.CREATE &&
                        predecessor.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                        predecessor.status in setOf(
                            SyncOperationStatus.PENDING,
                            SyncOperationStatus.RETRYABLE_FAILURE,
                        ) &&
                        predecessor.sequence < candidate.sequence &&
                        predecessor.expectedVersion == candidate.expectedVersion
                }
            (currentState == UserSyncState.PENDING_UPDATE || followsFrozenCreate) &&
                candidate.operationType == SyncOperationType.UPDATE &&
                candidate.isMutableBeforeAttempt()
        }
        if (update != null) {
            val mutationId = mutationIdFactory()
            check(
                operations.replaceNeverAttemptedUpdateWithDelete(
                    operationId = update.operationId,
                    mutationId = mutationId,
                    target = target,
                    confirmedSynced = confirmedSynced,
                    remoteIdEvidence = remoteIdEvidence,
                ) == 1,
            ) { "OUTBOX_COALESCE_UPDATE_DELETE_FAILED" }
            return OutboxDeleteMerge.Operation(
                update.copy(
                    operationType = SyncOperationType.DELETE,
                    mutationId = mutationId,
                    normalizedTargetState = target,
                    deleteWasConfirmedSynced = confirmedSynced,
                    deleteRemoteIdEvidence = remoteIdEvidence,
                ),
            )
        }
        return OutboxDeleteMerge.Append
    }

    private fun SyncOperationEntity.isMutableBeforeAttempt(): Boolean =
        attemptState == SyncAttemptState.NEVER_ATTEMPTED && status == SyncOperationStatus.PENDING
}

internal sealed interface OutboxDeleteMerge {
    data object CollapseLocalCreate : OutboxDeleteMerge
    data object Append : OutboxDeleteMerge
    class Operation(val operation: SyncOperationEntity) : OutboxDeleteMerge {
        override fun toString(): String = "OutboxDeleteMerge.Operation(redacted)"
    }
}
