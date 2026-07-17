package com.example.account_book.data.mapper

import com.example.account_book.data.local.SyncState
import com.example.account_book.data.local.entity.BudgetEntity
import com.example.account_book.data.local.entity.TransactionEntity
import com.example.account_book.model.Budget
import com.example.account_book.model.Category
import com.example.account_book.model.Transaction
import java.util.Date

fun TransactionEntity.toDomainModel(): Transaction {
    return Transaction(
        id = this.id,
        amount = this.amount,
        category = Category.fromDisplayName(this.categoryName, this.type),
        note = this.note,
        merchant = this.merchant,
        type = this.type,
        date = Date(this.date)
    )
}

fun Transaction.toEntity(syncState: SyncState = SyncState.PENDING_UPDATE): TransactionEntity {
    return TransactionEntity(
        id = this.id,
        amount = this.amount,
        categoryName = this.category.displayName,
        note = this.note,
        merchant = this.merchant,
        type = this.type,
        date = this.date.time,
        syncState = syncState
    )
}

fun BudgetEntity.toDomainModel(): Budget {
    return Budget(
        id = this.id,
        category = this.category,
        limit = this.limitAmount,
        spent = this.spent
    )
}

fun Budget.toEntity(syncState: SyncState = SyncState.PENDING_UPDATE): BudgetEntity {
    return BudgetEntity(
        id = this.id,
        category = this.category,
        limitAmount = this.limit,
        spent = this.spent,
        syncState = syncState
    )
}

