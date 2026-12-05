package com.dbas.soundflow.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp

/** 30dp 可见外框与至少 40dp 触控分离，颜色和状态全部取自共用色板。 */
@Composable
fun SoftButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false, neutralSelection: Boolean = false,
    visualHeight: Dp = 30.dp, contentPadding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalWebColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val text = if (enabled) palette.actionText else palette.disabledText
    val border = when { focused -> palette.actionFocus; selected && !neutralSelection -> palette.actionSelectedBorder; else -> palette.actionBorder }
    val fill = when { pressed && enabled -> palette.actionActive; selected && !neutralSelection -> palette.actionSelected; hovered && enabled -> palette.actionHover; else -> null }
    val stops = fill?.let { listOf(it, it) } ?: listOf(palette.actionStart, palette.actionEnd)
    val shape = RoundedCornerShape(8.dp)
    Layout(modifier = modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
        .semantics { this.selected = selected }
        .clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick),
        content = {
        Row(Modifier.defaultMinSize(minWidth = 28.dp, minHeight = visualHeight)
            .shadow(if (enabled) 1.dp else 0.dp, shape, ambientColor = palette.shadow, spotColor = palette.shadow)
            .clip(shape).background(Brush.verticalGradient(stops))
            .border(1.dp, border.copy(alpha = if (enabled) 1f else .5f), shape)
            .drawWithContent {
                drawContent()
                if (enabled) drawLine(palette.highlight, Offset(7.dp.toPx(), 1.dp.toPx()),
                    Offset(size.width - 7.dp.toPx(), 1.dp.toPx()), strokeWidth = 1.dp.toPx())
            }.padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides text) {
                ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium)) { content() }
            }
        }
    }) { measurables, constraints ->
        // 可见表面比触控框少 10dp；固定宽高的卡片和全宽按钮同样保留尺寸。
        val inset = 10.dp.roundToPx()
        val child = measurables.single().measure(constraints.copy(
            minWidth = (constraints.minWidth - inset).coerceAtLeast(0),
            minHeight = (constraints.minHeight - inset).coerceAtLeast(0)))
        val width = child.width.coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = child.height.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) { child.placeRelative((width - child.width) / 2, (height - child.height) / 2) }
    }
}

@Composable
fun SoftIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                   borderless: Boolean = false, iconSize: Dp = 18.dp, content: @Composable () -> Unit) {
    if (borderless) IconButton(onClick, modifier, enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = LocalWebColors.current.actionText), content = content)
    else SoftButton(onClick, modifier.size(40.dp), enabled = enabled, contentPadding = PaddingValues(5.dp)) {
        Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
fun ThemeButton(vm: com.dbas.soundflow.AppViewModel) {
    var menu by remember { mutableStateOf(false) }
    var displaySettings by remember { mutableStateOf(false) }
    if (displaySettings) DisplaySettingsDialog(vm.displayMode, vm::chooseDisplayMode, { displaySettings = false })
    Box {
        SoftIconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp), borderless = true) {
            Icon(if (MaterialTheme.colorScheme.background.luminance() < .5f) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                "切换日夜模式")
        }
        AdaptiveDropdownMenu(menu, onDismissRequest = { menu = false }) {
            listOf("system" to "跟随系统", "light" to "日间模式", "dark" to "夜间模式").forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label + if (vm.theme == value) " ✓" else "") },
                    onClick = { vm.chooseTheme(value); menu = false })
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("显示大小") },
                onClick = { menu = false; displaySettings = true })
        }
    }
}

/** 输入框共用 Web 表单底色，避免弹窗和歌单页落回 Material 默认色。 */
@Composable
fun webInputColors(): TextFieldColors {
    val palette = LocalWebColors.current
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = palette.input, unfocusedContainerColor = palette.input,
        disabledContainerColor = palette.input, focusedBorderColor = palette.actionFocus,
        unfocusedBorderColor = palette.border, focusedTextColor = palette.text,
        unfocusedTextColor = palette.text, focusedLabelColor = palette.brandText,
        unfocusedLabelColor = palette.muted, cursorColor = palette.brandText
    )
}
