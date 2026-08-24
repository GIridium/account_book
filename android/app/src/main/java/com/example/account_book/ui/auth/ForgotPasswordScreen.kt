package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

@Composable
internal fun ForgotPasswordScreen(
    notice: String?,
    submitting: Boolean,
    onSubmit: (String) -> Unit,
    onReset: () -> Unit,
    onBack: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    AuthScreenLayout("找回密码", notice) {
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("邮箱") },
            singleLine = true,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
        )
        PrimaryAction("发送重置邮件", submitting) { onSubmit(email) }
        TextButton(onClick = onReset, enabled = !submitting) { Text("已有重置验证码") }
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回登录") }
    }
}
