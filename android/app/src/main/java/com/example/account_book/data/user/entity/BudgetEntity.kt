package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState
import java.util.UUID

@Entity(
    tableName = UserDatabaseSchema.BUDGETS,
    primaryKeys = ["bookKey", "categoryCode"],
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
    indices = [Index(value = ["categoryCode", "bookKey"])],
)
data class BudgetEntity(
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val categoryCode: String,
    val limitCents: Long,
    val spentCents: Long,
    val serverVersion: Long,
    val lastMutationId: UUID?,
    val syncState: UserSyncState,
)
