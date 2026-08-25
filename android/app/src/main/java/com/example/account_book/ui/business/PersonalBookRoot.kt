package com.example.account_book.ui.business

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.account_book.AddTransactionScreen
import com.example.account_book.ProfileScreen
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.BudgetEditDialog
import com.example.account_book.ui.MainViewModel
import java.util.UUID

@Composable internal fun PersonalBookRoot(runtime: PersonalBookRuntime, onLogout: () -> Unit) {
    val key = remember(runtime) { UUID.randomUUID().toString() }
    val model: MainViewModel = viewModel(key = key, factory = MainViewModel.Factory(runtime))
    val state by model.state.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(0) }; var addTransaction by remember { mutableStateOf(false) }; var editingTransaction by remember { mutableStateOf<Transaction?>(null) }; var addBudget by remember { mutableStateOf(false) }
    LaunchedEffect(model) { model.start() }
    Scaffold(topBar={Row(Modifier.fillMaxWidth().padding(16.dp),horizontalArrangement=Arrangement.SpaceBetween){Text("个人账本",style=MaterialTheme.typography.headlineSmall);ProfileScreen(onLogout)}},bottomBar={NavigationBar{NavigationBarItem(page==0,{page=0},icon={Text("账")},label={Text("账目")});NavigationBarItem(page==1,{page=1},icon={Text("预")},label={Text("预算")})}}) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            state.notice?.let { Text(it, color=MaterialTheme.colorScheme.primary) }
            when(state.categoryState){CategoryRefreshState.STALE->Text("分类暂时无法更新，正在使用已验证缓存");CategoryRefreshState.UNAVAILABLE->Text("分类暂不可用；可查看本地数据，但不能新增或编辑");else->Unit}
            if(page==0){Button({addTransaction=true},enabled=state.canWrite&&!state.submitting){Text("新增账目")};LazyColumn{items(state.transactions,key={it.localId}){tx->Card(Modifier.fillMaxWidth().padding(vertical=4.dp)){Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween){Column{Text(state.categories.firstOrNull{it.code==tx.categoryCode}?.name?:tx.categoryCode);Text(tx.remark.orEmpty());Text("待同步")};Text("¥"+tx.amount.toDecimalString());TextButton({editingTransaction=tx},enabled=state.canWrite&&!state.submitting){Text("编辑")};TextButton({model.deleteTransaction(tx.localId,tx.serverVersion)}){Text("删除")}}}}}}
            else {Button({addBudget=true},enabled=state.canWrite&&!state.submitting){Text("设置预算")};LazyColumn{items(state.budgets,key={it.categoryCode}){budget->Card(Modifier.fillMaxWidth().padding(vertical=4.dp)){Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween){Column{Text(state.categories.firstOrNull{it.code==budget.categoryCode}?.name?:budget.categoryCode);Text("已用 ¥"+BudgetCents.format(budget.spentCents)+" / 额度 ¥"+BudgetCents.format(budget.limitCents));Text("待同步")};TextButton({model.deleteBudget(budget.categoryCode,budget.serverVersion)}){Text("删除")}}}}}}
        }
    }
    val active=state.categories.filter{it.isActive}
    if(addTransaction&&active.isNotEmpty())AddTransactionScreen(active,onSave={model.addTransaction(it);addTransaction=false},onDismiss={addTransaction=false})
    editingTransaction?.let { transaction -> AddTransactionScreen(active,transaction,onSave={model.updateTransaction(transaction.localId,transaction.serverVersion,it);editingTransaction=null},onDismiss={editingTransaction=null}) }
    if(addBudget&&active.isNotEmpty())BudgetEditDialog(active,{code,cents->model.saveBudget(code,cents,state.budgets.firstOrNull{it.categoryCode==code}?.serverVersion);addBudget=false},{addBudget=false})
}
