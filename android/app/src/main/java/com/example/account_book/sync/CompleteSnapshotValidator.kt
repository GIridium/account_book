package com.example.account_book.sync

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.domain.budget.MAX_BUDGET_CENTS
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import java.time.Instant
import java.time.LocalDate

internal class CompleteSnapshotValidator {
    fun validateTransactions(
        body: List<TransactionResponseDto>,
        request: SnapshotRequestIdentity,
        categories: Map<String, CategoryType>,
    ): PreparedTransactionSnapshot {
        require(request.entityType == SyncEntityType.TRANSACTION) { "SNAPSHOT_ENTITY_TYPE_MISMATCH" }
        if (body.isNotEmpty()) require(categories.isNotEmpty()) { "CATEGORY_SCOPE_UNAVAILABLE" }
        val remoteIds = HashSet<Long>(body.size)
        val clientIds = HashSet<String>(body.size)
        val items = body.map { dto ->
            require(dto.id > 0L && remoteIds.add(dto.id)) { "DUPLICATE_OR_INVALID_REMOTE_ID" }
            val clientId = dto.clientTransactionId
            require(clientIds.add(clientId.toString())) { "DUPLICATE_CLIENT_TRANSACTION_ID" }
            require(dto.bookKey == request.bookKey) { "SNAPSHOT_BOOK_SCOPE_MISMATCH" }
            require(dto.amountCents in 1..MoneyCents.MAX_CENTS) { "INVALID_TRANSACTION_AMOUNT" }
            val categoryType = requireNotNull(categories[dto.categoryCode]) { "INVALID_TRANSACTION_CATEGORY" }
            require(dto.type == categoryType.name) { "TRANSACTION_CATEGORY_TYPE_MISMATCH" }
            requireCanonicalText(dto.categoryCode, 128, "INVALID_TRANSACTION_CATEGORY")
            requireCanonicalText(dto.categoryName, 128, "INVALID_CATEGORY_NAME")
            val remark = requireCanonicalOptional(dto.remark, 512, "INVALID_TRANSACTION_REMARK")
            val merchant = requireCanonicalOptional(dto.merchant, 256, "INVALID_TRANSACTION_MERCHANT")
            val date = parseDate(dto.date)
            val createdAt = parseInstant(dto.createdAt)
            require(dto.version > 0L) { "INVALID_TRANSACTION_VERSION" }
            ValidatedTransactionSnapshotItem(
                remoteId = dto.id,
                clientTransactionId = clientId,
                amountCents = dto.amountCents,
                categoryCode = dto.categoryCode,
                categoryType = categoryType,
                remark = remark,
                merchant = merchant,
                occurredAt = date,
                createdAt = createdAt,
                version = dto.version,
                lastMutationId = dto.lastMutationId,
            )
        }
        return PreparedTransactionSnapshot(request, items)
    }

    fun validateBudgets(
        body: List<BudgetResponseDto>,
        request: SnapshotRequestIdentity,
        categoryCodes: Set<String>,
    ): PreparedBudgetSnapshot {
        require(request.entityType == SyncEntityType.BUDGET) { "SNAPSHOT_ENTITY_TYPE_MISMATCH" }
        if (body.isNotEmpty()) require(categoryCodes.isNotEmpty()) { "CATEGORY_SCOPE_UNAVAILABLE" }
        val identities = HashSet<String>(body.size)
        val items = body.map { dto ->
            require(dto.bookKey == request.bookKey) { "SNAPSHOT_BOOK_SCOPE_MISMATCH" }
            requireCanonicalText(dto.categoryCode, 128, "INVALID_BUDGET_CATEGORY")
            require(dto.categoryCode in categoryCodes && identities.add(dto.categoryCode)) {
                "DUPLICATE_OR_INVALID_BUDGET_IDENTITY"
            }
            require(dto.limitCents in 0..MAX_BUDGET_CENTS) { "INVALID_BUDGET_LIMIT" }
            require(dto.spentCents in 0..MAX_BUDGET_CENTS) { "INVALID_BUDGET_SPENT" }
            require(dto.version > 0L) { "INVALID_BUDGET_VERSION" }
            ValidatedBudgetSnapshotItem(
                categoryCode = dto.categoryCode,
                limitCents = dto.limitCents,
                spentCents = dto.spentCents,
                version = dto.version,
                lastMutationId = dto.lastMutationId,
            )
        }
        return PreparedBudgetSnapshot(request, items)
    }

    override fun toString(): String = "CompleteSnapshotValidator(redacted)"

    private fun requireCanonicalText(value: String, maximum: Int, message: String) {
        require(value.isNotEmpty() && value.length <= maximum && value == value.trim()) { message }
        require(value.none { it.isISOControl() }) { message }
    }

    private fun requireCanonicalOptional(value: String?, maximum: Int, message: String): String? {
        if (value == null) return null
        requireCanonicalText(value, maximum, message)
        return value
    }

    private fun parseDate(value: String): LocalDate = try {
        val parsed = LocalDate.parse(value)
        require(parsed.toString() == value) { "INVALID_TRANSACTION_DATE" }
        parsed
    } catch (_: Exception) {
        throw IllegalArgumentException("INVALID_TRANSACTION_DATE")
    }

    private fun parseInstant(value: String): Instant = try {
        // Server JSON may trim trailing fractional zeros without changing the instant.
        Instant.parse(value)
    } catch (_: Exception) {
        throw IllegalArgumentException("INVALID_TRANSACTION_CREATED_AT")
    }
}
