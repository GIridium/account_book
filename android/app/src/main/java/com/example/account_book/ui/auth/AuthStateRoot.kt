package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.Authenticated
import com.example.account_book.auth.AwaitingEmailVerification
import com.example.account_book.auth.FatalLocalDataError
import com.example.account_book.auth.LockedOffline
import com.example.account_book.auth.Registering
import com.example.account_book.auth.RestoringSession
import com.example.account_book.auth.SignedOut
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun AuthStateRoot(
    state: StateFlow<AuthState>,
    signedOutContent: @Composable () -> Unit,
) {
    val current by state.collectAsStateWithLifecycle()
    when (current) {
        SignedOut -> signedOutContent()
        Registering -> StatusScreen("正在准备注册")
        AwaitingEmailVerification -> StatusScreen("等待邮箱验证")
        RestoringSession -> StatusScreen("正在安全恢复会话")
        LockedOffline -> StatusScreen("离线锁定，请联网后重试")
        Authenticated -> StatusScreen("账本组件准备中")
        FatalLocalDataError -> StatusScreen("本地安全数据不可用")
    }
}

@Composable
private fun StatusScreen(message: String) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}
