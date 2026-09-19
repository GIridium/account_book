package com.example.account_book.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val BlueLightColorScheme = lightColorScheme(
    primary = Color(0xFF0061E8), onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EEFF), onPrimaryContainer = Color(0xFF003875),
    secondary = Color(0xFF50627D), onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAF0FA), onSecondaryContainer = Color(0xFF263B57),
    tertiary = Color(0xFF326B58), onTertiary = Color.White,
    background = Color(0xFFF5F7FB), onBackground = Color(0xFF182437),
    surface = Color.White, onSurface = Color(0xFF182437),
    surfaceVariant = Color(0xFFEFF3FA), onSurfaceVariant = Color(0xFF536176),
    surfaceContainer = Color(0xFFF0F4FA), surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFEAF0F8), surfaceContainerHighest = Color(0xFFE3EAF4),
    error = Color(0xFFBA1A1A), onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF758196), outlineVariant = Color(0xFFD5DDE9),
)

val BlueDarkColorScheme = darkColorScheme(
    primary = Color(0xFFA8C7FF), onPrimary = Color(0xFF003064),
    primaryContainer = Color(0xFF164578), onPrimaryContainer = Color(0xFFD7E5FF),
    secondary = Color(0xFFB9C8E1), onSecondary = Color(0xFF24344C),
    secondaryContainer = Color(0xFF34445D), onSecondaryContainer = Color(0xFFDCE7FB),
    tertiary = Color(0xFF9BD4BA), onTertiary = Color(0xFF003828),
    background = Color(0xFF101722), onBackground = Color(0xFFE0E7F3),
    surface = Color(0xFF171F2B), onSurface = Color(0xFFE0E7F3),
    surfaceVariant = Color(0xFF273343), onSurfaceVariant = Color(0xFFBDC8D8),
    surfaceContainer = Color(0xFF1D2735), surfaceContainerLow = Color(0xFF171F2B),
    surfaceContainerHigh = Color(0xFF273343), surfaceContainerHighest = Color(0xFF303D4E),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8C99AD), outlineVariant = Color(0xFF414D60),
)

@Composable
fun AccountBookTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    // Brand colors stay consistent independently of the device wallpaper.
    val colors = if (darkTheme) BlueDarkColorScheme else BlueLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { window ->
                window.statusBarColor = colors.background.toArgb()
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = colors,
        typography = Typography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}
