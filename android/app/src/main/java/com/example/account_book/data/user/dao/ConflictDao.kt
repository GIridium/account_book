package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.account_book.data.user.entity.ConflictEntity
import java.util.UUID

@Dao
interface ConflictDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(conflict: ConflictEntity)

    @Query("SELECT * FROM conflicts WHERE conflictId = :conflictId")
    suspend fun findById(conflictId: UUID): ConflictEntity?

    @Query("SELECT * FROM conflicts WHERE operationId = :operationId")
    suspend fun findByOperationId(operationId: UUID): ConflictEntity?

    @Query("SELECT * FROM conflicts WHERE bookKey = :bookKey ORDER BY createdAt, conflictId")
    suspend fun findByBook(bookKey: String): List<ConflictEntity>

    @Query("DELETE FROM conflicts WHERE conflictId = :conflictId")
    suspend fun deleteById(conflictId: UUID): Int
}
