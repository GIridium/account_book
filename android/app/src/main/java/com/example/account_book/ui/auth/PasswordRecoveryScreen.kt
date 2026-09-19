package com.example.account_book.ui.auth

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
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
internal fun PasswordRecoveryScreen(
    initialEmail: String,
    notice: String?,
    submitting: Boolean,
    waitSeconds: Long,
    onSendCode: (String) -> Unit,
    onReset: (String, String, String) -> Unit,
    onBack: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var emailError by remember { mutableStateOf<AuthFieldError?>(null) }
    var codeError by remember { mutableStateOf<AuthFieldError?>(null) }
    var passwordError by remember { mutableStateOf<AuthFieldError?>(null) }
    var confirmationError by remember { mutableStateOf<AuthFieldError?>(null) }

    AuthScreenLayout("找回密码", notice) {
        FieldErrorText(emailError)
        OutlinedTextField(
            value = email,
            onValueChange = {
                email = it
                if (emailError != null) emailError = AuthInputValidation.email(it)
            },
            label = { Text("邮箱") },
            shape = MaterialTheme.shapes.small,
            leadingIcon = { ProductIcon(R.drawable.ic_mail_outline) },
            singleLine = true,
            enabled = !submitting,
            isError = emailError != null,
            modifier = Modifier.fillMaxWidth()
                .then(errorSemantics(emailError))
                .testTag(AuthTestTags.RECOVERY_EMAIL),
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = {
                emailError = AuthInputValidation.email(email)
                if (emailError == null) onSendCode(email)
            },
            enabled = !submitting && waitSeconds == 0L,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = MaterialTheme.shapes.small,
        ) { Text("发送验证码") }
        Spacer(Modifier.height(10.dp))

        FieldErrorText(codeError)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = code,
                onValueChange = {
                    code = it
                    if (codeError != null) codeError = AuthInputValidation.verificationCode(it)
                },
                label = { Text("验证码") },
                shape = MaterialTheme.shapes.small,
                singleLine = true,
                enabled = !submitting,
                isError = codeError != null,
                modifier = Modifier.weight(1f)
                    .then(errorSemantics(codeError))
                    .testTag(AuthTestTags.RECOVERY_CODE),
            )
            TextButton(
                onClick = {
                    emailError = AuthInputValidation.email(email)
                    if (emailError == null) onSendCode(email)
                },
                enabled = !submitting && waitSeconds == 0L,
            ) {
                Text(if (waitSeconds > 0) "${waitSeconds}秒后重试" else "重新发送")
            }
        }
        Spacer(Modifier.height(10.dp))
        SensitivePasswordField(
            value = password,
            onValueChange = {
                password = it
                if (passwordError != null) passwordError = AuthInputValidation.newPassword(it)
                if (confirmationError != null) confirmationError = AuthInputValidation.confirmation(confirmation, it)
            },
            label = "新密码",
            enabled = !submitting,
            tag = AuthTestTags.RECOVERY_PASSWORD,
            error = passwordError,
            helperText = "密码长度为10～128个字符。",
        )
        SensitivePasswordField(
            value = confirmation,
            onValueChange = {
                confirmation = it
                if (confirmationError != null) {
                    confirmationError = AuthInputValidation.confirmation(it, password)
                }
            },
            label = "确认新密码",
            enabled = !submitting,
            tag = AuthTestTags.RECOVERY_CONFIRMATION,
            error = confirmationError,
        )
        PrimaryAction("重置密码", submitting) {
            emailError = AuthInputValidation.email(email)
            codeError = AuthInputValidation.verificationCode(code)
            passwordError = AuthInputValidation.newPassword(password)
            confirmationError = AuthInputValidation.confirmation(confirmation, password)
            if (emailError == null && codeError == null && passwordError == null && confirmationError == null) {
                onReset(email, code, password)
            }
        }
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回登录") }
    }
}

private fun errorSemantics(fieldError: AuthFieldError?): Modifier =
    if (fieldError == null) Modifier else Modifier.semantics { error(fieldError.message) }
