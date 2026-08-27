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
    val unsynced = if (risk.hasUnsyncedData) {
        "警告：本机存在或可能存在尚未同步的数据、持久失败或冲突；删除后这些本机内容无法恢复。"
    } else {
        "本机未检测到待同步数据或冲突。"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (finalConfirmation) "再次确认永久删除本机数据" else "清除此账号的本机数据") },
        text = {
            Text(
                "$unsynced\n仅删除当前账号的本机加密数据库和对应数据库密钥。服务端数据、账号和认证凭据不会删除。",
            )
        },
        confirmButton = {
            TextButton(
                onClick = if (finalConfirmation) onConfirm else onContinue,
                enabled = !submitting,
            ) {
                Text(if (finalConfirmation) "确认永久删除" else "继续")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        },
    )
}
