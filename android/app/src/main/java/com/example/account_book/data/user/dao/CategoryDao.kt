package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.account_book.data.user.entity.CategoryEntity

@Dao
interface CategoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity)

    @Query("SELECT * FROM categories WHERE code = :code")
    suspend fun findByCode(code: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE bookKey = :bookKey ORDER BY code")
    suspend fun findByBook(bookKey: String): List<CategoryEntity>

    @Query("DELETE FROM categories WHERE code = :code")
    suspend fun deleteByCode(code: String): Int
}
