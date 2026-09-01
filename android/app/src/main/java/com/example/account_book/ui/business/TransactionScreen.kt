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
import com.example.account_book.domain.transaction.Transaction

@Composable
internal fun TransactionScreen(
    state: BusinessUiState,
    onAdd: () -> Unit,
    onEdit: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit,
) {
    Column {
        Button(
            onClick = onAdd,
            enabled = state.canWrite && !state.submitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("新增账目") }
        LazyColumn {
            items(state.transactions, key = { it.localId }) { transaction ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(state.categoryName(transaction.categoryCode))
                            transaction.remark?.takeIf(String::isNotBlank)?.let { Text(it) }
                            Text("¥${transaction.amount.toDecimalString()}")
                        }
                        TextButton(
                            onClick = { onEdit(transaction) },
                            enabled = state.canWrite && !state.submitting,
                        ) { Text("编辑") }
                        TextButton(onClick = { onDelete(transaction) }, enabled = !state.submitting) { Text("删除") }
                    }
                }
            }
        }
    }
}
