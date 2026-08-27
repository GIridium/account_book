package com.example.account_book
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.example.account_book.ui.account.LocalDataDeletionDialog
import com.example.account_book.ui.account.LogoutDialog
import com.example.account_book.ui.auth.AuthUiState

@Composable
internal fun ProfileScreen(
    state: AuthUiState,
    onShowAccountActions: () -> Unit,
    onCurrentDeviceLogout: () -> Unit,
    onAllDevicesLogout: () -> Unit,
    onLock: () -> Unit,
    onLocalOnlyLogout: () -> Unit,
    onDismissAccountActions: () -> Unit,
    onShowLocalDataDeletion: () -> Unit,
    onContinueLocalDataDeletion: () -> Unit,
    onConfirmLocalDataDeletion: () -> Unit,
    onDismissLocalDataDeletion: () -> Unit,
    onSyncIssues: () -> Unit = {},
) {
    Column {
        TextButton(onClick = onSyncIssues) { Text("同步问题") }
        TextButton(onClick = onShowAccountActions, enabled = !state.isSubmitting) { Text("账号与会话") }
        TextButton(onClick = onShowLocalDataDeletion, enabled = !state.isSubmitting) { Text("清除此账号的本机数据") }
    }
    if (state.showOnlineLogoutDialog) {
        LogoutDialog(
            online = state.accountActionOnline,
            risk = state.accountRisk,
            submitting = state.isSubmitting,
            onCurrentDeviceLogout = onCurrentDeviceLogout,
            onAllDevicesLogout = onAllDevicesLogout,
            onLock = onLock,
            onLocalOnlyLogout = onLocalOnlyLogout,
            onDismiss = onDismissAccountActions,
        )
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
