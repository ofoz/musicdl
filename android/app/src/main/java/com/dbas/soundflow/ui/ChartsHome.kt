package com.dbas.soundflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.MusicChart

@Composable
fun ChartsHome(vm: AppViewModel) {
    val charts by vm.charts.collectAsState()
    val platform by vm.chartPlatform.collectAsState()
    val state by vm.chartState.collectAsState()
    val detail = state.detail
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            var platformMenu by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("今天，听点什么", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box {
                    OutlinedButton(
                        onClick = { platformMenu = true }, enabled = charts.isNotEmpty(),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = lerp(MaterialTheme.colorScheme.surfaceContainer, Color(0xFF278665), .09f),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Text(charts.firstOrNull { it.platform == platform }?.sourceLabel ?: "选择平台")
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "选择榜单平台", Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = platformMenu, onDismissRequest = { platformMenu = false }) {
                        charts.distinctBy { it.platform }.forEach { chart ->
                            DropdownMenuItem(
                                text = { Text(chart.sourceLabel,
                                    fontWeight = if (chart.platform == platform) FontWeight.SemiBold else FontWeight.Normal) },
                                modifier = Modifier.semantics { selected = chart.platform == platform },
                                onClick = {
                                    platformMenu = false
                                    if (chart.platform != platform) vm.selectChartPlatform(chart.platform)
                                }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("选择音乐平台，发现下一首喜欢的歌", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(charts.filter { it.platform == platform }.chunked(2)) { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { chart ->
                    ChartTile(chart, state.chart?.id == chart.id, Modifier.weight(1f)) { vm.selectChart(chart) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.chart?.title ?: "音乐榜单", style = MaterialTheme.typography.titleLarge)
                    Text((state.chart?.sourceLabel ?: "音乐榜单") + (detail?.tracks?.size?.let { " · $it 首" } ?: ""),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = {
                    state.chart?.let { vm.selectChart(it, refresh = true) } ?: vm.loadCharts()
                }, enabled = !state.loading) { Text("刷新") }
                OutlinedButton(onClick = { vm.playFromChart(0) }, enabled = !detail?.tracks.isNullOrEmpty(),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = lerp(MaterialTheme.colorScheme.surfaceContainer, Color(0xFF278665), .09f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    )) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                    Text("播放全部")
                }
            }
        }
        if (state.loading) {
            item {
                Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("正在获取${state.chart?.sourceLabel ?: "音乐"}榜单…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        state.error?.let { error ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton(onClick = {
                            state.chart?.let { vm.selectChart(it, refresh = true) } ?: vm.loadCharts()
                        }) { Text("重新加载") }
                    }
                }
            }
        }
        if (detail != null) {
            item {
                Text(
                    if (detail.stale) "当前显示最近一次榜单，可稍后刷新"
                    else "更新 ${detail.updateTime.ifBlank { "以${state.chart?.sourceLabel ?: "平台"}榜单为准" }} · 点击歌曲即可播放",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            itemsIndexed(detail.tracks, key = { index, track -> "${detail.id}-$index-${track.identifier}" }) { index, track ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", modifier = Modifier.width(30.dp), style = MaterialTheme.typography.titleSmall,
                        color = if (index < 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f)) { TrackRow(track, onClick = { vm.playFromChart(index) }) }
                }
            }
        }
    }
}

@Composable
private fun ChartTile(chart: MusicChart, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = when (chart.tone) {
        "teal" -> Color(0xFF31867F)
        "sage" -> Color(0xFF62816A)
        "forest" -> Color(0xFF437665)
        else -> Color(0xFF278665)
    }
    Card(
        onClick = onClick, modifier = modifier.semantics { this.selected = selected },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, colors.outline),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer, contentColor = colors.onSurface)
    ) {
        Column(
            Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(
                lerp(colors.surfaceContainer, accent, .04f),
                lerp(colors.surfaceContainer, accent, if (selected) .14f else .09f)
            )))
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(colors.primary.copy(alpha = .7f)))
                Spacer(Modifier.width(8.dp))
                Text(chart.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(chart.subtitle, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = colors.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text("${chart.sourceLabel} · ${if (selected) "正在查看" else "点击查看"}", style = MaterialTheme.typography.labelSmall,
                color = if (selected) colors.primary else colors.onSurfaceVariant)
        }
    }
}
