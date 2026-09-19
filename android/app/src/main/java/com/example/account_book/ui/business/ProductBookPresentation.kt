package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryType
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.sync.EntrySyncPresentation
import com.example.account_book.ui.sync.SyncPresentationPolicy
import java.time.LocalDate

internal data class HomeSummary(
    val balanceCents: Long,
    val incomeCents: Long,
    val expenseCents: Long,
    val recent: List<Transaction>,
)

internal data class TransactionFilter(
    val from: LocalDate? = null,
    val through: LocalDate? = null,
    val type: CategoryType? = null,
    val categoryCode: String? = null,
)

internal data class BudgetSummary(
    val limitCents: Long,
    val spentCents: Long,
    val remainingCents: Long,
    val items: List<Budget>,
)

internal object ProductBookPresentation {
    fun home(transactions: List<Transaction>): HomeSummary {
        val visible = visibleTransactions(transactions)
        val income = sum(visible.filter { it.type == CategoryType.INCOME })
        val expense = sum(visible.filter { it.type == CategoryType.EXPENSE })
        return HomeSummary(Math.subtractExact(income, expense), income, expense, visible.take(5))
    }

    fun visibleTransactions(transactions: List<Transaction>): List<Transaction> = visibleTransactionsInternal(transactions)

    fun filterTransactions(
        transactions: List<Transaction>,
        filter: TransactionFilter,
    ): List<Transaction> = visibleTransactionsInternal(transactions).filter { transaction ->
        (filter.from == null || !transaction.occurredOn.isBefore(filter.from)) &&
            (filter.through == null || !transaction.occurredOn.isAfter(filter.through)) &&
            (filter.type == null || transaction.type == filter.type) &&
            (filter.categoryCode == null || transaction.categoryCode == filter.categoryCode)
    }

    fun formatSignedCents(cents: Long): String {
        val negative = cents < 0
        val magnitude = if (negative) Math.negateExact(cents) else cents
        return "${if (negative) "-" else ""}${magnitude / 100}.${(magnitude % 100).toString().padStart(2, '0')}"
    }

    fun budgets(values: List<Budget>): BudgetSummary {
        val visible = values.filter { SyncPresentationPolicy.entry(it.syncState) != EntrySyncPresentation.OMIT }.sortedBy { it.categoryCode }
        val limits = visible.fold(0L) { total, budget -> Math.addExact(total, budget.limitCents) }
        val spent = visible.fold(0L) { total, budget -> Math.addExact(total, budget.spentCents) }
        return BudgetSummary(limits, spent, Math.subtractExact(limits, spent), visible)
    }

    fun budgetProgress(spentCents: Long, limitCents: Long): Float {
        if (limitCents <= 0) return 0f
        return (spentCents.toDouble() / limitCents.toDouble()).coerceIn(0.0, 1.0).toFloat()
    }

    private fun visibleTransactionsInternal(transactions: List<Transaction>): List<Transaction> = transactions
        .asSequence()
        .filter { SyncPresentationPolicy.entry(it.syncState) != EntrySyncPresentation.OMIT }
        .sortedWith(compareByDescending<Transaction> { it.occurredOn }.thenByDescending { it.localId })
        .toList()

    private fun sum(transactions: List<Transaction>): Long =
        transactions.fold(0L) { total, transaction -> Math.addExact(total, transaction.amount.cents) }
}
