package com.example.account_book.domain.transaction

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.money.MoneyCents
import java.time.LocalDate
import java.util.UUID

class Transaction internal constructor(
    val localId: UUID,
    val remoteId: Long?,
    val bookKey: String,
    val clientTransactionId: UUID,
    val amount: MoneyCents,
    val categoryCode: String,
    val type: CategoryType,
    val remark: String?,
    val merchant: String?,
    val occurredOn: LocalDate,
    val serverVersion: Long,
    val syncState: UserSyncState,
) {
    override fun toString(): String = "Transaction(redacted)"
}

class NewTransaction(
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val amount: MoneyCents,
    val categoryCode: String,
    val type: CategoryType,
    val remark: String?,
    val merchant: String?,
    val occurredOn: LocalDate,
) {
    override fun toString(): String = "NewTransaction(redacted)"
}

class TransactionChange(
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val amount: MoneyCents,
    val categoryCode: String,
    val type: CategoryType,
    val remark: String?,
    val merchant: String?,
    val occurredOn: LocalDate,
) {
    override fun toString(): String = "TransactionChange(redacted)"
}
