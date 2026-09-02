package com.example.account_book.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.example.account_book.auth.LocalAccountRisk

@Composable
internal fun LogoutDialog(
    online: Boolean,
    risk: LocalAccountRisk,
    submitting: Boolean,
    onCurrentDeviceLogout: () -> Unit,
    onAllDevicesLogout: () -> Unit,
    onLock: () -> Unit,
    onLocalOnlyLogout: () -> Unit,
    onDismiss: () -> Unit,
    simple: Boolean = false,
) {
    if (simple) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("退出登录") },
            text = { Text("退出后，下次使用需要重新登录。") },
            confirmButton = {
                TextButton(onClick = onCurrentDeviceLogout, enabled = !submitting) { Text("退出登录") }
            },
            dismissButton = { TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") } },
        )
        return
    }
    val warning = if (risk.hasUnsyncedData) {
        "本机可能有尚未上传的数据或需要处理的问题。锁定和退出登录会保留这些数据；同一账号重新验证或登录后可继续处理。"
    } else {
        "本机没有检测到尚未上传的数据或需要处理的问题。"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (online) "退出登录" else "离线退出选项") },
        text = {
            Column {
                Text(warning)
                if (!online) Text("仅从本机退出不会退出其他设备上的登录状态。")
            }
        },
        confirmButton = {
            if (online) {
                TextButton(onClick = onCurrentDeviceLogout, enabled = !submitting) { Text("退出登录") }
            } else {
                TextButton(onClick = onLock, enabled = !submitting) { Text("锁定应用（推荐）") }
            }
        },
        dismissButton = {
            Column {
                if (online) {
                    TextButton(onClick = onAllDevicesLogout, enabled = !submitting) { Text("退出所有设备") }
                } else {
                    TextButton(onClick = onLocalOnlyLogout, enabled = !submitting) { Text("仅从本机退出") }
                }
                TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
            }
        },
    )
}
