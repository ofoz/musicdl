package com.dbas.soundflow.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import android.app.Activity
import androidx.compose.ui.graphics.Color

// SoundFlow 品牌色（与网页端翡翠绿对齐）
val Brand = Color(0xFF10B981)
val BrandDark = Color(0xFF059669)
val BrandDeep = Color(0xFF047857)
val Teal = Color(0xFF14B8A6)
val EmeraldSoft = Color(0xFFD1FAE5)
val SurfaceSoft = Color(0xFFF8FAFC)
val SurfaceSoftDark = Color(0xFF0B1220)
val CardLight = Color.White
val CardDark = Color(0xFF121A2A)

private val LightColors = lightColorScheme(
    primary = BrandDark,
    onPrimary = Color.White,
    primaryContainer = EmeraldSoft,
    onPrimaryContainer = Color(0xFF053B2C),
    secondary = Teal,
    surface = SurfaceSoft,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEFF5F3),
    onSurfaceVariant = Color(0xFF5B6B66),
    background = SurfaceSoft,
    onBackground = Color(0xFF0F172A),
    surfaceContainer = CardLight,
    surfaceContainerHigh = CardLight,
    surfaceContainerHighest = CardLight,
    surfaceContainerLow = CardLight,
    surfaceContainerLowest = SurfaceSoft,
    outline = Color(0xFFD8E3DF),
    error = Color(0xFFDC2626)
)

private val DarkColors = darkColorScheme(
    primary = Brand,
    onPrimary = Color(0xFF04231A),
    primaryContainer = BrandDeep,
    onPrimaryContainer = EmeraldSoft,
    secondary = Teal,
    surface = SurfaceSoftDark,
    onSurface = Color(0xFFE7F0EC),
    surfaceVariant = Color(0xFF16202E),
    onSurfaceVariant = Color(0xFF9DB0AA),
    background = SurfaceSoftDark,
    onBackground = Color(0xFFE7F0EC),
    surfaceContainer = CardDark,
    surfaceContainerHigh = CardDark,
    surfaceContainerHighest = CardDark,
    surfaceContainerLow = CardDark,
    surfaceContainerLowest = SurfaceSoftDark,
    outline = Color(0xFF2A3A47),
    error = Color(0xFFF87171)
)

@Composable
fun SoundFlowTheme(theme: String = "system", content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val colors = if (dark) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        (view.context as? Activity)?.window?.let { window ->
            window.statusBarColor = colors.background.toArgb()
            window.navigationBarColor = colors.background.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
