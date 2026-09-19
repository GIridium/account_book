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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.account_book.ui.theme.CategoryLabel
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.data.user.CategoryType
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.ui.sync.EntrySyncPresentation
import com.example.account_book.ui.sync.SyncPresentationPolicy

@Composable
internal fun BudgetScreen(
    state: BusinessUiState,
    onAdd: () -> Unit,
    onEdit: (Budget) -> Unit,
    onDelete: (Budget) -> Unit,
    onRetryCategories: () -> Unit,
) {
    val expenseCodes = state.categories.filter { it.type == CategoryType.EXPENSE }.map { it.code }.toSet()
    val visible = ProductBookPresentation.budgets(state.budgets).items
    val summary = ProductBookPresentation.budgets(visible.filter { it.categoryCode in expenseCodes })
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column {
                Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("${state.budgetMonth.year}年${state.budgetMonth.monthValue}月支出预算", style = MaterialTheme.typography.titleMedium)
                        Text("总额度 ¥${ProductBookPresentation.formatSignedCents(summary.limitCents)}")
                        Text("已用 ¥${ProductBookPresentation.formatSignedCents(summary.spentCents)}")
                        Text("剩余 ¥${ProductBookPresentation.formatSignedCents(summary.remainingCents)}")
                    }
                }
                Button(
                    onClick = onAdd,
                    enabled = state.categories.any { it.isActive && it.type == CategoryType.EXPENSE } && !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("设置预算") }
                if (!state.canWrite) TextButton(onClick = onRetryCategories) { Text("重试分类更新") }
            }
        }
        items(visible, key = { it.categoryCode }) { budget ->
            val expenseBudget = budget.categoryCode in expenseCodes
            val categoryActive = state.categories.any { it.code == budget.categoryCode && it.isActive && expenseBudget }
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        CategoryLabel(budget.categoryCode, state.categoryName(budget.categoryCode))
                        Text("¥${ProductBookPresentation.formatSignedCents(budget.spentCents)} / ¥${BudgetCents.format(budget.limitCents)}")
                    }
                    if (!expenseBudget) Text("历史非支出预算，不计入支出预算汇总；可主动删除")
                    if (expenseBudget) Text("分类剩余 ¥${ProductBookPresentation.formatSignedCents(budget.limitCents - budget.spentCents)}")
                    if (expenseBudget) LinearProgressIndicator(
                        progress = { ProductBookPresentation.budgetProgress(budget.spentCents, budget.limitCents) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (SyncPresentationPolicy.entry(budget.syncState) == EntrySyncPresentation.NEEDS_ACTION) {
                        Text("需要处理")
                    }
                    Row {
                        TextButton(
                            onClick = { onEdit(budget) },
                            enabled = categoryActive && !state.submitting,
                        ) { Text("编辑") }
                        TextButton(onClick = { onDelete(budget) }, enabled = !state.submitting) { Text("删除") }
                    }
                }
            }
        }
    }
}
