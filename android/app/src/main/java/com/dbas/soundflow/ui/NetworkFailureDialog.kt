package com.dbas.soundflow.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.dbas.soundflow.data.NetworkErrors

/** 首页、歌单页及其他网络操作共用，多个并行失败只保留一个弹窗。 */
@Composable
internal fun NetworkFailureDialog(onDismiss: () -> Unit) {
    val palette = LocalWebColors.current
    AlertDialog(
        modifier = Modifier.testTag("network-failure-dialog"),
        onDismissRequest = onDismiss,
        containerColor = palette.panel,
        titleContentColor = palette.text,
        textContentColor = palette.muted,
        title = { Text(NetworkErrors.MESSAGE) },
        text = { Text("请检查网络连接后重试。") },
        confirmButton = { SoftButton(onClick = onDismiss) { Text("知道了") } }
    )
}
