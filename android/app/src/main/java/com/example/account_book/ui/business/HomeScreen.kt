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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeScreen(state: BusinessUiState, onAddTransaction: () -> Unit) {
    val summary = ProductBookPresentation.home(state.transactions)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("余额", style = MaterialTheme.typography.labelLarge)
                Text("¥${ProductBookPresentation.formatSignedCents(summary.balanceCents)}", style = MaterialTheme.typography.headlineMedium)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.weight(1f)) {
                Column(Modifier.padding(12.dp)) {
                    Text("收入")
                    Text("+¥${ProductBookPresentation.formatSignedCents(summary.incomeCents)}", color = INCOME_COLOR)
                }
            }
            Card(Modifier.weight(1f)) {
                Column(Modifier.padding(12.dp)) {
                    Text("支出")
                    Text("-¥${ProductBookPresentation.formatSignedCents(summary.expenseCents)}", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Button(
            onClick = onAddTransaction,
            enabled = state.canWrite && !state.submitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("记一笔") }
        Text("近期账目", style = MaterialTheme.typography.titleMedium)
        summary.recent.forEach { transaction ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(state.categoryName(transaction.categoryCode))
                    Text(transaction.occurredOn.toString())
                }
                Text(
                    "${if (transaction.type == com.example.account_book.data.user.CategoryType.INCOME) "+" else "-"}¥${transaction.amount.toDecimalString()}",
                    color = if (transaction.type == com.example.account_book.data.user.CategoryType.INCOME) INCOME_COLOR else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private val INCOME_COLOR = Color(0xFF2E7D32)
