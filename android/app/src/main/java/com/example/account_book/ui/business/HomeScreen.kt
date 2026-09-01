package com.example.account_book.ui.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeScreen(state: BusinessUiState, onAddTransaction: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("本月概览", style = MaterialTheme.typography.titleMedium)
                Text("收入与支出会根据本地账目实时更新")
            }
        }
        Button(
            onClick = onAddTransaction,
            enabled = state.canWrite && !state.submitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("记一笔") }
        Text("近期账目", style = MaterialTheme.typography.titleMedium)
        state.transactions.take(5).forEach { transaction ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(state.categoryName(transaction.categoryCode))
                Text("¥${transaction.amount.toDecimalString()}")
            }
        }
    }
}
