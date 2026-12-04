package com.dbas.soundflow.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.lyricKey
import com.dbas.soundflow.playback.PlayerState

/** 底部迷你播放条（悬浮于导航栏上方） */
@Composable
fun MiniPlayerBar(vm: AppViewModel, modifier: Modifier = Modifier) {
    val playerState by vm.player.state.collectAsState()
    val track = playerState.currentTrack ?: return

    AnimatedVisibility(
        visible = true,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = modifier
    ) {
        Box(
            Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable { vm.openFullPlayer() }
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    AsyncImage(
                        model = Api.absolute(track.coverUrl),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track.songName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track.singers,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SoftIconButton(onClick = { vm.player.toggle() }) {
                    Icon(
                        if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        "播放/暂停",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
                SoftIconButton(onClick = { vm.player.next() }) {
                    Icon(Icons.Rounded.SkipNext, "下一首", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** 全屏原生播放器：默认显示同步歌词，可切换封面。 */
@Composable
fun FullPlayerScreen(vm: AppViewModel) {
    val playerState by vm.player.state.collectAsState()
    val lyricState by vm.lyricState.collectAsState()
    val track = playerState.currentTrack ?: return
    var showLyrics by rememberSaveable { mutableStateOf(true) }
    var showQueue by remember { mutableStateOf(false) }
    var spatialLyrics by rememberSaveable { mutableStateOf(false) }
    if (showQueue) AlertDialog(onDismissRequest = { showQueue = false }, title = { Text("播放队列（${playerState.queueSize}）") },
        text = { LazyColumn(Modifier.heightIn(max = 400.dp)) {
            itemsIndexed(playerState.queue) { index, item ->
                TrackRow(item, onClick = { vm.player.playIndex(index); showQueue = false }, trailing = { FavoriteActions(vm, item) })
            }
        } }, confirmButton = { SoftButton(onClick = { showQueue = false }) { Text("关闭") } })
    val position by produceState(vm.player.currentPositionMs(), track.lyricKey()) {
        while (true) {
            value = vm.player.currentPositionMs()
            kotlinx.coroutines.delay(250)
        }
    }
    BackHandler { vm.closeFullPlayer() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.surface
            )))
            .safeDrawingPadding()
            .padding(top = 8.dp, bottom = 16.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SoftIconButton(onClick = { vm.closeFullPlayer() }) {
                Icon(Icons.Rounded.KeyboardArrowDown, "收起", Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSurface)
            }
            Text("正在播放", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            ThemeButton(vm)
            SoftButton(onClick = { showLyrics = !showLyrics }) {
                Text(if (showLyrics) "显示封面" else "显示歌词")
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (showLyrics) {
                AsyncImage(model = Api.absolute(track.coverUrl), contentDescription = "封面",
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(track.songName, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(listOf(track.singers, track.sourceLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            if (showLyrics) {
                LyricsPane(lyricState, position, onRetry = vm::retryLyrics, onSeek = vm.player::seekTo, spatial = spatialLyrics)
            } else {
                Box(Modifier.size(minOf(maxWidth, maxHeight) * .85f).clip(RoundedCornerShape(28.dp))
                    .background(Color.White.copy(alpha = .15f))) {
                    AsyncImage(model = Api.absolute(track.coverUrl), contentDescription = "封面", modifier = Modifier.fillMaxSize())
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp)) {
            if (playerState.recovering) Text("正在重新获取音源…", style = MaterialTheme.typography.bodySmall)
            playerState.error?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                SoftButton(onClick = { vm.player.retryCurrent() }) { Text("重试播放") }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SoftButton(onClick = vm.player::cycleMode) { Text(when (playerState.mode) { "one" -> "单曲循环"; "shuffle" -> "随机播放"; else -> "列表循环" }) }
                FavoriteActions(vm, track, showManage = true)
                SoftButton(onClick = { showQueue = true }) { Text("播放队列") }
                if (showLyrics) SoftButton(onClick = { spatialLyrics = !spatialLyrics }, selected = spatialLyrics) { Text("3D 歌词") }
            }
            ProgressSlider(vm, playerState, position)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                SoftIconButton(onClick = { vm.player.prev() }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, "上一首", Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.width(24.dp))
                SoftIconButton(onClick = { vm.player.toggle() }, modifier = Modifier.size(64.dp)) {
                    Icon(if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        "播放/暂停", modifier = Modifier.size(42.dp))
                }
                Spacer(Modifier.width(24.dp))
                SoftIconButton(onClick = { vm.player.next() }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SoftButton(onClick = { vm.player.setVolume(if (playerState.volume > 0f) 0f else 1f) }) { Text(if (playerState.volume == 0f) "取消静音" else "音量") }
                Slider(value = playerState.volume, onValueChange = vm.player::setVolume, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ProgressSlider(vm: AppViewModel, playerState: PlayerState, livePos: Long) {
    var dragging by remember(playerState.currentTrack) { mutableLongStateOf(-1L) }

    val duration = playerState.durationMs.coerceAtLeast(1L)
    val pos = if (dragging >= 0) dragging else livePos

    Column {
        androidx.compose.material3.Slider(
            value = (pos.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragging = (it * duration).toLong() },
            onValueChangeFinished = {
                vm.player.seekTo(dragging)
                dragging = -1L
            },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outline
            )
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(formatTime(pos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatTime(duration), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun formatTime(ms: Long): String {
    val total = ms / 1000
    val m = total / 60
    val s = total % 60
    return "%d:%02d".format(m, s)
}
