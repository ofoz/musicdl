package com.dbas.soundflow.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.Track
import com.dbas.soundflow.data.lyricKey
import com.dbas.soundflow.playback.PlayerState
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

/** 底部播放条突出歌曲与播放键，保留下载、队列和细进度线。 */
@Composable
fun MiniPlayerBar(vm: AppViewModel, modifier: Modifier = Modifier) {
    val state by vm.player.state.collectAsState()
    val track = state.currentTrack ?: return
    var queue by remember { mutableStateOf(false) }
    val position by produceState(vm.player.currentPositionMs(), track.lyricKey()) {
        while (true) { value = vm.player.currentPositionMs(); delay(500) }
    }
    val progress = if (state.durationMs > 0) (position.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
    MiniPlayerContent(track, state.isPlaying, progress, vm::openFullPlayer, vm.player::toggle,
        { queue = true }, { TrackDownloadButton(vm, track) }, modifier)
    if (queue) AdaptiveAlertDialog(onDismissRequest = { queue = false }, title = { Text("播放队列（${state.queueSize}）") },
        text = { LazyColumn(Modifier.heightIn(max = 400.dp)) {
            itemsIndexed(state.queue) { index, item ->
                TrackRow(item, onClick = { vm.player.playIndex(index); queue = false }, trailing = { FavoriteActions(vm, item) })
            }
        } }, confirmButton = { SoftButton(onClick = { queue = false }) { Text("关闭") } },
        dismissButton = { BatchDownloadButton(vm, "播放队列", state.queue) })
}

/** 与真实播放条共用布局，便于验证窄屏及大字体下的操作与点击范围。 */
@Composable
internal fun MiniPlayerContent(
    track: Track, isPlaying: Boolean, progress: Float, onOpen: () -> Unit,
    onToggle: () -> Unit, onQueue: () -> Unit, download: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalWebColors.current
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .clip(shape).background(palette.panel)
        .drawWithContent {
            drawContent()
            drawLine(palette.brandText, Offset(10.dp.toPx(), size.height - 1.dp.toPx()),
                Offset(10.dp.toPx() + (size.width - 20.dp.toPx()) * progress.coerceIn(0f, 1f),
                    size.height - 1.dp.toPx()), 2.dp.toPx())
        }.clickable(onClick = onOpen).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CoverImage(track, Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(track.songName, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.singers, fontSize = 12.sp, color = palette.muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        download()
        SoftIconButton(onClick = onToggle, iconSize = 22.dp) {
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "播放/暂停")
        }
        SoftIconButton(onClick = onQueue, modifier = Modifier.size(40.dp), borderless = true) {
            Icon(Icons.Rounded.QueueMusic, "迷你播放器队列", Modifier.size(20.dp))
        }
    }
}

@Composable
fun FullPlayerScreen(vm: AppViewModel) {
    val state by vm.player.state.collectAsState()
    val lyrics by vm.lyricState.collectAsState()
    val track = state.currentTrack ?: return
    var queue by remember { mutableStateOf(false) }
    val position by produceState(vm.player.currentPositionMs(), track.lyricKey()) {
        while (true) { value = vm.player.currentPositionMs(); delay(250) }
    }
    BackHandler { vm.closeFullPlayer() }
    PlayerContent(state, lyrics, position, spatial = vm.spatialLyrics,
        onSpatial = vm::chooseSpatialLyrics, onClose = vm::closeFullPlayer,
        onPrevious = vm.player::prev, onToggle = vm.player::toggle, onNext = vm.player::next,
        onMode = vm.player::cycleMode, onQueue = { queue = true }, onVolume = vm.player::setVolume,
        onSeek = vm.player::seekTo, onRetry = { vm.player.retryCurrent() }, onRetryLyrics = vm::retryLyrics,
        themeAction = { ThemeButton(vm) }, favorites = { FavoriteActions(vm, track, showManage = true) })
    if (queue) AdaptiveAlertDialog(onDismissRequest = { queue = false }, title = { Text("播放队列（${state.queueSize}）") },
        text = { LazyColumn(Modifier.heightIn(max = 400.dp)) {
            itemsIndexed(state.queue) { index, item ->
                TrackRow(item, onClick = { vm.player.playIndex(index); queue = false }, trailing = { FavoriteActions(vm, item) })
            }
        } }, confirmButton = { SoftButton(onClick = { queue = false }) { Text("关闭") } },
        dismissButton = { BatchDownloadButton(vm, "播放队列", state.queue) })
}

/** 日间封面与歌词并列/上下排布；夜间独占歌词舞台，布局随可用宽高变化。 */
@Composable
internal fun PlayerContent(
    state: PlayerState, lyrics: AppViewModel.LyricState, position: Long, spatial: Boolean,
    onSpatial: (Boolean) -> Unit, onClose: () -> Unit, onPrevious: () -> Unit,
    onToggle: () -> Unit, onNext: () -> Unit, onMode: () -> Unit, onQueue: () -> Unit,
    onVolume: (Float) -> Unit, onSeek: (Long) -> Unit, onRetry: () -> Unit,
    onRetryLyrics: () -> Unit, themeAction: @Composable () -> Unit, favorites: @Composable () -> Unit
) {
    val track = state.currentTrack ?: return
    val palette = LocalWebColors.current
    val dark = palette.dark
    var volumeOpen by remember { mutableStateOf(false) }
    var actionsOpen by remember { mutableStateOf(false) }
    var wake by remember { mutableLongStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(dark, state.isPlaying, wake, volumeOpen, actionsOpen) {
        idle = false
        if (dark && state.isPlaying && !volumeOpen && !actionsOpen) { delay(3000); idle = true }
    }
    val chromeAlpha by animateFloatAsState(if (idle) .1f else 1f, tween(550), label = "控制栏淡出")
    val ambient = coverAmbient(track.coverUrl, dark)
    val background by animateColorAsState(if (dark && spatial) palette.theater else ambient, tween(800), label = "封面环境色")
    val glass = palette.panel.copy(alpha = if (dark) .58f else .93f)
    Box(Modifier.fillMaxSize().testTag("full-player").background(background)
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) { awaitPointerEvent(PointerEventPass.Initial); wake++ }
            }
        }) {
        if (dark && spatial) StarScene(state.isPlaying)
        else Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            if (dark) listOf(palette.theater.copy(alpha = .6f), palette.theater.copy(alpha = .38f), palette.theater.copy(alpha = .86f))
            else listOf(palette.panel.copy(alpha = .55f), Color.Transparent))))
        // 夜间只避让刘海；系统栏临时唤出时不挤压歌词舞台。
        Column(Modifier.fillMaxSize().then(if (dark) Modifier.displayCutoutPadding() else Modifier.safeDrawingPadding())) {
            Row(Modifier.fillMaxWidth().alpha(chromeAlpha).background(glass).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SoftIconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "收起播放器") }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(track.songName, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.text)
                    Text(track.singers, fontSize = 11.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = palette.brandText)
                }
                themeAction()
                if (dark) SoftButton(onClick = { onSpatial(!spatial) }, modifier = Modifier.size(40.dp), selected = spatial) {
                    Text(if (spatial) "3D" else "2D", Modifier.semantics { contentDescription = "切换 3D 歌词" })
                }
                SoftIconButton(onClick = onMode) {
                    Icon(when (state.mode) { "one" -> Icons.Rounded.RepeatOne; "shuffle" -> Icons.Rounded.Shuffle; else -> Icons.Rounded.Repeat },
                        when (state.mode) { "one" -> "单曲循环"; "shuffle" -> "随机播放"; else -> "列表循环" }, Modifier.size(20.dp))
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                if (dark) {
                    LyricsPane(lyrics, position, onSeek, spatial = spatial)
                } else if (availableWidth >= 600.dp || availableWidth > availableHeight * 1.35f) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        CoverCard(track, state.isPlaying, Modifier.weight(.43f), minOf(availableHeight - 60.dp, availableWidth * .36f).coerceAtLeast(80.dp))
                        Box(Modifier.weight(.57f).fillMaxHeight()) { LyricsPane(lyrics, position, onSeek) }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CoverCard(track, state.isPlaying, Modifier.fillMaxWidth(), minOf(240.dp, availableWidth * .60f, availableHeight * .43f))
                        Box(Modifier.weight(1f).fillMaxWidth()) { LyricsPane(lyrics, position, onSeek) }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().alpha(chromeAlpha).background(glass).padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (state.recovering) Text("正在重新获取音源…", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                state.error?.let { error ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(error, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        SoftButton(onClick = onRetry) { Text("重试播放") }
                    }
                }
                ProgressSlider(state, position, onSeek)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(40.dp)) {
                        SoftIconButton(onClick = { actionsOpen = true }) { Icon(Icons.Rounded.QueueMusic, "播放队列和收藏", Modifier.size(20.dp)) }
                        AdaptiveDropdownMenu(actionsOpen, onDismissRequest = { actionsOpen = false }) {
                            DropdownMenuItem(text = { Text("播放队列（${state.queueSize}）") }, onClick = { actionsOpen = false; onQueue() })
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("歌曲操作", Modifier.padding(end = 12.dp)); favorites()
                            }
                            DropdownMenuItem(text = { Text("刷新歌词") }, onClick = { actionsOpen = false; onRetryLyrics() })
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                        SoftIconButton(onClick = onPrevious) { Icon(Icons.Rounded.SkipPrevious, "上一首", Modifier.size(24.dp)) }
                        SoftIconButton(onClick = onToggle, modifier = Modifier.size(48.dp), iconSize = 24.dp) {
                            if (state.recovering) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "播放/暂停", Modifier.size(26.dp))
                        }
                        SoftIconButton(onClick = onNext) { Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(24.dp)) }
                    }
                    Box(Modifier.width(40.dp)) {
                        SoftIconButton(onClick = { volumeOpen = true }) {
                            Icon(if (state.volume > 0f) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff, "音量", Modifier.size(20.dp))
                        }
                        AdaptiveDropdownMenu(volumeOpen, onDismissRequest = { volumeOpen = false }) {
                            Row(Modifier.width(220.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                SoftIconButton(onClick = { onVolume(if (state.volume > 0f) 0f else 1f) }) {
                                    Icon(if (state.volume > 0f) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff, "静音切换")
                                }
                                Slider(state.volume, onValueChange = onVolume, modifier = Modifier.weight(1f).semantics { contentDescription = "音量大小" })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverImage(track: Track, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.MusicNote, null, Modifier.size(32.dp), tint = LocalWebColors.current.muted)
        AsyncImage(track.coverUrl.takeIf { it.isNotBlank() }?.let(Api::absolute), "专辑封面", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun CoverCard(track: Track, playing: Boolean, modifier: Modifier, size: androidx.compose.ui.unit.Dp) {
    val transition = rememberInfiniteTransition(label = "封面呼吸")
    val breath by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "封面光晕")
    Column(modifier.testTag("player-cover"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CoverImage(track, Modifier.size(size).clip(RoundedCornerShape(24.dp)))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (track.sourceLabel.isNotBlank()) Text(track.sourceLabel, Modifier.clip(RoundedCornerShape(20.dp))
                .background(Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 3.dp), fontSize = 11.sp, color = LocalWebColors.current.text)
            QualityBadge(track.qualityLabel.ifBlank { track.ext.uppercase() + if (track.lossless) " 无损" else "" })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressSlider(state: PlayerState, livePos: Long, onSeek: (Long) -> Unit) {
    var dragging by remember(state.currentTrack?.lyricKey()) { mutableLongStateOf(-1L) }
    val duration = state.durationMs.coerceAtLeast(0)
    val pos = (if (dragging >= 0) dragging else livePos).coerceIn(0, duration)
    val palette = LocalWebColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(formatTime(pos), Modifier.widthIn(min = 38.dp), color = palette.secondaryText, fontSize = 11.sp,
            fontFamily = FontFamily.Monospace, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
        Slider(value = if (duration > 0) pos.toFloat() / duration else 0f,
            onValueChange = { dragging = (it * duration).toLong() },
            onValueChangeFinished = { if (dragging >= 0 && duration > 0) onSeek(dragging); dragging = -1 },
            enabled = duration > 0,
            modifier = Modifier.weight(1f).height(40.dp).semantics { contentDescription = "播放进度" },
            // 不绘制圆球，透明占位保留完整的点按和拖动高度。
            thumb = { Spacer(Modifier.size(width = 0.dp, height = 40.dp)) },
            track = { slider ->
                Box(Modifier.fillMaxWidth().height(5.dp).testTag("player-progress-track").clip(RoundedCornerShape(4.dp)).background(palette.border)) {
                    Box(Modifier.fillMaxWidth(slider.value).fillMaxHeight().background(palette.brandText))
                }
            })
        Text(formatTime(duration), Modifier.widthIn(min = 38.dp), color = palette.secondaryText, fontSize = 11.sp,
            fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false)
    }
}

/** 24×24 采样，与 Web 相同的饱和度/中间调权重；失败退回主题本底。 */
@Composable
private fun coverAmbient(url: String, dark: Boolean): Color {
    val palette = LocalWebColors.current
    var hsl by remember(url) { mutableStateOf<FloatArray?>(null) }
    val context = LocalContext.current
    val request = remember(url) { ImageRequest.Builder(context).data(url.takeIf { it.isNotBlank() }?.let(Api::absolute)).size(24, 24).allowHardware(false).build() }
    val painter = rememberAsyncImagePainter(request, onSuccess = { result ->
        val bitmap = (result.result.drawable as? BitmapDrawable)?.bitmap
        hsl = bitmap?.let(::extractAmbient)
    })
    // 读取 painter 状态，让抽色请求与当前封面生命周期一致。
    val loaded = painter.state
    return hsl?.let { sample ->
        val saturation = (sample[1] * .2f).coerceIn(.03f, .12f)
        androidx.compose.ui.graphics.lerp(palette.page,
            Color(ColorUtils.HSLToColor(floatArrayOf(sample[0], saturation, if (dark) .09f else .95f))), .28f)
    } ?: palette.page
}

private fun extractAmbient(bitmap: Bitmap): FloatArray? = runCatching {
    var r = 0f; var g = 0f; var b = 0f; var weight = 0f
    val hsl = FloatArray(3)
    for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
        val pixel = bitmap.getPixel(x, y)
        if (android.graphics.Color.alpha(pixel) < 200) continue
        ColorUtils.colorToHSL(pixel, hsl)
        if (hsl[2] < .12f || hsl[2] > .9f || hsl[1] < .08f) continue
        val w = hsl[1] * (1f - abs(hsl[2] - .5f))
        r += android.graphics.Color.red(pixel) * w; g += android.graphics.Color.green(pixel) * w
        b += android.graphics.Color.blue(pixel) * w; weight += w
    }
    if (weight < .5f) null else FloatArray(3).also { ColorUtils.RGBToHSL((r / weight).toInt(), (g / weight).toInt(), (b / weight).toInt(), it) }
}.getOrNull()

@Composable
private fun StarScene(playing: Boolean) {
    val stars = remember { val random = Random(42); List(65) { Triple(random.nextFloat(), random.nextFloat(), random.nextFloat()) } }
    val transition = rememberInfiniteTransition(label = "夜空")
    val phase by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "星光移动")
    Canvas(Modifier.fillMaxSize()) {
        val drift = if (playing) phase else 0f
        stars.forEach { (x, y, depth) ->
            drawCircle(Color(0xFFC3D4E4).copy(alpha = .15f + depth * .35f), .7f + depth,
                Offset(((x + drift * .03f) % 1f) * size.width, ((y + drift * .02f) % 1f) * size.height))
        }
        if (playing && phase < .12f) {
            val t = phase / .12f
            val end = Offset(size.width * (.3f + t * .5f), size.height * (.15f + t * .18f))
            drawLine(Color(0xFFBECBDD).copy(alpha = (1f - t) * .35f), end - Offset(60f, 30f), end, 1.3f, StrokeCap.Round)
        }
    }
}

internal fun formatTime(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    return "%02d:%02d".format(total / 60, total % 60)
}
