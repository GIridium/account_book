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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun VerificationScreen(
    email: String,
    notice: String?,
    submitting: Boolean,
    onVerify: (String) -> Unit,
    onResend: () -> Unit,
    onBack: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    AuthScreenLayout("验证邮箱", notice) {
        Text(email)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text("验证码") },
            shape = MaterialTheme.shapes.small,
            leadingIcon = { ProductIcon(R.drawable.ic_verified_user) },
            singleLine = true,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth().testTag(AuthTestTags.VERIFICATION_CODE),
        )
        Spacer(Modifier.height(10.dp))
        PrimaryAction("完成验证", submitting) { onVerify(code) }
        TextButton(onClick = onResend, enabled = !submitting) { Text("重新发送验证码") }
        TextButton(onClick = onBack, enabled = !submitting) { Text("返回登录") }
    }
}
