package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.transaction.Transaction

internal class BusinessUiState(
    val transactions: List<Transaction> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val categories: List<Category> = emptyList(),
    val categoryState: CategoryRefreshState = CategoryRefreshState.UNAVAILABLE,
    val notice: String? = null,
    val submitting: Boolean = false,
    val budgetMonth: java.time.YearMonth = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Shanghai")),
) {
    val canWrite get() = categories.any { it.isActive }
    fun categoryName(code: String): String = categories.firstOrNull { it.code == code }?.name ?: "分类暂不可用"
    override fun toString() = "BusinessUiState(redacted)"
}
