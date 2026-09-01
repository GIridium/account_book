package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal object AuthTestTags {
    const val LOGIN_IDENTIFIER = "auth-login-identifier"
    const val LOGIN_PASSWORD = "auth-login-password"
    const val VERIFICATION_CODE = "auth-verification-code"
    const val REGISTER_USERNAME = "auth-register-username"
    const val REGISTER_EMAIL = "auth-register-email"
    const val REGISTER_PASSWORD = "auth-register-password"
    const val RECOVERY_EMAIL = "auth-recovery-email"
    const val RECOVERY_CODE = "auth-recovery-code"
    const val RECOVERY_PASSWORD = "auth-recovery-password"
    const val RECOVERY_CONFIRMATION = "auth-recovery-confirmation"
}

@Composable
internal fun LoginScreen(
    notice: String?,
    submitting: Boolean,
    onLogin: (String, String) -> Unit,
    onRegister: () -> Unit,
    onForgotPassword: () -> Unit,
) {
    var identifier by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var identifierError by remember { mutableStateOf<AuthFieldError?>(null) }
    var passwordError by remember { mutableStateOf<AuthFieldError?>(null) }
    AuthScreenLayout("登录", notice) {
        FieldErrorText(identifierError)
        OutlinedTextField(
            value = identifier,
            onValueChange = {
                identifier = it
                if (identifierError != null) identifierError = AuthInputValidation.loginIdentifier(it)
            },
            label = { Text("邮箱或用户名") },
            singleLine = true,
            enabled = !submitting,
            isError = identifierError != null,
            modifier = Modifier.fillMaxWidth()
                .then(fieldErrorSemantics(identifierError))
                .testTag(AuthTestTags.LOGIN_IDENTIFIER),
        )
        SensitivePasswordField(
            value = password,
            onValueChange = {
                password = it
                if (passwordError != null) passwordError = AuthInputValidation.loginPassword(it)
            },
            label = "密码",
            enabled = !submitting,
            tag = AuthTestTags.LOGIN_PASSWORD,
            error = passwordError,
        )
        PrimaryAction("登录", submitting) {
            identifierError = AuthInputValidation.loginIdentifier(identifier)
            passwordError = AuthInputValidation.loginPassword(password)
            if (identifierError == null && passwordError == null) onLogin(identifier, password)
        }
        TextButton(onClick = onRegister, enabled = !submitting) { Text("创建账号") }
        TextButton(onClick = onForgotPassword, enabled = !submitting) { Text("忘记密码") }
    }
}

@Composable
internal fun AuthScreenLayout(
    title: String,
    notice: String?,
    content: @Composable () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            notice?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

@Composable
internal fun SensitivePasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    tag: String? = null,
    error: AuthFieldError? = null,
    helperText: String? = null,
) {
    FieldErrorText(error)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
            .then(fieldErrorSemantics(error))
            .then(if (tag == null) Modifier else Modifier.testTag(tag)),
    )
    if (error == null && helperText != null) {
        Text(
            helperText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
internal fun FieldErrorText(error: AuthFieldError?) {
    if (error != null) {
        Text(
            error.message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun fieldErrorSemantics(fieldError: AuthFieldError?): Modifier =
    if (fieldError == null) Modifier else Modifier.semantics { error(fieldError.message) }

@Composable
internal fun PrimaryAction(label: String, submitting: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = !submitting,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (submitting) "处理中…" else label)
    }
}
