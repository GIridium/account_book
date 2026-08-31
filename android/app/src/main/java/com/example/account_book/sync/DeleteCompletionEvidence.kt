package com.example.account_book.sync

import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.di.UserSessionComponent

internal sealed class CompleteSnapshotEvidence(
    val request: SnapshotRequestIdentity,
    val component: UserSessionComponent,
    val handle: UserDatabaseHandle,
) {
    init {
        check(component.ownerMatches(request.canonicalUserId)) { "SNAPSHOT_COMPONENT_OWNER_MISMATCH" }
        check(handle.userId == request.canonicalUserId && handle.isActive()) { "SNAPSHOT_DATABASE_OWNER_MISMATCH" }
        check(component.databaseHandle() === handle) { "SNAPSHOT_DATABASE_HANDLE_MISMATCH" }
    }

    override fun toString(): String = "CompleteSnapshotEvidence(redacted)"
}

internal class CompleteTransactionSnapshotEvidence internal constructor(
    request: SnapshotRequestIdentity,
    component: UserSessionComponent,
    handle: UserDatabaseHandle,
    remoteTransactionIds: Set<Long>,
) : CompleteSnapshotEvidence(request, component, handle) {
    private val remoteTransactionIds = remoteTransactionIds.toSet()

    init {
        check(request.entityType == SyncEntityType.TRANSACTION) { "SNAPSHOT_EVIDENCE_TYPE_MISMATCH" }
        check(this.remoteTransactionIds.all { it > 0L }) { "INVALID_REMOTE_TRANSACTION_ID" }
    }

    fun provesMissing(remoteId: Long): Boolean = remoteId > 0L && remoteId !in remoteTransactionIds

    override fun toString(): String = "CompleteTransactionSnapshotEvidence(redacted)"
}

internal class CompleteBudgetSnapshotEvidence internal constructor(
    request: SnapshotRequestIdentity,
    component: UserSessionComponent,
    handle: UserDatabaseHandle,
    remoteBudgetCategoryCodes: Set<String>,
) : CompleteSnapshotEvidence(request, component, handle) {
    private val remoteBudgetCategoryCodes = remoteBudgetCategoryCodes.toSet()

    init {
        check(request.entityType == SyncEntityType.BUDGET) { "SNAPSHOT_EVIDENCE_TYPE_MISMATCH" }
        check(this.remoteBudgetCategoryCodes.all(::isNormalizedCategoryCode)) {
            "INVALID_BUDGET_CATEGORY_CODE"
        }
    }

    fun provesMissing(bookKey: String, categoryCode: String): Boolean =
        request.bookKey == bookKey &&
            bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY &&
            isNormalizedCategoryCode(categoryCode) &&
            categoryCode !in remoteBudgetCategoryCodes

    override fun toString(): String = "CompleteBudgetSnapshotEvidence(redacted)"
}

internal class FrozenDeleteRequestIdentity internal constructor(
    val authentication: PullAuthenticationState,
    val component: UserSessionComponent,
    val handle: UserDatabaseHandle,
    val operation: SyncOperationEntity,
) {
    init {
        check(component.ownerMatches(authentication.canonicalUserId)) { "DELETE_COMPONENT_OWNER_MISMATCH" }
        check(handle.userId == authentication.canonicalUserId && handle.isActive()) {
            "DELETE_DATABASE_OWNER_MISMATCH"
        }
        check(component.databaseHandle() === handle) { "DELETE_DATABASE_HANDLE_MISMATCH" }
        check(operation.operationType == SyncOperationType.DELETE) { "DELETE_OPERATION_REQUIRED" }
        check(operation.attemptState == SyncAttemptState.MAY_HAVE_BEEN_SENT) { "DELETE_OPERATION_NOT_FROZEN" }
        check(operation.sequence > 0L) { "INVALID_DELETE_SEQUENCE" }
        check(operation.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
    }

    fun matches(
        currentAuthentication: PullAuthenticationState,
        currentComponent: UserSessionComponent,
        currentHandle: UserDatabaseHandle,
        currentOperation: SyncOperationEntity,
    ): Boolean =
        authentication.canonicalUserId == currentAuthentication.canonicalUserId &&
            authentication.recoveryGeneration == currentAuthentication.recoveryGeneration &&
            component === currentComponent &&
            handle === currentHandle &&
            handle.isActive() &&
            currentComponent.databaseHandle() === currentHandle &&
            operation == currentOperation

    override fun toString(): String = "FrozenDeleteRequestIdentity(redacted)"
}

internal sealed interface DirectDeleteResponseEvidence {
    val requestIdentity: FrozenDeleteRequestIdentity
}

internal class DirectTransactionDeleteResponseEvidence internal constructor(
    override val requestIdentity: FrozenDeleteRequestIdentity,
    val remoteId: Long,
) : DirectDeleteResponseEvidence {
    init {
        check(requestIdentity.operation.entityType == SyncEntityType.TRANSACTION) {
            "DELETE_EVIDENCE_TYPE_MISMATCH"
        }
        check(remoteId > 0L) { "INVALID_REMOTE_TRANSACTION_ID" }
    }

    override fun toString(): String = "DirectTransactionDeleteResponseEvidence(redacted)"
}

internal class DirectBudgetDeleteResponseEvidence internal constructor(
    override val requestIdentity: FrozenDeleteRequestIdentity,
    val bookKey: String,
    val categoryCode: String,
) : DirectDeleteResponseEvidence {
    init {
        check(requestIdentity.operation.entityType == SyncEntityType.BUDGET) {
            "DELETE_EVIDENCE_TYPE_MISMATCH"
        }
        check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
        check(isNormalizedCategoryCode(categoryCode)) { "INVALID_BUDGET_CATEGORY_CODE" }
    }

    override fun toString(): String = "DirectBudgetDeleteResponseEvidence(redacted)"
}

private fun isNormalizedCategoryCode(value: String): Boolean =
    value.isNotEmpty() && value == value.trim() && value.none { it.isISOControl() }
