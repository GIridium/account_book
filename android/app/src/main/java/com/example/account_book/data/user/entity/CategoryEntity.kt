package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserDatabaseSchema

@Entity(
    tableName = UserDatabaseSchema.CATEGORIES,
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["bookKey"],
            childColumns = ["bookKey"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["bookKey"]),
        Index(value = ["code", "bookKey"], unique = true),
    ],
)
data class CategoryEntity(
    @PrimaryKey
    val code: String,
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val name: String,
    val type: CategoryType,
    val icon: String?,
    val isActive: Boolean,
    val lastSeenInCatalogAt: Long,
)
