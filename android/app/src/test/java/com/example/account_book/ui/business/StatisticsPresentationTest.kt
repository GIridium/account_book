package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

class StatisticsPresentationTest {
    @Test fun summarizeFiltersMonthAndUsesExactCents() {
        val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
        val salary = Category("income.salary", "工资", CategoryType.INCOME, null, true)
        val result = StatisticsPresentation.summarize(listOf(tx(1, "12.01", food, LocalDate.of(2026, 9, 1)), tx(2, "100.00", salary, LocalDate.of(2026, 9, 2)), tx(3, "999.99", food, LocalDate.of(2026, 8, 31))), listOf(food, salary), YearMonth.of(2026, 9))
        assertEquals(1201L, result.expenseCents)
        assertEquals(10000L, result.incomeCents)
        assertEquals(40L, result.averageExpenseCents)
        assertEquals(1, result.expenseByCategory.size)
    }

    @Test fun summarizeRangeUsesInclusiveDatesAndRecentFirstDetails() {
        val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
        val result = StatisticsPresentation.summarizeRange(
            listOf(
                tx(1, "3.00", food, LocalDate.of(2026, 9, 10)),
                tx(2, "4.00", food, LocalDate.of(2026, 9, 12)),
                tx(3, "99.00", food, LocalDate.of(2026, 9, 13)),
            ), listOf(food), LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 12),
        )
        assertEquals(700L, result.expenseCents)
        assertEquals(3, result.daily.size)
        assertEquals(listOf(LocalDate.of(2026, 9, 12), LocalDate.of(2026, 9, 10)), result.details.map { it.occurredOn })
        assertEquals("餐饮", result.expenseByCategory.single().name)
    }

    @Test fun dailyAggregationIncludesBoundariesAndExcludesPendingDelete() {
        val start = LocalDate.of(2026, 9, 10)
        val end = start.plusDays(2)
        val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
        val travel = Category("expense.travel", "交通", CategoryType.EXPENSE, null, true)
        val salary = Category("income.salary", "工资", CategoryType.INCOME, null, true)
        val result = StatisticsPresentation.summarizeRange(listOf(
            tx(1, "1.01", food, start), tx(2, "2.02", food, start),
            tx(3, "3.03", travel, start), tx(4, "10.00", salary, start),
            tx(5, "4.00", food, end),
            tx(6, "99.00", food, start, UserSyncState.PENDING_DELETE),
            tx(7, "99.00", food, start.minusDays(1)), tx(8, "99.00", salary, end.plusDays(1)),
        ), listOf(food, travel, salary), end, start)
        assertEquals(listOf(StatisticsPoint(start, 1000, 606), StatisticsPoint(start.plusDays(1), 0, 0), StatisticsPoint(end, 0, 400)), result.daily)
        assertEquals(1006L, result.expenseCents)
        assertEquals(1000L, result.incomeCents)
        assertEquals(-6L, result.balanceCents)
        assertEquals(335L, result.averageExpenseCents)
        assertEquals(5, result.details.size)
        assertEquals(listOf(703L, 303L), result.expenseByCategory.map { it.cents })
    }

    @Test fun maximumDateSingleDayIsInclusiveWithoutAdvancingPastIt() {
        val result = StatisticsPresentation.summarizeRange(emptyList(), emptyList(), LocalDate.MAX, LocalDate.MAX)
        assertEquals(listOf(StatisticsPoint(LocalDate.MAX, 0, 0)), result.daily)
        assertEquals(0L, result.averageExpenseCents)
    }

    @Test fun dailyCheckedAdditionKeepsLongBoundaryExact() {
        val point = StatisticsPoint(LocalDate.of(2026, 9, 1), Long.MAX_VALUE - 1, Long.MAX_VALUE - 1)
        assertEquals(Long.MAX_VALUE, point.add(CategoryType.INCOME, 1).incomeCents)
        assertEquals(Long.MAX_VALUE, point.add(CategoryType.EXPENSE, 1).expenseCents)
    }

    @Test(expected = ArithmeticException::class) fun dailyIncomeOverflowIsRejected() {
        StatisticsPoint(LocalDate.of(2026, 9, 1), Long.MAX_VALUE, 0).add(CategoryType.INCOME, 1)
    }

    @Test(expected = ArithmeticException::class) fun dailyExpenseOverflowIsRejected() {
        StatisticsPoint(LocalDate.of(2026, 9, 1), 0, Long.MAX_VALUE).add(CategoryType.EXPENSE, 1)
    }

    private fun tx(id: Long, amount: String, category: Category, date: LocalDate, syncState: UserSyncState = UserSyncState.SYNCED) = Transaction(UUID(0, id), null, "personal", UUID(1, id), MoneyCents.parse(amount), category.code, category.type, null, null, date, 0, syncState)
}
