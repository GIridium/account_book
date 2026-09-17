package com.example.account_book.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.ui.auth.AuthUiState
import com.example.account_book.ui.auth.AccountSummaryState

@Composable
internal fun ProfileScreen(
    state: AuthUiState,
    onOpenSecurity: () -> Unit,
    onOpenIssues: () -> Unit,
    onShowLogout: () -> Unit,
    onCurrentDeviceLogout: () -> Unit,
    onDismissLogout: () -> Unit,
    onRetryAccountSummary: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("账户信息")
        Card(Modifier.fillMaxWidth()) {
            Column {
                when (state.accountSummaryState) {
                    AccountSummaryState.LOADING -> Text("正在加载账户信息")
                    AccountSummaryState.LOADED -> {
                        Text(state.accountSummary?.nickname ?: state.accountSummary?.username ?: "当前账户")
                        state.accountSummary?.email?.let { Text(it) }
                    }
                    AccountSummaryState.RETRYABLE_FAILURE -> {
                        Text("账户信息暂时无法加载。")
                        TextButton(onClick = onRetryAccountSummary) { Text("重试") }
                    }
                    AccountSummaryState.REAUTHENTICATION_REQUIRED -> Text("账户信息需要重新认证。")
                    AccountSummaryState.LOCAL_FAILURE -> Text("账户信息无法验证。")
                    AccountSummaryState.IDLE -> Text("当前账户")
                }
            }
        }
        Text("账户设置")
        Button(onClick = onOpenSecurity, modifier = Modifier.fillMaxWidth()) { Text("账户与安全") }
        TextButton(onClick = onOpenIssues, modifier = Modifier.fillMaxWidth()) { Text("数据更新问题") }
        TextButton(onClick = onShowLogout, enabled = !state.isSubmitting, modifier = Modifier.fillMaxWidth()) {
            Text("退出登录")
        }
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
