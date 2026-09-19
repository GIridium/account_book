package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import com.example.account_book.R
import com.example.account_book.ui.theme.ProductIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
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
    var usernameError by remember { mutableStateOf<AuthFieldError?>(null) }
    var emailError by remember { mutableStateOf<AuthFieldError?>(null) }
    var passwordError by remember { mutableStateOf<AuthFieldError?>(null) }
    AuthScreenLayout("注册账号", notice) {
        RegistrationTextField(
            label = "用户名",
            value = username,
            onValueChange = {
                username = it
                if (usernameError != null) usernameError = AuthInputValidation.registrationUsername(it)
            },
            enabled = !submitting,
            tag = AuthTestTags.REGISTER_USERNAME,
            fieldError = usernameError,
        )
        RegistrationTextField(
            label = "邮箱",
            value = email,
            onValueChange = {
                email = it
                if (emailError != null) emailError = AuthInputValidation.email(it)
            },
            enabled = !submitting,
            tag = AuthTestTags.REGISTER_EMAIL,
            fieldError = emailError,
        )
        RegistrationTextField("昵称（可选）", nickname, { nickname = it }, !submitting)
        SensitivePasswordField(
            value = password,
            onValueChange = {
                password = it
                if (passwordError != null) passwordError = AuthInputValidation.newPassword(it)
            },
            label = "密码",
            enabled = !submitting,
            tag = AuthTestTags.REGISTER_PASSWORD,
            error = passwordError,
            helperText = "密码长度为10～128个字符。",
        )
        PrimaryAction("注册账号", submitting) {
            usernameError = AuthInputValidation.registrationUsername(username)
            emailError = AuthInputValidation.email(email)
            passwordError = AuthInputValidation.newPassword(password)
            if (usernameError == null && emailError == null && passwordError == null) {
                onRegister(username, email, password, nickname)
            }
        }
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回登录") }
    }
}

@Composable
private fun RegistrationTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    tag: String? = null,
    fieldError: AuthFieldError? = null,
) {
    FieldErrorText(fieldError)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        shape = MaterialTheme.shapes.small,
        leadingIcon = { ProductIcon(if (label == "邮箱") R.drawable.ic_mail_outline else R.drawable.ic_person) },
        singleLine = true,
        enabled = enabled,
        isError = fieldError != null,
        modifier = Modifier.fillMaxWidth()
            .then(if (fieldError == null) Modifier else Modifier.semantics { error(fieldError.message) })
            .then(if (tag == null) Modifier else Modifier.testTag(tag)),
    )
    Spacer(Modifier.height(10.dp))
}
