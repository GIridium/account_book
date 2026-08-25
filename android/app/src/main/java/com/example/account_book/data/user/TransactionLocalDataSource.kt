package com.example.account_book.data.user

import androidx.room.withTransaction
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.sync.NormalizedTransactionTarget
import com.example.account_book.sync.OutboxWriter
import java.util.UUID

internal interface TransactionWriteObserver {
    fun afterEntityWrite() = Unit
    fun afterOutboxWrite() = Unit

    companion object {
        val NONE: TransactionWriteObserver = object : TransactionWriteObserver {}
    }
}

internal class TransactionLocalDataSource(
    private val uuidFactory: () -> UUID,
    private val observer: TransactionWriteObserver,
) {
    suspend fun create(database: UserDatabase, draft: NewTransaction): TransactionEntity = database.withTransaction {
        validatePersonalBook(draft.bookKey)
        validateCategory(database, draft.categoryCode, draft.type)
        val localId = uuidFactory()
        val clientTransactionId = uuidFactory()
        val operationId = uuidFactory()
        val mutationId = uuidFactory()
        val entity = TransactionEntity(
            localId = localId,
            remoteId = null,
            bookKey = draft.bookKey,
            clientTransactionId = clientTransactionId,
            amountCents = draft.amount.cents,
            categoryCode = draft.categoryCode,
            type = draft.type,
            remark = NormalizedTransactionTarget.normalizeOptional(draft.remark),
            merchant = NormalizedTransactionTarget.normalizeOptional(draft.merchant),
            occurredAt = draft.occurredOn.toEpochDay(),
            createdAt = null,
            serverVersion = 0L,
            lastMutationId = mutationId,
            syncState = UserSyncState.PENDING_CREATE,
        )
        database.transactions().insert(entity)
        observer.afterEntityWrite()
        OutboxWriter(database.syncOperations()).append(
            entity = entity,
            operationType = SyncOperationType.CREATE,
            operationId = operationId,
            mutationId = mutationId,
            normalizedTargetState = NormalizedTransactionTarget.create(draft),
            expectedVersion = 0L,
        )
        observer.afterOutboxWrite()
        entity
    }

    suspend fun update(
        database: UserDatabase,
        localId: UUID,
        expectedVersion: Long,
        change: TransactionChange,
    ): TransactionEntity = database.withTransaction {
        validatePersonalBook(change.bookKey)
        val current = database.transactions().findByLocalId(localId)
            ?: throw IllegalStateException("TRANSACTION_NOT_FOUND")
        validatePersonalBook(current.bookKey)
        check(current.bookKey == change.bookKey) { "TRANSACTION_BOOK_CHANGE_REJECTED" }
        check(current.serverVersion == expectedVersion) { "TRANSACTION_VERSION_MISMATCH" }
        check(current.syncState != UserSyncState.PENDING_DELETE) { "TRANSACTION_PENDING_DELETE" }
        validateCategory(database, change.categoryCode, change.type)
        val target = NormalizedTransactionTarget.update(change)
        val entityOperations = database.syncOperations().findForEntity(
            SyncEntityType.TRANSACTION,
            current.localId.toString(),
            current.bookKey,
        )
        val mergeable = entityOperations.lastOrNull()?.takeIf {
            it.attemptState == SyncAttemptState.NEVER_ATTEMPTED &&
                ((current.syncState == UserSyncState.PENDING_CREATE && it.operationType == SyncOperationType.CREATE) ||
                    (current.syncState == UserSyncState.PENDING_UPDATE && it.operationType == SyncOperationType.UPDATE))
        }
        val operationId = if (mergeable == null) uuidFactory() else mergeable.operationId
        val mutationId = if (mergeable == null) uuidFactory() else mergeable.mutationId
        val updated = current.copy(
            amountCents = change.amount.cents,
            categoryCode = change.categoryCode,
            type = change.type,
            remark = NormalizedTransactionTarget.normalizeOptional(change.remark),
            merchant = NormalizedTransactionTarget.normalizeOptional(change.merchant),
            occurredAt = change.occurredOn.toEpochDay(),
            lastMutationId = mutationId,
            syncState = if (current.syncState == UserSyncState.PENDING_CREATE) {
                UserSyncState.PENDING_CREATE
            } else {
                UserSyncState.PENDING_UPDATE
            },
        )
        check(database.transactions().update(updated) == 1) { "TRANSACTION_UPDATE_FAILED" }
        observer.afterEntityWrite()
        val outbox = OutboxWriter(database.syncOperations())
        if (mergeable != null) {
            outbox.replaceTarget(mergeable, target)
        } else {
            outbox.append(
                entity = updated,
                operationType = SyncOperationType.UPDATE,
                operationId = operationId,
                mutationId = mutationId,
                normalizedTargetState = target,
                expectedVersion = expectedVersion,
            )
        }
        observer.afterOutboxWrite()
        updated
    }

    suspend fun delete(database: UserDatabase, localId: UUID, expectedVersion: Long) = database.withTransaction {
        val current = database.transactions().findByLocalId(localId)
            ?: throw IllegalStateException("TRANSACTION_NOT_FOUND")
        validatePersonalBook(current.bookKey)
        check(current.serverVersion == expectedVersion) { "TRANSACTION_VERSION_MISMATCH" }
        check(current.syncState != UserSyncState.PENDING_DELETE) { "TRANSACTION_PENDING_DELETE" }
        val operations = database.syncOperations().findForEntity(
            SyncEntityType.TRANSACTION,
            current.localId.toString(),
            current.bookKey,
        )
        val collapsibleCreate = operations.singleOrNull()?.takeIf {
            current.remoteId == null &&
                current.serverVersion == 0L &&
                current.syncState == UserSyncState.PENDING_CREATE &&
                it.operationType == SyncOperationType.CREATE &&
                it.attemptState == SyncAttemptState.NEVER_ATTEMPTED
        }
        val outbox = OutboxWriter(database.syncOperations())
        if (collapsibleCreate != null) {
            outbox.delete(collapsibleCreate)
            observer.afterOutboxWrite()
            check(database.transactions().deleteByLocalId(localId) == 1) { "TRANSACTION_DELETE_FAILED" }
            observer.afterEntityWrite()
            return@withTransaction
        }

        val operationId = uuidFactory()
        val mutationId = uuidFactory()
        val confirmedSynced = current.remoteId != null && current.serverVersion > 0L
        outbox.append(
            entity = current,
            operationType = SyncOperationType.DELETE,
            operationId = operationId,
            mutationId = mutationId,
            normalizedTargetState = NormalizedTransactionTarget.delete(current, confirmedSynced),
            expectedVersion = expectedVersion,
            deleteWasConfirmedSynced = confirmedSynced,
            deleteRemoteIdEvidence = current.remoteId?.takeIf { confirmedSynced },
        )
        observer.afterOutboxWrite()
        check(
            database.transactions().update(
                current.copy(lastMutationId = mutationId, syncState = UserSyncState.PENDING_DELETE),
            ) == 1,
        ) { "TRANSACTION_DELETE_FAILED" }
        observer.afterEntityWrite()
    }

    private suspend fun validateCategory(database: UserDatabase, code: String, type: CategoryType) {
        require(code.isNotBlank() && code == code.trim()) { "INVALID_CATEGORY_CODE" }
        val category = database.categories().findByCode(code)
            ?: throw IllegalStateException("CATEGORY_NOT_FOUND")
        check(category.isActive && category.type == type) { "CATEGORY_NOT_AVAILABLE" }
    }

    private fun validatePersonalBook(bookKey: String) {
        check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
    }
}
