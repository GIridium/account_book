package com.example.account_book.ui.business

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.material3.Icon
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.sync.EntrySyncPresentation
import com.example.account_book.ui.sync.SyncPresentationPolicy
import com.example.account_book.ui.theme.AccountBookTheme
import com.example.account_book.ui.theme.ProductIcon
import com.example.account_book.ui.theme.ProductIcons
import com.example.account_book.ui.theme.categoryIcon
import java.time.LocalDate
import java.util.UUID

@Composable
internal fun TransactionScreen(
    state: BusinessUiState,
    onAdd: () -> Unit,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
    onRetryCategories: () -> Unit,
    title: String = "账目明细",
) {
    var filter by remember { mutableStateOf(TransactionFilter()) }
    TransactionContent(
        state = state,
        filter = filter,
        onFilterChange = { filter = it },
        onAdd = onAdd,
        onEdit = onEdit,
        onDelete = onDelete,
        onRetryCategories = onRetryCategories,
        title = title,
    )
}

@Composable
private fun TransactionContent(
    state: BusinessUiState,
    filter: TransactionFilter,
    onFilterChange: (TransactionFilter) -> Unit,
    onAdd: () -> Unit,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
    onRetryCategories: () -> Unit,
    title: String = "账目明细",
) {
    val transactions = ProductBookPresentation.filterTransactions(state.transactions, filter)
    val visibleTransactions = ProductBookPresentation.filterTransactions(state.transactions, TransactionFilter())
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Button(
                    onClick = onAdd,
                    enabled = state.canWrite && !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("新增账目") }
                if (!state.canWrite) {
                    TextButton(onClick = onRetryCategories) {
                        ProductIcon(ProductIcons.Refresh, "")
                        Spacer(Modifier.width(6.dp))
                        Text("重试分类更新")
                    }
                }
                FilterSection(filter, state, onFilterChange)
            }
        }
        if (transactions.isEmpty() && visibleTransactions.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("没有符合条件的账目", style = MaterialTheme.typography.titleMedium)
                        Text("调整收支、日期或分类筛选后再试。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        items(transactions, key = { it.localId }) { transaction ->
            TransactionCard(
                transaction = transaction,
                categoryName = state.categoryName(transaction.categoryCode),
                categoryActive = state.categories.any { it.code == transaction.categoryCode && it.isActive },
                submitting = state.submitting,
                onEdit = { onEdit(transaction) },
                onDelete = { onDelete(transaction) },
            )
        }
    }
}

private enum class DateFilterMode { ALL, MONTH, START }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSection(
    filter: TransactionFilter,
    state: BusinessUiState,
    onFilterChange: (TransactionFilter) -> Unit,
) {
    var dateMode by remember { mutableStateOf(if (filter.from == null) DateFilterMode.ALL else if (filter.through == null) DateFilterMode.START else DateFilterMode.MONTH) }
    var choosingStart by remember { mutableStateOf(false) }
    if (choosingStart) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = (filter.from ?: LocalDate.now()).toEpochDay() * 86_400_000L, yearRange = 1..9999)
        DatePickerDialog(
            onDismissRequest = { choosingStart = false },
            confirmButton = {
                TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                    picker.selectedDateMillis?.let {
                        onFilterChange(filter.copy(from = LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L)), through = null))
                        dateMode = DateFilterMode.START
                    }
                    choosingStart = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { choosingStart = false }) { Text("取消") } },
        ) { DatePicker(picker, title = { Text("自定义日期", Modifier.padding(24.dp)) }) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("筛选账目", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(filter.type == null, { onFilterChange(filter.copy(type = null)) }, { Text("全部") }) }
                item { FilterChip(filter.type == CategoryType.INCOME, { onFilterChange(filter.copy(type = CategoryType.INCOME)) }, { Text("收入") }) }
                item { FilterChip(filter.type == CategoryType.EXPENSE, { onFilterChange(filter.copy(type = CategoryType.EXPENSE)) }, { Text("支出") }) }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(dateMode == DateFilterMode.ALL, { dateMode = DateFilterMode.ALL; onFilterChange(filter.copy(from = null, through = null)) }, { Text("全部日期") }) }
                item {
                    FilterChip(dateMode == DateFilterMode.MONTH, {
                        val today = LocalDate.now()
                        dateMode = DateFilterMode.MONTH
                        onFilterChange(filter.copy(from = today.withDayOfMonth(1), through = today))
                    }, { Text("本月") })
                }
                item {
                    FilterChip(dateMode == DateFilterMode.START, { choosingStart = true }, {
                        Text(if (dateMode == DateFilterMode.START) "自定义日期 · 从 ${filter.from} 起" else "自定义日期")
                    })
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.categories.filter { it.isActive }.take(4), key = { it.code }) { category ->
                    FilterChip(
                        selected = filter.categoryCode == category.code,
                        onClick = { onFilterChange(filter.copy(categoryCode = category.code.takeUnless { it == filter.categoryCode })) },
                        label = { Text(category.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionCard(
    transaction: Transaction,
    categoryName: String,
    categoryActive: Boolean,
    submitting: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val income = transaction.type == CategoryType.INCOME
    val accent = if (income) Color(0xFF23845B) else MaterialTheme.colorScheme.error
    val amount = "${if (income) "+" else "-"}¥${transaction.amount.toDecimalString()}"
    Card(
        onClick = onEdit,
        enabled = categoryActive && !submitting,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Surface(shape = RoundedCornerShape(14.dp), color = accent.copy(alpha = .11f)) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(categoryIcon(transaction.categoryCode)), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(categoryName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(transaction.occurredOn.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TransactionAmount(amount, accent)
            transaction.remark?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (SyncPresentationPolicy.entry(transaction.syncState) == EntrySyncPresentation.NEEDS_ACTION) {
                Text("需要处理", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onEdit, enabled = categoryActive && !submitting) { Text("编辑") }
                TextButton(onClick = onDelete, enabled = !submitting) { Text("删除") }
            }
        }
    }
}

@Composable
private fun TransactionAmount(amount: String, color: Color) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        val availableWidth = with(density) { maxWidth.roundToPx() }
        val fontSize = (24 downTo 12).firstOrNull { size ->
            measurer.measure(
                amount, style.copy(fontSize = size.sp), softWrap = false,
                constraints = Constraints(),
            ).size.width <= availableWidth
        } ?: 12
        Text(amount, color = color, style = style.copy(fontSize = fontSize.sp))
    }
}

@Preview(name = "01 收入支出长备注", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun TransactionSamplePreview() = TransactionPreviewContent(empty = false, filtered = false)

@Preview(name = "02 筛选无结果", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun TransactionFilteredEmptyPreview() = TransactionPreviewContent(empty = false, filtered = true)

@Preview(name = "03 小屏大字体", widthDp = 320, heightDp = 700, showBackground = true, fontScale = 1.35f)
@Composable
private fun TransactionSmallLargeTextPreview() = TransactionPreviewContent(empty = false, filtered = false)

@Preview(name = "04 空列表 · 无加载状态推断", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun TransactionEmptyPreview() = TransactionPreviewContent(empty = true, filtered = false)

@Composable
private fun TransactionPreviewContent(empty: Boolean, filtered: Boolean) {
    val food = Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)
    val salary = Category("income.salary", "工资收入", CategoryType.INCOME, null, true)
    val unknown = Category("income.legacy_bonus", "历史收入", CategoryType.INCOME, null, true)
    val transport = Category("expense.transport", "交通", CategoryType.EXPENSE, null, true)
    val state = BusinessUiState(
        categories = listOf(food, salary, transport),
        transactions = if (empty) emptyList() else listOf(
            previewTransaction(1, food, 36_00, "一段较长的备注，用来确认卡片在大字体和窄屏幕下仍然可以完整阅读。"),
            previewTransaction(2, salary, 128_000_00, null),
            previewTransaction(3, unknown, 9_999_999_99, "未知分类代码仍保留原始账目和金额。"),
        ),
    )
    val previewFilter = if (filtered) TransactionFilter(categoryCode = transport.code) else TransactionFilter()
    AccountBookTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Preview 示例数据 · 非真实账户", style = MaterialTheme.typography.bodySmall)
                TransactionContent(state, previewFilter, {}, {}, {}, {}, {})
            }
        }
    }
}

private fun previewTransaction(id: Long, category: Category, cents: Long, remark: String?) = Transaction(
    localId = UUID(0, id), remoteId = null, bookKey = "personal", clientTransactionId = UUID(0, id),
    amount = MoneyCents.fromCents(cents), categoryCode = category.code, type = category.type,
    remark = remark, merchant = null, occurredOn = LocalDate.of(2026, 9, 17), serverVersion = 0,
    syncState = UserSyncState.SYNCED,
)
