package com.example.account_book

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.tooling.preview.Preview
import com.example.account_book.ui.theme.AccountBookTheme
import com.example.account_book.ui.business.ProductNavigationBar
import com.example.account_book.ui.business.ProductDestination
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.res.painterResource
import com.example.account_book.ui.theme.categoryIcon
import com.example.account_book.ui.theme.ProductIcon
import com.example.account_book.ui.theme.ProductIcons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AddTransactionScreen(
    categories: List<Category>,
    initial: Transaction? = null,
    onSave: (NewTransaction) -> Unit,
    onDismiss: () -> Unit,
    clock: Clock = Clock.systemUTC(),
    bookLabel: String = "日常 · 私人账本",
    submitting: Boolean = false,
    saveNotice: String? = null,
) {
    var amount by remember(initial) { mutableStateOf(initial?.amount?.toDecimalString().orEmpty()) }
    var selected by remember(initial) { mutableStateOf(categories.firstOrNull { it.code == initial?.categoryCode } ?: categories.firstOrNull { it.isActive && it.type == CategoryType.EXPENSE } ?: categories.firstOrNull { it.isActive }) }
    var remark by remember(initial) { mutableStateOf(initial?.remark.orEmpty()) }
    var error by remember { mutableStateOf(false) }
    var occurredOn by remember(initial) { mutableStateOf(initial?.occurredOn ?: LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai")))) }
    var choosingDate by remember(initial) { mutableStateOf(false) }
    var type by remember(initial) { mutableStateOf(selected?.type ?: CategoryType.EXPENSE) }
    val currentSelection = categories.firstOrNull { it.code == selected?.code && it.isActive && it.type == type }
    val visibleCategories = categories.filter { it.isActive && it.type == type }

    BackHandler { if (choosingDate) choosingDate = false else if (!submitting) onDismiss() }
    Surface(Modifier.fillMaxSize().imePadding(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss, enabled = !submitting) { ProductIcon(ProductIcons.Back, "返回") }
                Text(if (initial == null) "记一笔" else "编辑账目", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))

            }
            Text("AI 记账暂未开放", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp))
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                listOf(CategoryType.EXPENSE to "支出", CategoryType.INCOME to "收入").forEach { (value, label) ->
                    val active = type == value
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        color = if (active) Color(0xFF167BFF) else MaterialTheme.colorScheme.surface,
                        contentColor = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Box(
                            Modifier.fillMaxWidth().selectable(
                                selected = active,
                                role = androidx.compose.ui.semantics.Role.Tab,
                                onClick = { type = value; selected = categories.firstOrNull { it.isActive && it.type == value } },
                            ).heightIn(min = 48.dp).padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("¥", fontSize = 28.sp, modifier = Modifier.padding(end = 12.dp))
                BasicTextField(amount, { amount = it; error = false }, Modifier.weight(1f).semantics { contentDescription = "金额" }, textStyle = LocalTextStyle.current.copy(fontSize = 36.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                    decorationBox = { inner -> if (amount.isEmpty()) Text("0.00", fontSize = 36.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); inner() })
            }
            HorizontalDivider()
            if (error) Text("请输入有效金额", color = MaterialTheme.colorScheme.error)

            Text("类别", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 5, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleCategories.forEach { category ->
                    val active = category.code == selected?.code
                    Column(Modifier.widthIn(min = 52.dp, max = 64.dp).selectable(active, onClick = { selected = category }).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(shape = RoundedCornerShape(14.dp), color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                            Icon(painterResource(categoryIcon(category.code)), null, Modifier.padding(12.dp).size(24.dp))
                        }
                        Text(category.name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            ListItem(headlineContent = { Text("账本") }, supportingContent = { Text(bookLabel) }, trailingContent = { Text("不可切换", color = MaterialTheme.colorScheme.onSurfaceVariant) })
            ListItem(headlineContent = { Text("日期") }, supportingContent = { Text(occurredOn.toString()) }, leadingContent = { ProductIcon(ProductIcons.Date, null) }, modifier = Modifier.padding(top = 4.dp).clickable { choosingDate = true })
            OutlinedTextField(remark, { remark = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("备注") }, minLines = 2)
            }
                saveNotice?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp)) }
                Button(modifier = Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 52.dp), enabled = !submitting && currentSelection != null, onClick = {
                    val money = runCatching { MoneyCents.parse(amount) }.getOrNull()
                    if (money == null) error = true else onSave(NewTransaction(amount = money, categoryCode = currentSelection!!.code, type = currentSelection.type, remark = remark, merchant = initial?.merchant, occurredOn = occurredOn))
                }) { Text(if (submitting) "正在保存" else "完成", fontWeight = FontWeight.Bold) }
        }
    }
    if (choosingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = occurredOn.toEpochDay() * 86_400_000L, yearRange = 1..9999)
        DatePickerDialog(onDismissRequest = { choosingDate = false }, confirmButton = { TextButton(enabled = picker.selectedDateMillis != null, onClick = { picker.selectedDateMillis?.let { occurredOn = LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L)) }; choosingDate = false }) { Text("确定日期") } }, dismissButton = { TextButton(onClick = { choosingDate = false }) { Text("取消选择") } }) { DatePicker(state = picker) }
    }
}

@Preview(name = "新增记一笔 · 390", widthDp = 390, heightDp = 844)
@Preview(name = "新增记一笔 · 320", widthDp = 320, heightDp = 700)
@Composable
private fun AddPreview() = TransactionFormPreview(false)

@Preview(name = "编辑账目 · 390 · 示例非真实账户", widthDp = 390, heightDp = 844)
@Composable
private fun EditPreview() = TransactionFormPreview(true)

@Composable
private fun TransactionFormPreview(edit: Boolean) {
    val categories = listOf(
        "food" to "餐饮", "transport" to "交通", "shopping" to "购物", "entertainment" to "娱乐",
        "study" to "学习", "housing" to "居住", "medical" to "医疗", "other" to "其他",
    ).map { (code, name) -> Category("expense.$code", name, CategoryType.EXPENSE, null, true) } +
        listOf("salary" to "工资", "bonus" to "奖金", "investment" to "投资").map { (code, name) -> Category("income.$code", name, CategoryType.INCOME, null, true) }

    val initial = if (edit) Transaction(java.util.UUID(0, 1), 1, "personal", java.util.UUID(0, 1), MoneyCents.parse("36.00"), "expense.food", CategoryType.EXPENSE, "午餐 · Preview 非真实账户", "示例商户", LocalDate.of(2026, 9, 17), 3, com.example.account_book.data.user.UserSyncState.SYNCED) else null
    AccountBookTheme(darkTheme = false) {
        Scaffold(bottomBar = { ProductNavigationBar(ProductDestination.TRANSACTIONS) {} }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Text("Preview 示例 · 非真实账户")
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AddTransactionScreen(categories, initial, {}, {})
                }
            }
        }
    }
}
