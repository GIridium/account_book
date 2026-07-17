package com.example.account_book.data.local.dao

import androidx.room.*
import com.example.account_book.data.local.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE syncState != 'PENDING_DELETE'")
    fun getAllBudgetsFlow(): Flow<List<BudgetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBudget(budget: BudgetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(budgets: List<BudgetEntity>)

    @Query("SELECT * FROM budgets WHERE syncState = 'PENDING_UPDATE'")
    suspend fun getPendingBudgets(): List<BudgetEntity>
}

