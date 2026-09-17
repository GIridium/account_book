package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.account_book.data.user.entity.TransactionEntity
import java.util.UUID

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE localId = :localId")
    suspend fun findByLocalId(localId: UUID): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE bookKey = :bookKey ORDER BY occurredAt, localId")
    suspend fun findByBook(bookKey: String): List<TransactionEntity>

    @Query(
        """
        SELECT COALESCE(SUM(amountCents), 0)
        FROM transactions
        WHERE bookKey = :bookKey
          AND categoryCode = :categoryCode
          AND type = 'EXPENSE'
          AND syncState != 'PENDING_DELETE'
          AND occurredAt >= :startEpochDay
          AND occurredAt < :endEpochDay
        """
    )
    suspend fun sumVisibleExpenseCents(bookKey: String, categoryCode: String, startEpochDay: Long, endEpochDay: Long): Long

    @Update
    suspend fun update(transaction: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE localId = :localId")
    suspend fun deleteByLocalId(localId: UUID): Int
}
