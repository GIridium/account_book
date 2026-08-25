package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.account_book.data.user.entity.BudgetEntity

@Dao
interface BudgetDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(budget: BudgetEntity)

    @Query("SELECT * FROM budgets WHERE bookKey = :bookKey AND categoryCode = :categoryCode")
    suspend fun find(bookKey: String, categoryCode: String): BudgetEntity?

    @Query("SELECT * FROM budgets WHERE bookKey = :bookKey ORDER BY categoryCode")
    suspend fun findByBook(bookKey: String): List<BudgetEntity>

    @Update
    suspend fun update(budget: BudgetEntity): Int

    @Query("DELETE FROM budgets WHERE bookKey = :bookKey AND categoryCode = :categoryCode")
    suspend fun delete(bookKey: String, categoryCode: String): Int
}
