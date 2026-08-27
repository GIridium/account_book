package com.example.account_book.sync

import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import java.util.UUID

internal class ConflictRepository(
    private val dispatcher: OutboxDispatcher,
    private val uuidFactory: () -> UUID = UUID::randomUUID,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun persistVersionConflict(operation: SyncOperationEntity) {
        dispatcher.transactionForFrozen(operation) { database, current ->
            check(database.conflicts().findByOperationId(current.operationId) == null) {
                "CONFLICT_ALREADY_PERSISTED"
            }
            val now = clock()
            require(now >= 0L) { "INVALID_CONFLICT_TIME" }
            database.conflicts().insert(
                ConflictEntity(
                    conflictId = uuidFactory(),
                    bookKey = current.bookKey,
                    entityType = current.entityType,
                    entityLocalId = current.entityLocalId,
                    operationId = current.operationId,
                    conflictType = ConflictType.VERSION_CONFLICT,
                    localState = current.normalizedTargetState,
                    remoteState = null,
                    serverVersion = null,
                    resolutionStatus = ConflictResolutionStatus.UNRESOLVED,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            check(
                database.syncOperations().recordTerminalFailure(
                    operationId = current.operationId,
                    terminalStatus = SyncOperationStatus.BLOCKED_CONFLICT,
                    safeErrorCategory = "VERSION_CONFLICT",
                ) == 1,
            ) { "CONFLICT_OUTBOX_RACE" }
        }
    }

    override fun toString(): String = "ConflictRepository(redacted)"
}
