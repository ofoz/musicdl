package com.dbas.soundflow.ui

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*

@Composable
fun TrackDownloadButton(vm: AppViewModel, track: Track) {
    if (vm.allowDownloads) SoftIconButton(onClick = { vm.requestDownload(track.songName, listOf(track)) },
        modifier = Modifier.size(40.dp), borderless = true) {
        Icon(Icons.Rounded.Download, "下载《${track.songName}》", Modifier.size(18.dp))
    }
}

@Composable
fun BatchDownloadButton(vm: AppViewModel, title: String, tracks: List<Track>) {
    if (vm.allowDownloads) SoftIconButton(onClick = { vm.requestDownload(title, tracks) },
        modifier = Modifier.size(40.dp), enabled = tracks.isNotEmpty(), borderless = true) {
        Icon(Icons.Rounded.Download, "批量下载$title", Modifier.size(18.dp))
    }
}

@Composable
fun DownloadsButton(vm: AppViewModel) {
    if (vm.allowDownloads || vm.downloadItems.isNotEmpty()) SoftIconButton(onClick = { vm.showDownloads = true }) {
        Icon(Icons.Rounded.DownloadForOffline, "下载记录", Modifier.size(18.dp))
    }
}

@Composable
fun DownloadSelectionDialog(vm: AppViewModel, selection: AppViewModel.DownloadSelection) {
    var selected by remember(selection) { mutableStateOf(selection.tracks.map(DownloadRules::key).toSet()) }
    var permissionTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.enqueueDownloads(permissionTracks)
        else vm.notify("需要存储权限才能保存到下载目录")
    }
    DownloadPicker(selection.title, selection.tracks, selected, vm.downloadSubmitting,
        onSelect = { key -> selected = if (key in selected) selected - key else selected + key },
        onSelectAll = { selected = if (selected.size == selection.tracks.size) emptySet() else selection.tracks.map(DownloadRules::key).toSet() },
        onDismiss = vm::dismissDownloadSelection,
        onDownload = {
            val tracks = selection.tracks.filter { DownloadRules.key(it) in selected }
            if (vm.needsDownloadPermission()) {
                permissionTracks = tracks
                permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else vm.enqueueDownloads(tracks)
        })
}

/** 独立面板供真实页面与窄屏日夜测试复用。 */
@Composable
internal fun DownloadPicker(
    title: String, tracks: List<Track>, selected: Set<String>, submitting: Boolean = false,
    onSelect: (String) -> Unit, onSelectAll: () -> Unit, onDismiss: () -> Unit, onDownload: () -> Unit
) {
    AdaptiveAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("download-picker"),
        title = { Text(if (tracks.size == 1) "下载原始音频" else "批量下载", maxLines = 1) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text("保留音源原始格式，手机直连下载。保存到 Download/SoundFlow；使用当前网络，可能消耗移动数据。",
                    style = MaterialTheme.typography.bodySmall, color = LocalWebColors.current.muted)
                if (tracks.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SoftButton(onSelectAll, enabled = !submitting) { Text(if (selected.size == tracks.size) "取消全选" else "全选") }
                    Spacer(Modifier.weight(1f))
                    Text("已选 ${selected.size}/${tracks.size}", style = MaterialTheme.typography.labelSmall)
                }
                LazyColumn(Modifier.heightIn(max = if (tracks.size == 1) 72.dp else 220.dp).testTag("download-picker-tracks")) {
                    items(tracks, key = DownloadRules::key) { track ->
                        val key = DownloadRules.key(track)
                        Row(Modifier.fillMaxWidth().clickable(enabled = !submitting) { onSelect(key) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(key in selected, onCheckedChange = { onSelect(key) }, enabled = !submitting)
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(track.songName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.singers, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall, color = LocalWebColors.current.muted)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { SoftButton(onDownload, enabled = selected.isNotEmpty() && !submitting) { Text(if (submitting) "正在添加…" else "下载（${selected.size}）") } },
        dismissButton = { SoftButton(onDismiss) { Text("取消") } })
}

@Composable
fun DownloadsDialog(vm: AppViewModel) {
    val context = LocalContext.current
    DownloadsPanel(vm.downloadItems, vm.allowDownloads, vm::cancelDownload,
        onRetry = { track -> vm.showDownloads = false; vm.requestDownload(track.songName, listOf(track)) },
        onClose = { vm.showDownloads = false }, onOpenDirectory = {
            runCatching { context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                .onFailure { vm.notify("请在文件管理器中打开 Download/SoundFlow") }
        })
}

@Composable
internal fun DownloadsPanel(items: List<AppViewModel.DownloadItem>, enabled: Boolean, onCancel: (String) -> Unit,
    onRetry: (Track) -> Unit, onClose: () -> Unit, onOpenDirectory: () -> Unit) {
    AdaptiveAlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("download-records"), title = { Text("下载记录") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("文件保存在 Download/SoundFlow", style = MaterialTheme.typography.bodySmall)
                if (!enabled) Text("下载已关闭，已开始的文件继续完成。", style = MaterialTheme.typography.bodySmall)
                if (items.isEmpty()) Text("暂无下载任务")
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(items, key = { it.record.key }) { item ->
                        val record = item.record
                        val progress = item.progress
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(record.track.songName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val state = when (record.status) {
                                "queued" -> record.message.ifBlank { "等待下载" }
                                "resolving" -> "正在获取原始音源"
                                "downloading" -> when {
                                    progress?.state == DownloadManager.STATUS_SUCCESSFUL -> "下载完成"
                                    progress?.state == DownloadManager.STATUS_FAILED -> "下载失败，等待更新"
                                    progress?.total != null && progress.total > 0 -> "正在下载 ${(progress.bytes * 100 / progress.total).coerceIn(0, 100)}%"
                                    else -> "等待网络或正在下载…"
                                }
                                else -> record.message
                            }
                            Text(state, style = MaterialTheme.typography.bodySmall, color = LocalWebColors.current.muted)
                            if (record.filename.isNotBlank()) Text(record.filename, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall)
                            Row {
                                if (record.status in DownloadRules.active) SoftButton(onClick = { onCancel(record.key) }) { Text("取消下载") }
                                else if (record.status != "done" && enabled) SoftButton(onClick = { onRetry(record.track) }) { Text("重试") }
                            }
                        }
                        HorizontalDivider(color = LocalWebColors.current.border.copy(alpha = .28f), thickness = .5.dp)
                    }
                }
            }
        }, confirmButton = { SoftButton(onClick = onClose) { Text("关闭") } },
        dismissButton = { SoftButton(onClick = onOpenDirectory) { Text("打开下载目录") } })
}
