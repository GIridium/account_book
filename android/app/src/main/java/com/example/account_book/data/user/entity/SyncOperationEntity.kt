package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseSchema
import java.util.UUID

@Entity(
    tableName = UserDatabaseSchema.SYNC_OPERATIONS,
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["bookKey"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["code", "bookKey"],
            childColumns = ["categoryCode", "bookKey"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["sequence"], unique = true),
        Index(value = ["operationId"], unique = true),
        Index(value = ["operationId", "bookKey"], unique = true),
        Index(value = ["bookKey"]),
        Index(value = ["categoryCode", "bookKey"]),
        Index(value = ["entityType", "entityLocalId", "bookKey", "sequence"]),
    ],
)
data class SyncOperationEntity(
    @PrimaryKey(autoGenerate = true)
    val sequence: Long = 0,
    val operationId: UUID,
    val entityType: SyncEntityType,
    val entityLocalId: String,
    val knownRemoteId: Long?,
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val categoryCode: String?,
    val operationType: SyncOperationType,
    val mutationId: UUID,
    val expectedVersion: Long,
    val normalizedTargetState: String,
    val attemptState: SyncAttemptState,
    val status: SyncOperationStatus,
    val retryCount: Int,
    val nextAttemptAt: Long?,
    val lastErrorCategory: String?,
    val safeErrorCategory: String?,
    val deleteWasConfirmedSynced: Boolean,
    val deleteRemoteIdEvidence: Long?,
)
