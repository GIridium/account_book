package com.example.account_book.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.account_book.data.local.SyncState

@Entity(tableName = "budgets")
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val category: String,
    val limitAmount: Float,
    val spent: Float,
    val syncState: SyncState = SyncState.PENDING_UPDATE
)

