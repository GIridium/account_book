package com.example.account_book.ui.auth

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.RenderMode
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition
import com.example.account_book.R
import com.example.account_book.ui.theme.AccountBookTheme

/** Opt-in standalone package: no AccountBookApplication, repository, credentials or network. */
class AuthVisualFixtureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialPage = intent.getStringExtra("page") ?: "登录"
        val dark = intent.getBooleanExtra("dark", false)
        val frozenProgress = intent.getFloatExtra("progress", -1f)
        setContent {
            AccountBookTheme(darkTheme = dark) {
                var page by remember { mutableStateOf(initialPage) }
                var notice by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                var wait by remember { mutableStateOf(0L) }
                val density = LocalDensity.current
                val compact = intent.getBooleanExtra("compact", false)
                CompositionLocalProvider(LocalDensity provides Density(density.density,
                    if (compact) 1.5f else density.fontScale)) {
                Box(if (compact) Modifier.requiredSize(320.dp, 568.dp) else Modifier) {
                Column {
                    if (frozenProgress >= 0f) {
                        val composition by rememberLottieComposition(LottieCompositionSpec.RawRes(R.raw.book_logo_intro))
                        Text("素材遮罩验证", Modifier.padding(16.dp))
                        LottieAnimation(composition, progress = { frozenProgress }, renderMode = RenderMode.SOFTWARE)
                    } else when (page) {
                        "注册账号" -> RegisterScreen(notice, busy, { _, _, _, _ -> page = "验证邮箱" }, { page = "登录" })
                        "验证邮箱" -> VerificationScreen("preview@example.invalid", notice, busy, { busy = true }, { notice = "如果需要验证，我们会发送验证码。" }, { page = "登录" })
                        "找回密码" -> PasswordRecoveryScreen("", notice, busy, wait,
                            { wait = 60; notice = "如果该邮箱可以重置密码，我们会发送验证码。" },
                            { _, _, _ -> page = "登录"; notice = "密码已修改，请使用新密码登录。" }, { page = "登录" })
                        else -> LoginScreen(notice, busy, { _, _ -> busy = true }, { page = "注册账号" }, { page = "找回密码" })
                    }
                }
                }
                }
            }
        }
    }
}
