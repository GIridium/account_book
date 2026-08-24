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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal object AuthTestTags {
    const val LOGIN_IDENTIFIER = "auth-login-identifier"
    const val LOGIN_PASSWORD = "auth-login-password"
    const val VERIFICATION_CODE = "auth-verification-code"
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
    AuthScreenLayout("登录", notice) {
        OutlinedTextField(
            value = identifier,
            onValueChange = { identifier = it },
            label = { Text("邮箱或用户名") },
            singleLine = true,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth().testTag(AuthTestTags.LOGIN_IDENTIFIER),
        )
        SensitivePasswordField(
            value = password,
            onValueChange = { password = it },
            label = "密码",
            enabled = !submitting,
            tag = AuthTestTags.LOGIN_PASSWORD,
        )
        PrimaryAction("登录", submitting) { onLogin(identifier, password) }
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
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().then(if (tag == null) Modifier else Modifier.testTag(tag)),
    )
    Spacer(Modifier.height(10.dp))
}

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
