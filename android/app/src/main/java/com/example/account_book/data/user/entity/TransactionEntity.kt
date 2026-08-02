package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import java.util.UUID

@Entity(
    tableName = UserDatabaseSchema.TRANSACTIONS,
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
        Index(value = ["bookKey"]),
        Index(value = ["categoryCode", "bookKey"]),
        Index(value = ["clientTransactionId"], unique = true),
        Index(value = ["bookKey", "remoteId"], unique = true),
    ],
)
data class TransactionEntity(
    @PrimaryKey
    val localId: UUID,
    val remoteId: Long?,
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val clientTransactionId: UUID,
    val amountCents: Long,
    val categoryCode: String,
    val type: CategoryType,
    val remark: String?,
    val merchant: String?,
    val occurredAt: Long,
    val createdAt: Long?,
    val serverVersion: Long,
    val lastMutationId: UUID?,
    val syncState: UserSyncState,
)
