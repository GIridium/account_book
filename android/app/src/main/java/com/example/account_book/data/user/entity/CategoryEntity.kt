package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserDatabaseSchema

@Entity(tableName = UserDatabaseSchema.CATEGORIES)
data class CategoryEntity(
    @PrimaryKey
    val code: String,
    val name: String,
    val type: CategoryType,
    val icon: String?,
    val isActive: Boolean,
    val lastSeenInCatalogAt: Long,
)
