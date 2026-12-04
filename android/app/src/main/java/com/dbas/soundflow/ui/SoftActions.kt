package com.dbas.soundflow.ui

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
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val text = if (dark) Color(0xFFBFD7CA) else Color(0xFF356452)
    val border = if (selected) { if (dark) Color(0xFF719D85) else Color(0xFF82B49A) }
        else if (dark) Color(0xFF37483F) else Color(0xFFDBE9E2)
    val stops = if (selected) listOf(if (dark) Color(0xFF30493A) else Color(0xFFE3F1E9), if (dark) Color(0xFF30493A) else Color(0xFFE3F1E9))
        else if (dark) listOf(Color(0xFF232A33), Color(0xFF24362F)) else listOf(Color(0xFFFBFDFC), Color(0xFFEDF7F1))
    val shape = RoundedCornerShape(8.dp)
    OutlinedButton(onClick, modifier.semantics { this.selected = selected }.heightIn(min = 40.dp).clip(shape)
        .background(Brush.linearGradient(stops.map { if (enabled) it else it.copy(alpha = .45f) })),
        enabled = enabled, shape = shape, border = BorderStroke(1.dp, border),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Transparent, contentColor = text,
            disabledContainerColor = Color.Transparent, disabledContentColor = text.copy(alpha = .45f)),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium)) { content() }
    }
}

@Composable
fun SoftIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                   borderless: Boolean = false, content: @Composable () -> Unit) {
    if (borderless) IconButton(onClick, modifier, enabled = enabled, content = content)
    else SoftButton(onClick, modifier.size(40.dp), enabled = enabled) { content() }
}

@Composable
fun ThemeButton(vm: com.dbas.soundflow.AppViewModel) {
    var menu by remember { mutableStateOf(false) }
    Box {
        SoftIconButton(onClick = { menu = true }, borderless = true) {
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
