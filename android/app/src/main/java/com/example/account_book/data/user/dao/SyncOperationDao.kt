package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.SyncEntityType
import java.util.UUID

@Dao
interface SyncOperationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(operation: SyncOperationEntity): Long

    @Query("SELECT * FROM sync_operations WHERE operationId = :operationId")
    suspend fun findByOperationId(operationId: UUID): SyncOperationEntity?

    @Query("SELECT * FROM sync_operations WHERE bookKey = :bookKey ORDER BY sequence")
    suspend fun findByBook(bookKey: String): List<SyncOperationEntity>

    @Query(
        "SELECT * FROM sync_operations " +
            "WHERE entityType = :entityType AND entityLocalId = :entityLocalId AND bookKey = :bookKey " +
            "ORDER BY sequence",
    )
    suspend fun findForEntity(
        entityType: SyncEntityType,
        entityLocalId: String,
        bookKey: String,
    ): List<SyncOperationEntity>

    @Update
    suspend fun update(operation: SyncOperationEntity): Int

    @Query("DELETE FROM sync_operations WHERE operationId = :operationId")
    suspend fun deleteByOperationId(operationId: UUID): Int
}
