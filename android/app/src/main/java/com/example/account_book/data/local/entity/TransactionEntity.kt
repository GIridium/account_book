package com.example.account_book.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.account_book.data.local.SyncState
import com.example.account_book.model.TransactionType

@Entity(tableName = "transactions")
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val amount: Double,
    val categoryName: String, // Category name
    val note: String,
    val merchant: String,
    val type: TransactionType,
    val date: Long, // timestamp
    val syncState: SyncState = SyncState.PENDING_UPDATE,
    val updateTime: Long = System.currentTimeMillis()
)
