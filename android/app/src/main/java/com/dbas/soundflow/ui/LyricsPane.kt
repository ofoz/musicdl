package com.dbas.soundflow.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dbas.soundflow.AppViewModel

/** 纯原生歌词列表：随播放定位，手动浏览时暂停自动滚动。 */
@Composable
fun LyricsPane(state: AppViewModel.LyricState, positionMs: Long, onRetry: () -> Unit, onSeek: (Long) -> Unit, spatial: Boolean = false) {
    val document = state.document
    if (document == null || document.lines.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.height(16.dp))
                Text("正在加载歌词…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(state.error ?: "纯音乐或暂无歌词", textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SoftButton(onClick = onRetry) { Text("重新加载歌词") }
            }
        }
        return
    }

    val listState = rememberLazyListState()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    var follow by remember(document) { mutableStateOf(true) }
    val current = document.indexAt(positionMs)
    LaunchedEffect(isDragged) { if (isDragged) follow = false }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (document.timed) "同步歌词 · 点击歌词可跳转" else "普通歌词",
                Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (document.timed && !follow) {
                SoftButton(onClick = { follow = true }) { Text("跟随播放") }
            } else {
                SoftButton(onClick = onRetry, enabled = !state.loading) { Text("刷新歌词") }
            }
        }
        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val anchor = with(LocalDensity.current) { (maxHeight / 3).roundToPx() }
            LaunchedEffect(document, current, follow, isDragged) {
                if (document.timed && follow && !isDragged) {
                    listState.animateScrollToItem(current.coerceAtLeast(0), -anchor)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = maxHeight / 3, bottom = maxHeight / 2),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(document.lines) { index, line ->
                    val active = document.timed && index == current
                    val tilt by animateFloatAsState(if (spatial) ((index - current).coerceIn(-3, 3) * -9f) else 0f, tween(600), label = "歌词透视")
                    val scale by animateFloatAsState(if (spatial && !active) .85f else 1f, tween(600), label = "歌词远近")
                    Text(
                        line.text,
                        modifier = Modifier.fillMaxWidth().graphicsLayer {
                                rotationX = tilt; scaleX = scale; scaleY = scale; cameraDistance = 14 * density
                                translationX = if (spatial && !active) (if (index % 2 == 0) 10f else -10f) else 0f
                            }
                            .semantics { selected = active }
                            .clickable(enabled = document.timed) { follow = true; onSeek(line.timeMs) }
                            .padding(vertical = 4.dp),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
