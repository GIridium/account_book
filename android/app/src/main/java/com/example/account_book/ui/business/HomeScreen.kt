package com.example.account_book.ui.business

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.theme.AccountBookTheme
import com.example.account_book.ui.theme.ProductIcon
import com.example.account_book.ui.theme.ProductIcons
import com.example.account_book.ui.theme.categoryIcon
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@Composable
internal fun HomeScreen(state: BusinessUiState, onOpenTransactions: () -> Unit = {}) {
    HomeContent(state, onOpenTransactions = onOpenTransactions)
}

@Composable
internal fun HomeAddButton(enabled: Boolean, onClick: () -> Unit) {
    FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(56.dp)) {
        ProductIcon(ProductIcons.Add, "记一笔")
    }
}

@Composable
private fun HomeContent(state: BusinessUiState, initialBudget: Boolean = false, onOpenTransactions: () -> Unit = {}) {
    var showBudget by remember { mutableStateOf(initialBudget) }
    val summary = ProductBookPresentation.home(state.transactions)
    val expenseCodes = state.categories.filter { it.type == CategoryType.EXPENSE }.map { it.code }.toSet()
    val visibleBudgets = ProductBookPresentation.budgets(state.budgets).items
    val budget = ProductBookPresentation.budgets(visibleBudgets.filter { it.categoryCode in expenseCodes })
    val month = "${state.budgetMonth.year}年${state.budgetMonth.monthValue}月"
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column {
            Text("欢迎回来", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("把生活，记得更清楚", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(shape = RoundedCornerShape(20.dp), color = Color.Transparent) {
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF167BFF), Color(0xFF005CE6)))).padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (showBudget) "月预算额度（元）" else "累计结余（元）", color = Color.White.copy(alpha = .85f), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Row(Modifier.selectableGroup().background(Color.White.copy(alpha = .24f), CircleShape).padding(3.dp)) {
                        listOf(false to "收支", true to "预算").forEach { (mode, label) ->
                            val selected = showBudget == mode
                            Box(Modifier.background(if (selected) Color.White else Color.Transparent, CircleShape)
                                .selectable(selected = selected, role = Role.Tab, onClick = { showBudget = mode })
                                .sizeIn(minWidth = 52.dp, minHeight = 48.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = if (selected) Color(0xFF0061E8) else Color.White, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(if (showBudget && budget.items.isEmpty()) "尚未设置" else ProductBookPresentation.formatSignedCents(if (showBudget) budget.limitCents else summary.balanceCents), color = Color.White, fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                Text(if (showBudget) "$month · 支出预算" else "累计收入 − 累计支出", color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (showBudget) {
                        HeroMetric("已用", budget.spentCents, Modifier.weight(1f))
                        HeroMetric("剩余", budget.remainingCents, Modifier.weight(1f))
                    } else {
                        HeroMetric("累计收入", summary.incomeCents, Modifier.weight(1f))
                        HeroMetric("累计支出", summary.expenseCents, Modifier.weight(1f))
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (showBudget) "预算概览" else "收支概览", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (showBudget) month else "累计", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
            if (showBudget && budget.items.isEmpty()) {
                Text("本月未设置预算，可在预算页设置分类额度。", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OverviewMetric(if (showBudget) "预算额度" else "累计收入", if (showBudget) budget.limitCents else summary.incomeCents, Modifier.weight(1f))
                    OverviewMetric(if (showBudget) "已用" else "累计支出", if (showBudget) budget.spentCents else summary.expenseCents, Modifier.weight(1f))
                    OverviewMetric(if (showBudget) "剩余" else "累计结余", if (showBudget) budget.remainingCents else summary.balanceCents, Modifier.weight(1f))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("最近账目", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onOpenTransactions) { Text("查看明细") }
            }
            if (summary.recent.isEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        Text("还没有账目", style = MaterialTheme.typography.titleMedium)
                        Text("从第一笔记录开始，慢慢看清收支。", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                summary.recent.forEach { transaction ->
                    val income = transaction.type == CategoryType.INCOME
                    val accent = if (income) Color(0xFF26835B) else MaterialTheme.colorScheme.primary
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(12.dp), color = accent.copy(alpha = .1f)) {
                            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                                Icon(painterResource(categoryIcon(transaction.categoryCode)), null, Modifier.size(24.dp), tint = accent)
                            }
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(state.categoryName(transaction.categoryCode), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(transaction.occurredOn.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${if (income) "+" else "-"}¥${transaction.amount.toDecimalString()}", color = if (income) Color(0xFF26835B) else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(16.dp)) {
                Text("AI 财务助手", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                Text("暂未开放", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HeroMetric(label: String, cents: Long, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.bodySmall)
        Text(ProductBookPresentation.formatSignedCents(cents), color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun OverviewMetric(label: String, cents: Long, modifier: Modifier) {
    Column(modifier) {
        Text(ProductBookPresentation.formatSignedCents(cents), style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Preview(name = "01 收支 · 示例数据", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HomeSamplePreview() = HomePreview(false, false)

@Preview(name = "02 收支 · 空数据", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HomeEmptyPreview() = HomePreview(true, false)

@Preview(name = "03 预算 · 示例数据", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HomeBudgetPreview() = HomePreview(false, true)

@Preview(name = "04 预算 · 未设置", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HomeBudgetEmptyPreview() = HomePreview(true, true)

@Composable
private fun HomePreview(empty: Boolean, budget: Boolean) {
    val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
    val salary = Category("income.salary", "工资收入", CategoryType.INCOME, null, true)
    val transport = Category("expense.transport", "交通", CategoryType.EXPENSE, null, true)
    val state = BusinessUiState(
        categories = listOf(food, salary, transport),
        transactions = if (empty) emptyList() else listOf(previewTransaction(1, food, "36.00", "2026-09-17"), previewTransaction(2, transport, "8.00", "2026-09-16"), previewTransaction(3, salary, "12800.00", "2026-09-15")),
        budgets = if (empty) emptyList() else listOf(Budget("personal", food.code, 200000, 3600, 0, UserSyncState.SYNCED), Budget("personal", transport.code, 30000, 800, 0, UserSyncState.SYNCED)),
        budgetMonth = YearMonth.of(2026, 9),
    )
    AccountBookTheme(darkTheme = false) {
        Scaffold(
            floatingActionButton = { HomeAddButton(state.canWrite && !state.submitting, {}) },
            floatingActionButtonPosition = FabPosition.End,
            bottomBar = {
                ProductNavigationBar(ProductDestination.HOME) {}
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 88.dp).padding(16.dp)) {
                Text("Preview 示例数据 · 非真实账户", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                HomeContent(state, budget)
            }
        }
    }
}

private fun previewTransaction(id: Long, category: Category, amount: String, date: String) = Transaction(
    localId = UUID(0, id), remoteId = null, bookKey = "personal", clientTransactionId = UUID(0, id),
    amount = MoneyCents.parse(amount), categoryCode = category.code, type = category.type,
    remark = null, merchant = null, occurredOn = LocalDate.parse(date), serverVersion = 0,
    syncState = UserSyncState.SYNCED,
)
