package com.example.account_book.ui.auth

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
internal fun FatalLocalDataErrorScreen() {
    AuthScreenLayout("本地安全数据不可用", notice = null) {
        Text("为保护本地数据，应用已停止打开账本。请稍后重试或联系支持。")
    }
}
