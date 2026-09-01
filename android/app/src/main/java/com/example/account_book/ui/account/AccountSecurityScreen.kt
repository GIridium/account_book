package com.example.account_book.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.account_book.ui.auth.AuthUiState

@Composable
internal fun AccountSecurityScreen(
    state: AuthUiState,
    onLogoutAll: () -> Unit,
    onShowLocalDataDeletion: () -> Unit,
    onContinueLocalDataDeletion: () -> Unit,
    onConfirmLocalDataDeletion: () -> Unit,
    onDismissLocalDataDeletion: () -> Unit,
    onBack: () -> Unit,
) {
    Column {
        Text("账户与安全")
        Text("退出所有设备后，所有设备都需要重新登录。")
        TextButton(onClick = onLogoutAll, enabled = !state.isSubmitting, modifier = Modifier.fillMaxWidth()) {
            Text("退出所有设备")
        }
        TextButton(
            onClick = onShowLocalDataDeletion,
            enabled = !state.isSubmitting,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("清除本地数据") }
        TextButton(onClick = onBack) { Text("返回") }
    }
    if (state.showLocalDataDeletionDialog) {
        LocalDataDeletionDialog(
            risk = state.accountRisk,
            finalConfirmation = state.deletionNeedsFinalConfirmation,
            submitting = state.isSubmitting,
            onContinue = onContinueLocalDataDeletion,
            onConfirm = onConfirmLocalDataDeletion,
            onDismiss = onDismissLocalDataDeletion,
        )
    }
}
