package com.example.account_book.ui.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    val summary = ProductBookPresentation.budgets(state.budgets)
    Column {
        Card(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("预算概览", style = MaterialTheme.typography.titleMedium)
                Text("总额度 ¥${ProductBookPresentation.formatSignedCents(summary.limitCents)}")
                Text("已用 ¥${ProductBookPresentation.formatSignedCents(summary.spentCents)}")
                Text("剩余 ¥${ProductBookPresentation.formatSignedCents(summary.remainingCents)}")
            }
        }
        Button(
            onClick = onAdd,
            enabled = state.canWrite && !state.submitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("设置预算") }
        if (!state.canWrite) TextButton(onClick = onRetryCategories) { Text("重试分类更新") }
        LazyColumn {
            items(summary.items, key = { it.categoryCode }) { budget ->
                val categoryActive = state.categories.any { it.code == budget.categoryCode && it.isActive }
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(state.categoryName(budget.categoryCode))
                            Text("¥${BudgetCents.format(budget.spentCents)} / ¥${BudgetCents.format(budget.limitCents)}")
                        }
                        LinearProgressIndicator(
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
}
