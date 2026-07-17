package com.example.account_book.data.local.dao

import androidx.room.*
import com.example.account_book.data.local.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE syncState != 'PENDING_DELETE' ORDER BY date DESC")
    fun getAllTransactionsFlow(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getTransactionById(id: Long): TransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: TransactionEntity): Long

    @Update
    suspend fun updateTransaction(transaction: TransactionEntity)

    @Query("UPDATE transactions SET syncState = 'PENDING_DELETE' WHERE id = :id")
    suspend fun markAsDeleted(id: Long)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteTransaction(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(transactions: List<TransactionEntity>)

    @Query("SELECT * FROM transactions WHERE syncState = 'PENDING_UPDATE' OR syncState = 'PENDING_DELETE'")
    suspend fun getPendingTransactions(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE date BETWEEN :start AND :end AND syncState != 'PENDING_DELETE' ORDER BY date DESC")
    suspend fun getTransactionsByDateRange(start: Long, end: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE syncState != 'PENDING_DELETE' ORDER BY date DESC")
    suspend fun getAllTransactionsList(): List<TransactionEntity>
}
