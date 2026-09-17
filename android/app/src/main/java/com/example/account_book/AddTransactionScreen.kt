package com.example.account_book

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.CategoryDropdown
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddTransactionScreen(
    categories: List<Category>,
    initial: Transaction? = null,
    onSave: (NewTransaction) -> Unit,
    onDismiss: () -> Unit,
    clock: Clock = Clock.systemUTC(),
) {
    var amount by remember(initial) { mutableStateOf(initial?.amount?.toDecimalString().orEmpty()) }
    var selected by remember(categories, initial) {
        mutableStateOf(categories.firstOrNull { it.code == initial?.categoryCode } ?: categories.first())
    }
    var remark by remember(initial) { mutableStateOf(initial?.remark.orEmpty()) }
    var error by remember { mutableStateOf(false) }
    var occurredOn by remember(initial) {
        mutableStateOf(initial?.occurredOn ?: LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))))
    }
    var choosingDate by remember(initial) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增账目" else "编辑账目") },
        text = {
            Column {
                OutlinedTextField(amount, { amount = it; error = false }, Modifier.fillMaxWidth(),
                    label = { Text("金额") }, isError = error,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                CategoryDropdown(selected, categories) { selected = it }
                TextButton(onClick = { choosingDate = true }) { Text("发生日期：$occurredOn") }
                OutlinedTextField(remark, { remark = it }, Modifier.fillMaxWidth(), label = { Text("备注") })
            }
        },
        confirmButton = {
            Button(onClick = {
                val money = runCatching { MoneyCents.parse(amount) }.getOrNull()
                if (money == null) error = true
                else onSave(NewTransaction(amount = money, categoryCode = selected.code, type = selected.type,
                    remark = remark, merchant = initial?.merchant, occurredOn = occurredOn))
            }) { Text("保存") }
        },
        dismissButton = { Button(onClick = onDismiss) { Text("取消") } },
    )
    if (choosingDate) {
        // Material3 uses UTC midnight millis as a date-only encoding, not a business timestamp.
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = occurredOn.toEpochDay() * 86_400_000L,
            yearRange = 1..9999,
        )
        DatePickerDialog(
            onDismissRequest = { choosingDate = false },
            confirmButton = {
                TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                    picker.selectedDateMillis?.let { occurredOn = LocalDate.ofEpochDay(Math.floorDiv(it, 86_400_000L)) }
                    choosingDate = false
                }) { Text("确定日期") }
            },
            dismissButton = { TextButton(onClick = { choosingDate = false }) { Text("取消选择") } },
        ) { DatePicker(state = picker) }
    }
}
