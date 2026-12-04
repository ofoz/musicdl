package com.dbas.soundflow.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

val Brand = Color(0xFF10B981)
val BrandDark = Color(0xFF059669)

/** 与 Web style.css 的 --dk-*、buttons.css 的 --action-* 一一对应。 */
@Immutable
data class WebColors(val dark: Boolean) {
    val page = if (dark) Color(0xFF1B2129) else Color(0xFFF8FAFC)
    val panel = if (dark) Color(0xFF232A33) else Color.White
    val input = if (dark) Color(0xFF2B333D) else Color(0xFFF8FAFC)
    val elevated = if (dark) Color(0xFF333C47) else Color(0xFFF1F5F9)
    val border = if (dark) Color(0xFF3A4551) else Color(0xFFE2E8F0)
    val text = if (dark) Color(0xFFE6ECF3) else Color(0xFF1E293B)
    val secondaryText = if (dark) Color(0xFFC3CDD8) else Color(0xFF475569)
    val muted = if (dark) Color(0xFFA9B5C2) else Color(0xFF64748B)
    val brandText = if (dark) Color(0xFF6EE7B7) else Color(0xFF047857)
    val actionStart = if (dark) panel else Color(0xFFFBFDFC)
    val actionEnd = if (dark) Color(0xFF24362F) else Color(0xFFEDF7F1)
    val actionBorder = if (dark) Color(0xFF37483F) else Color(0xFFDBE9E2)
    val actionText = if (dark) Color(0xFFBFD7CA) else Color(0xFF356452)
    val actionHover = if (dark) Color(0xFF2C3F35) else Color(0xFFE9F4ED)
    val actionActive = if (dark) Color(0xFF32483B) else Color(0xFFE1EFE7)
    val actionSelected = if (dark) Color(0xFF30493A) else Color(0xFFE3F1E9)
    val actionSelectedBorder = if (dark) Color(0xFF719D85) else Color(0xFF82B49A)
    val actionFocus = if (dark) Color(0xFF89BFA1) else Color(0xFF6EAC91)
    val pageBrush get() = Brush.linearGradient(if (dark) listOf(page, page)
        else listOf(page, Color(0xFFF4FCF8), Color(0xFFF2FCFA)))
    val actionBrush get() = Brush.linearGradient(listOf(actionStart, actionEnd))
    val lyric = if (dark) Color(0xFF7C8B9B).copy(alpha = .55f) else Color(0xFF5B6A7A).copy(alpha = .74f)
    val lyricAdjacent = if (dark) Color(0xFF94A2B0).copy(alpha = .78f) else Color(0xFF3F4E5E).copy(alpha = .92f)
    val lyricActive = if (dark) Color(0xFFDFE7EF) else BrandDark
}

val LocalWebColors = staticCompositionLocalOf { WebColors(false) }

private fun webColorScheme(p: WebColors): ColorScheme {
    val accent = if (p.dark) Color(0xFF34D399) else BrandDark
    val tint = if (p.dark) Color(0xFF203C39) else Color(0xFFECFDF5)
    val error = if (p.dark) Color(0xFFFDA4AF) else Color(0xFFE11D48)
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = if (p.dark) Color(0xFF042F2E) else Color.White,
        primaryContainer = tint, onPrimaryContainer = p.brandText, inversePrimary = BrandDark,
        secondary = p.actionText, onSecondary = p.panel,
        secondaryContainer = p.actionSelected, onSecondaryContainer = p.actionText,
        tertiary = p.brandText, onTertiary = p.panel,
        tertiaryContainer = tint, onTertiaryContainer = p.brandText,
        background = p.page, onBackground = p.text,
        surface = p.panel, onSurface = p.text,
        surfaceVariant = p.input, onSurfaceVariant = p.muted,
        surfaceContainer = p.panel, surfaceContainerHigh = p.panel,
        surfaceContainerHighest = p.panel, surfaceContainerLow = p.panel,
        surfaceContainerLowest = p.page, surfaceBright = p.elevated, surfaceDim = p.page,
        surfaceTint = Color.Transparent, outline = p.border, outlineVariant = p.border,
        error = error, onError = if (p.dark) Color(0xFF4C0519) else Color.White,
        errorContainer = if (p.dark) Color(0xFF3D2C35) else Color(0xFFFFF1F2), onErrorContainer = error,
        inverseSurface = if (p.dark) Color(0xFFE6ECF3) else Color(0xFF232A33),
        inverseOnSurface = if (p.dark) Color(0xFF1E293B) else Color(0xFFE6ECF3), scrim = Color.Black
    )
}

internal fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** 深色播放器隐藏两条系统栏；切回日间、收起或离开时恢复。 */
@Composable
internal fun PlayerSystemBars(immersive: Boolean) {
    val view = LocalView.current
    val window = view.context.activity()?.window ?: return
    DisposableEffect(window, immersive) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previousBehavior = controller.systemBarsBehavior
        fun apply() {
            // 页面 Scaffold 和日间播放器各自处理 Insets，避免退出全屏后重复留白。
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (immersive) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        apply()
        // 从菜单、后台或锁屏返回后继续保持播放器的沉浸状态。
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (focused) apply() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            controller.systemBarsBehavior = previousBehavior
            controller.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
    }
}

@Composable
fun SoundFlowTheme(theme: String = "system", fullscreen: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val palette = remember(dark) { WebColors(dark) }
    val colors = remember(palette) { webColorScheme(palette) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        PlayerSystemBars(fullscreen && dark)
        SideEffect {
            view.context.activity()?.window?.let { window ->
                val barColor = if (fullscreen && dark) Color.Transparent else palette.page
                window.statusBarColor = barColor.toArgb()
                window.navigationBarColor = barColor.toArgb()
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
    CompositionLocalProvider(LocalWebColors provides palette, LocalContentColor provides palette.text) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
