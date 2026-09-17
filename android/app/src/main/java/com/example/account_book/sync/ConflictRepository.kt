package com.example.account_book.sync

import androidx.room.withTransaction
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

internal enum class ConflictResolutionAction { KEEP_LOCAL_AND_RETRY, ACCEPT_SERVER, DEFER }

internal sealed interface ConflictResolutionResult {
    data object Completed : ConflictResolutionResult
    data object Deferred : ConflictResolutionResult
    data object Offline : ConflictResolutionResult
    data object ServerRecordUnavailable : ConflictResolutionResult
    data object ReauthenticationRequired : ConflictResolutionResult
    data object Failed : ConflictResolutionResult
}

internal class ConflictListItem(
    val conflictId: UUID,
    val entityType: SyncEntityType,
    val localSummary: String,
    val createdAt: Long,
) { override fun toString(): String = "ConflictListItem(redacted)" }

internal class PersistentFailureListItem(
    val operationId: UUID,
    val entityLocalId: String,
    val bookKey: String,
    val entityType: SyncEntityType,
    val retryable: Boolean,
) { override fun toString(): String = "PersistentFailureListItem(redacted)" }

internal fun interface ConflictResolutionObserver {
    fun beforeCommit()
    companion object { val NONE = ConflictResolutionObserver { } }
}

internal class ConflictRepository(
    private val dispatcher: OutboxDispatcher,
    private val uuidFactory: () -> UUID = UUID::randomUUID,
    private val clock: () -> Long = System::currentTimeMillis,
    private val component: UserSessionComponent? = null,
    private val businessApi: BusinessApi? = null,
    private val validator: CompleteSnapshotValidator = CompleteSnapshotValidator(),
    private val currentAuthentication: () -> PullAuthenticationState? = { null },
    private val isOnline: () -> Boolean = { true },
    private val observer: ConflictResolutionObserver = ConflictResolutionObserver.NONE,
) {
    private val resolutionMutex = Mutex()

    suspend fun persistVersionConflict(operation: SyncOperationEntity) {
        dispatcher.transactionForFrozen(operation) { database, current ->
            check(database.conflicts().findByOperationId(current.operationId) == null) { "CONFLICT_ALREADY_PERSISTED" }
            val now = clock()
            require(now >= 0L) { "INVALID_CONFLICT_TIME" }
            database.conflicts().insert(
                ConflictEntity(
                    conflictId = uuidFactory(), bookKey = current.bookKey, entityType = current.entityType,
                    entityLocalId = current.entityLocalId, operationId = current.operationId,
                    conflictType = ConflictType.VERSION_CONFLICT, localState = current.normalizedTargetState,
                    remoteState = null, serverVersion = null, resolutionStatus = ConflictResolutionStatus.UNRESOLVED,
                    createdAt = now, updatedAt = now,
                ),
            )
            check(database.syncOperations().recordTerminalFailure(
                current.operationId, SyncOperationStatus.BLOCKED_CONFLICT, "VERSION_CONFLICT",
            ) == 1) { "CONFLICT_OUTBOX_RACE" }
        }
    }

    suspend fun listUnresolved(): List<ConflictListItem> = withCurrentDatabase { database ->
        database.conflicts().findByBook(UserDatabaseSchema.PERSONAL_BOOK_KEY)
            .filter { it.resolutionStatus == ConflictResolutionStatus.UNRESOLVED }
            .map { conflict ->
                ConflictListItem(
                    conflict.conflictId,
                    conflict.entityType,
                    localSummary(database, conflict),
                    conflict.createdAt,
                )
            }
    }

    private suspend fun localSummary(database: UserDatabase, conflict: ConflictEntity): String {
        return when (conflict.entityType) {
            SyncEntityType.TRANSACTION -> canonicalUuid(conflict.entityLocalId)
                ?.let { database.transactions().findByLocalId(it) }
                ?.let { "账目 · ${LocalDate.ofEpochDay(it.occurredAt)} · ${it.categoryCode}" }
                ?: "账目修改冲突"
            SyncEntityType.BUDGET -> database.syncOperations().findByOperationId(
                conflict.operationId ?: return "预算修改冲突",
            )?.categoryCode?.let { "预算 · $it" } ?: "预算修改冲突"
        }
    }

    suspend fun listPersistentFailures(): List<PersistentFailureListItem> = withCurrentDatabase { database ->
        database.syncOperations().findByBook(UserDatabaseSchema.PERSONAL_BOOK_KEY)
            .filter {
                it.status == SyncOperationStatus.RETRYABLE_FAILURE ||
                    it.status == SyncOperationStatus.PERMANENT_FAILURE
            }
            .map {
                PersistentFailureListItem(
                    operationId = it.operationId,
                    entityLocalId = it.entityLocalId,
                    bookKey = it.bookKey,
                    entityType = it.entityType,
                    retryable = it.status == SyncOperationStatus.RETRYABLE_FAILURE,
                )
            }
    }

    suspend fun resolve(conflictId: UUID, action: ConflictResolutionAction): ConflictResolutionResult {
        if (action == ConflictResolutionAction.DEFER) return ConflictResolutionResult.Deferred
        if (!isOnline()) return ConflictResolutionResult.Offline
        return resolutionMutex.withLock {
            try { resolveLocked(conflictId, action) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: IOException) { ConflictResolutionResult.Failed }
            catch (_: Exception) { ConflictResolutionResult.Failed }
        }
    }

    private suspend fun resolveLocked(conflictId: UUID, action: ConflictResolutionAction): ConflictResolutionResult {
        val component = requireNotNull(component) { "CONFLICT_RESOLUTION_UNAVAILABLE" }
        val api = requireNotNull(businessApi) { "CONFLICT_RESOLUTION_UNAVAILABLE" }
        val authentication = currentAuthentication() ?: return ConflictResolutionResult.ReauthenticationRequired
        val handle = component.databaseHandle()
        check(component.ownerMatches(authentication.canonicalUserId) && handle.userId == authentication.canonicalUserId) {
            "CONFLICT_OWNER_MISMATCH"
        }
        val database = handle.database()
        val captured = capture(database, conflictId) ?: return ConflictResolutionResult.Failed
        val request = SnapshotRequestIdentity(
            authentication.canonicalUserId, authentication.recoveryGeneration,
            captured.conflict.entityType, captured.conflict.bookKey,
        )
        val remote = when (captured.conflict.entityType) {
            SyncEntityType.TRANSACTION -> readTransaction(api, database, request, captured)
            SyncEntityType.BUDGET -> readBudget(api, database, request, captured)
        }
        when (remote) {
            RemoteRead.ReauthenticationRequired -> return ConflictResolutionResult.ReauthenticationRequired
            RemoteRead.Unavailable -> return ConflictResolutionResult.ServerRecordUnavailable
            RemoteRead.Failed -> return ConflictResolutionResult.Failed
            is RemoteRead.Validated -> Unit
        }
        requireCurrent(component, handle, request)
        return database.withTransaction {
            requireCurrent(component, handle, request)
            check(database.conflicts().findById(conflictId) == captured.conflict) { "CONFLICT_CHANGED" }
            check(
                database.syncOperations().findForEntity(
                    captured.operation.entityType,
                    captured.operation.entityLocalId,
                    captured.operation.bookKey,
                ) == captured.operations,
            ) { "CONFLICT_OPERATION_CHANGED" }
            when (captured.conflict.entityType) {
                SyncEntityType.TRANSACTION -> {
                    val localId = canonicalUuid(captured.conflict.entityLocalId)
                        ?: error("INVALID_TRANSACTION_ID")
                    check(database.transactions().findByLocalId(localId) == captured.transaction) {
                        "CONFLICT_ENTITY_CHANGED"
                    }
                }
                SyncEntityType.BUDGET -> {
                    val category = captured.operation.categoryCode ?: error("BUDGET_CATEGORY_REQUIRED")
                    check(database.budgets().find(captured.conflict.bookKey, category) == captured.budget) {
                        "CONFLICT_ENTITY_CHANGED"
                    }
                }
            }
            when (remote) {
                is RemoteRead.ValidatedTransaction -> resolveTransaction(database, captured, remote.item, action)
                is RemoteRead.ValidatedBudget -> resolveBudget(database, captured, remote.item, action)
                else -> error("REMOTE_STATE_REQUIRED")
            }
            observer.beforeCommit()
            requireCurrent(component, handle, request)
            ConflictResolutionResult.Completed
        }
    }

    private suspend fun readTransaction(
        api: BusinessApi, database: UserDatabase, request: SnapshotRequestIdentity, captured: CapturedConflict,
    ): RemoteRead {
        val local = captured.transaction ?: return RemoteRead.Failed
        val remoteId = local.remoteId ?: return RemoteRead.Unavailable
        val response = api.getTransaction(remoteId)
        if (response.code() == 401) { response.errorBody()?.close(); return RemoteRead.ReauthenticationRequired }
        if (response.code() == 404) { response.errorBody()?.close(); return RemoteRead.Unavailable }
        if (!response.isSuccessful) { response.errorBody()?.close(); return RemoteRead.Failed }
        val body = response.body() ?: return RemoteRead.Failed
        val categories = database.categories().findAll().associate { it.code to it.type }
        val item = validator.validateTransactions(listOf(body), request, categories).items.single()
        if (item.remoteId != remoteId || item.clientTransactionId != local.clientTransactionId) return RemoteRead.Failed
        return RemoteRead.ValidatedTransaction(item)
    }

    private suspend fun readBudget(
        api: BusinessApi, database: UserDatabase, request: SnapshotRequestIdentity, captured: CapturedConflict,
    ): RemoteRead {
        val local = captured.budget ?: return RemoteRead.Failed
        val response = api.getBudgets()
        if (response.code() == 401) { response.errorBody()?.close(); return RemoteRead.ReauthenticationRequired }
        if (response.code() == 404) { response.errorBody()?.close(); return RemoteRead.Unavailable }
        if (!response.isSuccessful) { response.errorBody()?.close(); return RemoteRead.Failed }
        val body = response.body() ?: return RemoteRead.Failed
        val categoryCodes = database.categories().findAll().mapTo(linkedSetOf()) { it.code }
        val validated = validator.validateBudgets(body, request, categoryCodes)
        val item = validated.items.singleOrNull { it.categoryCode == local.categoryCode } ?: return RemoteRead.Unavailable
        return RemoteRead.ValidatedBudget(item)
    }

    private suspend fun capture(database: UserDatabase, conflictId: UUID): CapturedConflict? {
        val conflict = database.conflicts().findById(conflictId) ?: return null
        if (conflict.resolutionStatus != ConflictResolutionStatus.UNRESOLVED ||
            conflict.bookKey != UserDatabaseSchema.PERSONAL_BOOK_KEY) return null
        val operation = conflict.operationId?.let { database.syncOperations().findByOperationId(it) } ?: return null
        if (operation.entityType != conflict.entityType || operation.entityLocalId != conflict.entityLocalId ||
            operation.bookKey != conflict.bookKey) return null
        val operations = database.syncOperations().findForEntity(
            conflict.entityType,
            conflict.entityLocalId,
            conflict.bookKey,
        )
        if (!isSupportedConflictQueue(operation, operations)) return null
        return when (conflict.entityType) {
            SyncEntityType.TRANSACTION -> {
                val localId = canonicalUuid(conflict.entityLocalId) ?: return null
                val transaction = database.transactions().findByLocalId(localId) ?: return null
                if (operation.knownRemoteId != transaction.remoteId) return null
                if (!matchesLatestIntent(transaction, operations.last())) return null
                CapturedConflict(conflict, operation, operations, transaction, null)
            }
            SyncEntityType.BUDGET -> {
                val category = operation.categoryCode ?: return null
                val budget = database.budgets().find(conflict.bookKey, category) ?: return null
                if (operation.knownRemoteId != null || category != budget.categoryCode) return null
                if (!matchesLatestIntent(budget, operations.last())) return null
                CapturedConflict(conflict, operation, operations, null, budget)
            }
        }
    }

    private fun isSupportedConflictQueue(
        conflictOperation: SyncOperationEntity,
        operations: List<SyncOperationEntity>,
    ): Boolean {
        if (operations.size !in 1..2 || operations.firstOrNull() != conflictOperation) return false
        if (
            conflictOperation.sequence <= 0L ||
            conflictOperation.attemptState !in setOf(
                SyncAttemptState.NEVER_ATTEMPTED,
                SyncAttemptState.MAY_HAVE_BEEN_SENT,
            ) ||
            conflictOperation.status != SyncOperationStatus.BLOCKED_CONFLICT ||
            conflictOperation.operationType !in setOf(SyncOperationType.UPDATE, SyncOperationType.DELETE) ||
            conflictOperation.expectedVersion <= 0L
        ) return false
        if (operations.size == 1) return true
        val successor = operations.last()
        return conflictOperation.operationType == SyncOperationType.UPDATE &&
            successor.entityType == conflictOperation.entityType &&
            successor.entityLocalId == conflictOperation.entityLocalId &&
            successor.bookKey == conflictOperation.bookKey &&
            successor.sequence > conflictOperation.sequence &&
            successor.attemptState == SyncAttemptState.NEVER_ATTEMPTED &&
            successor.status == SyncOperationStatus.PENDING &&
            successor.operationType in setOf(SyncOperationType.UPDATE, SyncOperationType.DELETE) &&
            successor.expectedVersion == conflictOperation.expectedVersion
    }

    private fun matchesLatestIntent(
        entity: TransactionEntity,
        operation: SyncOperationEntity,
    ): Boolean {
        if (
            operation.entityType != SyncEntityType.TRANSACTION ||
            operation.entityLocalId != entity.localId.toString() ||
            operation.bookKey != entity.bookKey ||
            operation.knownRemoteId != entity.remoteId ||
            operation.expectedVersion != entity.serverVersion ||
            operation.mutationId != entity.lastMutationId
        ) return false
        return when (operation.operationType) {
            SyncOperationType.UPDATE -> runCatching {
                val target = TransactionTarget.parse(operation.normalizedTargetState)
                target.bookKey == entity.bookKey &&
                    target.amountCents == entity.amountCents &&
                    target.categoryCode == entity.categoryCode &&
                    target.type == entity.type &&
                    target.remark == entity.remark &&
                    target.merchant == entity.merchant &&
                    target.date.toEpochDay() == entity.occurredAt &&
                    entity.syncState in setOf(UserSyncState.CONFLICT, UserSyncState.PENDING_UPDATE)
            }.getOrDefault(false)
            SyncOperationType.DELETE ->
                operation.deleteWasConfirmedSynced &&
                    operation.deleteRemoteIdEvidence == entity.remoteId &&
                    operation.normalizedTargetState == NormalizedTransactionTarget.delete(entity, confirmedSynced = true) &&
                    entity.syncState in setOf(UserSyncState.CONFLICT, UserSyncState.PENDING_DELETE)
            SyncOperationType.CREATE -> false
        }
    }

    private fun matchesLatestIntent(entity: BudgetEntity, operation: SyncOperationEntity): Boolean {
        if (
            operation.entityType != SyncEntityType.BUDGET ||
            operation.entityLocalId != "${entity.bookKey}|${entity.categoryCode}" ||
            operation.bookKey != entity.bookKey ||
            operation.categoryCode != entity.categoryCode ||
            operation.knownRemoteId != null ||
            operation.expectedVersion != entity.serverVersion ||
            operation.mutationId != entity.lastMutationId
        ) return false
        return when (operation.operationType) {
            SyncOperationType.UPDATE ->
                operation.normalizedTargetState == NormalizedBudgetTarget.state(
                    entity.bookKey,
                    entity.categoryCode,
                    entity.limitCents,
                ) && entity.syncState in setOf(UserSyncState.CONFLICT, UserSyncState.PENDING_UPDATE)
            SyncOperationType.DELETE ->
                operation.deleteWasConfirmedSynced &&
                    operation.deleteRemoteIdEvidence == null &&
                    operation.normalizedTargetState == NormalizedBudgetTarget.delete(
                        entity.bookKey,
                        entity.categoryCode,
                        confirmed = true,
                    ) && entity.syncState in setOf(UserSyncState.CONFLICT, UserSyncState.PENDING_DELETE)
            SyncOperationType.CREATE -> false
        }
    }

    private suspend fun resolveTransaction(
        database: UserDatabase, captured: CapturedConflict,
        remote: ValidatedTransactionSnapshotItem, action: ConflictResolutionAction,
    ) {
        val local = requireNotNull(captured.transaction) { "LOCAL_TRANSACTION_MISSING" }
        when (action) {
            ConflictResolutionAction.KEEP_LOCAL_AND_RETRY -> {
                val retry = replaceOperation(
                    database,
                    captured,
                    expectedVersion = remote.version,
                    remoteId = remote.remoteId,
                )
                val state = if (retry.operationType == SyncOperationType.DELETE) UserSyncState.PENDING_DELETE
                    else UserSyncState.PENDING_UPDATE
                check(database.transactions().update(local.copy(
                    remoteId = remote.remoteId,
                    serverVersion = remote.version,
                    lastMutationId = retry.mutationId,
                    syncState = state,
                )) == 1) { "TRANSACTION_CONFLICT_RETRY_FAILED" }
            }
            ConflictResolutionAction.ACCEPT_SERVER -> {
                removeConflictAndOperations(database, captured)
                check(database.transactions().update(local.copy(
                    remoteId = remote.remoteId, clientTransactionId = remote.clientTransactionId,
                    amountCents = remote.amountCents, categoryCode = remote.categoryCode, type = remote.categoryType,
                    remark = remote.remark, merchant = remote.merchant, occurredAt = remote.occurredAt.toEpochDay(),
                    createdAt = remote.createdAt.toEpochMilli(), serverVersion = remote.version,
                    lastMutationId = remote.lastMutationId, syncState = UserSyncState.SYNCED,
                )) == 1) { "TRANSACTION_CONFLICT_ACCEPT_FAILED" }
            }
            ConflictResolutionAction.DEFER -> error("DEFER_MUST_NOT_ENTER_TRANSACTION")
        }
    }

    private suspend fun resolveBudget(
        database: UserDatabase, captured: CapturedConflict,
        remote: ValidatedBudgetSnapshotItem, action: ConflictResolutionAction,
    ) {
        val local = requireNotNull(captured.budget) { "LOCAL_BUDGET_MISSING" }
        when (action) {
            ConflictResolutionAction.KEEP_LOCAL_AND_RETRY -> {
                val retry = replaceOperation(database, captured, expectedVersion = remote.version, remoteId = null)
                val state = if (retry.operationType == SyncOperationType.DELETE) UserSyncState.PENDING_DELETE
                    else UserSyncState.PENDING_UPDATE
                check(database.budgets().update(local.copy(
                    serverVersion = remote.version,
                    lastMutationId = retry.mutationId,
                    syncState = state,
                )) == 1) {
                    "BUDGET_CONFLICT_RETRY_FAILED"
                }
            }
            ConflictResolutionAction.ACCEPT_SERVER -> {
                removeConflictAndOperations(database, captured)
                check(database.budgets().update(local.copy(
                    limitCents = remote.limitCents, spentCents = remote.spentCents,
                    serverVersion = remote.version, lastMutationId = remote.lastMutationId,
                    syncState = UserSyncState.SYNCED,
                )) == 1) { "BUDGET_CONFLICT_ACCEPT_FAILED" }
            }
            ConflictResolutionAction.DEFER -> error("DEFER_MUST_NOT_ENTER_TRANSACTION")
        }
    }

    private suspend fun replaceOperation(
        database: UserDatabase,
        captured: CapturedConflict,
        expectedVersion: Long,
        remoteId: Long?,
    ): SyncOperationEntity {
        val latest = captured.operations.last()
        removeConflictAndOperations(database, captured)
        val operationId = uuidFactory()
        val mutationId = uuidFactory()
        val retiredIds = captured.operations.flatMapTo(linkedSetOf()) {
            listOf(it.operationId, it.mutationId)
        }
        check(
            operationId != mutationId &&
                operationId !in retiredIds &&
                mutationId !in retiredIds,
        ) { "CONFLICT_ID_REUSE" }
        val next = latest.copy(
            sequence = 0,
            operationId = operationId,
            mutationId = mutationId,
            expectedVersion = expectedVersion,
            knownRemoteId = remoteId,
            attemptState = SyncAttemptState.NEVER_ATTEMPTED, status = SyncOperationStatus.PENDING,
            retryCount = 0, nextAttemptAt = null, lastErrorCategory = null, safeErrorCategory = null,
        ).prepareDeleteRetry(captured, remoteId)
        check(database.syncOperations().insert(next) > 0L) { "CONFLICT_RETRY_OUTBOX_FAILED" }
        return next
    }

    private fun SyncOperationEntity.prepareDeleteRetry(
        captured: CapturedConflict,
        remoteId: Long?,
    ): SyncOperationEntity {
        if (operationType != SyncOperationType.DELETE) {
            return when (entityType) {
                SyncEntityType.TRANSACTION -> copy(
                    categoryCode = requireNotNull(captured.transaction) { "LOCAL_TRANSACTION_MISSING" }.categoryCode,
                    deleteWasConfirmedSynced = false,
                    deleteRemoteIdEvidence = null,
                )
                SyncEntityType.BUDGET -> copy(
                    categoryCode = requireNotNull(captured.budget) { "LOCAL_BUDGET_MISSING" }.categoryCode,
                    deleteWasConfirmedSynced = false,
                    deleteRemoteIdEvidence = null,
                )
            }
        }
        return when (entityType) {
            SyncEntityType.TRANSACTION -> {
                val local = requireNotNull(captured.transaction) { "LOCAL_TRANSACTION_MISSING" }
                val confirmedRemoteId = requireNotNull(remoteId) { "TRANSACTION_REMOTE_ID_REQUIRED" }
                copy(
                    knownRemoteId = confirmedRemoteId,
                    categoryCode = local.categoryCode,
                    normalizedTargetState = NormalizedTransactionTarget.delete(
                        local.copy(remoteId = confirmedRemoteId, serverVersion = expectedVersion),
                        confirmedSynced = true,
                    ),
                    deleteWasConfirmedSynced = true,
                    deleteRemoteIdEvidence = confirmedRemoteId,
                )
            }
            SyncEntityType.BUDGET -> {
                val local = requireNotNull(captured.budget) { "LOCAL_BUDGET_MISSING" }
                check(remoteId == null) { "BUDGET_REMOTE_ID_FORBIDDEN" }
                copy(
                    knownRemoteId = null,
                    categoryCode = local.categoryCode,
                    normalizedTargetState = NormalizedBudgetTarget.delete(
                        local.bookKey,
                        local.categoryCode,
                        confirmed = true,
                    ),
                    deleteWasConfirmedSynced = true,
                    deleteRemoteIdEvidence = null,
                )
            }
        }
    }

    private suspend fun removeConflictAndOperations(database: UserDatabase, captured: CapturedConflict) {
        check(database.conflicts().deleteById(captured.conflict.conflictId) == 1) { "CONFLICT_DELETE_RACE" }
        captured.operations.forEach { operation ->
            check(database.syncOperations().deleteByOperationId(operation.operationId) == 1) {
                "CONFLICT_OUTBOX_DELETE_RACE"
            }
        }
    }

    private fun requireCurrent(component: UserSessionComponent, handle: UserDatabaseHandle, request: SnapshotRequestIdentity) {
        val current = requireNotNull(currentAuthentication()) { "AUTHENTICATED_IDENTITY_UNAVAILABLE" }
        check(current.matches(request) && component.ownerMatches(current.canonicalUserId)) { "AUTHENTICATED_IDENTITY_CHANGED" }
        check(handle.isActive() && handle.userId == current.canonicalUserId && component.databaseHandle() === handle) {
            "USER_SESSION_CHANGED"
        }
    }

    private suspend fun <T> withCurrentDatabase(block: suspend (UserDatabase) -> T): T {
        val component = requireNotNull(component) { "CONFLICT_RESOLUTION_UNAVAILABLE" }
        val handle = component.databaseHandle()
        val result = block(handle.database())
        check(handle.isActive() && component.databaseHandle() === handle) { "USER_SESSION_CHANGED" }
        return result
    }

    override fun toString(): String = "ConflictRepository(redacted)"

    private class CapturedConflict(
        val conflict: ConflictEntity,
        val operation: SyncOperationEntity,
        val operations: List<SyncOperationEntity>,
        val transaction: TransactionEntity?, val budget: BudgetEntity?,
    ) { override fun toString(): String = "CapturedConflict(redacted)" }

    private sealed interface RemoteRead {
        data object ReauthenticationRequired : RemoteRead
        data object Unavailable : RemoteRead
        data object Failed : RemoteRead
        sealed interface Validated : RemoteRead
        class ValidatedTransaction(val item: ValidatedTransactionSnapshotItem) : Validated
        class ValidatedBudget(val item: ValidatedBudgetSnapshotItem) : Validated
    }

    private fun canonicalUuid(value: String): UUID? = try {
        UUID.fromString(value).takeIf { it.toString() == value }
    } catch (_: Exception) { null }
}
