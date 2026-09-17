package com.example.account_book.sync

import androidx.room.withTransaction
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import java.util.UUID

internal class OutboxDispatcher(
    private val component: UserSessionComponent,
    private val retryPolicy: RetryPolicy,
) {
    // Called only at the start of a serialized Push cycle, when no request is in flight.
    suspend fun recoverInterruptedAttempts(nowMillis: Long) = withCurrentDatabase { database ->
        database.withTransaction {
            normalizeLegacyCreateChains(database)
            database.syncOperations().findAllBySequence().filter {
                it.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT && it.status == SyncOperationStatus.PENDING
            }.forEach { operation ->
                check(database.syncOperations().update(operation.copy(
                    status = SyncOperationStatus.RETRYABLE_FAILURE,
                    nextAttemptAt = nowMillis,
                    safeErrorCategory = "INTERRUPTED_ATTEMPT",
                )) == 1) { "OUTBOX_RECOVERY_RACE" }
            }
        }
    }

    private suspend fun normalizeLegacyCreateChains(database: UserDatabase) {
        val allOperations = database.syncOperations().findAllBySequence()
        rejectMisidentifiedLegacyDeletes(database, allOperations)
        val chains = allOperations
            .groupBy { EntityKey(it.entityType.name, it.entityLocalId, it.bookKey) }
            .values
            .filter { it.size >= 3 }
            .map { requireLegacyCreateChain(database, it) }
        chains.forEach { chain ->
            check(database.syncOperations().deleteByOperationId(chain.update.operationId) == 1) {
                LEGACY_CREATE_CHAIN_INVALID
            }
            check(
                database.syncOperations().findForEntity(
                    chain.create.entityType,
                    chain.create.entityLocalId,
                    chain.create.bookKey,
                ) == listOf(chain.create, chain.delete),
            ) { LEGACY_CREATE_CHAIN_INVALID }
        }
    }

    private suspend fun rejectMisidentifiedLegacyDeletes(
        database: UserDatabase,
        operations: List<SyncOperationEntity>,
    ) {
        val operationsByMutation = operations.groupBy { it.mutationId }
        database.transactions().findByBook(UserDatabaseSchema.PERSONAL_BOOK_KEY)
            .filter {
                it.syncState == UserSyncState.PENDING_DELETE &&
                    it.remoteId == null &&
                    it.serverVersion == 0L &&
                    it.lastMutationId != null
            }
            .forEach { entity ->
                val entityOperations = operations.filter {
                    it.entityType == SyncEntityType.TRANSACTION &&
                        it.entityLocalId == entity.localId.toString() &&
                        it.bookKey == entity.bookKey
                }
                if (
                    entityOperations.size == 2 &&
                    entityOperations[0].operationType == SyncOperationType.CREATE &&
                    entityOperations[0].attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                    entityOperations[1].operationType == SyncOperationType.UPDATE &&
                    entityOperations[1].attemptState == SyncAttemptState.NEVER_ATTEMPTED
                ) {
                    val latest = operationsByMutation[entity.lastMutationId].orEmpty()
                    legacyCheck(
                        latest.size == 1 &&
                            latest.single().operationType == SyncOperationType.DELETE &&
                            latest.single() in entityOperations,
                    )
                }
            }
    }

    private suspend fun requireLegacyCreateChain(
        database: UserDatabase,
        operations: List<SyncOperationEntity>,
    ): LegacyCreateChain {
        legacyCheck(operations.size == 3)
        val create = operations[0]
        val update = operations[1]
        val delete = operations[2]
        legacyCheck(
            operations.all {
                it.entityType == SyncEntityType.TRANSACTION &&
                    it.entityType == create.entityType &&
                    it.entityLocalId == create.entityLocalId &&
                    it.bookKey == create.bookKey &&
                    it.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY &&
                    it.sequence > 0L
            } &&
                create.sequence < update.sequence &&
                update.sequence < delete.sequence &&
                operations.map { it.operationId }.distinct().size == 3 &&
                operations.map { it.mutationId }.distinct().size == 3,
        )
        legacyCheck(
            create.operationType == SyncOperationType.CREATE &&
                create.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT &&
                (
                    create.status == SyncOperationStatus.PENDING && create.nextAttemptAt == null ||
                        create.status == SyncOperationStatus.RETRYABLE_FAILURE && create.nextAttemptAt != null
                    ) &&
                create.expectedVersion == 0L &&
                create.knownRemoteId == null &&
                !create.deleteWasConfirmedSynced &&
                create.deleteRemoteIdEvidence == null,
        )
        legacyCheck(update.isUnsentLegacyOperation(SyncOperationType.UPDATE))
        legacyCheck(delete.isUnsentLegacyOperation(SyncOperationType.DELETE))
        val localId = legacyValue {
            UUID.fromString(create.entityLocalId).also {
                require(it.toString() == create.entityLocalId) { LEGACY_CREATE_CHAIN_INVALID }
            }
        }
        val entity = database.transactions().findByLocalId(localId)
        legacyCheck(entity != null)
        val current = requireNotNull(entity)
        legacyCheck(
            current.bookKey == create.bookKey &&
                current.remoteId == null &&
                current.createdAt == null &&
                current.serverVersion == 0L &&
                current.syncState == UserSyncState.PENDING_DELETE &&
                current.lastMutationId == delete.mutationId &&
                delete.categoryCode == current.categoryCode,
        )
        val createTarget = legacyValue { TransactionTarget.parse(create.normalizedTargetState) }
        val updateTarget = legacyValue { TransactionTarget.parse(update.normalizedTargetState) }
        legacyCheck(createTarget.bookKey == current.bookKey)
        legacyCheck(updateTarget.matches(current))
        legacyValue { DeleteTarget.parseTransaction(delete.normalizedTargetState, delete, remoteId = null) }
        legacyCheck(
            delete.normalizedTargetState == NormalizedTransactionTarget.delete(
                current,
                confirmedSynced = false,
            ),
        )
        val chainOperationIds = operations.mapTo(linkedSetOf()) { it.operationId }
        legacyCheck(
            database.conflicts().findByBook(create.bookKey).none {
                it.resolutionStatus == ConflictResolutionStatus.UNRESOLVED &&
                    (
                        it.entityType == create.entityType &&
                            it.entityLocalId == create.entityLocalId ||
                            it.operationId in chainOperationIds
                        )
            },
        )
        return LegacyCreateChain(create, update, delete)
    }

    private fun SyncOperationEntity.isUnsentLegacyOperation(type: SyncOperationType): Boolean =
        operationType == type &&
            attemptState == SyncAttemptState.NEVER_ATTEMPTED &&
            status == SyncOperationStatus.PENDING &&
            expectedVersion == 0L &&
            knownRemoteId == null &&
            retryCount == 0 &&
            nextAttemptAt == null &&
            lastErrorCategory == null &&
            safeErrorCategory == null &&
            !deleteWasConfirmedSynced &&
            deleteRemoteIdEvidence == null

    private fun TransactionTarget.matches(entity: TransactionEntity): Boolean =
        bookKey == entity.bookKey &&
            amountCents == entity.amountCents &&
            categoryCode == entity.categoryCode &&
            type == entity.type &&
            remark == entity.remark &&
            merchant == entity.merchant &&
            date.toEpochDay() == entity.occurredAt

    private fun legacyCheck(condition: Boolean) {
        if (!condition) throw IllegalStateException(LEGACY_CREATE_CHAIN_INVALID)
    }

    private fun <T> legacyValue(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        throw IllegalStateException(LEGACY_CREATE_CHAIN_INVALID)
    }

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
        private const val LEGACY_CREATE_CHAIN_INVALID = "LEGACY_CREATE_CHAIN_INVALID"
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

    private class LegacyCreateChain(
        val create: SyncOperationEntity,
        val update: SyncOperationEntity,
        val delete: SyncOperationEntity,
    )
}
