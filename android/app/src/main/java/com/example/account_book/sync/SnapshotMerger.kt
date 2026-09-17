package com.example.account_book.sync

import androidx.room.withTransaction
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import java.util.UUID

internal class MergeSummary(
    val inserted: Int,
    val updated: Int,
    val deleted: Int,
    val preserved: Int,
    val conflicts: Int,
) {
    override fun toString(): String = "MergeSummary(redacted)"
}

internal fun interface SnapshotMergeObserver {
    fun afterWrite()

    companion object {
        val NONE = SnapshotMergeObserver { }
    }
}

internal class SnapshotMerger(
    private val component: UserSessionComponent,
    private val currentAuthentication: () -> PullAuthenticationState?,
    private val observer: SnapshotMergeObserver = SnapshotMergeObserver.NONE,
    private val uuidFactory: () -> UUID = UUID::randomUUID,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun mergeTransactions(envelope: TransactionSnapshotEnvelope): MergeSummary {
        requireCurrent(envelope.evidence)
        val database = envelope.evidence.handle.database()
        return database.withTransaction {
            requireCurrent(envelope.evidence)
            val summary = mergeTransactionsLocked(database, envelope)
            requireCurrent(envelope.evidence)
            summary
        }
    }

    suspend fun mergeBudgets(envelope: BudgetSnapshotEnvelope): MergeSummary {
        requireCurrent(envelope.evidence)
        val database = envelope.evidence.handle.database()
        return database.withTransaction {
            requireCurrent(envelope.evidence)
            val summary = mergeBudgetsLocked(database, envelope)
            requireCurrent(envelope.evidence)
            summary
        }
    }

    private suspend fun mergeTransactionsLocked(
        database: UserDatabase,
        envelope: TransactionSnapshotEnvelope,
    ): MergeSummary {
        val evidence = envelope.evidence as? CompleteTransactionSnapshotEvidence
            ?: throw IllegalStateException("SNAPSHOT_EVIDENCE_TYPE_MISMATCH")
        val bookKey = envelope.prepared.request.bookKey
        val locals = database.transactions().findByBook(bookKey)
        check(locals.mapNotNull { it.remoteId }.distinct().size == locals.mapNotNull { it.remoteId }.size) {
            "LOCAL_REMOTE_IDENTITY_CONFLICT"
        }
        check(locals.map { it.clientTransactionId }.distinct().size == locals.size) {
            "LOCAL_CLIENT_IDENTITY_CONFLICT"
        }
        val byRemote = locals.mapNotNull { local -> local.remoteId?.let { it to local } }.toMap()
        val byClient = locals.associateBy { it.clientTransactionId }
        val matched = linkedSetOf<UUID>()
        var inserted = 0
        var updated = 0
        var deleted = 0
        var preserved = 0
        var conflicts = 0

        envelope.prepared.items.forEach { remote ->
            val remoteMatch = byRemote[remote.remoteId]
            val clientMatch = byClient[remote.clientTransactionId]
            check(remoteMatch == null || clientMatch == null || remoteMatch.localId == clientMatch.localId) {
                "TRANSACTION_REMOTE_IDENTITY_CONFLICT"
            }
            val local = remoteMatch ?: clientMatch
            if (local == null) {
                database.transactions().insert(remote.toEntity())
                observer.afterWrite()
                inserted += 1
            } else {
                check(matched.add(local.localId)) { "TRANSACTION_REMOTE_IDENTITY_CONFLICT" }
                when (local.syncState) {
                    UserSyncState.SYNCED -> {
                        check(remote.version >= local.serverVersion) { "STALE_TRANSACTION_SNAPSHOT" }
                        if (remote.version == local.serverVersion) {
                            check(local.sameContent(remote)) { "CONTRADICTORY_TRANSACTION_VERSION" }
                            preserved += 1
                        } else {
                            check(database.transactions().update(remote.toEntity(local.localId)) == 1) {
                                "TRANSACTION_MERGE_UPDATE_FAILED"
                            }
                            observer.afterWrite()
                            updated += 1
                        }
                    }
                    UserSyncState.PENDING_UPDATE -> {
                        val operation = requirePendingOperations(
                            database,
                            SyncEntityType.TRANSACTION,
                            local.localId.toString(),
                            bookKey,
                            local.syncState,
                        ).first()
                        check(remote.version >= operation.expectedVersion) { "STALE_TRANSACTION_SNAPSHOT" }
                        if (remote.version > operation.expectedVersion) {
                            if (operation.matchesOwnAcknowledgedUpdate(remote)) {
                                preserved += 1
                            } else {
                                persistConflict(database, local, operation, ConflictType.VERSION_CONFLICT, remote.version)
                                conflicts += 1
                            }
                        } else {
                            preserved += 1
                        }
                    }
                    UserSyncState.PENDING_CREATE,
                    UserSyncState.PENDING_DELETE,
                    -> {
                        requirePendingOperations(
                            database,
                            SyncEntityType.TRANSACTION,
                            local.localId.toString(),
                            bookKey,
                            local.syncState,
                        )
                        preserved += 1
                    }
                    UserSyncState.LOCAL_ONLY,
                    UserSyncState.CONFLICT,
                    -> preserved += 1
                }
            }
        }

        locals.filterNot { it.localId in matched }.forEach { local ->
            when (local.syncState) {
                UserSyncState.SYNCED -> {
                    check(database.transactions().deleteByLocalId(local.localId) == 1) { "TRANSACTION_MERGE_DELETE_FAILED" }
                    observer.afterWrite()
                    deleted += 1
                }
                UserSyncState.PENDING_UPDATE -> {
                    val operation = requirePendingOperations(
                        database,
                        SyncEntityType.TRANSACTION,
                        local.localId.toString(),
                        bookKey,
                        local.syncState,
                    ).first()
                    persistConflict(database, local, operation, ConflictType.REMOTE_DELETED, null)
                    conflicts += 1
                }
                UserSyncState.PENDING_DELETE -> {
                    val operations = requirePendingOperations(
                        database,
                        SyncEntityType.TRANSACTION,
                        local.localId.toString(),
                        bookKey,
                        local.syncState,
                    )
                    val remoteId = local.remoteId
                    val operation = operations.singleOrNull()
                    if (
                        remoteId != null &&
                        operation?.operationType == SyncOperationType.DELETE &&
                        operation.deleteWasConfirmedSynced &&
                        operation.deleteRemoteIdEvidence == remoteId &&
                        operation.knownRemoteId == remoteId &&
                        evidence.provesMissing(remoteId)
                    ) {
                        check(database.syncOperations().deleteByOperationId(operation.operationId) == 1) {
                            "SNAPSHOT_DELETE_OUTBOX_FAILED"
                        }
                        observer.afterWrite()
                        check(database.transactions().deleteByLocalId(local.localId) == 1) {
                            "SNAPSHOT_DELETE_ENTITY_FAILED"
                        }
                        observer.afterWrite()
                        deleted += 1
                    } else {
                        preserved += 1
                    }
                }
                UserSyncState.PENDING_CREATE -> {
                    requirePendingOperations(
                        database,
                        SyncEntityType.TRANSACTION,
                        local.localId.toString(),
                        bookKey,
                        local.syncState,
                    )
                    preserved += 1
                }
                UserSyncState.LOCAL_ONLY,
                UserSyncState.CONFLICT,
                -> preserved += 1
            }
        }
        return MergeSummary(inserted, updated, deleted, preserved, conflicts)
    }

    private suspend fun mergeBudgetsLocked(
        database: UserDatabase,
        envelope: BudgetSnapshotEnvelope,
    ): MergeSummary {
        val evidence = envelope.evidence as? CompleteBudgetSnapshotEvidence
            ?: throw IllegalStateException("SNAPSHOT_EVIDENCE_TYPE_MISMATCH")
        val bookKey = envelope.prepared.request.bookKey
        val locals = database.budgets().findByBook(bookKey)
        val byCategory = locals.associateBy { it.categoryCode }
        val present = linkedSetOf<String>()
        var inserted = 0
        var updated = 0
        var deleted = 0
        var preserved = 0
        var conflicts = 0

        envelope.prepared.items.forEach { remote ->
            check(present.add(remote.categoryCode)) { "BUDGET_REMOTE_IDENTITY_CONFLICT" }
            val local = byCategory[remote.categoryCode]
            if (local == null) {
                database.budgets().insert(remote.toEntity(bookKey))
                observer.afterWrite()
                inserted += 1
            } else {
                when (local.syncState) {
                    UserSyncState.SYNCED -> {
                        check(remote.version >= local.serverVersion) { "STALE_BUDGET_SNAPSHOT" }
                        if (remote.version == local.serverVersion) {
                            check(local.sameVersionedContent(remote)) { "CONTRADICTORY_BUDGET_VERSION" }
                            if (local.spentCents == remote.spentCents) {
                                preserved += 1
                            } else {
                                check(
                                    database.budgets().update(local.copy(spentCents = remote.spentCents)) == 1,
                                ) { "BUDGET_DERIVED_SPENT_UPDATE_FAILED" }
                                observer.afterWrite()
                                updated += 1
                            }
                        } else {
                            check(database.budgets().update(remote.toEntity(bookKey)) == 1) {
                                "BUDGET_MERGE_UPDATE_FAILED"
                            }
                            observer.afterWrite()
                            updated += 1
                        }
                    }
                    UserSyncState.PENDING_UPDATE -> {
                        val operation = requirePendingOperations(
                            database,
                            SyncEntityType.BUDGET,
                            "$bookKey|${remote.categoryCode}",
                            bookKey,
                            local.syncState,
                        ).first()
                        check(remote.version >= operation.expectedVersion) { "STALE_BUDGET_SNAPSHOT" }
                        if (remote.version > operation.expectedVersion) {
                            if (operation.matchesOwnAcknowledgedUpdate(remote)) {
                                preserved += 1
                            } else {
                                persistConflict(database, local, operation, ConflictType.VERSION_CONFLICT, remote.version)
                                conflicts += 1
                            }
                        } else {
                            preserved += 1
                        }
                    }
                    UserSyncState.PENDING_CREATE,
                    UserSyncState.PENDING_DELETE,
                    -> {
                        requirePendingOperations(
                            database,
                            SyncEntityType.BUDGET,
                            "$bookKey|${remote.categoryCode}",
                            bookKey,
                            local.syncState,
                        )
                        preserved += 1
                    }
                    UserSyncState.LOCAL_ONLY,
                    UserSyncState.CONFLICT,
                    -> preserved += 1
                }
            }
        }

        locals.filterNot { it.categoryCode in present }.forEach { local ->
            when (local.syncState) {
                UserSyncState.SYNCED -> {
                    check(database.budgets().delete(bookKey, local.categoryCode) == 1) { "BUDGET_MERGE_DELETE_FAILED" }
                    observer.afterWrite()
                    deleted += 1
                }
                UserSyncState.PENDING_UPDATE -> {
                    val operation = requirePendingOperations(
                        database,
                        SyncEntityType.BUDGET,
                        "$bookKey|${local.categoryCode}",
                        bookKey,
                        local.syncState,
                    ).first()
                    persistConflict(database, local, operation, ConflictType.REMOTE_DELETED, null)
                    conflicts += 1
                }
                UserSyncState.PENDING_DELETE -> {
                    val entityLocalId = "$bookKey|${local.categoryCode}"
                    val operation = requirePendingOperations(
                        database,
                        SyncEntityType.BUDGET,
                        entityLocalId,
                        bookKey,
                        local.syncState,
                    ).singleOrNull()
                    val targetMatches = operation != null && runCatching {
                        DeleteTarget.parseBudget(
                            operation.normalizedTargetState,
                            operation,
                            local.categoryCode,
                        )
                        true
                    }.getOrDefault(false)
                    if (
                        operation?.operationType == SyncOperationType.DELETE &&
                        operation.entityType == SyncEntityType.BUDGET &&
                        operation.entityLocalId == entityLocalId &&
                        operation.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY &&
                        operation.categoryCode == local.categoryCode &&
                        operation.knownRemoteId == null &&
                        operation.deleteRemoteIdEvidence == null &&
                        operation.deleteWasConfirmedSynced &&
                        operation.expectedVersion > 0L &&
                        operation.expectedVersion == local.serverVersion &&
                        operation.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                        targetMatches &&
                        evidence.provesMissing(bookKey, local.categoryCode)
                    ) {
                        check(database.syncOperations().deleteByOperationId(operation.operationId) == 1) {
                            "SNAPSHOT_BUDGET_DELETE_OUTBOX_FAILED"
                        }
                        observer.afterWrite()
                        check(database.budgets().delete(bookKey, local.categoryCode) == 1) {
                            "SNAPSHOT_BUDGET_DELETE_ENTITY_FAILED"
                        }
                        observer.afterWrite()
                        deleted += 1
                    } else {
                        preserved += 1
                    }
                }
                UserSyncState.PENDING_CREATE -> {
                    requirePendingOperations(
                        database,
                        SyncEntityType.BUDGET,
                        "$bookKey|${local.categoryCode}",
                        bookKey,
                        local.syncState,
                    )
                    preserved += 1
                }
                UserSyncState.LOCAL_ONLY,
                UserSyncState.CONFLICT,
                -> preserved += 1
            }
        }
        return MergeSummary(inserted, updated, deleted, preserved, conflicts)
    }

    private suspend fun requirePendingOperations(
        database: UserDatabase,
        entityType: SyncEntityType,
        entityLocalId: String,
        bookKey: String,
        localState: UserSyncState,
    ): List<SyncOperationEntity> {
        val operations = database.syncOperations().findForEntity(entityType, entityLocalId, bookKey)
        check(operations.size in 1..2) { "OUTBOX_STATE_MISMATCH" }
        operations.forEach { operation ->
            check(
                operation.entityType == entityType &&
                    operation.entityLocalId == entityLocalId &&
                    operation.bookKey == bookKey &&
                    operation.sequence > 0L,
            ) { "OUTBOX_STATE_MISMATCH" }
        }
        operations.zipWithNext().forEach { (predecessor, successor) ->
            check(predecessor.sequence < successor.sequence) { "OUTBOX_STATE_MISMATCH" }
        }
        val head = operations.first()
        check(
            (head.attemptState == SyncAttemptState.NEVER_ATTEMPTED && head.status == SyncOperationStatus.PENDING) ||
                (head.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                    head.status in setOf(SyncOperationStatus.PENDING, SyncOperationStatus.RETRYABLE_FAILURE)),
        ) { "OUTBOX_STATE_MISMATCH" }
        check(
            (head.operationType == SyncOperationType.CREATE && head.expectedVersion == 0L) ||
                (head.operationType != SyncOperationType.CREATE && head.expectedVersion > 0L),
        ) { "OUTBOX_STATE_MISMATCH" }
        if (operations.size == 1) {
            check(
                when (localState) {
                    UserSyncState.PENDING_CREATE -> head.operationType == SyncOperationType.CREATE
                    UserSyncState.PENDING_UPDATE -> head.operationType == SyncOperationType.UPDATE
                    UserSyncState.PENDING_DELETE -> head.operationType == SyncOperationType.DELETE
                    else -> false
                },
            ) { "OUTBOX_STATE_MISMATCH" }
            return operations
        }

        val successor = operations.last()
        check(
            head.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                head.status in setOf(SyncOperationStatus.PENDING, SyncOperationStatus.RETRYABLE_FAILURE) &&
                successor.attemptState == SyncAttemptState.NEVER_ATTEMPTED &&
                successor.status == SyncOperationStatus.PENDING &&
                successor.expectedVersion == head.expectedVersion &&
                when (localState) {
                    UserSyncState.PENDING_CREATE ->
                        head.operationType == SyncOperationType.CREATE && successor.operationType == SyncOperationType.UPDATE
                    UserSyncState.PENDING_UPDATE ->
                        head.operationType == SyncOperationType.UPDATE && successor.operationType == SyncOperationType.UPDATE
                    UserSyncState.PENDING_DELETE ->
                        head.operationType in setOf(SyncOperationType.CREATE, SyncOperationType.UPDATE) &&
                            successor.operationType == SyncOperationType.DELETE
                    else -> false
                },
        ) { "OUTBOX_STATE_MISMATCH" }
        return operations
    }

    private fun SyncOperationEntity.matchesOwnAcknowledgedUpdate(
        remote: ValidatedTransactionSnapshotItem,
    ): Boolean {
        if (
            operationType != SyncOperationType.UPDATE ||
            attemptState != SyncAttemptState.MAY_HAVE_BEEN_SENT ||
            status !in setOf(SyncOperationStatus.PENDING, SyncOperationStatus.RETRYABLE_FAILURE) ||
            knownRemoteId != remote.remoteId ||
            mutationId != remote.lastMutationId ||
            expectedVersion <= 0L ||
            remote.version != nextVersion(expectedVersion)
        ) return false
        val target = runCatching { TransactionTarget.parse(normalizedTargetState) }.getOrNull() ?: return false
        return target.bookKey == bookKey &&
            target.amountCents == remote.amountCents &&
            target.categoryCode == remote.categoryCode &&
            target.type == remote.categoryType &&
            target.remark == remote.remark &&
            target.merchant == remote.merchant &&
            target.date == remote.occurredAt
    }

    private fun SyncOperationEntity.matchesOwnAcknowledgedUpdate(
        remote: ValidatedBudgetSnapshotItem,
    ): Boolean {
        if (
            operationType != SyncOperationType.UPDATE ||
            attemptState != SyncAttemptState.MAY_HAVE_BEEN_SENT ||
            status !in setOf(SyncOperationStatus.PENDING, SyncOperationStatus.RETRYABLE_FAILURE) ||
            knownRemoteId != null ||
            categoryCode != remote.categoryCode ||
            mutationId != remote.lastMutationId ||
            expectedVersion <= 0L ||
            remote.version != nextVersion(expectedVersion)
        ) return false
        val target = runCatching { BudgetTarget.parse(normalizedTargetState) }.getOrNull() ?: return false
        return target.bookKey == bookKey &&
            target.categoryCode == remote.categoryCode &&
            target.limitCents == remote.limitCents
    }

    private fun nextVersion(version: Long): Long? = try {
        Math.addExact(version, 1L)
    } catch (_: ArithmeticException) {
        null
    }

    private suspend fun persistConflict(
        database: UserDatabase,
        local: TransactionEntity,
        operation: SyncOperationEntity,
        type: ConflictType,
        serverVersion: Long?,
    ) {
        persistConflict(database, operation, type, serverVersion)
        check(database.transactions().update(local.copy(syncState = UserSyncState.CONFLICT)) == 1) {
            "TRANSACTION_CONFLICT_STATE_FAILED"
        }
        observer.afterWrite()
    }

    private suspend fun persistConflict(
        database: UserDatabase,
        local: BudgetEntity,
        operation: SyncOperationEntity,
        type: ConflictType,
        serverVersion: Long?,
    ) {
        persistConflict(database, operation, type, serverVersion)
        check(database.budgets().update(local.copy(syncState = UserSyncState.CONFLICT)) == 1) {
            "BUDGET_CONFLICT_STATE_FAILED"
        }
        observer.afterWrite()
    }

    private suspend fun persistConflict(
        database: UserDatabase,
        operation: SyncOperationEntity,
        type: ConflictType,
        serverVersion: Long?,
    ) {
        check(database.conflicts().findByOperationId(operation.operationId) == null) { "CONFLICT_ALREADY_PERSISTED" }
        val now = clock()
        require(now >= 0L) { "INVALID_CONFLICT_TIME" }
        database.conflicts().insert(
            ConflictEntity(
                conflictId = uuidFactory(),
                bookKey = operation.bookKey,
                entityType = operation.entityType,
                entityLocalId = operation.entityLocalId,
                operationId = operation.operationId,
                conflictType = type,
                localState = operation.normalizedTargetState,
                remoteState = null,
                serverVersion = serverVersion,
                resolutionStatus = ConflictResolutionStatus.UNRESOLVED,
                createdAt = now,
                updatedAt = now,
            ),
        )
        check(
            database.syncOperations().update(
                operation.copy(
                    status = SyncOperationStatus.BLOCKED_CONFLICT,
                    nextAttemptAt = null,
                    safeErrorCategory = type.name,
                ),
            ) == 1,
        ) { "CONFLICT_OUTBOX_STATE_FAILED" }
        observer.afterWrite()
    }

    private fun requireCurrent(evidence: CompleteSnapshotEvidence) {
        val current = requireNotNull(currentAuthentication()) { "AUTHENTICATED_IDENTITY_UNAVAILABLE" }
        check(current.matches(evidence.request)) { "SNAPSHOT_AUTHENTICATION_CHANGED" }
        check(evidence.component === component && component.ownerMatches(current.canonicalUserId)) {
            "SNAPSHOT_COMPONENT_CHANGED"
        }
        check(evidence.handle.isActive() && component.databaseHandle() === evidence.handle) {
            "SNAPSHOT_DATABASE_CHANGED"
        }
    }

    override fun toString(): String = "SnapshotMerger(redacted)"
}

private fun ValidatedTransactionSnapshotItem.toEntity(
    localId: UUID = clientTransactionId,
) = TransactionEntity(
    localId = localId,
    remoteId = remoteId,
    clientTransactionId = clientTransactionId,
    amountCents = amountCents,
    categoryCode = categoryCode,
    type = categoryType,
    remark = remark,
    merchant = merchant,
    occurredAt = occurredAt.toEpochDay(),
    createdAt = createdAt.toEpochMilli(),
    serverVersion = version,
    lastMutationId = lastMutationId,
    syncState = UserSyncState.SYNCED,
)

private fun TransactionEntity.sameContent(remote: ValidatedTransactionSnapshotItem): Boolean =
    remoteId == remote.remoteId &&
        clientTransactionId == remote.clientTransactionId &&
        amountCents == remote.amountCents &&
        categoryCode == remote.categoryCode &&
        type == remote.categoryType &&
        remark == remote.remark &&
        merchant == remote.merchant &&
        occurredAt == remote.occurredAt.toEpochDay() &&
        createdAt == remote.createdAt.toEpochMilli() &&
        lastMutationId == remote.lastMutationId

private fun ValidatedBudgetSnapshotItem.toEntity(bookKey: String) = BudgetEntity(
    bookKey = bookKey,
    categoryCode = categoryCode,
    limitCents = limitCents,
    spentCents = spentCents,
    serverVersion = version,
    lastMutationId = lastMutationId,
    syncState = UserSyncState.SYNCED,
)

private fun BudgetEntity.sameVersionedContent(remote: ValidatedBudgetSnapshotItem): Boolean =
    categoryCode == remote.categoryCode &&
        limitCents == remote.limitCents &&
        lastMutationId == remote.lastMutationId
