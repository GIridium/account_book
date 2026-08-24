package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun RegisterScreen(
    notice: String?,
    submitting: Boolean,
    onRegister: (String, String, String, String?) -> Unit,
    onBack: () -> Unit,
) {
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    AuthScreenLayout("注册账号", notice) {
        listOf(
            Triple("用户名", username) { value: String -> username = value },
            Triple("邮箱", email) { value: String -> email = value },
            Triple("昵称（可选）", nickname) { value: String -> nickname = value },
        ).forEach { (label, value, change) ->
            OutlinedTextField(
                value = value,
                onValueChange = change,
                label = { Text(label) },
                singleLine = true,
                enabled = !submitting,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
        }
        SensitivePasswordField(password, { password = it }, "密码", !submitting)
        PrimaryAction("注册账号", submitting) { onRegister(username, email, password, nickname) }
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回登录") }
    }
}
