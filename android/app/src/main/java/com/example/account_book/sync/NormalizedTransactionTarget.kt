package com.example.account_book.sync

import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import java.time.LocalDate

internal object NormalizedTransactionTarget {
    fun create(value: NewTransaction): String = state(
        bookKey = value.bookKey,
        amount = value.amount.toDecimalString(),
        categoryCode = value.categoryCode,
        type = value.type.name,
        remark = normalizeOptional(value.remark),
        merchant = normalizeOptional(value.merchant),
        occurredOn = value.occurredOn,
    )

    fun update(value: TransactionChange): String = state(
        bookKey = value.bookKey,
        amount = value.amount.toDecimalString(),
        categoryCode = value.categoryCode,
        type = value.type.name,
        remark = normalizeOptional(value.remark),
        merchant = normalizeOptional(value.merchant),
        occurredOn = value.occurredOn,
    )

    fun delete(entity: TransactionEntity, confirmedSynced: Boolean): String = buildString {
        append("transaction-delete-v1")
        field("bookKey", entity.bookKey)
        field("localId", entity.localId.toString())
        field("clientTransactionId", entity.clientTransactionId.toString())
        field("remoteId", entity.remoteId?.toString())
        field("confirmedSynced", confirmedSynced.toString())
    }

    fun normalizeOptional(value: String?): String? = value?.trim()?.takeIf(String::isNotEmpty)

    private fun state(
        bookKey: String,
        amount: String,
        categoryCode: String,
        type: String,
        remark: String?,
        merchant: String?,
        occurredOn: LocalDate,
    ): String = buildString {
        append("transaction-v1")
        field("bookKey", bookKey)
        field("amount", amount)
        field("categoryCode", categoryCode)
        field("type", type)
        field("remark", remark)
        field("merchant", merchant)
        field("date", occurredOn.toString())
    }

    private fun StringBuilder.field(name: String, value: String?) {
        val normalized = value ?: ""
        append('|').append(name).append('=').append(normalized.length).append(':').append(normalized)
    }
}
