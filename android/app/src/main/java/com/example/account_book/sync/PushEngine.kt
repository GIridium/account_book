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
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun pushAvailable(): PushBatchResult {
        var completed = 0
        var conflictCount = 0
        var retryable = 0
        var permanent = 0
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
                    retryable += 1
                }
                is PushAttemptResult.PermanentFailure -> {
                    dispatcher.recordTerminalFailure(
                        operation.operationId,
                        SyncOperationStatus.PERMANENT_FAILURE,
                        result.safeCategory,
                    )
                    permanent += 1
                }
            }
        }
        return PushBatchResult(completed, conflictCount, retryable, permanent)
    }

    private suspend fun pushOne(operation: SyncOperationEntity): PushAttemptResult {
        val identity = requireCurrentIdentity()
        val handle = component.databaseHandle()
        val outcome = try {
            when (operation.entityType) {
                SyncEntityType.TRANSACTION -> pushTransaction(operation, handle.database())
                SyncEntityType.BUDGET -> pushBudget(operation)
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
            is HttpOutcome.DeleteNotFound -> {
                if (completeDeleteNotFound(operation, outcome.evidence)) {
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
                    remoteId = remoteId,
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

    private suspend fun pushBudget(operation: SyncOperationEntity): HttpOutcome {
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
                    remoteId = null,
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
        remoteId: Long?,
        request: suspend () -> Response<T>,
    ): HttpOutcome {
        val response = request()
        return when {
            response.code() == 200 || response.code() == 204 -> HttpOutcome.Success(DeleteSuccess)
            response.code() == 404 -> {
                response.errorBody()?.close()
                val handle = component.databaseHandle()
                HttpOutcome.DeleteNotFound(
                    DirectDeleteResponseEvidence(
                        canonicalUserId = requireCurrentIdentity(),
                        component = component,
                        handle = handle,
                        operationId = operation.operationId,
                        entityType = operation.entityType,
                        remoteId = remoteId,
                    ),
                )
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
                        check(entity.bookKey == current.bookKey && entity.syncState != UserSyncState.PENDING_DELETE) {
                            "TRANSACTION_COMPLETION_MISMATCH"
                        }
                        check(
                            database.transactions().update(
                                entity.copy(
                                    remoteId = response.remoteId,
                                    createdAt = response.createdAt,
                                    serverVersion = response.version,
                                    lastMutationId = current.mutationId,
                                    syncState = UserSyncState.SYNCED,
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
                        check(entity.syncState != UserSyncState.PENDING_DELETE) { "BUDGET_COMPLETION_MISMATCH" }
                        check(
                            database.budgets().update(
                                entity.copy(
                                    spentCents = response.spentCents,
                                    serverVersion = response.version,
                                    lastMutationId = current.mutationId,
                                    syncState = UserSyncState.SYNCED,
                                ),
                            ) == 1,
                        ) { "BUDGET_COMPLETION_FAILED" }
                    }
                    SyncOperationType.DELETE -> deleteBudget(database, current)
                }
            }
        }
    }

    private suspend fun completeDeleteNotFound(
        operation: SyncOperationEntity,
        evidence: DirectDeleteResponseEvidence,
    ): Boolean {
        check(evidence.component === component && evidence.handle === component.databaseHandle()) {
            "DELETE_EVIDENCE_SESSION_MISMATCH"
        }
        check(evidence.canonicalUserId == requireCurrentIdentity()) { "DELETE_EVIDENCE_USER_MISMATCH" }
        check(evidence.operationId == operation.operationId && evidence.entityType == operation.entityType) {
            "DELETE_EVIDENCE_REQUEST_MISMATCH"
        }
        return try {
            dispatcher.completeFrozen(operation) { database, current ->
                rejectDeleteUnless(
                    current.operationType == SyncOperationType.DELETE && current.deleteWasConfirmedSynced,
                )
                when (current.entityType) {
                    SyncEntityType.TRANSACTION -> {
                        val remoteId = evidence.remoteId ?: throw RejectedDeleteEvidence
                        rejectDeleteUnless(current.knownRemoteId == remoteId && current.deleteRemoteIdEvidence == remoteId)
                        val localId = canonicalUuid(current.entityLocalId, "INVALID_TRANSACTION_ID")
                        val entity = database.transactions().findByLocalId(localId) ?: throw RejectedDeleteEvidence
                        rejectDeleteUnless(
                            entity.remoteId == remoteId && entity.serverVersion > 0L &&
                                entity.syncState == UserSyncState.PENDING_DELETE,
                        )
                        check(database.transactions().deleteByLocalId(localId) == 1) {
                            "TRANSACTION_DELETE_COMPLETION_FAILED"
                        }
                    }
                    SyncEntityType.BUDGET -> throw RejectedDeleteEvidence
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
        class DeleteNotFound(val evidence: DirectDeleteResponseEvidence) : HttpOutcome {
            override fun toString() = "HttpOutcome.DeleteNotFound(redacted)"
        }
        data object Conflict : HttpOutcome
        class Retryable(val safeCategory: String) : HttpOutcome { override fun toString() = "HttpOutcome.Retryable(redacted)" }
        class Permanent(val safeCategory: String) : HttpOutcome { override fun toString() = "HttpOutcome.Permanent(redacted)" }
    }

    private data object DeleteSuccess

    private class ValidatedTransaction(val remoteId: Long, val version: Long, val createdAt: Long) {
        override fun toString() = "ValidatedTransaction(redacted)"
    }

    private class ValidatedBudget(val spentCents: Long, val version: Long) {
        override fun toString() = "ValidatedBudget(redacted)"
    }

}

internal class DirectDeleteResponseEvidence internal constructor(
    internal val canonicalUserId: String,
    internal val component: UserSessionComponent,
    internal val handle: com.example.account_book.data.user.UserDatabaseHandle,
    internal val operationId: UUID,
    internal val entityType: SyncEntityType,
    internal val remoteId: Long?,
) {
    override fun toString(): String = "DirectDeleteResponseEvidence(redacted)"
}

private class TransactionTarget(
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

private class BudgetTarget(val bookKey: String, val categoryCode: String, val limitCents: Long) {
    companion object {
        fun parse(value: String): BudgetTarget {
            val fields = FrozenFields.parse(value, "budget-v1", listOf("bookKey", "categoryCode", "limit"))
            check(fields[0] == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
            requireToken(fields[1], "INVALID_CATEGORY_CODE")
            return BudgetTarget(fields[0], fields[1], BudgetCents.parse(fields[2]))
        }
    }
}

private object DeleteTarget {
    fun parseTransaction(value: String, operation: SyncOperationEntity, remoteId: Long) {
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
