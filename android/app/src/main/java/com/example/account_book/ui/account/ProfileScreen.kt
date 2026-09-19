package com.example.account_book.ui.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.R
import com.example.account_book.ui.auth.AccountSummaryState
import com.example.account_book.ui.auth.AuthUiState
import com.example.account_book.ui.theme.ProductIcon

@Composable
internal fun ProfileScreen(
    state: AuthUiState,
    onOpenSecurity: () -> Unit,
    onOpenBudget: () -> Unit,
    onOpenBookManagement: () -> Unit,
    onOpenIssues: () -> Unit,
    onShowLogout: () -> Unit,
    onCurrentDeviceLogout: () -> Unit,
    onDismissLogout: () -> Unit,
    onRetryAccountSummary: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("我的", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            ProductIcon(R.drawable.ic_person)
            Spacer(Modifier.width(16.dp))
            Column {
                when (state.accountSummaryState) {
                    AccountSummaryState.LOADING -> Text("正在加载账户信息")
                    AccountSummaryState.LOADED -> { Text(state.accountSummary?.nickname ?: state.accountSummary?.username ?: "当前账户", style = MaterialTheme.typography.titleLarge); state.accountSummary?.email?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    AccountSummaryState.RETRYABLE_FAILURE -> { Text("账户信息暂时无法加载。"); TextButton(onClick = onRetryAccountSummary) { Text("重试") } }
                    AccountSummaryState.REAUTHENTICATION_REQUIRED -> Text("账户信息需要重新认证")
                    AccountSummaryState.LOCAL_FAILURE -> Text("账户信息无法验证")
                    AccountSummaryState.IDLE -> Text("当前账户")
                }
            }
        } }
        Text("账本与预算", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onOpenBookManagement, Modifier.fillMaxWidth()) { ProductIcon(R.drawable.ic_receipt_long); Text("账本管理") }
        OutlinedButton(onClick = onOpenBudget, Modifier.fillMaxWidth()) { ProductIcon(R.drawable.ic_account_balance_wallet); Text("预算设置") }
        Text("账户设置", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onOpenSecurity, Modifier.fillMaxWidth()) { ProductIcon(R.drawable.ic_verified_user); Text("账户与安全") }
        OutlinedButton(onClick = onOpenIssues, Modifier.fillMaxWidth()) { ProductIcon(R.drawable.ic_error_outline); Text("数据更新问题") }
        TextButton(onClick = onShowLogout, modifier = Modifier.fillMaxWidth(), enabled = !state.isSubmitting) { ProductIcon(R.drawable.ic_logout); Text("退出登录") }
        Spacer(Modifier.height(72.dp))
    }
    if (state.showOnlineLogoutDialog) {
        LogoutDialog(
            online = true,
            risk = state.accountRisk,
            submitting = state.isSubmitting,
            onCurrentDeviceLogout = onCurrentDeviceLogout,
            onAllDevicesLogout = {},
            onLock = {},
            onLocalOnlyLogout = {},
            onDismiss = onDismissLogout,
            simple = true,
        )
    }
}
