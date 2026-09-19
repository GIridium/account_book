package com.example.account_book.ui.auth

import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.RenderMode
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.rememberLottieAnimatable
import kotlinx.coroutines.CancellationException
import com.airbnb.lottie.compose.rememberLottieComposition
import com.example.account_book.R

@Composable
internal fun BrandLogo(animate: Boolean = false) {
    val context = LocalContext.current
    val preview = LocalInspectionMode.current
    var animationFailed by remember { mutableStateOf(false) }
    val motionAllowed = !preview && runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(false)
    Box(Modifier.size(128.dp).clip(RoundedCornerShape(24.dp)).background(Color.White)) {
        if (animate && motionAllowed && !animationFailed) {
            val result = rememberLottieComposition(LottieCompositionSpec.RawRes(R.raw.book_logo_intro))
            val progress = rememberLottieAnimatable()
            LaunchedEffect(result.value, result.isFailure) {
                if (result.isFailure) {
                    animationFailed = true
                    return@LaunchedEffect
                }
                val composition = result.value ?: return@LaunchedEffect
                try {
                    // Replay the original full timeline, including its fade-out.
                    progress.animate(
                        composition = composition,
                        iterations = LottieConstants.IterateForever,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    animationFailed = true
                }
            }
            if (result.value != null) {
                LottieAnimation(
                    composition = result.value, progress = { progress.progress },
                    renderMode = RenderMode.SOFTWARE,
                    modifier = Modifier.size(128.dp).testTag("brand-logo-animation"),
                )
            } else StaticBrandLogo()
        } else StaticBrandLogo()
    }
}

@Composable
private fun StaticBrandLogo() {
    Image(painterResource(R.drawable.book_logo), "记账本", Modifier.size(128.dp).testTag("brand-logo-static"))
}
