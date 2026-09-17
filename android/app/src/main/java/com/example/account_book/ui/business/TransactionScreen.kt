package com.example.account_book.ui.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.domain.transaction.Transaction
import java.time.LocalDate
import com.example.account_book.ui.sync.EntrySyncPresentation
import com.example.account_book.ui.sync.SyncPresentationPolicy

@Composable
internal fun TransactionScreen(
    state: BusinessUiState,
    onAdd: () -> Unit,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
    onRetryCategories: () -> Unit,
) {
    var filter by remember { mutableStateOf(TransactionFilter()) }
    val transactions = ProductBookPresentation.filterTransactions(state.transactions, filter)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column {
                Button(
                    onClick = onAdd,
                    enabled = state.canWrite && !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("新增账目") }
                if (!state.canWrite) TextButton(onClick = onRetryCategories) { Text("重试分类更新") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.type == null, { filter = filter.copy(type = null) }, { Text("全部") })
                    FilterChip(filter.type == CategoryType.INCOME, { filter = filter.copy(type = CategoryType.INCOME) }, { Text("收入") })
                    FilterChip(filter.type == CategoryType.EXPENSE, { filter = filter.copy(type = CategoryType.EXPENSE) }, { Text("支出") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter.from == null, { filter = filter.copy(from = null, through = null) }, { Text("全部日期") })
                    FilterChip(filter.from != null, {
                        val today = LocalDate.now()
                        filter = filter.copy(from = today.withDayOfMonth(1), through = today)
                    }, { Text("本月") })
                }
                state.categories.filter { it.isActive }.take(4).forEach { category ->
                    FilterChip(
                        selected = filter.categoryCode == category.code,
                        onClick = { filter = filter.copy(categoryCode = category.code.takeUnless { it == filter.categoryCode }) },
                        label = { Text(category.name) },
                    )
                }
            }
        }
        items(transactions, key = { it.localId }) { transaction ->
            val categoryActive = state.categories.any { it.code == transaction.categoryCode && it.isActive }
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(state.categoryName(transaction.categoryCode))
                        transaction.remark?.takeIf(String::isNotBlank)?.let { Text(it) }
                        Text(transaction.occurredOn.toString())
                        Text("${if (transaction.type == CategoryType.INCOME) "+" else "-"}¥${transaction.amount.toDecimalString()}")
                        if (SyncPresentationPolicy.entry(transaction.syncState) == EntrySyncPresentation.NEEDS_ACTION) {
                            Text("需要处理")
                        }
                    }
                    TextButton(
                        onClick = { onEdit(transaction) },
                        enabled = categoryActive && !state.submitting,
                    ) { Text("编辑") }
                    TextButton(onClick = { onDelete(transaction) }, enabled = !state.submitting) { Text("删除") }
                }
            }
        }
    }
}
