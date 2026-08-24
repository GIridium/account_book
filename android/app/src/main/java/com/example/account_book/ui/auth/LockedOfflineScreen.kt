package com.example.account_book.ui.auth

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun LockedOfflineScreen(
    notice: String?,
    submitting: Boolean,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
) {
    AuthScreenLayout("应用已离线锁定", notice) {
        Text("重新联网并验证身份后，才能打开本地账本。")
        PrimaryAction("重新连接", submitting, onRetry)
        TextButton(onClick = onLogout, enabled = !submitting) { Text("离线退出选项") }
    }
}
