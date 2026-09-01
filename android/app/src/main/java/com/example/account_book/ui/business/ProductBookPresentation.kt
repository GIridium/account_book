package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.transaction.Transaction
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

internal object ProductBookPresentation {
    fun home(transactions: List<Transaction>): HomeSummary {
        val visible = visibleTransactions(transactions)
        val income = sum(visible.filter { it.type == CategoryType.INCOME })
        val expense = sum(visible.filter { it.type == CategoryType.EXPENSE })
        return HomeSummary(Math.subtractExact(income, expense), income, expense, visible.take(5))
    }

    fun filterTransactions(
        transactions: List<Transaction>,
        filter: TransactionFilter,
    ): List<Transaction> = visibleTransactions(transactions).filter { transaction ->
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

    private fun visibleTransactions(transactions: List<Transaction>): List<Transaction> = transactions
        .asSequence()
        .filter { it.syncState != UserSyncState.PENDING_DELETE }
        .sortedWith(compareByDescending<Transaction> { it.occurredOn }.thenByDescending { it.localId })
        .toList()

    private fun sum(transactions: List<Transaction>): Long =
        transactions.fold(0L) { total, transaction -> Math.addExact(total, transaction.amount.cents) }
}
