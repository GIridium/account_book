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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.budget.BudgetCents

@Composable
internal fun BudgetScreen(
    state: BusinessUiState,
    onAdd: () -> Unit,
    onDelete: (Budget) -> Unit,
) {
    Column {
        Button(
            onClick = onAdd,
            enabled = state.canWrite && !state.submitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("设置预算") }
        LazyColumn {
            items(state.budgets, key = { it.categoryCode }) { budget ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(state.categoryName(budget.categoryCode))
                            Text("已用 ¥${BudgetCents.format(budget.spentCents)}")
                            Text("额度 ¥${BudgetCents.format(budget.limitCents)}")
                        }
                        TextButton(onClick = { onDelete(budget) }, enabled = !state.submitting) { Text("删除") }
                    }
                }
            }
        }
    }
}
