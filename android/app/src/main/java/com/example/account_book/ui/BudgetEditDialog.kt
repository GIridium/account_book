package com.example.account_book.ui
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.domain.category.Category
@Composable internal fun BudgetEditDialog(categories:List<Category>,onSave:(String,Long)->Unit,onDismiss:()->Unit){var selected by remember(categories){mutableStateOf(categories.first())};var value by remember{mutableStateOf("")};var error by remember{mutableStateOf(false)};AlertDialog(onDismissRequest=onDismiss,title={Text("设置预算")},text={Column{CategoryDropdown(selected,categories){selected=it};OutlinedTextField(value,{value=it;error=false},Modifier.fillMaxWidth(),label={Text("额度")},isError=error,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))}},confirmButton={Button(onClick={val cents=runCatching{BudgetCents.parse(value)}.getOrNull();if(cents==null)error=true else onSave(selected.code,cents)}){Text("保存为待同步")}},dismissButton={Button(onClick=onDismiss){Text("取消")}})}
