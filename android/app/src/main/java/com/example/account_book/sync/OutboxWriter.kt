package com.example.account_book.sync

import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.dao.SyncOperationDao
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import java.util.UUID

internal class OutboxWriter(
    private val operations: SyncOperationDao,
) {
    suspend fun append(
        entity: TransactionEntity,
        operationType: SyncOperationType,
        operationId: UUID,
        mutationId: UUID,
        normalizedTargetState: String,
        expectedVersion: Long,
        deleteWasConfirmedSynced: Boolean = false,
        deleteRemoteIdEvidence: Long? = null,
    ): SyncOperationEntity {
        val operation = SyncOperationEntity(
            operationId = operationId,
            entityType = SyncEntityType.TRANSACTION,
            entityLocalId = entity.localId.toString(),
            knownRemoteId = entity.remoteId,
            bookKey = entity.bookKey,
            categoryCode = entity.categoryCode,
            operationType = operationType,
            mutationId = mutationId,
            expectedVersion = expectedVersion,
            normalizedTargetState = normalizedTargetState,
            attemptState = SyncAttemptState.NEVER_ATTEMPTED,
            status = SyncOperationStatus.PENDING,
            retryCount = 0,
            nextAttemptAt = null,
            lastErrorCategory = null,
            safeErrorCategory = null,
            deleteWasConfirmedSynced = deleteWasConfirmedSynced,
            deleteRemoteIdEvidence = deleteRemoteIdEvidence,
        )
        val sequence = operations.insert(operation)
        check(sequence > 0L) { "OUTBOX_INSERT_FAILED" }
        return operation.copy(sequence = sequence)
    }

    suspend fun appendBudget(
        bookKey: String,
        categoryCode: String,
        operationType: SyncOperationType,
        operationId: UUID,
        mutationId: UUID,
        normalizedTargetState: String,
        expectedVersion: Long,
        deleteWasConfirmedSynced: Boolean = false,
    ): SyncOperationEntity {
        val operation = SyncOperationEntity(
            operationId = operationId, entityType = SyncEntityType.BUDGET,
            entityLocalId = "$bookKey|$categoryCode", knownRemoteId = null, bookKey = bookKey,
            categoryCode = categoryCode, operationType = operationType, mutationId = mutationId,
            expectedVersion = expectedVersion, normalizedTargetState = normalizedTargetState,
            attemptState = SyncAttemptState.NEVER_ATTEMPTED, status = SyncOperationStatus.PENDING,
            retryCount = 0, nextAttemptAt = null, lastErrorCategory = null, safeErrorCategory = null,
            deleteWasConfirmedSynced = deleteWasConfirmedSynced, deleteRemoteIdEvidence = null,
        )
        val sequence = operations.insert(operation)
        check(sequence > 0L) { "OUTBOX_INSERT_FAILED" }
        return operation.copy(sequence = sequence)
    }

    suspend fun replaceTarget(operation: SyncOperationEntity, target: String) {
        check(operation.attemptState == SyncAttemptState.NEVER_ATTEMPTED) { "OUTBOX_ALREADY_ATTEMPTED" }
        check(operations.update(operation.copy(normalizedTargetState = target)) == 1) { "OUTBOX_UPDATE_FAILED" }
    }

    suspend fun delete(operation: SyncOperationEntity) {
        check(operations.deleteByOperationId(operation.operationId) == 1) { "OUTBOX_DELETE_FAILED" }
    }
}
