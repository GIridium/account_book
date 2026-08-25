package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.example.account_book.data.user.entity.CategoryEntity

@Dao
interface CategoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity)

    @Query("SELECT * FROM categories WHERE code = :code")
    suspend fun findByCode(code: String): CategoryEntity?

    @Query("SELECT * FROM categories ORDER BY code")
    suspend fun findAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE isActive = 1 ORDER BY code")
    suspend fun findActive(): List<CategoryEntity>

    @Upsert
    suspend fun upsertAll(categories: List<CategoryEntity>)
}
