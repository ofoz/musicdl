package com.dbas.soundflow.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Lyrics
import kotlin.math.abs
import kotlin.random.Random

/** Web 同款三档歌词；手动浏览暂停跟随，点击歌词可定位。 */
@Composable
fun LyricsPane(state: AppViewModel.LyricState, positionMs: Long, onRetry: () -> Unit, onSeek: (Long) -> Unit, spatial: Boolean = false) {
    val document = state.document
    val palette = LocalWebColors.current
    if (document == null || document.lines.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text("正在加载歌词…", fontSize = 12.sp, color = palette.muted)
            } else {
                Text(state.error ?: "纯音乐或暂无歌词", textAlign = TextAlign.Center, fontSize = 12.sp, color = palette.muted)
                Spacer(Modifier.height(8.dp))
                SoftButton(onClick = onRetry) { Text("重新加载歌词") }
            }
        }
        return
    }
    if (spatial && palette.dark && document.timed) {
        SpatialLyrics(document, document.indexAt(positionMs), onSeek)
        return
    }
    val listState = rememberLazyListState()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var follow by remember(document) { mutableStateOf(true) }
    val current = document.indexAt(positionMs)
    LaunchedEffect(isDragged) { if (isDragged) follow = false }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("player-lyrics")) {
        // 上下内容留白已经提供半屏偏移，不能再减半屏，否则开头歌词会被夹在底部。
        val anchor = with(LocalDensity.current) { 22.dp.roundToPx() }
        LaunchedEffect(document, current, follow, isDragged, anchor) {
            if (document.timed && follow && !isDragged) listState.animateScrollToItem(current.coerceAtLeast(0), anchor)
        }
        LazyColumn(state = listState,
            modifier = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, .13f to Color.Black,
                        .87f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                },
            contentPadding = PaddingValues(top = maxHeight / 2, bottom = maxHeight / 2),
            verticalArrangement = Arrangement.spacedBy(if (palette.dark) 16.dp else 12.dp)) {
            itemsIndexed(document.lines) { index, line ->
                val active = document.timed && index == current
                val adjacent = document.timed && abs(index - current) == 1
                val color by animateColorAsState(when { active -> palette.lyricActive; adjacent -> palette.lyricAdjacent; else -> palette.lyric }, tween(350), label = "歌词颜色")
                Text(line.text, Modifier.fillMaxWidth().semantics { selected = active }
                    .clickable(enabled = document.timed) { follow = true; onSeek(line.timeMs) }.padding(vertical = 4.dp, horizontal = 8.dp),
                    fontSize = when { active -> if (palette.dark) 19.sp else 18.sp; adjacent -> 16.sp; else -> 14.sp },
                    lineHeight = if (active) 29.sp else 24.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = color, textAlign = TextAlign.Center)
            }
        }
        if (document.timed && !follow) SoftButton(onClick = { follow = true }, Modifier.align(Alignment.TopEnd)) { Text("跟随播放") }
    }
}

/** 夜间 3D 与 Web 一样使用固定空间散布；同一格仅保留离当前句最近的一行，避免长歌重叠。 */
@Composable
private fun SpatialLyrics(document: Lyrics, current: Int, onSeek: (Long) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("player-spatial-lyrics")) {
        val columns = if (maxWidth < 400.dp) 2 else if (maxWidth < 650.dp) 3 else 4
        val rows = (maxHeight.value / 100).toInt().coerceIn(2, 7)
        val cells = columns * rows
        val order = remember(cells, document) { (0 until cells).shuffled(Random(document.lines.size)) }
        val cellWidth = maxWidth / columns
        val cellHeight = maxHeight / rows
        val visible = document.lines.indices.groupBy { it % cells }.values.map { group -> group.minBy { abs(it - current.coerceAtLeast(0)) } }
        visible.forEach { index ->
            key(index) {
                val line = document.lines[index]
                val slot = order[index % cells]
                val active = index == current
                val adjacent = abs(index - current) == 1
                val tilt = remember(index) { Random(index * 97 + 17).nextFloat() * 10 - 5 }
                val angle by animateFloatAsState(if (active) 0f else tilt, tween(600), label = "空间歌词角度")
                val scale by animateFloatAsState(if (active) 1f else .86f, tween(600), label = "空间歌词远近")
                val color by animateColorAsState(when {
                    active -> Color(0xFFB6C3D0)
                    adjacent -> Color(0xFF97A5B3).copy(alpha = .6f)
                    else -> Color(0xFF7E8D9D).copy(alpha = .36f)
                }, tween(450), label = "空间歌词亮度")
                Box(Modifier.offset(cellWidth * (slot % columns), cellHeight * (slot / columns))
                    .size(cellWidth, cellHeight).zIndex(if (active) 1f else 0f), contentAlignment = Alignment.Center) {
                    Text(line.text, Modifier.fillMaxWidth().graphicsLayer { rotationZ = angle; scaleX = scale; scaleY = scale }
                        .semantics { selected = active }.clickable { onSeek(line.timeMs) }.padding(6.dp),
                        fontSize = minOf(if (line.text.length > 24) 13f else if (active) 18f else 14f,
                            (cellHeight.value - 12) / 3 / 1.5f).coerceAtLeast(10f).sp,
                        lineHeight = minOf(if (active) 27f else 22f, (cellHeight.value - 12) / 3).coerceAtLeast(15f).sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, color = color,
                        style = MaterialTheme.typography.bodyMedium.copy(shadow = if (active) Shadow(Color(0x7A9CA8B8), Offset(0f, 1.5f), 2f) else null),
                        textAlign = TextAlign.Center)
                }
            }
        }
    }
}
