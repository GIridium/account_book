package com.example.account_book.ui.account

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.example.account_book.auth.LocalAccountRisk

@Composable
internal fun LocalDataDeletionDialog(
    risk: LocalAccountRisk,
    finalConfirmation: Boolean,
    submitting: Boolean,
    onContinue: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val unsynced = if (risk.hasUnsyncedData) "尚未上传的数据会永久丢失。" else "当前未发现尚未上传的数据。"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (finalConfirmation) "再次确认清除本地数据" else "清除本地数据") },
        text = {
            Text(
                "删除当前账号保存在这台设备上的本地账本数据。不删除云端已同步数据，不影响其他账号的数据。$unsynced",
            )
        },
        confirmButton = {
            TextButton(
                onClick = if (finalConfirmation) onConfirm else onContinue,
                enabled = !submitting,
            ) {
                Text(if (finalConfirmation) "确认清除" else "继续")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        },
    )
}
