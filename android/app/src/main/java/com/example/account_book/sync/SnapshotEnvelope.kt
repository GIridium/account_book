package com.example.account_book.sync

import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.UserDatabaseSchema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal class PullAuthenticationState(
    val canonicalUserId: String,
    val recoveryGeneration: Long,
) {
    init {
        requireCanonicalUserId(canonicalUserId)
        require(recoveryGeneration > 0L) { "INVALID_RECOVERY_GENERATION" }
    }

    fun matches(request: SnapshotRequestIdentity): Boolean =
        canonicalUserId == request.canonicalUserId && recoveryGeneration == request.recoveryGeneration

    override fun toString(): String = "PullAuthenticationState(redacted)"
}

internal class SnapshotRequestIdentity(
    val canonicalUserId: String,
    val recoveryGeneration: Long,
    val entityType: SyncEntityType,
    val bookKey: String,
) {
    init {
        requireCanonicalUserId(canonicalUserId)
        require(recoveryGeneration > 0L) { "INVALID_RECOVERY_GENERATION" }
        require(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
    }

    fun matches(other: SnapshotRequestIdentity): Boolean =
        canonicalUserId == other.canonicalUserId &&
            recoveryGeneration == other.recoveryGeneration &&
            entityType == other.entityType &&
            bookKey == other.bookKey

    override fun toString(): String = "SnapshotRequestIdentity(redacted)"
}

internal class ValidatedTransactionSnapshotItem(
    val remoteId: Long,
    val clientTransactionId: UUID,
    val amountCents: Long,
    val categoryCode: String,
    val categoryType: CategoryType,
    val remark: String?,
    val merchant: String?,
    val occurredAt: LocalDate,
    val createdAt: Instant,
    val version: Long,
    val lastMutationId: UUID,
) {
    override fun toString(): String = "ValidatedTransactionSnapshotItem(redacted)"
}

internal class ValidatedBudgetSnapshotItem(
    val categoryCode: String,
    val limitCents: Long,
    val spentCents: Long,
    val version: Long,
    val lastMutationId: UUID,
) {
    override fun toString(): String = "ValidatedBudgetSnapshotItem(redacted)"
}

internal class PreparedTransactionSnapshot(
    val request: SnapshotRequestIdentity,
    items: List<ValidatedTransactionSnapshotItem>,
) {
    val items: List<ValidatedTransactionSnapshotItem> = items.toList()

    override fun toString(): String = "PreparedTransactionSnapshot(redacted)"
}

internal class PreparedBudgetSnapshot(
    val request: SnapshotRequestIdentity,
    items: List<ValidatedBudgetSnapshotItem>,
) {
    val items: List<ValidatedBudgetSnapshotItem> = items.toList()

    override fun toString(): String = "PreparedBudgetSnapshot(redacted)"
}

internal class TransactionSnapshotEnvelope(
    val prepared: PreparedTransactionSnapshot,
    val evidence: CompleteSnapshotEvidence,
) {
    init {
        check(evidence.request.matches(prepared.request)) { "SNAPSHOT_EVIDENCE_MISMATCH" }
    }

    override fun toString(): String = "TransactionSnapshotEnvelope(redacted)"
}

internal class BudgetSnapshotEnvelope(
    val prepared: PreparedBudgetSnapshot,
    val evidence: CompleteSnapshotEvidence,
) {
    init {
        check(evidence.request.matches(prepared.request)) { "SNAPSHOT_EVIDENCE_MISMATCH" }
    }

    override fun toString(): String = "BudgetSnapshotEnvelope(redacted)"
}
