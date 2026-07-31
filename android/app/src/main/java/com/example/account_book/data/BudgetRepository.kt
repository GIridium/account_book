package com.example.account_book.data

import com.example.account_book.model.Budget
import com.example.account_book.network.RetrofitClient // Added import
import com.example.account_book.data.local.dao.BudgetDao
import com.example.account_book.data.local.SyncState
import com.example.account_book.data.mapper.toEntity
import com.example.account_book.data.mapper.toDomainModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import com.example.account_book.security.DiagnosticCategory
import com.example.account_book.security.SafeDiagnosticLogger

object BudgetRepository {
    private lateinit var dao: BudgetDao
    fun init(budgetDao: BudgetDao) {
        dao = budgetDao
    }

    fun getAllBudgetsFlow(): Flow<List<Budget>> {
        return dao.getAllBudgetsFlow().map { list -> list.map { it.toDomainModel() } }
    }

    suspend fun getBudgets(): List<Budget> {
        return try {
            RetrofitClient.apiService.getBudgets()
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.BUDGET_LOAD_FAILED)
            emptyList()
        }
    }

    suspend fun saveBudget(budget: Budget) {
         try {
            RetrofitClient.apiService.setBudget(budget)
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.BUDGET_WRITE_FAILED)
        }
    }

   suspend fun deleteBudget(category: String) {
        try {
            RetrofitClient.apiService.deleteBudget(category)
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.BUDGET_WRITE_FAILED)
        }
    }

    suspend fun syncBudgets(newBudgets: List<Budget>) {
        val currentBudgets = getBudgets()
        val currentCategories = currentBudgets.map { it.category }.toSet()
        val newCategories = newBudgets.map { it.category }.toSet()

        // Delete removed
        currentCategories.minus(newCategories).forEach { category ->
            deleteBudget(category)
        }

        // Save/Update all in the new list
        newBudgets.forEach { budget ->
            saveBudget(budget)
        }
    }

}
