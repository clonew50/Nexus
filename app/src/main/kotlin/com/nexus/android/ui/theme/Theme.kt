package com.nexus.android.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val NexusPurple = Color(0xFF6750A4)
val NexusTeal = Color(0xFF00A67E)
val NexusAmber = Color(0xFFFFB300)
val NexusRed = Color(0xFFCF6679)
val Ink = Color(0xFF0E1116)
val Surface = Color(0xFF161B22)
val SurfaceVariant = Color(0xFF22282F)
val OnDark = Color(0xFFE6EDF3)
val OnDarkMuted = Color(0xFF9AA5B1)

private val DarkColors = darkColorScheme(
    primary = NexusPurple,
    onPrimary = Color.White,
    secondary = NexusTeal,
    onSecondary = Color.White,
    tertiary = NexusAmber,
    background = Ink,
    onBackground = OnDark,
    surface = Surface,
    onSurface = OnDark,
    surfaceVariant = SurfaceVariant,
    onSurfaceVariant = OnDarkMuted,
    error = NexusRed,
)

private val LightColors = lightColorScheme(
    primary = NexusPurple,
    secondary = NexusTeal,
    background = Color(0xFFF6F8FA),
    surface = Color.White,
)

@Composable
fun NexusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colors.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun currentContext() = LocalContext.current