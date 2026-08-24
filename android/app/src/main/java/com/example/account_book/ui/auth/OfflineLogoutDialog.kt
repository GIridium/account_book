package com.example.account_book.ui.auth

import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun OfflineLogoutDialog(
    submitting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text("确认从本机退出？") },
        text = {
            Column {
                Text("服务端 Session 尚未撤销。")
                Text("未同步的本地数据仍保留在本机数据库中。")
                Text("确认后只关闭并锁定本地数据库、清除本地认证凭据；不会删除用户数据库。")
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !submitting) { Text("仅从本机退出") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        },
    )
}
