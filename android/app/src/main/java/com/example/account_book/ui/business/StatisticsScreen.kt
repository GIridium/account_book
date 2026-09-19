package com.example.account_book.ui.business

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.theme.AccountBookTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.YearMonth
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.max

private enum class StatisticsTab(val label: String) { OVERVIEW("总览"), TREND("趋势"), CATEGORY("分类") }
private val chartColors = listOf(Color(0xFF167BFF), Color(0xFF8B5CF6), Color(0xFF0F9D8A), Color(0xFFF59E0B), Color(0xFFE45756), Color(0xFF7C5CFC))
private val incomeColor = Color(0xFF26835B)
private val expenseColor = Color(0xFF167BFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatisticsScreen(state: BusinessUiState) {
    var tab by remember { mutableStateOf(StatisticsTab.OVERVIEW) }
    val defaultFrom = state.budgetMonth.atDay(1)
    val defaultThrough = state.budgetMonth.atEndOfMonth()
    var from by remember(defaultFrom) { mutableStateOf(defaultFrom) }
    var through by remember(defaultThrough) { mutableStateOf(defaultThrough) }
    var datePickerFor by remember { mutableStateOf<Boolean?>(null) }
    val summary = remember(state.transactions, state.categories, from, through) {
        StatisticsPresentation.summarizeRange(state.transactions, state.categories, from, through)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 72.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatisticsTab.entries.forEach { item ->
                FilterChip(selected = tab == item, onClick = { tab = item }, label = { Text(item.label) }, modifier = Modifier.weight(1f))
            }
        }
        DateRangeSelector(summary.from, summary.through, { datePickerFor = true }, { datePickerFor = false })
        when (tab) {
            StatisticsTab.OVERVIEW -> OverviewTab(summary, onTrend = { tab = StatisticsTab.TREND }, onCategory = { tab = StatisticsTab.CATEGORY })
            StatisticsTab.TREND -> TrendTab(summary)
            StatisticsTab.CATEGORY -> CategoryTab(summary)
        }
    }
    datePickerFor?.let { isFrom ->
        val selected = if (isFrom) from else through
        val pickerState = androidx.compose.material3.rememberDatePickerState(initialSelectedDateMillis = selected.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { datePickerFor = null },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val value = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        if (isFrom) from = value else through = value
                    }
                    datePickerFor = null
                }) { Text("完成") }
            },
        ) { DatePicker(state = pickerState) }
    }
}

@Composable private fun DateRangeSelector(from: LocalDate, through: LocalDate, onFrom: () -> Unit, onThrough: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onFrom, modifier = Modifier.weight(1f)) { Text("开始\n$from") }
        OutlinedButton(onClick = onThrough, modifier = Modifier.weight(1f)) { Text("结束\n$through") }
    }
}

@Composable private fun OverviewTab(summary: StatisticsSummary, onTrend: () -> Unit, onCategory: () -> Unit) {
    Text("${summary.from.year}年${summary.from.monthValue}月总览", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Metric("收入", summary.incomeCents, Modifier.weight(1f))
        Metric("支出", summary.expenseCents, Modifier.weight(1f))
        Metric("结余", summary.balanceCents, Modifier.weight(1f))
    }
    SoftCard("收支趋势", "查看详情", onTrend) {
        if (summary.daily.all { it.incomeCents == 0L && it.expenseCents == 0L }) EmptyText("所选日期暂无收支") else MiniLineChart(summary.daily)
    }
    SoftCard("支出分类", "查看详情", onCategory) {
        if (summary.expenseByCategory.isEmpty()) EmptyText("所选日期暂无支出分类") else PieChart(summary.expenseByCategory, compact = true)
    }
    DetailsList(summary)
}

@Composable private fun TrendTab(summary: StatisticsSummary) {
    Text("每日收支趋势", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    if (summary.daily.all { it.incomeCents == 0L && it.expenseCents == 0L }) EmptyText("所选日期暂无收支") else InteractiveLineChart(summary)
    DetailsList(summary)
}

@Composable private fun CategoryTab(summary: StatisticsSummary) {
    Text("支出分类", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    if (summary.expenseByCategory.isEmpty()) EmptyText("所选日期暂无支出分类") else PieChart(summary.expenseByCategory)
    DetailsList(summary)
}

@Composable private fun SoftCard(title: String, action: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .42f)), shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onClick) { Text(action, color = Color(0xFF167BFF)) }
            }
            content()
        }
    }
}

@Composable private fun Metric(label: String, cents: Long, modifier: Modifier) = Card(modifier) {
    Column(Modifier.padding(12.dp)) {
        Text("¥${ProductBookPresentation.formatSignedCents(cents)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun MiniLineChart(points: List<StatisticsPoint>) { LineChart(points, selected = null, onSelected = {}) }

@Composable private fun InteractiveLineChart(summary: StatisticsSummary) {
    var selection by remember { mutableStateOf(StatsChartSelection()) }
    val selected = selection.indexIn(summary.daily)
    LineChart(summary.daily, selected = selected, onSelected = { index ->
        selection = StatsChartSelection().also { it.select(summary.daily, index) }
    })
    selected?.let { index ->
        summary.daily.getOrNull(index)?.let { point ->
            val dayItems = summary.details.filter { it.occurredOn == point.date }
            SelectionCard(point.date.toString(), dayItems.formatCategoryAmounts(point.incomeCents, point.expenseCents, summary))
        }
    }
}

private fun List<Transaction>.formatCategoryAmounts(income: Long, expense: Long, summary: StatisticsSummary): String {
    val categories = groupBy { it.categoryCode }.entries.joinToString(" · ") { (code, items) ->
        val amount = items.sumOf { it.amount.cents }
        "${summary.categoryName(code)} ¥${ProductBookPresentation.formatSignedCents(amount)}"
    }
    return "收入 ¥${ProductBookPresentation.formatSignedCents(income)} · 支出 ¥${ProductBookPresentation.formatSignedCents(expense)}" + if (categories.isEmpty()) "" else "\n$categories"
}

@Composable private fun LineChart(points: List<StatisticsPoint>, selected: Int?, onSelected: (Int) -> Unit) {
    val maxValue = max(1L, points.maxOfOrNull { max(it.incomeCents, it.expenseCents) } ?: 1L)
    val clickable = points.isNotEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = "折线图，真实日期横轴，等距金额纵轴" }
                .then(if (clickable) Modifier.pointerInput(points) { detectTapGestures { offset -> StatsChartGeometry.nearestIndex(offset.x, size.width.toFloat(), points.size)?.let(onSelected) } } else Modifier),
        ) {
            if (points.isEmpty() || !StatsChartGeometry.hasValidWidth(size.width)) return@Canvas
            val left = StatsChartGeometry.left
            val top = 12f
            val chartHeight = size.height - 28f
            repeat(4) { i ->
                val y = top + chartHeight * i / 3f
                drawLine(Color.LightGray.copy(alpha = .55f), Offset(left, y), Offset(StatsChartGeometry.right(size.width), y), 1f)
            }
            fun point(value: Long, i: Int) = Offset(StatsChartGeometry.pointX(size.width, points.size, i), top + chartHeight - value.toFloat() / maxValue * chartHeight)
            listOf(points.map { it.incomeCents } to incomeColor, points.map { it.expenseCents } to expenseColor).forEach { (values, color) ->
                values.windowed(2).forEachIndexed { i, pair -> drawLine(color, point(pair[0], i), point(pair[1], i + 1), 4f) }
                values.forEachIndexed { i, value -> drawCircle(color, 4f, point(value, i)) }
            }
            selected?.takeIf { it in points.indices }?.let { index ->
                val point = points[index]
                drawCircle(Color.White, 8f, point(max(point.incomeCents, point.expenseCents), index))
                drawCircle(expenseColor, 5f, point(max(point.incomeCents, point.expenseCents), index))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("¥${ProductBookPresentation.formatSignedCents(maxValue)}", style = MaterialTheme.typography.labelSmall)
            Text("¥0", style = MaterialTheme.typography.labelSmall)
        }
        DateAxis(points.map { it.date })
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Legend(incomeColor, "收入"); Legend(expenseColor, "支出") }
    }
}

@Composable private fun DateAxis(dates: List<LocalDate>) {
    if (dates.isEmpty()) return
    val labels = dates.mapIndexedNotNull { index, date -> if (index == 0 || index == dates.lastIndex || index == dates.size / 2) date else null }.distinct()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { labels.forEach { Text(it.toString(), style = MaterialTheme.typography.labelSmall) } }
}

@Composable private fun PieChart(items: List<CategoryStatistic>, compact: Boolean = false) {
    var selected by remember(items) { mutableStateOf<Int?>(null) }
    val total = items.sumOf { it.cents }.coerceAtLeast(1L)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(if (compact) 150.dp else 190.dp).semantics { contentDescription = "支出分类实心饼图，可点击扇形" }.pointerInput(items) {
            detectTapGestures { offset ->
                val center = Offset(size.width / 2f, size.height / 2f)
                val angle = ((Math.toDegrees(atan2((offset.y - center.y).toDouble(), (offset.x - center.x).toDouble())) + 450) % 360).toFloat()
                var cursor = 0f
                items.forEachIndexed { index, item ->
                    val sweep = item.cents.toFloat() / total * 360f
                    if (angle >= cursor && angle < cursor + sweep) selected = index
                    cursor += sweep
                }
            }
        }) {
            var start = -90f
            items.forEachIndexed { index, item ->
                val sweep = item.cents.toFloat() / total * 360f
                drawArc(chartColors[index % chartColors.size], start, sweep, true)
                start += sweep
            }
        }
        Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { index, item -> Legend(chartColors[index % chartColors.size], "${item.name}  ¥${ProductBookPresentation.formatSignedCents(item.cents)}  ${(item.cents * 100 / total)}%") }
        }
    }
    selected?.let { index -> items.getOrNull(index)?.let { SelectionCard(it.name, "¥${ProductBookPresentation.formatSignedCents(it.cents)} · ${(it.cents * 100 / total)}%") } }
}

@Composable private fun DetailsList(summary: StatisticsSummary) {
    Text("账目详情", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    if (summary.details.isEmpty()) EmptyText("所选日期暂无账目") else summary.details.forEach { item ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(item.occurredOn.toString()); Text(summary.categoryName(item.categoryCode), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text("${if (item.type == CategoryType.INCOME) "+" else "-"}¥${item.amount.toDecimalString()}")
        }
    }
}

@Composable private fun SelectionCard(title: String, body: String) = Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp)) { Column(Modifier.padding(12.dp)) { Text(title, fontWeight = FontWeight.Bold); Text(body) } }
@Composable private fun EmptyText(text: String) = Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f), shape = RoundedCornerShape(14.dp)) { Text(text, Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
@Composable private fun Legend(color: Color, label: String) = Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).background(color, CircleShape)); Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall) }

@Preview(name = "统计总览 · 多日期示例", widthDp = 390, heightDp = 844)
@Composable private fun StatisticsOverviewPreview() = StatisticsPreview(StatisticsTab.OVERVIEW, false)
@Preview(name = "统计趋势 · 多日期示例", widthDp = 390, heightDp = 844)
@Composable private fun StatisticsTrendPreview() = StatisticsPreview(StatisticsTab.TREND, false)
@Preview(name = "统计分类 · 多分类示例", widthDp = 390, heightDp = 844)
@Composable private fun StatisticsCategoryPreview() = StatisticsPreview(StatisticsTab.CATEGORY, false)
@Preview(name = "统计空态", widthDp = 390, heightDp = 844)
@Composable private fun StatisticsEmptyPreview() = StatisticsPreview(StatisticsTab.OVERVIEW, true)

@Composable private fun StatisticsPreview(tab: StatisticsTab, empty: Boolean) {
    val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
    val transport = Category("expense.transport", "交通", CategoryType.EXPENSE, null, true)
    val shopping = Category("expense.shopping", "购物", CategoryType.EXPENSE, null, true)
    val salary = Category("income.salary", "工资", CategoryType.INCOME, null, true)
    val bonus = Category("income.bonus", "奖金", CategoryType.INCOME, null, true)
    val categories = listOf(food, transport, shopping, salary, bonus)
    val transactions = if (empty) emptyList() else listOf(
        previewTransaction(1, food, "36.00", "2026-09-02"), previewTransaction(2, transport, "18.00", "2026-09-06"),
        previewTransaction(3, shopping, "86.00", "2026-09-12"), previewTransaction(4, salary, "12800.00", "2026-09-15"),
        previewTransaction(5, food, "42.00", "2026-09-18"), previewTransaction(6, bonus, "680.00", "2026-09-24"),
        previewTransaction(7, transport, "12.50", "2026-09-27"), previewTransaction(8, shopping, "155.00", "2026-09-29"),
    )
    val state = BusinessUiState(categories = categories, transactions = transactions, budgetMonth = YearMonth.of(2026, 9))
    AccountBookTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { Column(Modifier.padding(16.dp)) { Text("统计 · Preview 示例 · 非真实账户", style = MaterialTheme.typography.bodySmall); Spacer(Modifier.height(12.dp)); PreviewStatisticsContent(state, tab) } } }
}

@Composable private fun PreviewStatisticsContent(state: BusinessUiState, tab: StatisticsTab) {
    val from = state.budgetMonth.atDay(1)
    val summary = StatisticsPresentation.summarizeRange(state.transactions, state.categories, from, state.budgetMonth.atEndOfMonth())
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { StatisticsTab.entries.forEach { FilterChip(selected = it == tab, onClick = {}, label = { Text(it.label) }, modifier = Modifier.weight(1f)) } }
        DateRangeSelector(summary.from, summary.through, {}, {})
        when (tab) {
            StatisticsTab.OVERVIEW -> OverviewTab(summary, {}, {})
            StatisticsTab.TREND -> TrendTab(summary)
            StatisticsTab.CATEGORY -> CategoryTab(summary)
        }
    }
}

private fun previewTransaction(id: Long, category: Category, amount: String, date: String) = Transaction(UUID(0, id), null, "personal", UUID(1, id), MoneyCents.parse(amount), category.code, category.type, null, null, LocalDate.parse(date), 0, UserSyncState.SYNCED)
