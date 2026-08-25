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
import java.time.LocalDate
@Composable internal fun AddTransactionScreen(categories: List<Category>, initial: Transaction? = null, onSave: (NewTransaction) -> Unit, onDismiss: () -> Unit) {
    var amount by remember(initial) { mutableStateOf(initial?.amount?.toDecimalString().orEmpty()) }; var selected by remember(categories,initial) { mutableStateOf(categories.firstOrNull{it.code==initial?.categoryCode}?:categories.first()) }; var remark by remember(initial) { mutableStateOf(initial?.remark.orEmpty()) }; var error by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest=onDismiss,title={Text(if(initial==null) "新增账目" else "编辑账目")},text={Column{OutlinedTextField(amount,{amount=it;error=false},Modifier.fillMaxWidth(),label={Text("金额")},isError=error,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal));CategoryDropdown(selected,categories){selected=it};OutlinedTextField(remark,{remark=it},Modifier.fillMaxWidth(),label={Text("备注")})}},confirmButton={Button(onClick={val money=runCatching{MoneyCents.parse(amount)}.getOrNull();if(money==null)error=true else onSave(NewTransaction(amount=money,categoryCode=selected.code,type=selected.type,remark=remark,merchant=initial?.merchant,occurredOn=initial?.occurredOn?:LocalDate.now()))}){Text("保存为待同步")}},dismissButton={Button(onClick=onDismiss){Text("取消")}})
}
