package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import java.util.UUID

@Dao
interface SyncOperationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(operation: SyncOperationEntity): Long

    @Query("SELECT * FROM sync_operations WHERE operationId = :operationId")
    suspend fun findByOperationId(operationId: UUID): SyncOperationEntity?

    @Query("SELECT * FROM sync_operations WHERE bookKey = :bookKey ORDER BY sequence")
    suspend fun findByBook(bookKey: String): List<SyncOperationEntity>

    @Query("SELECT * FROM sync_operations ORDER BY sequence")
    suspend fun findAllBySequence(): List<SyncOperationEntity>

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

    @Query(
        "UPDATE sync_operations SET normalizedTargetState = :target " +
            "WHERE operationId = :operationId AND attemptState = :neverAttempted " +
            "AND status = :pending",
    )
    suspend fun replaceNeverAttemptedTarget(
        operationId: UUID,
        target: String,
        neverAttempted: SyncAttemptState = SyncAttemptState.NEVER_ATTEMPTED,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
    ): Int

    @Query(
        "UPDATE sync_operations SET operationType = :deleteType, mutationId = :mutationId, " +
            "normalizedTargetState = :target, deleteWasConfirmedSynced = :confirmedSynced, " +
            "deleteRemoteIdEvidence = :remoteIdEvidence " +
            "WHERE operationId = :operationId AND operationType = :updateType " +
            "AND attemptState = :neverAttempted AND status = :pending",
    )
    suspend fun replaceNeverAttemptedUpdateWithDelete(
        operationId: UUID,
        mutationId: UUID,
        target: String,
        confirmedSynced: Boolean,
        remoteIdEvidence: Long?,
        deleteType: SyncOperationType = SyncOperationType.DELETE,
        updateType: SyncOperationType = SyncOperationType.UPDATE,
        neverAttempted: SyncAttemptState = SyncAttemptState.NEVER_ATTEMPTED,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
    ): Int

    @Query(
        "UPDATE sync_operations SET attemptState = :mayHaveBeenSent, status = :pending " +
            "WHERE operationId = :operationId AND (" +
            "(attemptState = :neverAttempted AND status = :pending) OR " +
            "(attemptState = :mayHaveBeenSent AND status = :retryable AND nextAttemptAt <= :nowMillis))",
    )
    suspend fun freezeForAttempt(
        operationId: UUID,
        nowMillis: Long,
        neverAttempted: SyncAttemptState = SyncAttemptState.NEVER_ATTEMPTED,
        mayHaveBeenSent: SyncAttemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
        retryable: SyncOperationStatus = SyncOperationStatus.RETRYABLE_FAILURE,
    ): Int

    @Query(
        "UPDATE sync_operations SET status = :retryable, retryCount = retryCount + 1, " +
            "nextAttemptAt = :nextAttemptAt, safeErrorCategory = :safeErrorCategory " +
            "WHERE operationId = :operationId AND attemptState = :mayHaveBeenSent " +
            "AND status = :pending",
    )
    suspend fun recordRetryableFailure(
        operationId: UUID,
        nextAttemptAt: Long,
        safeErrorCategory: String,
        mayHaveBeenSent: SyncAttemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
        retryable: SyncOperationStatus = SyncOperationStatus.RETRYABLE_FAILURE,
    ): Int

    @Query(
        "UPDATE sync_operations SET status = :terminalStatus, nextAttemptAt = NULL, " +
            "safeErrorCategory = :safeErrorCategory " +
            "WHERE operationId = :operationId AND attemptState = :mayHaveBeenSent " +
            "AND status = :pending",
    )
    suspend fun recordTerminalFailure(
        operationId: UUID,
        terminalStatus: SyncOperationStatus,
        safeErrorCategory: String,
        mayHaveBeenSent: SyncAttemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
    ): Int

    @Query("DELETE FROM sync_operations WHERE operationId = :operationId")
    suspend fun deleteByOperationId(operationId: UUID): Int

    @Query(
        "DELETE FROM sync_operations WHERE operationId = :operationId " +
            "AND operationType = :createType AND attemptState = :neverAttempted " +
            "AND status = :pending",
    )
    suspend fun deleteNeverAttemptedCreate(
        operationId: UUID,
        createType: SyncOperationType = SyncOperationType.CREATE,
        neverAttempted: SyncAttemptState = SyncAttemptState.NEVER_ATTEMPTED,
        pending: SyncOperationStatus = SyncOperationStatus.PENDING,
    ): Int
}
