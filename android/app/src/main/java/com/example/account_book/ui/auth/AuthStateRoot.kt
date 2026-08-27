package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.account_book.ui.account.LogoutDialog

@Composable
internal fun AuthStateRoot(viewModel: AuthViewModel) {
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    when (authState) {
        SignedOut -> when (uiState.page) {
            SignedOutPage.LOGIN -> LoginScreen(
                notice = uiState.notice,
                submitting = uiState.isSubmitting,
                onLogin = viewModel::login,
                onRegister = viewModel::openRegistration,
                onForgotPassword = viewModel::openForgotPassword,
            )
            SignedOutPage.FORGOT_PASSWORD -> ForgotPasswordScreen(
                notice = uiState.notice,
                submitting = uiState.isSubmitting,
                onSubmit = viewModel::forgotPassword,
                onReset = viewModel::openResetPassword,
                onBack = viewModel::returnToLogin,
            )
            SignedOutPage.RESET_PASSWORD -> ResetPasswordScreen(
                initialEmail = uiState.pendingEmail,
                notice = uiState.notice,
                submitting = uiState.isSubmitting,
                onSubmit = viewModel::resetPassword,
                onBack = viewModel::returnToLogin,
            )
        }
        Registering -> RegisterScreen(
            notice = uiState.notice,
            submitting = uiState.isSubmitting,
            onRegister = viewModel::register,
            onBack = viewModel::cancelRegistration,
        )
        AwaitingEmailVerification -> VerificationScreen(
            email = uiState.pendingEmail,
            notice = uiState.notice,
            submitting = uiState.isSubmitting,
            onVerify = { viewModel.verifyEmail(uiState.pendingEmail, it) },
            onResend = { viewModel.resendVerification(uiState.pendingEmail) },
            onBack = viewModel::cancelRegistration,
        )
        RestoringSession -> StatusScreen("正在安全恢复会话")
        LockedOffline -> {
            LockedOfflineScreen(
                notice = uiState.notice,
                submitting = uiState.isSubmitting,
                onRetry = viewModel::retryLockedSession,
                onLogout = viewModel::showOfflineLogout,
            )
            if (uiState.showOfflineLogoutDialog) {
                LogoutDialog(
                    online = false,
                    risk = uiState.accountRisk,
                    submitting = uiState.isSubmitting,
                    onCurrentDeviceLogout = viewModel::logoutCurrentDevice,
                    onAllDevicesLogout = viewModel::logoutAllDevices,
                    onLock = viewModel::lockOffline,
                    onLocalOnlyLogout = viewModel::localOnlyLogout,
                    onDismiss = viewModel::dismissOfflineLogout,
                )
            }
        }
        Authenticated -> {
            AuthenticatedPreparingScreen(
                notice = uiState.notice,
                submitting = uiState.isSubmitting,
                onLogout = viewModel::showOnlineLogout,
            )
            if (uiState.showOnlineLogoutDialog) {
                LogoutDialog(
                    online = uiState.accountActionOnline,
                    risk = uiState.accountRisk,
                    submitting = uiState.isSubmitting,
                    onCurrentDeviceLogout = viewModel::logoutCurrentDevice,
                    onAllDevicesLogout = viewModel::logoutAllDevices,
                    onLock = viewModel::lockOffline,
                    onLocalOnlyLogout = viewModel::localOnlyLogout,
                    onDismiss = viewModel::dismissOnlineLogout,
                )
            }
        }
        FatalLocalDataError -> FatalLocalDataErrorScreen()
    }
}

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
private fun AuthenticatedPreparingScreen(
    notice: String?,
    submitting: Boolean,
    onLogout: () -> Unit,
) {
    AuthScreenLayout("账本组件准备中", notice) {
        Text("认证已完成，业务界面尚未开放。")
        TextButton(onClick = onLogout, enabled = !submitting) { Text("退出账号") }
    }
}

@Composable
private fun StatusScreen(message: String) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(message, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        }
    }
}
