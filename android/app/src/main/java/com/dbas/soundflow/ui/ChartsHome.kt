package com.dbas.soundflow.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*

@Composable
fun ChartsHome(vm: AppViewModel) {
    val charts by vm.charts.collectAsState()
    val platform by vm.chartPlatform.collectAsState()
    val state by vm.chartState.collectAsState()
    ChartsContent(charts, platform, state, vm::openDraw, vm::selectChartPlatform,
        { vm.selectChart(it) },
        { state.chart?.let { vm.selectChart(it, refresh = true) } ?: vm.loadCharts() },
        vm::playFromChart, { FavoriteActions(vm, it) },
        batchActions = { BatchDownloadButton(vm, state.chart?.title ?: "榜单", state.detail?.tracks.orEmpty()) })
}

/** 真实首页与设备截图共用同一套布局；保留来源、刷新、收藏和播放回调。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartsContent(
    charts: List<MusicChart>, platform: String, state: AppViewModel.ChartState,
    onDraw: () -> Unit, onPlatform: (String) -> Unit, onChart: (MusicChart) -> Unit,
    onRefresh: () -> Unit, onPlay: (Int) -> Unit, favorites: @Composable (Track) -> Unit,
    batchActions: @Composable () -> Unit = {}
) {
    val palette = LocalWebColors.current
    val detail = state.detail
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        item {
            var menu by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().testTag("chart-heading"), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("今天，听点什么", style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                    softWrap = false, maxLines = 1)
                SoftIconButton(onClick = onDraw, modifier = Modifier.size(32.dp), borderless = true) {
                    Icon(Icons.Rounded.Casino, "随机歌单", Modifier.size(17.dp))
                }
                Spacer(Modifier.weight(1f))
                Text("榜单来源", fontSize = 11.sp, maxLines = 1)
                Box {
                    SoftButton(onClick = { menu = true }, enabled = charts.isNotEmpty(), visualHeight = 28.dp) {
                        Text(when (platform) { "netease" -> "网易云"; "qq" -> "QQ音乐"; "kugou" -> "酷狗"; "qishui" -> "汽水"; else -> "平台" },
                            fontSize = 11.sp, maxLines = 1)
                        Icon(Icons.Rounded.ArrowDropDown, "选择榜单平台", Modifier.size(14.dp))
                    }
                    AdaptiveDropdownMenu(menu, onDismissRequest = { menu = false }) {
                        charts.distinctBy { it.platform }.forEach { chart ->
                            DropdownMenuItem(text = { Text(chart.sourceLabel,
                                fontWeight = if (chart.platform == platform) FontWeight.Medium else FontWeight.Normal) },
                                modifier = Modifier.semantics { selected = chart.platform == platform },
                                onClick = { menu = false; if (chart.platform != platform) onPlatform(chart.platform) })
                        }
                    }
                }
            }
        }
        item {
            FlowRow(Modifier.fillMaxWidth().testTag("chart-options"),
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                charts.filter { it.platform == platform }.forEach { chart ->
                    val current = state.chart?.id == chart.id
                    SoftButton(onClick = { onChart(chart) }, selected = current, neutralSelection = true,
                        modifier = Modifier.semantics { contentDescription = "${chart.title}，${if (current) "正在查看" else "点击查看"}" }) {
                        Text(chart.title, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp).testTag("chart-summary"),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(state.chart?.title ?: "音乐榜单", Modifier.weight(1f, fill = false),
                        fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    detail?.let { Text("${it.tracks.size} 首", Modifier.padding(start = 5.dp), fontSize = 11.sp, color = palette.muted) }
                }
                Row(Modifier.testTag("chart-actions"), verticalAlignment = Alignment.CenterVertically) {
                    batchActions()
                    SoftIconButton(onClick = onRefresh, enabled = !state.loading, modifier = Modifier.size(32.dp), borderless = true) {
                        Icon(Icons.Rounded.Refresh, "刷新榜单", Modifier.size(17.dp))
                    }
                    SoftButton(onClick = { onPlay(0) }, enabled = !detail?.tracks.isNullOrEmpty(), visualHeight = 28.dp) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                        Text("播放全部", fontSize = 11.sp)
                    }
                }
            }
        }
        if (state.loading) item {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在获取${state.chart?.sourceLabel ?: "音乐"}榜单…", style = MaterialTheme.typography.bodySmall)
            }
        }
        state.error?.let { error -> item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                    SoftButton(onClick = onRefresh) { Text("重新加载") }
                }
            }
        } }
        if (detail?.stale == true) item {
            Text("当前显示最近一次榜单，可稍后刷新", color = palette.muted, fontSize = 11.sp)
        }
        if (detail != null) itemsIndexed(detail.tracks, key = { index, track -> "${detail.id}-$index-${track.identifier}" }) { index, track ->
            TrackRow(track, onClick = { onPlay(index) }, trailing = { favorites(track) }, rank = index + 1)
        }
    }
}
