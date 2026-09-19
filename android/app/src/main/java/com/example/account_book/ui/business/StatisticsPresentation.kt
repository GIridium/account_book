package com.example.account_book.ui.business

import com.example.account_book.data.user.CategoryType
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.transaction.Transaction
import java.time.LocalDate
import java.time.YearMonth

internal data class StatisticsPoint(val date: LocalDate, val incomeCents: Long, val expenseCents: Long) {
    fun add(type: CategoryType, cents: Long): StatisticsPoint = when (type) {
        CategoryType.INCOME -> copy(incomeCents = Math.addExact(incomeCents, cents))
        CategoryType.EXPENSE -> copy(expenseCents = Math.addExact(expenseCents, cents))
    }
}
internal data class CategoryStatistic(val code: String, val name: String, val cents: Long)
internal data class StatisticsSummary(
    val from: LocalDate,
    val through: LocalDate,
    val incomeCents: Long,
    val expenseCents: Long,
    val balanceCents: Long,
    val averageExpenseCents: Long,
    val daily: List<StatisticsPoint>,
    val expenseByCategory: List<CategoryStatistic>,
    val incomeByCategory: List<CategoryStatistic>,
    val details: List<Transaction>,
) {
    val isEmpty: Boolean get() = details.isEmpty()
    fun categoryName(code: String): String =
        (expenseByCategory + incomeByCategory).firstOrNull { it.code == code }?.name ?: "分类暂不可用"
}

internal object StatisticsPresentation {
    fun summarize(transactions: List<Transaction>, categories: List<Category>, month: YearMonth): StatisticsSummary =
        summarizeRange(transactions, categories, month.atDay(1), month.atEndOfMonth())

    fun summarizeRange(
        transactions: List<Transaction>,
        categories: List<Category>,
        from: LocalDate,
        through: LocalDate,
    ): StatisticsSummary {
        val end = maxOf(from, through)
        val start = minOf(from, through)
        val visible = ProductBookPresentation.filterTransactions(transactions, TransactionFilter(start, end))
        fun sum(type: CategoryType) = visible.filter { it.type == type }.fold(0L) { total, item -> Math.addExact(total, item.amount.cents) }
        fun grouped(type: CategoryType) = visible.filter { it.type == type }.groupBy { it.categoryCode }
            .map { (code, items) -> CategoryStatistic(code, categories.firstOrNull { it.code == code }?.name ?: "分类暂不可用", items.fold(0L) { total, item -> Math.addExact(total, item.amount.cents) }) }
            .sortedByDescending { it.cents }
        val byDate = mutableMapOf<LocalDate, StatisticsPoint>()
        visible.forEach { item ->
            val day = byDate[item.occurredOn] ?: StatisticsPoint(item.occurredOn, 0, 0)
            byDate[item.occurredOn] = day.add(item.type, item.amount.cents)
        }
        val daily = generateSequence(start) { date -> if (date < end) date.plusDays(1) else null }.map { date ->
            byDate[date] ?: StatisticsPoint(date, 0, 0)
        }.toList()
        val income = sum(CategoryType.INCOME)
        val expense = sum(CategoryType.EXPENSE)
        return StatisticsSummary(start, end, income, expense, Math.subtractExact(income, expense), if (daily.isEmpty()) 0 else expense / daily.size, daily, grouped(CategoryType.EXPENSE), grouped(CategoryType.INCOME), visible)
    }
}
