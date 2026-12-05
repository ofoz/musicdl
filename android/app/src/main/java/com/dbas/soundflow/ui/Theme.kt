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
import com.dbas.soundflow.data.DisplayMode

val Brand = Color(0xFF829A87)
val BrandDark = Color(0xFF526B5C)

/** 已确认的暖瓷灰绿 / 石墨雾绿色板，统一页面、表单与操作组件。 */
@Immutable
data class WebColors(val dark: Boolean) {
    val page = if (dark) Color(0xFF181B1A) else Color(0xFFF3F2EE)
    val panel = if (dark) Color(0xFF222624) else Color(0xFFFBFAF7)
    val input = if (dark) Color(0xFF222725) else Color(0xFFE9EAE4)
    val elevated = if (dark) Color(0xFF2B322D) else Color(0xFFECEFE7)
    val border = if (dark) Color(0xFF363E38) else Color(0xFFD8DCD4)
    val text = if (dark) Color(0xFFE5E8E2) else Color(0xFF303631)
    val secondaryText = if (dark) Color(0xFFC2CEC3) else Color(0xFF4A5E50)
    val muted = if (dark) Color(0xFFA1ABA3) else Color(0xFF686F68)
    val brandText = if (dark) Color(0xFFB3C8B7) else BrandDark
    val actionStart = if (dark) Color(0xFF2B322D) else Color(0xFFF9FAF5)
    val actionEnd = if (dark) Color(0xFF252C27) else Color(0xFFECEFE7)
    val actionBorder = border
    val actionText = secondaryText
    val actionHover = if (dark) Color(0xFF343E36) else Color(0xFFE3E8DE)
    val actionActive = if (dark) Color(0xFF3B483E) else Color(0xFFDCE4D8)
    val actionSelected = actionHover
    val actionSelectedBorder = if (dark) Color(0xFF687E6C) else Color(0xFF8A9E8D)
    val actionFocus = brandText
    val highlight = Color.White.copy(alpha = if (dark) .043f else .79f)
    val shadow = Color.Black.copy(alpha = if (dark) .15f else .045f)
    val disabledText = if (dark) Color(0xFF737D75) else Color(0xFF92978F)
    val theater = if (dark) Color(0xFF111513) else Color(0xFFEEEEE8)
    val pageBrush get() = Brush.verticalGradient(listOf(page, page))
    val actionBrush get() = Brush.verticalGradient(listOf(actionStart, actionEnd))
    val lyric = muted.copy(alpha = if (dark) .55f else .75f)
    val lyricAdjacent = muted.copy(alpha = .92f)
    val lyricActive = if (dark) text else brandText
}

val LocalWebColors = staticCompositionLocalOf { WebColors(false) }

private fun webColorScheme(p: WebColors): ColorScheme {
    val accent = p.brandText
    val tint = p.input
    val error = if (p.dark) Color(0xFFFDA4AF) else Color(0xFFE11D48)
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = if (p.dark) p.page else p.panel,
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
        inverseSurface = if (p.dark) Color(0xFFF3F2EE) else Color(0xFF222624),
        inverseOnSurface = if (p.dark) Color(0xFF303631) else Color(0xFFE5E8E2), scrim = Color.Black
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
fun SoundFlowTheme(theme: String = "system", fullscreen: Boolean = false,
                   displayMode: DisplayMode = DisplayMode.AUTO, content: @Composable () -> Unit) {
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
    AdaptiveDisplay(displayMode) {
        CompositionLocalProvider(LocalWebColors provides palette, LocalContentColor provides palette.text) {
            MaterialTheme(colorScheme = colors, content = content)
        }
    }
}
