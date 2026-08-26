package com.example.account_book.sync

import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.dao.SyncOperationDao
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.data.user.UserSyncState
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

    suspend fun updateTransaction(
        entity: TransactionEntity,
        target: String,
        expectedVersion: Long,
        uuidFactory: () -> UUID,
    ): SyncOperationEntity {
        val entityOperations = operations.findForEntity(
            SyncEntityType.TRANSACTION,
            entity.localId.toString(),
            entity.bookKey,
        )
        return OutboxCoalescer(operations).mergeUpdate(entity.syncState, entityOperations, target)
            ?: append(
                entity = entity,
                operationType = SyncOperationType.UPDATE,
                operationId = uuidFactory(),
                mutationId = uuidFactory(),
                normalizedTargetState = target,
                expectedVersion = expectedVersion,
            )
    }

    suspend fun updateBudget(
        bookKey: String,
        categoryCode: String,
        currentState: UserSyncState,
        target: String,
        expectedVersion: Long,
        uuidFactory: () -> UUID,
    ): SyncOperationEntity {
        val entityOperations = operations.findForEntity(
            SyncEntityType.BUDGET,
            budgetEntityId(bookKey, categoryCode),
            bookKey,
        )
        return OutboxCoalescer(operations).mergeUpdate(currentState, entityOperations, target)
            ?: appendBudget(
                bookKey = bookKey,
                categoryCode = categoryCode,
                operationType = SyncOperationType.UPDATE,
                operationId = uuidFactory(),
                mutationId = uuidFactory(),
                normalizedTargetState = target,
                expectedVersion = expectedVersion,
            )
    }

    suspend fun deleteTransaction(
        entity: TransactionEntity,
        uuidFactory: () -> UUID,
        target: String,
        expectedVersion: Long,
        confirmedSynced: Boolean,
        remoteIdEvidence: Long?,
    ): OutboxDeleteResult {
        val entityOperations = operations.findForEntity(
            SyncEntityType.TRANSACTION,
            entity.localId.toString(),
            entity.bookKey,
        )
        return when (
            val merge = OutboxCoalescer(operations).mergeDelete(
                currentState = entity.syncState,
                entityOperations = entityOperations,
                mutationIdFactory = uuidFactory,
                target = target,
                confirmedSynced = confirmedSynced,
                remoteIdEvidence = remoteIdEvidence,
            )
        ) {
            OutboxDeleteMerge.CollapseLocalCreate -> OutboxDeleteResult.CollapseLocalCreate
            OutboxDeleteMerge.Append -> OutboxDeleteResult.Operation(
                append(
                    entity = entity,
                    operationType = SyncOperationType.DELETE,
                    operationId = uuidFactory(),
                    mutationId = uuidFactory(),
                    normalizedTargetState = target,
                    expectedVersion = expectedVersion,
                    deleteWasConfirmedSynced = confirmedSynced,
                    deleteRemoteIdEvidence = remoteIdEvidence,
                ),
            )
            is OutboxDeleteMerge.Operation -> OutboxDeleteResult.Operation(merge.operation)
        }
    }

    suspend fun deleteBudget(
        bookKey: String,
        categoryCode: String,
        currentState: UserSyncState,
        uuidFactory: () -> UUID,
        target: String,
        expectedVersion: Long,
        confirmedSynced: Boolean,
    ): OutboxDeleteResult {
        val entityOperations = operations.findForEntity(
            SyncEntityType.BUDGET,
            budgetEntityId(bookKey, categoryCode),
            bookKey,
        )
        return when (
            val merge = OutboxCoalescer(operations).mergeDelete(
                currentState = currentState,
                entityOperations = entityOperations,
                mutationIdFactory = uuidFactory,
                target = target,
                confirmedSynced = confirmedSynced,
                remoteIdEvidence = null,
            )
        ) {
            OutboxDeleteMerge.CollapseLocalCreate -> OutboxDeleteResult.CollapseLocalCreate
            OutboxDeleteMerge.Append -> OutboxDeleteResult.Operation(
                appendBudget(
                    bookKey = bookKey,
                    categoryCode = categoryCode,
                    operationType = SyncOperationType.DELETE,
                    operationId = uuidFactory(),
                    mutationId = uuidFactory(),
                    normalizedTargetState = target,
                    expectedVersion = expectedVersion,
                    deleteWasConfirmedSynced = confirmedSynced,
                ),
            )
            is OutboxDeleteMerge.Operation -> OutboxDeleteResult.Operation(merge.operation)
        }
    }

    private fun budgetEntityId(bookKey: String, categoryCode: String): String = "$bookKey|$categoryCode"
}

internal sealed interface OutboxDeleteResult {
    data object CollapseLocalCreate : OutboxDeleteResult
    class Operation(val operation: SyncOperationEntity) : OutboxDeleteResult {
        override fun toString(): String = "OutboxDeleteResult.Operation(redacted)"
    }
}
