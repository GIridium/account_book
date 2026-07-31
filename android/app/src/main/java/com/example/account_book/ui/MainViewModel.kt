package com.example.account_book.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.account_book.data.BudgetRepository
import com.example.account_book.data.TransactionRepository
import com.example.account_book.model.Budget
import com.example.account_book.model.Transaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.util.Date
import com.example.account_book.security.DiagnosticCategory
import com.example.account_book.security.SafeDiagnosticLogger

class MainViewModel : ViewModel() {

    private val _transactions = MutableStateFlow<List<Transaction>>(emptyList())
    val transactions: StateFlow<List<Transaction>> = _transactions.asStateFlow()

    private val _budgets = MutableStateFlow<List<Budget>>(emptyList())
    val budgets: StateFlow<List<Budget>> = _budgets.asStateFlow()

    init {
        observeData()
    }

    private fun observeData() {
        viewModelScope.launch {
            TransactionRepository.getAllTransactionsFlow()
                .catch { e -> SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED) }
                .collect { list ->
                    _transactions.value = list
                }
        }

        viewModelScope.launch {
            BudgetRepository.getAllBudgetsFlow()
                .catch { e -> SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED) }
                .collect { list ->
                    _budgets.value = list
                }
        }
    }

    fun addTransaction(transaction: Transaction) {
        viewModelScope.launch {
            try {
                TransactionRepository.addTransaction(transaction)
            } catch (e: Exception) {
                SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED)
            }
        }
    }

    fun updateTransaction(transaction: Transaction) {
        viewModelScope.launch {
            try {
                TransactionRepository.updateTransaction(transaction)
            } catch (e: Exception) {
                SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED)
            }
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch {
            try {
                TransactionRepository.deleteTransaction(id)
            } catch (e: Exception) {
                SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED)
            }
        }
    }

    fun saveBudgets(budgetsList: List<Budget>) {
        viewModelScope.launch {
            try {
                BudgetRepository.syncBudgets(budgetsList)
            } catch (e: Exception) {
                SafeDiagnosticLogger.record(DiagnosticCategory.VIEW_MODEL_OPERATION_FAILED)
            }
        }
    }
}

