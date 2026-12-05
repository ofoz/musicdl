package com.dbas.soundflow.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 独立 Android 窗口会重新提供系统密度，在窗口内容中恢复页面所选的密度。 */
@Composable
internal fun AdaptiveDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val scaled = LocalDisplayScale.current.scale != 1f
    val adjustedProperties = if (scaled) DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        securePolicy = properties.securePolicy,
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = properties.decorFitsSystemWindows
    ) else properties
    Dialog(onDismissRequest = onDismissRequest, properties = adjustedProperties) {
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}

/** 手机保留原生对话框；大屏同步放大标题、正文、按钮和外边距，并让长正文可滚动。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdaptiveAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = AlertDialogDefaults.containerColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor
) {
    if (LocalDisplayScale.current.scale == 1f) {
        AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, modifier = modifier,
            dismissButton = dismissButton, title = title, text = text, containerColor = containerColor,
            titleContentColor = titleContentColor, textContentColor = textContentColor)
        return
    }
    AdaptiveDialog(onDismissRequest) {
        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
            Surface(modifier.widthIn(max = 560.dp).fillMaxWidth(), shape = AlertDialogDefaults.shape, color = containerColor) {
                Column(Modifier.padding(24.dp)) {
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides titleContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall, content = title)
                        }
                    }
                    if (text != null) {
                        Spacer(Modifier.height(16.dp))
                        Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            CompositionLocalProvider(LocalContentColor provides textContentColor) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium, content = text)
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    FlowRow(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

/** 菜单使用系统定位及关闭行为，内部文字和点击区域沿用当前显示大小。 */
@Composable
internal fun AdaptiveDropdownMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    DropdownMenu(expanded, onDismissRequest, modifier = Modifier.testTag("adaptive-dropdown-menu")) {
        CompositionLocalProvider(LocalDensity provides density) { content() }
    }
}
