package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class ProductBookPresentationTest {
    @Test
    fun homeSummaryUsesExactCentsStableRecencyAndHidesPendingDeletes() {
        val income = transaction("00000000-0000-4000-8000-000000000101", 10_001, CategoryType.INCOME, LocalDate.of(2026, 9, 1))
        val expense = transaction("00000000-0000-4000-8000-000000000102", 2_002, CategoryType.EXPENSE, LocalDate.of(2026, 9, 2))
        val deleted = transaction("00000000-0000-4000-8000-000000000103", 999, CategoryType.EXPENSE, LocalDate.of(2026, 9, 3), UserSyncState.PENDING_DELETE)

        val summary = ProductBookPresentation.home(listOf(income, deleted, expense))

        assertEquals(10_001, summary.incomeCents)
        assertEquals(2_002, summary.expenseCents)
        assertEquals(7_999, summary.balanceCents)
        assertEquals(listOf(expense.localId, income.localId), summary.recent.map { it.localId })
    }

    @Test
    fun transactionFilterCombinesDateTypeAndCategory() {
        val wanted = transaction("00000000-0000-4000-8000-000000000111", 100, CategoryType.EXPENSE, LocalDate.of(2026, 9, 1), category = "expense.food")
        val otherType = transaction("00000000-0000-4000-8000-000000000112", 100, CategoryType.INCOME, LocalDate.of(2026, 9, 1), category = "income.salary")
        val result = ProductBookPresentation.filterTransactions(
            listOf(otherType, wanted),
            TransactionFilter(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), CategoryType.EXPENSE, "expense.food"),
        )
        assertEquals(listOf(wanted.localId), result.map { it.localId })
    }

    @Test
    fun customStartDateIncludesStartAndHasNoUpperBound() {
        val before = transaction("00000000-0000-4000-8000-000000000121", 100, CategoryType.EXPENSE, LocalDate.of(2026, 8, 31))
        val start = transaction("00000000-0000-4000-8000-000000000122", 100, CategoryType.EXPENSE, LocalDate.of(2026, 9, 1))
        val future = transaction("00000000-0000-4000-8000-000000000123", 100, CategoryType.EXPENSE, LocalDate.of(2027, 1, 1))

        val result = ProductBookPresentation.filterTransactions(
            listOf(before, start, future),
            TransactionFilter(from = LocalDate.of(2026, 9, 1), through = null),
        )

        assertEquals(listOf(future.localId, start.localId), result.map { it.localId })
    }

    private fun transaction(
        id: String,
        cents: Long,
        type: CategoryType,
        date: LocalDate,
        state: UserSyncState = UserSyncState.SYNCED,
        category: String = if (type == CategoryType.INCOME) "income.salary" else "expense.food",
    ) = Transaction(
        UUID.fromString(id), null, "personal", UUID.randomUUID(), MoneyCents.fromCents(cents), category,
        type, null, null, date, 1, state,
    )
}
