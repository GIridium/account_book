package com.example.account_book.ui.business

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.domain.budget.Budget
import com.example.account_book.ui.BudgetEditDialog
import com.example.account_book.ui.MainViewModel
import com.example.account_book.ui.account.AccountSecurityScreen
import com.example.account_book.ui.account.ProfileScreen
import com.example.account_book.ui.auth.AuthUiState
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
        AuthUiState()
    }
    val snackbar = remember { SnackbarHostState() }
    var destination by remember { mutableStateOf(ProductDestination.HOME) }
    var showIssues by remember { mutableStateOf(false) }
    var showSecurity by remember { mutableStateOf(false) }
    var addTransaction by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var addBudget by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<Budget?>(null) }

    LaunchedEffect(model) { model.start() }
    LaunchedEffect(model) {
        model.syncEvents.collect { event ->
            if (event is SyncUiEvent.Completed) snackbar.showSnackbar("数据已更新")
        }
    }
    LaunchedEffect(showIssues) { if (showIssues) conflicts.load() }
    LaunchedEffect(destination, runtime) {
        if (destination == ProductDestination.PROFILE) {
            authViewModel?.loadAccountSummary(runtime.canonicalOwner)
        }
    }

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
            Text(
                destination.label,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
        },
        bottomBar = { ProductNavigationBar(destination) { destination = it; showSecurity = false } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            SyncStatusHost(syncState, onOpenIssues = { showIssues = true })
            authUiState.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            when (state.categoryState) {
                CategoryRefreshState.STALE -> Text("分类暂时无法更新")
                CategoryRefreshState.UNAVAILABLE -> Text("分类暂不可用；可以查看已有数据，请稍后重试")
                else -> Unit
            }
            when (destination) {
                ProductDestination.HOME -> HomeScreen(state) { addTransaction = true }
                ProductDestination.TRANSACTIONS -> TransactionScreen(
                    state,
                    onAdd = { addTransaction = true },
                    onEdit = { editingTransaction = it },
                    onDelete = { model.deleteTransaction(it.localId, it.serverVersion) },
                    onRetryCategories = model::retryCategories,
                )
                ProductDestination.BUDGETS -> BudgetScreen(
                    state,
                    onAdd = { addBudget = true },
                    onEdit = { editingBudget = it },
                    onDelete = { model.deleteBudget(it.categoryCode, it.serverVersion) },
                    onRetryCategories = model::retryCategories,
                )
                ProductDestination.PROFILE -> if (showSecurity) {
                    AccountSecurityScreen(
                        state = authUiState,
                        onLogoutAll = authViewModel?.let { it::logoutAllDevices } ?: onLogout,
                        onShowLocalDataDeletion = authViewModel?.let { it::showLocalDataDeletion } ?: {},
                        onContinueLocalDataDeletion = authViewModel?.let { it::requestFinalLocalDataDeletionConfirmation } ?: {},
                        onConfirmLocalDataDeletion = authViewModel?.let { it::confirmLocalDataDeletion } ?: {},
                        onDismissLocalDataDeletion = authViewModel?.let { it::dismissLocalDataDeletion } ?: {},
                        onBack = { showSecurity = false },
                    )
                } else {
                    ProfileScreen(
                        state = authUiState,
                        onOpenSecurity = { showSecurity = true },
                        onOpenIssues = { showIssues = true },
                        onShowLogout = authViewModel?.let { it::showOnlineLogout } ?: onLogout,
                        onCurrentDeviceLogout = authViewModel?.let { it::logoutCurrentDevice } ?: onLogout,
                        onDismissLogout = authViewModel?.let { it::dismissOnlineLogout } ?: {},
                    )
                }
            }
        }
    }

    val activeCategories = state.categories.filter { it.isActive }
    if (addTransaction && activeCategories.isNotEmpty()) {
        AddTransactionScreen(
            activeCategories,
            onSave = { model.addTransaction(it); addTransaction = false },
            onDismiss = { addTransaction = false },
        )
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
    editingBudget?.let { budget ->
        val category = activeCategories.firstOrNull { it.code == budget.categoryCode }
        if (category != null) {
            BudgetEditDialog(
                categories = listOf(category),
                initial = budget,
                onSave = { code, cents ->
                    model.saveBudget(code, cents, budget.serverVersion)
                    editingBudget = null
                },
                onDismiss = { editingBudget = null },
            )
        }
    }
}
