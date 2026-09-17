package com.example.account_book.sync

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.example.account_book.data.user.SyncAttemptState
import retrofit2.Response
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal class PushEngine(
    private val component: UserSessionComponent,
    private val businessApi: BusinessApi,
    private val dispatcher: OutboxDispatcher,
    private val conflicts: ConflictRepository,
    private val authenticatedUserId: () -> String?,
    private val currentAuthentication: (() -> PullAuthenticationState?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val pushMutex = Mutex()

    suspend fun pushAvailable(): PushBatchResult = pushMutex.withLock {
        requireCurrentIdentity()
        dispatcher.recoverInterruptedAttempts(clock())
        pushAvailableLocked()
    }

    private suspend fun pushAvailableLocked(): PushBatchResult {
        var completed = 0
        var conflictCount = 0
        var retryable = 0
        var permanent = 0
        val failureCategories = mutableSetOf<String>()
        while (true) {
            requireCurrentIdentity()
            val operation = dispatcher.freezeNextReady(clock()) ?: break
            when (val result = pushOne(operation)) {
                PushAttemptResult.Completed -> completed += 1
                PushAttemptResult.Conflict -> {
                    conflicts.persistVersionConflict(operation)
                    conflictCount += 1
                }
                is PushAttemptResult.Retryable -> {
                    dispatcher.recordRetryableFailure(operation.operationId, clock(), result.safeCategory)
                    failureCategories += result.safeCategory
                    retryable += 1
                }
                is PushAttemptResult.PermanentFailure -> {
                    dispatcher.recordTerminalFailure(
                        operation.operationId,
                        SyncOperationStatus.PERMANENT_FAILURE,
                        result.safeCategory,
                    )
                    failureCategories += result.safeCategory
                    permanent += 1
                }
            }
        }
        return PushBatchResult(completed, conflictCount, retryable, permanent, failureCategories)
    }

    private suspend fun pushOne(operation: SyncOperationEntity): PushAttemptResult {
        val identity = requireCurrentIdentity()
        val handle = component.databaseHandle()
        val deleteIdentity = if (operation.operationType == SyncOperationType.DELETE) {
            val authentication = requireNotNull(currentAuthentication?.invoke()) {
                "AUTHENTICATED_IDENTITY_UNAVAILABLE"
            }
            check(authentication.canonicalUserId == identity) { "AUTHENTICATED_IDENTITY_MISMATCH" }
            FrozenDeleteRequestIdentity(authentication, component, handle, operation)
        } else {
            null
        }
        val outcome = try {
            when (operation.entityType) {
                SyncEntityType.TRANSACTION -> pushTransaction(operation, handle.database(), deleteIdentity)
                SyncEntityType.BUDGET -> pushBudget(operation, deleteIdentity)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return PushAttemptResult.Retryable("TRANSPORT_FAILURE")
        }
        check(handle.isActive() && component.databaseHandle() === handle) { "USER_SESSION_CHANGED" }
        check(authenticatedUserId() == identity) { "AUTHENTICATED_IDENTITY_CHANGED" }
        return when (outcome) {
            is HttpOutcome.Success -> {
                commitSuccess(operation, outcome.body)
                PushAttemptResult.Completed
            }
            is HttpOutcome.DeleteSucceeded -> {
                if (completeDeleteResponse(operation, outcome.evidence, requireNotFoundProof = false)) {
                    PushAttemptResult.Completed
                } else {
                    PushAttemptResult.PermanentFailure("DELETE_EVIDENCE_REJECTED")
                }
            }
            is HttpOutcome.DeleteNotFound -> {
                if (completeDeleteResponse(operation, outcome.evidence, requireNotFoundProof = true)) {
                    PushAttemptResult.Completed
                } else {
                    PushAttemptResult.PermanentFailure("DELETE_EVIDENCE_REJECTED")
                }
            }
            HttpOutcome.Conflict -> PushAttemptResult.Conflict
            is HttpOutcome.Retryable -> PushAttemptResult.Retryable(outcome.safeCategory)
            is HttpOutcome.Permanent -> PushAttemptResult.PermanentFailure(outcome.safeCategory)
        }
    }

    private suspend fun pushTransaction(
        operation: SyncOperationEntity,
        database: com.example.account_book.data.user.UserDatabase,
        deleteIdentity: FrozenDeleteRequestIdentity?,
    ): HttpOutcome {
        val localId = canonicalUuid(operation.entityLocalId, "INVALID_TRANSACTION_ID")
        val entity = database.transactions().findByLocalId(localId)
            ?: return HttpOutcome.Permanent("LOCAL_ENTITY_MISSING")
        check(entity.bookKey == operation.bookKey && operation.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) {
            "OUTBOX_ENTITY_MISMATCH"
        }
        return when (operation.operationType) {
            SyncOperationType.CREATE -> {
                val target = TransactionTarget.parse(operation.normalizedTargetState)
                call(
                    operation = operation,
                    expectedSuccessCodes = setOf(200, 201),
                    request = {
                        businessApi.createTransaction(
                            CreateTransactionRequestDto(
                                bookKey = target.bookKey,
                                clientTransactionId = entity.clientTransactionId,
                                mutationId = operation.mutationId,
                                amountCents = target.amountCents,
                                categoryCode = target.categoryCode,
                                remark = target.remark,
                                merchant = target.merchant,
                                date = target.date.toString(),
                            ),
                        )
                    },
                ) { response -> validateTransactionResponse(operation, entity.clientTransactionId, target, response.body()) }
            }
            SyncOperationType.UPDATE -> {
                val remoteId = requireNotNull(operation.knownRemoteId) { "REMOTE_ID_REQUIRED" }
                val target = TransactionTarget.parse(operation.normalizedTargetState)
                call(
                    operation = operation,
                    expectedSuccessCodes = setOf(200),
                    request = {
                        businessApi.updateTransaction(
                            remoteId,
                            UpdateTransactionRequestDto(
                                bookKey = target.bookKey,
                                mutationId = operation.mutationId,
                                expectedVersion = operation.expectedVersion,
                                amountCents = target.amountCents,
                                categoryCode = target.categoryCode,
                                remark = target.remark,
                                merchant = target.merchant,
                                date = target.date.toString(),
                            ),
                        )
                    },
                ) { response -> validateTransactionResponse(operation, entity.clientTransactionId, target, response.body()) }
            }
            SyncOperationType.DELETE -> {
                val remoteId = requireNotNull(operation.deleteRemoteIdEvidence ?: operation.knownRemoteId) {
                    "REMOTE_ID_REQUIRED"
                }
                DeleteTarget.parseTransaction(operation.normalizedTargetState, operation, remoteId)
                callDelete(
                    operation = operation,
                    evidence = DirectTransactionDeleteResponseEvidence(
                        requestIdentity = requireNotNull(deleteIdentity),
                        remoteId = remoteId,
                    ),
                    request = {
                        businessApi.deleteTransaction(
                            remoteId,
                            operation.bookKey,
                            operation.mutationId,
                            operation.expectedVersion,
                        )
                    },
                )
            }
        }
    }

    private suspend fun pushBudget(
        operation: SyncOperationEntity,
        deleteIdentity: FrozenDeleteRequestIdentity?,
    ): HttpOutcome {
        check(operation.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
        return when (operation.operationType) {
            SyncOperationType.CREATE, SyncOperationType.UPDATE -> {
                val target = BudgetTarget.parse(operation.normalizedTargetState)
                call(
                    operation = operation,
                    expectedSuccessCodes = setOf(200, 201),
                    request = {
                        businessApi.setBudget(
                            SetBudgetRequestDto(
                                bookKey = target.bookKey,
                                categoryCode = target.categoryCode,
                                limitCents = target.limitCents,
                                mutationId = operation.mutationId,
                                expectedVersion = operation.expectedVersion,
                            ),
                        )
                    },
                ) { response -> validateBudgetResponse(operation, target, response.body()) }
            }
            SyncOperationType.DELETE -> {
                val categoryCode = requireNotNull(operation.categoryCode) { "CATEGORY_CODE_REQUIRED" }
                DeleteTarget.parseBudget(operation.normalizedTargetState, operation, categoryCode)
                callDelete(
                    operation = operation,
                    evidence = DirectBudgetDeleteResponseEvidence(
                        requestIdentity = requireNotNull(deleteIdentity),
                        bookKey = operation.bookKey,
                        categoryCode = categoryCode,
                    ),
                    request = {
                        businessApi.deleteBudget(
                            categoryCode,
                            operation.bookKey,
                            operation.mutationId,
                            operation.expectedVersion,
                        )
                    },
                )
            }
        }
    }

    private suspend fun <T> call(
        operation: SyncOperationEntity,
        expectedSuccessCodes: Set<Int>,
        request: suspend () -> Response<T>,
        validate: (Response<T>) -> Any?,
    ): HttpOutcome {
        val response = request()
        return when {
            response.code() in expectedSuccessCodes -> {
                val validated = validate(response) ?: return HttpOutcome.Permanent("INVALID_SUCCESS_RESPONSE")
                HttpOutcome.Success(validated)
            }
            response.code() == 409 -> {
                response.errorBody()?.close()
                HttpOutcome.Conflict
            }
            response.code() == 429 -> {
                response.errorBody()?.close()
                HttpOutcome.Retryable("RATE_LIMITED")
            }
            response.code() in 500..599 -> {
                response.errorBody()?.close()
                HttpOutcome.Retryable("SERVER_FAILURE")
            }
            else -> {
                response.errorBody()?.close()
                HttpOutcome.Permanent(safeHttpCategory(response.code(), operation.operationType))
            }
        }
    }

    private suspend fun <T> callDelete(
        operation: SyncOperationEntity,
        evidence: DirectDeleteResponseEvidence,
        request: suspend () -> Response<T>,
    ): HttpOutcome {
        val response = request()
        return when {
            response.code() == 200 || response.code() == 204 -> HttpOutcome.DeleteSucceeded(evidence)
            response.code() == 404 -> {
                response.errorBody()?.close()
                HttpOutcome.DeleteNotFound(evidence)
            }
            response.code() == 409 -> {
                response.errorBody()?.close()
                HttpOutcome.Conflict
            }
            response.code() == 429 -> {
                response.errorBody()?.close()
                HttpOutcome.Retryable("RATE_LIMITED")
            }
            response.code() in 500..599 -> {
                response.errorBody()?.close()
                HttpOutcome.Retryable("SERVER_FAILURE")
            }
            else -> {
                response.errorBody()?.close()
                HttpOutcome.Permanent(safeHttpCategory(response.code(), operation.operationType))
            }
        }
    }

    private suspend fun commitSuccess(operation: SyncOperationEntity, body: Any) {
        dispatcher.completeFrozen(operation) { database, current ->
            when (current.entityType) {
                SyncEntityType.TRANSACTION -> when (current.operationType) {
                    SyncOperationType.CREATE, SyncOperationType.UPDATE -> {
                        val response = body as? ValidatedTransaction ?: error("INVALID_TRANSACTION_RESPONSE")
                        val localId = canonicalUuid(current.entityLocalId, "INVALID_TRANSACTION_ID")
                        val entity = requireNotNull(database.transactions().findByLocalId(localId))
                        val successor = advanceUnsentSuccessor(database, current, response.version, response.remoteId)
                        check(entity.bookKey == current.bookKey &&
                            (entity.syncState != UserSyncState.PENDING_DELETE || successor?.operationType == SyncOperationType.DELETE)) {
                            "TRANSACTION_COMPLETION_MISMATCH"
                        }
                        check(
                            database.transactions().update(
                                entity.copy(
                                    remoteId = response.remoteId,
                                    createdAt = response.createdAt,
                                    serverVersion = response.version,
                                    lastMutationId = current.mutationId,
                                    syncState = successor.pendingState(),
                                ),
                            ) == 1,
                        ) { "TRANSACTION_COMPLETION_FAILED" }
                    }
                    SyncOperationType.DELETE -> deleteTransaction(database, current)
                }
                SyncEntityType.BUDGET -> when (current.operationType) {
                    SyncOperationType.CREATE, SyncOperationType.UPDATE -> {
                        val response = body as? ValidatedBudget ?: error("INVALID_BUDGET_RESPONSE")
                        val categoryCode = requireNotNull(current.categoryCode)
                        val entity = requireNotNull(database.budgets().find(current.bookKey, categoryCode))
                        val successor = advanceUnsentSuccessor(database, current, response.version, null)
                        check(entity.syncState != UserSyncState.PENDING_DELETE || successor?.operationType == SyncOperationType.DELETE) {
                            "BUDGET_COMPLETION_MISMATCH"
                        }
                        check(
                            database.budgets().update(
                                entity.copy(
                                    spentCents = response.spentCents,
                                    serverVersion = response.version,
                                    lastMutationId = current.mutationId,
                                    syncState = successor.pendingState(),
                                ),
                            ) == 1,
                        ) { "BUDGET_COMPLETION_FAILED" }
                    }
                    SyncOperationType.DELETE -> deleteBudget(database, current)
                }
            }
        }
    }

    private suspend fun advanceUnsentSuccessor(
        database: com.example.account_book.data.user.UserDatabase,
        current: SyncOperationEntity,
        confirmedVersion: Long,
        remoteId: Long?,
    ): SyncOperationEntity? {
        val pending = database.syncOperations().findForEntity(current.entityType, current.entityLocalId, current.bookKey)
        check(pending.firstOrNull()?.operationId == current.operationId) { "OUTBOX_COMPLETION_ORDER" }
        check(pending.size in 1..2) { "OUTBOX_SUCCESSOR_MISMATCH" }
        val successor = pending.drop(1).firstOrNull() ?: return null
        check(
            current.operationType in setOf(SyncOperationType.CREATE, SyncOperationType.UPDATE) &&
                successor.sequence > current.sequence &&
                successor.attemptState == SyncAttemptState.NEVER_ATTEMPTED &&
                successor.status == SyncOperationStatus.PENDING &&
                successor.expectedVersion == current.expectedVersion &&
                successor.operationType in setOf(SyncOperationType.UPDATE, SyncOperationType.DELETE),
        ) { "OUTBOX_SUCCESSOR_MISMATCH" }
        // Advance only an unsent local successor using this exact predecessor's acknowledgement.
        // Never adopt a version from an unrelated Pull or alter a previously sent request.
        val advanced = when {
            current.operationType == SyncOperationType.CREATE &&
                successor.operationType == SyncOperationType.DELETE &&
                current.entityType == SyncEntityType.TRANSACTION -> {
                val confirmedRemoteId = requireNotNull(remoteId) { "TRANSACTION_REMOTE_ID_REQUIRED" }
                val localId = canonicalUuid(current.entityLocalId, "INVALID_TRANSACTION_ID")
                val entity = requireNotNull(database.transactions().findByLocalId(localId))
                check(entity.syncState == UserSyncState.PENDING_DELETE) { "OUTBOX_SUCCESSOR_MISMATCH" }
                successor.copy(
                    expectedVersion = confirmedVersion,
                    knownRemoteId = confirmedRemoteId,
                    normalizedTargetState = NormalizedTransactionTarget.delete(
                        entity.copy(remoteId = confirmedRemoteId, serverVersion = confirmedVersion),
                        confirmedSynced = true,
                    ),
                    deleteWasConfirmedSynced = true,
                    deleteRemoteIdEvidence = confirmedRemoteId,
                )
            }
            current.operationType == SyncOperationType.CREATE &&
                successor.operationType == SyncOperationType.DELETE &&
                current.entityType == SyncEntityType.BUDGET -> {
                val categoryCode = requireNotNull(successor.categoryCode) { "BUDGET_CATEGORY_REQUIRED" }
                successor.copy(
                    expectedVersion = confirmedVersion,
                    knownRemoteId = null,
                    normalizedTargetState = NormalizedBudgetTarget.delete(
                        successor.bookKey,
                        categoryCode,
                        confirmed = true,
                    ),
                    deleteWasConfirmedSynced = true,
                    deleteRemoteIdEvidence = null,
                )
            }
            else -> successor.copy(expectedVersion = confirmedVersion, knownRemoteId = remoteId)
        }
        when {
            advanced.operationType == SyncOperationType.DELETE && advanced.entityType == SyncEntityType.TRANSACTION -> {
                val confirmedRemoteId = requireNotNull(advanced.deleteRemoteIdEvidence ?: advanced.knownRemoteId) {
                    "TRANSACTION_REMOTE_ID_REQUIRED"
                }
                DeleteTarget.parseTransaction(advanced.normalizedTargetState, advanced, confirmedRemoteId)
            }
            advanced.operationType == SyncOperationType.DELETE && advanced.entityType == SyncEntityType.BUDGET ->
                DeleteTarget.parseBudget(
                    advanced.normalizedTargetState,
                    advanced,
                    requireNotNull(advanced.categoryCode) { "BUDGET_CATEGORY_REQUIRED" },
                )
        }
        check(database.syncOperations().update(advanced) == 1) { "OUTBOX_SUCCESSOR_UPDATE_FAILED" }
        return advanced
    }

    private fun SyncOperationEntity?.pendingState(): UserSyncState = when (this?.operationType) {
        null -> UserSyncState.SYNCED
        SyncOperationType.UPDATE -> UserSyncState.PENDING_UPDATE
        SyncOperationType.DELETE -> UserSyncState.PENDING_DELETE
        SyncOperationType.CREATE -> error("OUTBOX_SUCCESSOR_MISMATCH")
    }

    private suspend fun completeDeleteResponse(
        operation: SyncOperationEntity,
        evidence: DirectDeleteResponseEvidence,
        requireNotFoundProof: Boolean,
    ): Boolean {
        return try {
            dispatcher.completeFrozen(operation) { database, current ->
                val currentState = currentAuthentication?.invoke() ?: throw RejectedDeleteEvidence
                val currentHandle = try {
                    component.databaseHandle()
                } catch (_: Exception) {
                    throw RejectedDeleteEvidence
                }
                rejectDeleteUnless(
                    evidence.requestIdentity.matches(currentState, component, currentHandle, current),
                )
                when (evidence) {
                    is DirectTransactionDeleteResponseEvidence -> {
                        rejectDeleteUnless(current.entityType == SyncEntityType.TRANSACTION)
                        if (requireNotFoundProof) {
                            rejectDeleteUnless(
                                current.deleteWasConfirmedSynced &&
                                    current.knownRemoteId == evidence.remoteId &&
                                    current.deleteRemoteIdEvidence == evidence.remoteId,
                            )
                        }
                        val localId = canonicalUuid(current.entityLocalId, "INVALID_TRANSACTION_ID")
                        val entity = database.transactions().findByLocalId(localId) ?: throw RejectedDeleteEvidence
                        rejectDeleteUnless(
                            entity.remoteId == evidence.remoteId && entity.syncState == UserSyncState.PENDING_DELETE &&
                                (!requireNotFoundProof || entity.serverVersion > 0L),
                        )
                        check(database.transactions().deleteByLocalId(localId) == 1) {
                            "TRANSACTION_DELETE_COMPLETION_FAILED"
                        }
                    }
                    is DirectBudgetDeleteResponseEvidence -> {
                        rejectDeleteUnless(
                            current.entityType == SyncEntityType.BUDGET &&
                                current.operationType == SyncOperationType.DELETE &&
                                current.bookKey == evidence.bookKey &&
                                current.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY &&
                                current.categoryCode == evidence.categoryCode &&
                                current.entityLocalId == "${evidence.bookKey}|${evidence.categoryCode}" &&
                                current.knownRemoteId == null &&
                                current.deleteRemoteIdEvidence == null,
                        )
                        val targetMatches = runCatching {
                            DeleteTarget.parseBudget(
                                current.normalizedTargetState,
                                current,
                                evidence.categoryCode,
                            )
                            true
                        }.getOrDefault(false)
                        rejectDeleteUnless(targetMatches)
                        val entity = database.budgets().find(evidence.bookKey, evidence.categoryCode)
                            ?: throw RejectedDeleteEvidence
                        rejectDeleteUnless(entity.syncState == UserSyncState.PENDING_DELETE)
                        if (requireNotFoundProof) {
                            rejectDeleteUnless(
                                current.deleteWasConfirmedSynced &&
                                    current.expectedVersion > 0L &&
                                    current.expectedVersion == entity.serverVersion,
                            )
                        }
                        check(database.budgets().delete(evidence.bookKey, evidence.categoryCode) == 1) {
                            "BUDGET_DELETE_COMPLETION_FAILED"
                        }
                    }
                }
            }
            true
        } catch (_: RejectedDeleteEvidence) {
            false
        }
    }

    private suspend fun deleteTransaction(
        database: com.example.account_book.data.user.UserDatabase,
        operation: SyncOperationEntity,
    ) {
        val localId = canonicalUuid(operation.entityLocalId, "INVALID_TRANSACTION_ID")
        val entity = requireNotNull(database.transactions().findByLocalId(localId))
        check(entity.syncState == UserSyncState.PENDING_DELETE) { "TRANSACTION_DELETE_COMPLETION_MISMATCH" }
        check(database.transactions().deleteByLocalId(localId) == 1) { "TRANSACTION_DELETE_COMPLETION_FAILED" }
    }

    private suspend fun deleteBudget(
        database: com.example.account_book.data.user.UserDatabase,
        operation: SyncOperationEntity,
    ) {
        val categoryCode = requireNotNull(operation.categoryCode)
        val entity = requireNotNull(database.budgets().find(operation.bookKey, categoryCode))
        check(entity.syncState == UserSyncState.PENDING_DELETE) { "BUDGET_DELETE_COMPLETION_MISMATCH" }
        check(database.budgets().delete(operation.bookKey, categoryCode) == 1) { "BUDGET_DELETE_COMPLETION_FAILED" }
    }

    private fun validateTransactionResponse(
        operation: SyncOperationEntity,
        clientTransactionId: UUID,
        target: TransactionTarget,
        body: TransactionResponseDto?,
    ): ValidatedTransaction? {
        return try {
            val value = body ?: return null
            if (
                value.id <= 0L || value.bookKey != target.bookKey || value.clientTransactionId != clientTransactionId ||
                value.amountCents != target.amountCents || value.categoryCode != target.categoryCode ||
                value.type != target.type.name || value.remark != target.remark || value.merchant != target.merchant ||
                value.date != target.date.toString() || value.version <= 0L || value.lastMutationId != operation.mutationId ||
                (operation.knownRemoteId != null && value.id != operation.knownRemoteId)
            ) return null
            ValidatedTransaction(value.id, value.version, Instant.parse(value.createdAt).toEpochMilli())
        } catch (_: Exception) {
            null
        }
    }

    private fun validateBudgetResponse(
        operation: SyncOperationEntity,
        target: BudgetTarget,
        body: BudgetResponseDto?,
    ): ValidatedBudget? {
        val value = body ?: return null
        if (
            value.bookKey != target.bookKey || value.categoryCode != target.categoryCode ||
            value.limitCents != target.limitCents || value.spentCents < 0L || value.version <= 0L ||
            value.lastMutationId != operation.mutationId
        ) return null
        return ValidatedBudget(value.spentCents, value.version)
    }

    private fun requireCurrentIdentity(): String {
        val owner = component.canonicalOwner()
        check(authenticatedUserId() == owner) { "AUTHENTICATED_IDENTITY_MISMATCH" }
        return owner
    }

    override fun toString(): String = "PushEngine(redacted)"

    private sealed interface HttpOutcome {
        class Success(val body: Any) : HttpOutcome { override fun toString() = "HttpOutcome.Success(redacted)" }
        class DeleteSucceeded(val evidence: DirectDeleteResponseEvidence) : HttpOutcome {
            override fun toString() = "HttpOutcome.DeleteSucceeded(redacted)"
        }
        class DeleteNotFound(val evidence: DirectDeleteResponseEvidence) : HttpOutcome {
            override fun toString() = "HttpOutcome.DeleteNotFound(redacted)"
        }
        data object Conflict : HttpOutcome
        class Retryable(val safeCategory: String) : HttpOutcome { override fun toString() = "HttpOutcome.Retryable(redacted)" }
        class Permanent(val safeCategory: String) : HttpOutcome { override fun toString() = "HttpOutcome.Permanent(redacted)" }
    }

    private class ValidatedTransaction(val remoteId: Long, val version: Long, val createdAt: Long) {
        override fun toString() = "ValidatedTransaction(redacted)"
    }

    private class ValidatedBudget(val spentCents: Long, val version: Long) {
        override fun toString() = "ValidatedBudget(redacted)"
    }

}

internal class TransactionTarget(
    val bookKey: String,
    val amountCents: Long,
    val categoryCode: String,
    val type: CategoryType,
    val remark: String?,
    val merchant: String?,
    val date: LocalDate,
) {
    companion object {
        fun parse(value: String): TransactionTarget {
            val fields = FrozenFields.parse(
                value,
                "transaction-v1",
                listOf("bookKey", "amount", "categoryCode", "type", "remark", "merchant", "date"),
            )
            check(fields[0] == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
            return TransactionTarget(
                bookKey = fields[0],
                amountCents = MoneyCents.parse(fields[1]).cents,
                categoryCode = fields[2].also { requireToken(it, "INVALID_CATEGORY_CODE") },
                type = CategoryType.valueOf(fields[3]),
                remark = fields[4].ifEmpty { null },
                merchant = fields[5].ifEmpty { null },
                date = LocalDate.parse(fields[6]),
            )
        }
    }
}

internal class BudgetTarget(val bookKey: String, val categoryCode: String, val limitCents: Long) {
    companion object {
        fun parse(value: String): BudgetTarget {
            val fields = FrozenFields.parse(value, "budget-v1", listOf("bookKey", "categoryCode", "limit"))
            check(fields[0] == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
            requireToken(fields[1], "INVALID_CATEGORY_CODE")
            return BudgetTarget(fields[0], fields[1], BudgetCents.parse(fields[2]))
        }
    }
}

internal object DeleteTarget {
    fun parseTransaction(value: String, operation: SyncOperationEntity, remoteId: Long?) {
        val fields = FrozenFields.parse(
            value,
            "transaction-delete-v1",
            listOf("bookKey", "localId", "clientTransactionId", "remoteId", "confirmedSynced"),
        )
        check(
            fields[0] == operation.bookKey && fields[1] == operation.entityLocalId &&
                fields[3].toLongOrNull() == remoteId && fields[4].toBooleanStrictOrNull() == operation.deleteWasConfirmedSynced
        ) { "DELETE_TARGET_MISMATCH" }
        canonicalUuid(fields[2], "INVALID_CLIENT_TRANSACTION_ID")
    }

    fun parseBudget(value: String, operation: SyncOperationEntity, categoryCode: String) {
        val fields = FrozenFields.parse(
            value,
            "budget-delete-v1",
            listOf("bookKey", "categoryCode", "confirmedSynced"),
        )
        check(
            fields[0] == operation.bookKey && fields[1] == categoryCode &&
                fields[2].toBooleanStrictOrNull() == operation.deleteWasConfirmedSynced
        ) { "DELETE_TARGET_MISMATCH" }
    }
}

private object FrozenFields {
    fun parse(value: String, prefix: String, names: List<String>): List<String> {
        require(value.startsWith(prefix) && value.length > prefix.length) { "INVALID_FROZEN_PAYLOAD" }
        var offset = prefix.length
        return names.map { name ->
            val fieldPrefix = "|$name="
            require(value.startsWith(fieldPrefix, offset)) { "INVALID_FROZEN_PAYLOAD" }
            offset += fieldPrefix.length
            val colon = value.indexOf(':', offset)
            require(colon > offset) { "INVALID_FROZEN_PAYLOAD" }
            val length = value.substring(offset, colon).toIntOrNull()
                ?: throw IllegalArgumentException("INVALID_FROZEN_PAYLOAD")
            require(length >= 0) { "INVALID_FROZEN_PAYLOAD" }
            val start = colon + 1
            val end = try { Math.addExact(start, length) } catch (_: ArithmeticException) {
                throw IllegalArgumentException("INVALID_FROZEN_PAYLOAD")
            }
            require(end <= value.length) { "INVALID_FROZEN_PAYLOAD" }
            offset = end
            value.substring(start, end)
        }.also { require(offset == value.length) { "INVALID_FROZEN_PAYLOAD" } }
    }
}

private fun canonicalUuid(value: String, message: String): UUID {
    val parsed = try { UUID.fromString(value) } catch (_: Exception) { throw IllegalArgumentException(message) }
    require(parsed.toString() == value) { message }
    return parsed
}

private fun requireToken(value: String, message: String) {
    require(value.isNotEmpty() && value == value.trim() && value.none { it.isISOControl() }) { message }
}

private fun rejectDeleteUnless(condition: Boolean) {
    if (!condition) throw RejectedDeleteEvidence
}

private data object RejectedDeleteEvidence : RuntimeException()

private fun safeHttpCategory(status: Int, operationType: SyncOperationType): String = when (status) {
    400 -> "BAD_REQUEST"
    401 -> "AUTH_REQUIRED"
    403 -> "FORBIDDEN"
    404 -> if (operationType == SyncOperationType.DELETE) "DELETE_EVIDENCE_REJECTED" else "NOT_FOUND"
    else -> "HTTP_REJECTED"
}
