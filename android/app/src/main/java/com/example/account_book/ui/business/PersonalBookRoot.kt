package com.example.account_book.ui.business

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.account_book.AddTransactionScreen
import com.example.account_book.ProfileScreen
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.domain.budget.BudgetCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.BudgetEditDialog
import com.example.account_book.ui.MainViewModel
import com.example.account_book.ui.auth.AuthViewModel
import com.example.account_book.ui.sync.ConflictDetailScreen
import com.example.account_book.ui.sync.ConflictListScreen
import com.example.account_book.ui.sync.ConflictViewModel
import com.example.account_book.ui.sync.SyncStatusHost
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import java.util.UUID

@Composable
internal fun PersonalBookRoot(
    runtime: PersonalBookRuntime,
    authViewModel: AuthViewModel? = null,
    onLogout: () -> Unit = {},
) {
    val key = remember(runtime) { UUID.randomUUID().toString() }
    val model: MainViewModel = viewModel(key = "main-$key", factory = MainViewModel.Factory(runtime))
    val conflicts: ConflictViewModel = viewModel(
        key = "conflicts-$key",
        factory = ConflictViewModel.Factory(runtime, model::refreshAfterConflict),
    )
    val state by model.state.collectAsStateWithLifecycle()
    val syncState by model.syncState.collectAsStateWithLifecycle()
    val conflictState by conflicts.state.collectAsStateWithLifecycle()
    val authUiState = if (authViewModel != null) {
        val collected by authViewModel.uiState.collectAsStateWithLifecycle()
        collected
    } else {
        com.example.account_book.ui.auth.AuthUiState()
    }
    val snackbar = remember { SnackbarHostState() }
    var showIssues by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(0) }
    var addTransaction by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var addBudget by remember { mutableStateOf(false) }

    LaunchedEffect(model) { model.start() }
    LaunchedEffect(model) {
        model.syncEvents.collect { event ->
            if (event is SyncUiEvent.Completed) snackbar.showSnackbar("同步已完成")
        }
    }
    LaunchedEffect(showIssues) { if (showIssues) conflicts.load() }

    if (showIssues) {
        val selected = conflictState.selected
        if (selected == null) {
            ConflictListScreen(
                items = conflictState.items,
                failures = conflictState.failures,
                notice = conflictState.notice,
                onSelect = conflicts::select,
                onBack = { showIssues = false },
            )
        } else {
            ConflictDetailScreen(
                item = selected,
                online = syncState !== SyncUiState.Offline,
                submitting = conflictState.submitting,
                notice = conflictState.notice,
                onResolve = { conflicts.resolve(selected.conflictId, it) },
                onBack = conflicts::backToList,
            )
        }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("个人账本", style = MaterialTheme.typography.headlineSmall)
                ProfileScreen(
                    state = authUiState,
                    onShowAccountActions = authViewModel?.let { it::showOnlineLogout } ?: onLogout,
                    onCurrentDeviceLogout = authViewModel?.let { it::logoutCurrentDevice } ?: onLogout,
                    onAllDevicesLogout = authViewModel?.let { it::logoutAllDevices } ?: {},
                    onLock = authViewModel?.let { it::lockOffline } ?: {},
                    onLocalOnlyLogout = authViewModel?.let { it::localOnlyLogout } ?: onLogout,
                    onDismissAccountActions = authViewModel?.let { it::dismissOnlineLogout } ?: {},
                    onShowLocalDataDeletion = authViewModel?.let { it::showLocalDataDeletion } ?: {},
                    onContinueLocalDataDeletion = authViewModel?.let { it::requestFinalLocalDataDeletionConfirmation } ?: {},
                    onConfirmLocalDataDeletion = authViewModel?.let { it::confirmLocalDataDeletion } ?: {},
                    onDismissLocalDataDeletion = authViewModel?.let { it::dismissLocalDataDeletion } ?: {},
                    onSyncIssues = { showIssues = true },
                )
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(page == 0, { page = 0 }, icon = { Text("账") }, label = { Text("账目") })
                NavigationBarItem(page == 1, { page = 1 }, icon = { Text("预") }, label = { Text("预算") })
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            SyncStatusHost(syncState, onOpenIssues = { showIssues = true })
            authUiState.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            when (state.categoryState) {
                CategoryRefreshState.STALE -> Text("分类暂时无法更新，正在使用已验证缓存")
                CategoryRefreshState.UNAVAILABLE -> Text("分类暂不可用；可查看本地数据，但不能新增或编辑")
                else -> Unit
            }
            if (page == 0) {
                Button(onClick = { addTransaction = true }, enabled = state.canWrite && !state.submitting) { Text("新增账目") }
                LazyColumn {
                    items(state.transactions, key = { it.localId }) { transaction ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text(state.categories.firstOrNull { it.code == transaction.categoryCode }?.name ?: transaction.categoryCode)
                                    Text(transaction.remark.orEmpty())
                                    Text("待同步")
                                }
                                Text("¥${transaction.amount.toDecimalString()}")
                                TextButton(onClick = { editingTransaction = transaction }, enabled = state.canWrite && !state.submitting) { Text("编辑") }
                                TextButton(onClick = { model.deleteTransaction(transaction.localId, transaction.serverVersion) }) { Text("删除") }
                            }
                        }
                    }
                }
            } else {
                Button(onClick = { addBudget = true }, enabled = state.canWrite && !state.submitting) { Text("设置预算") }
                LazyColumn {
                    items(state.budgets, key = { it.categoryCode }) { budget ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text(state.categories.firstOrNull { it.code == budget.categoryCode }?.name ?: budget.categoryCode)
                                    Text("已用 ¥${BudgetCents.format(budget.spentCents)} / 额度 ¥${BudgetCents.format(budget.limitCents)}")
                                    Text("待同步")
                                }
                                TextButton(onClick = { model.deleteBudget(budget.categoryCode, budget.serverVersion) }) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }
    }

    val activeCategories = state.categories.filter { it.isActive }
    if (addTransaction && activeCategories.isNotEmpty()) {
        AddTransactionScreen(activeCategories, onSave = { model.addTransaction(it); addTransaction = false }, onDismiss = { addTransaction = false })
    }
    editingTransaction?.let { transaction ->
        AddTransactionScreen(
            activeCategories,
            transaction,
            onSave = {
                model.updateTransaction(transaction.localId, transaction.serverVersion, it)
                editingTransaction = null
            },
            onDismiss = { editingTransaction = null },
        )
    }
    if (addBudget && activeCategories.isNotEmpty()) {
        BudgetEditDialog(
            activeCategories,
            onSave = { code, cents ->
                model.saveBudget(code, cents, state.budgets.firstOrNull { it.categoryCode == code }?.serverVersion)
                addBudget = false
            },
            onDismiss = { addBudget = false },
        )
    }
}
