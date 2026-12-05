package com.dbas.soundflow.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dbas.soundflow.data.DisplayMode
import com.dbas.soundflow.data.displayScale
import kotlin.math.roundToInt

@Immutable
internal data class DisplayScaleInfo(val mode: DisplayMode = DisplayMode.AUTO, val scale: Float = 1f)

internal val LocalDisplayScale = staticCompositionLocalOf { DisplayScaleInfo() }

/** 改变布局密度使文字、图标、边框和真实触控区域一起放大，同时保留系统字体缩放。 */
@Composable
internal fun AdaptiveDisplay(mode: DisplayMode, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    // 短边在旋转及输入法开合时保持稳定，分屏窗口变化则由系统更新。
    val shortSide = configuration.smallestScreenWidthDp.takeIf { it > 0 }
        ?: minOf(configuration.screenWidthDp, configuration.screenHeightDp)
    val factor = displayScale(mode, shortSide.toFloat())
    val adjusted = remember(density.density, density.fontScale, factor) {
        Density(density.density * factor, density.fontScale)
    }
    CompositionLocalProvider(
        LocalDensity provides adjusted,
        LocalDisplayScale provides DisplayScaleInfo(mode, factor),
        content = content
    )
}

@Composable
internal fun DisplaySettingsDialog(mode: DisplayMode, onSelect: (DisplayMode) -> Unit, onDismiss: () -> Unit) {
    val palette = LocalWebColors.current
    val scale = LocalDisplayScale.current.scale
    AdaptiveAlertDialog(
        modifier = Modifier.testTag("display-settings-dialog"),
        onDismissRequest = onDismiss, containerColor = palette.panel,
        titleContentColor = palette.text, textContentColor = palette.muted,
        title = { Text("显示大小") },
        text = {
            // 大屏提示框已提供正文滚动，避免嵌套滚动导致横屏底部选项被截断。
            val contentModifier = if (scale == 1f)
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()) else Modifier
            Column(contentModifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("同时调整文字、按钮和触控区域，设置自动保存。")
                Text("当前缩放：${(scale * 100).roundToInt()}%", color = palette.brandText)
                Column(Modifier.selectableGroup()) {
                    DisplayMode.entries.forEach { item ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .testTag("display-mode-${item.value}")
                            .selectable(item == mode, role = Role.RadioButton, onClick = { onSelect(item) })
                            .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = item == mode, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, color = palette.text, style = MaterialTheme.typography.bodyLarge)
                                Text(item.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { SoftButton(onClick = onDismiss) { Text("完成") } }
    )
}
