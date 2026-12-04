package com.dbas.soundflow.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 安卓功能按钮唯一外观来源，对应网页 buttons.css。 */
@Composable
fun SoftButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    selected: Boolean = false, content: @Composable RowScope.() -> Unit
) {
    val palette = LocalWebColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val text = palette.actionText
    val border = when { focused -> palette.actionFocus; selected -> palette.actionSelectedBorder; else -> palette.actionBorder }
    val fill = when { pressed -> palette.actionActive; selected -> palette.actionSelected; hovered -> palette.actionHover; else -> null }
    val stops = fill?.let { listOf(it, it) } ?: listOf(palette.actionStart, palette.actionEnd)
    val shape = RoundedCornerShape(8.dp)
    Surface(onClick = onClick, enabled = enabled, interactionSource = interaction,
        modifier = modifier.semantics { this.selected = selected; role = Role.Button }, shape = shape,
        border = BorderStroke(1.dp, border.copy(alpha = if (enabled) 1f else .45f)), color = Color.Transparent,
        contentColor = text.copy(alpha = if (enabled) 1f else .45f)) {
        Row(Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .background(Brush.linearGradient(stops.map { if (enabled) it else it.copy(alpha = .45f) }))
            .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium)) { content() }
        }
    }
}

@Composable
fun SoftIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                   borderless: Boolean = false, content: @Composable () -> Unit) {
    if (borderless) IconButton(onClick, modifier, enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = LocalWebColors.current.actionText), content = content)
    else SoftButton(onClick, modifier.size(40.dp), enabled = enabled) { content() }
}

@Composable
fun ThemeButton(vm: com.dbas.soundflow.AppViewModel) {
    var menu by remember { mutableStateOf(false) }
    Box {
        SoftIconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp), borderless = true) {
            Icon(if (MaterialTheme.colorScheme.background.luminance() < .5f) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                "切换日夜模式")
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            listOf("system" to "跟随系统", "light" to "日间模式", "dark" to "夜间模式").forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label + if (vm.theme == value) " ✓" else "") },
                    onClick = { vm.chooseTheme(value); menu = false })
            }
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
        unfocusedLabelColor = palette.muted, cursorColor = BrandDark
    )
}
