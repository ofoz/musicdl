package com.dbas.soundflow.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

/** 分栏依据已缩放后的可用空间，大字模式空间不足时自动恢复紧凑列表。 */
@Composable
internal fun ChartsContent(
    charts: List<MusicChart>, platform: String, state: AppViewModel.ChartState,
    onDraw: () -> Unit, onPlatform: (String) -> Unit, onChart: (MusicChart) -> Unit,
    onRefresh: () -> Unit, onPlay: (Int) -> Unit, favorites: @Composable (Track) -> Unit,
    batchActions: @Composable () -> Unit = {}
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 640.dp && maxHeight >= 320.dp && maxWidth > maxHeight
        if (wide) {
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
                ChartHeading(charts, platform, onDraw, onPlatform)
                Row(Modifier.weight(1f).padding(top = 8.dp).testTag("charts-wide"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.width(152.dp).verticalScroll(rememberScrollState())
                        .testTag("chart-navigation")) {
                        Text("选择榜单", color = LocalWebColors.current.muted, fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 8.dp))
                        ChartOptions(charts, platform, state, onChart, vertical = true)
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight()) {
                        chartSongs(state, onRefresh, onPlay, favorites, batchActions)
                    }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                item { ChartHeading(charts, platform, onDraw, onPlatform) }
                item { ChartOptions(charts, platform, state, onChart) }
                chartSongs(state, onRefresh, onPlay, favorites, batchActions)
            }
        }
    }
}

@Composable
private fun ChartHeading(charts: List<MusicChart>, platform: String, onDraw: () -> Unit, onPlatform: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val palette = LocalWebColors.current
    Row(Modifier.fillMaxWidth().testTag("chart-heading"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("今天，听点什么", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = palette.text, softWrap = false, maxLines = 1)
        SoftIconButton(onClick = onDraw, modifier = Modifier.size(32.dp), borderless = true) {
            Icon(Icons.Rounded.Casino, "随机歌单", Modifier.size(17.dp))
        }
        Spacer(Modifier.weight(1f))
        Text("榜单来源", color = palette.muted, fontSize = 11.sp, maxLines = 1)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartOptions(charts: List<MusicChart>, platform: String, state: AppViewModel.ChartState,
                         onChart: (MusicChart) -> Unit, vertical: Boolean = false) {
    val options: @Composable () -> Unit = {
        charts.filter { it.platform == platform }.forEach { chart ->
            val current = state.chart?.id == chart.id
            SoftButton(onClick = { onChart(chart) }, selected = current, neutralSelection = true,
                modifier = (if (vertical) Modifier.fillMaxWidth() else Modifier)
                    .semantics { contentDescription = "${chart.title}，${if (current) "正在查看" else "点击查看"}" }) {
                Text(chart.title, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
    if (vertical) Column(Modifier.testTag("chart-options"), verticalArrangement = Arrangement.spacedBy(4.dp)) { options() }
    else FlowRow(Modifier.fillMaxWidth().testTag("chart-options"),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) { options() }
}

private fun LazyListScope.chartSongs(
    state: AppViewModel.ChartState, onRefresh: () -> Unit, onPlay: (Int) -> Unit,
    favorites: @Composable (Track) -> Unit, batchActions: @Composable () -> Unit
) {
    val detail = state.detail
    item {
        val palette = LocalWebColors.current
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp).testTag("chart-summary"),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(state.chart?.title ?: "音乐榜单", Modifier.weight(1f, fill = false),
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        Text("当前显示最近一次榜单，可稍后刷新", color = LocalWebColors.current.muted, fontSize = 11.sp)
    }
    if (detail != null) itemsIndexed(detail.tracks, key = { index, track -> "${detail.id}-$index-${track.identifier}" }) { index, track ->
        TrackRow(track, onClick = { onPlay(index) }, trailing = { favorites(track) }, rank = index + 1,
            showSource = false, showDuration = false)
    }
}
