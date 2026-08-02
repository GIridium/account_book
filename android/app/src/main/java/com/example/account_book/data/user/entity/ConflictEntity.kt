package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.account_book.data.user.ConflictResolutionStatus
import com.example.account_book.data.user.ConflictType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.UserDatabaseSchema
import java.util.UUID

@Entity(
    tableName = UserDatabaseSchema.CONFLICTS,
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["bookKey"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
        ForeignKey(
            entity = SyncOperationEntity::class,
            parentColumns = ["operationId", "bookKey"],
            childColumns = ["operationId", "bookKey"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["bookKey"]),
        Index(value = ["operationId", "bookKey"]),
        Index(value = ["entityType", "entityLocalId", "bookKey"]),
    ],
)
data class ConflictEntity(
    @PrimaryKey
    val conflictId: UUID,
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val entityType: SyncEntityType,
    val entityLocalId: String,
    val operationId: UUID?,
    val conflictType: ConflictType,
    val localState: String,
    val remoteState: String?,
    val serverVersion: Long?,
    val resolutionStatus: ConflictResolutionStatus,
    val createdAt: Long,
    val updatedAt: Long,
)
