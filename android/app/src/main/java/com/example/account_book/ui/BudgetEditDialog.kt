package com.example.account_book.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.domain.category.Category

@Composable
internal fun BudgetEditDialog(
    categories: List<Category>,
    initial: Budget? = null,
    onSave: (String, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(categories, initial) {
        mutableStateOf(categories.firstOrNull { it.code == initial?.categoryCode } ?: categories.first())
    }
    var value by remember(initial) { mutableStateOf(initial?.let { BudgetCents.format(it.limitCents) }.orEmpty()) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "设置预算" else "编辑预算") },
        text = {
            Column {
                CategoryDropdown(selected, categories) { selected = it }
                OutlinedTextField(
                    value,
                    { value = it; error = false },
                    Modifier.fillMaxWidth(),
                    label = { Text("额度") },
                    isError = error,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val cents = runCatching { BudgetCents.parse(value) }.getOrNull()
                if (cents == null) error = true else onSave(selected.code, cents)
            }) { Text("保存") }
        },
        dismissButton = { Button(onClick = onDismiss) { Text("取消") } },
    )
}
