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

    @Update
    suspend fun update(transaction: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE localId = :localId")
    suspend fun deleteByLocalId(localId: UUID): Int
}
