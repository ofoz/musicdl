package com.dbas.soundflow.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.RectangleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.Playlist
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** 卡牌平铺逐张翻开并合上，最后揭晓中奖歌单；离开弹窗即取消动画、音效和未开始的播放。 */
@Composable
fun RandomPlaylistDialog(vm: AppViewModel) {
    val state = vm.draw
    val audio = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { audio?.release() } }
    LaunchedEffect(state.phase, vm.drawSound) {
        if (!vm.drawSound) { audio?.stopTone(); return@LaunchedEffect }
        when (state.phase) {
            "shuffle" -> repeat(PlaylistDraw.SHUFFLE_TICKS) { audio?.startTone(ToneGenerator.TONE_PROP_BEEP, 65); delay(PlaylistDraw.SHUFFLE_INTERVAL_MS) }
            "reveal" -> { audio?.startTone(ToneGenerator.TONE_PROP_ACK, 350) }
            else -> audio?.stopTone()
        }
    }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.phase) {
        if (state.phase == "shuffle") repeat(PlaylistDraw.SHUFFLE_TICKS) { tick = it; delay(PlaylistDraw.SHUFFLE_INTERVAL_MS) }
    }
    AdaptiveDialog(onDismissRequest = vm::closeDraw,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(LocalWebColors.current.page)) {
            RandomPlaylistPanel(state, vm.drawSound, tick, vm::selectDrawSource,
                vm::toggleDrawSound, vm::closeDraw, vm::startDraw,
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), fullscreen = true,
                onDownload = if (vm.allowDownloads) { playlist: Playlist -> vm.closeDraw(); vm.requestPlaylistDownload(playlist) } else null)
        }
    }
}

/** 中间内容可滚动，关闭、音效和底部操作不随内容滚走。 */
@Composable
internal fun RandomPlaylistPanel(
    state: AppViewModel.DrawState, soundEnabled: Boolean, tick: Int = 0,
    onSource: (Boolean) -> Unit, onSound: () -> Unit, onClose: () -> Unit, onStart: () -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    onDownload: ((Playlist) -> Unit)? = null
) {
    val palette = LocalWebColors.current
    val choosing = state.phase == "choose"
    Surface(modifier.then(if (fullscreen) Modifier.fillMaxSize() else Modifier.widthIn(max = 460.dp).fillMaxWidth())
        .testTag("random-playlist-dialog"),
        shape = if (fullscreen) RectangleShape else RoundedCornerShape(22.dp),
        color = if (fullscreen) palette.page else palette.panel) {
        Box(if (fullscreen) Modifier.fillMaxSize() else Modifier, contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()
                .then(if (fullscreen) Modifier.fillMaxHeight() else Modifier)
                .padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Casino, null, Modifier.size(18.dp), tint = palette.brandText)
                    Spacer(Modifier.width(8.dp))
                    Text("随机歌单", color = palette.brandText, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.weight(1f))
                    SoftIconButton(onClose, borderless = true) {
                        Icon(Icons.Rounded.Close, "关闭随机歌单", Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f, fill = fullscreen).verticalScroll(rememberScrollState())
                    .testTag("random-playlist-body")) {
                    Spacer(Modifier.height(10.dp))
                    Text(if (choosing) "下一首，交给一点运气" else "把下一首，交给一点运气",
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 32.sp,
                            fontWeight = FontWeight.Medium), color = palette.text)
                    if (choosing) {
                        Spacer(Modifier.height(6.dp))
                        Text("选一个来源，抽一张歌单", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                        RecordSleeves(Modifier.fillMaxWidth().height(156.dp))
                        Text("歌单来源", style = MaterialTheme.typography.labelMedium, color = palette.muted)
                        Spacer(Modifier.height(8.dp))
                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            DrawSourceCard(false, !state.network, onSource)
                            DrawSourceCard(true, state.network, onSource)
                        }
                        Row(Modifier.padding(top = 8.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Info, null, Modifier.padding(top = 2.dp).size(14.dp), tint = palette.muted)
                            Text("我的歌单为空时，自动使用网络歌单", style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                color = palette.muted)
                        }
                    } else if (state.deck.isNotEmpty()) {
                        val screenHeight = LocalConfiguration.current.screenHeightDp.dp
                        val drawAreaHeight = if (fullscreen) (screenHeight - 340.dp).coerceIn(280.dp, 560.dp) else 310.dp
                        BoxWithConstraints(Modifier.fillMaxWidth().height(drawAreaHeight), contentAlignment = Alignment.Center) {
                            val columns = (maxWidth / 92.dp).toInt().coerceIn(4, 6)
                            val cardHeight = 80.dp
                            val horizontalGap = 6.dp
                            val rowCapacity = ((maxHeight + 8.dp) / (cardHeight + 8.dp)).toInt().coerceIn(3, 6)
                            val visibleDeck = state.deck.take(columns * rowCapacity)
                            val rows = ((visibleDeck.size + columns - 1) / columns).coerceAtLeast(1)
                            val verticalGap = ((maxHeight - cardHeight * rows.toFloat()) / (rows + 1).toFloat()).coerceIn(8.dp, 24.dp)
                            val cardWidth = (maxWidth - horizontalGap * (columns - 1)) / columns
                            val flipOrder = remember(visibleDeck) { visibleDeck.indices.shuffled() }
                            val activeFlipIndex = flipOrder.getOrNull((tick / 2) % flipOrder.size.coerceAtLeast(1)) ?: -1
                            visibleDeck.forEachIndexed { index, playlist ->
                                val winner = playlist === state.winner
                                val revealed = state.phase == "reveal"
                                val opening = state.phase == "shuffle" && tick % 2 == 0 && index == activeFlipIndex
                                val x by animateDpAsState(
                                    if (revealed) 0.dp else (cardWidth + horizontalGap) * ((index % columns) - (columns - 1) / 2f),
                                    tween(PlaylistDraw.SHUFFLE_INTERVAL_MS.toInt()), label = "封面横移")
                                val y by animateDpAsState(
                                    if (revealed) 0.dp else (cardHeight + verticalGap) * ((index / columns) - (rows - 1) / 2f),
                                    tween(PlaylistDraw.SHUFFLE_INTERVAL_MS.toInt()), label = "封面纵移")
                                val scale by animateFloatAsState(if (revealed && winner) 2.15f else 1f, tween(PlaylistDraw.REVEAL_DURATION_MS.toInt(), easing = FastOutSlowInEasing), label = "抽中放大")
                                val flipAngle by animateFloatAsState(if (opening || (revealed && winner)) 180f else 0f,
                                    tween(240, easing = FastOutSlowInEasing), label = "卡牌翻开")
                                val showCover = flipAngle >= 90f
                                val flipScale = abs(cos(flipAngle * (PI.toFloat() / 180f))).coerceAtLeast(0.05f)
                                Box(Modifier.offset(x, y).width(cardWidth).height(cardHeight).graphicsLayer {
                                    scaleX = scale * flipScale; scaleY = scale
                                    alpha = if (revealed && !winner) 0f else 1f
                                }.then(if (onDownload != null && (!revealed || winner)) Modifier.clickable { onDownload(playlist) } else Modifier)
                                    .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface)) {
                                    Column(Modifier.fillMaxSize().padding(3.dp)) {
                                        Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
                                            Text("♫", style = MaterialTheme.typography.headlineMedium)
                                            val cover = playlist.coverUrl.ifBlank { playlist.tracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty() }
                                            if (cover.isNotBlank()) AsyncImage(Api.absolute(cover), playlist.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                        }
                                        Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                                    }
                                    if (!showCover) DrawCardBack(index, Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                    if (onDownload != null && state.deck.isNotEmpty()) Text("轻点封面可下载这张歌单",
                        style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    if (state.phase == "loading") {
                        Spacer(Modifier.height(16.dp))
                        CircularProgressIndicator(Modifier.size(26.dp))
                    }
                    if (state.message.isNotBlank()) Text(state.message,
                        Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    if (state.phase == "error") SoftButton(onClick = { onSource(state.network) }) { Text("重新选择来源") }
                }
                HorizontalDivider(color = palette.border.copy(alpha = .28f), thickness = .5.dp)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VolumeUp, null, Modifier.size(18.dp), tint = palette.muted)
                    Spacer(Modifier.width(8.dp))
                    Text("抽取音效", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    Spacer(Modifier.weight(1f))
                    Switch(soundEnabled, { onSound() }, Modifier.testTag("draw-sound")
                        .semantics { contentDescription = "抽取音效" }, colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.brandText, checkedTrackColor = palette.actionSelected,
                            checkedBorderColor = Color.Transparent, uncheckedThumbColor = palette.muted,
                            uncheckedTrackColor = palette.input, uncheckedBorderColor = Color.Transparent))
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SoftButton(onClose, Modifier.weight(1f), visualHeight = 40.dp,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(if (choosing) "取消" else "关闭")
                    }
                    if (state.phase in listOf("choose", "error")) {
                        SoftButton(onStart, Modifier.weight(2.15f).testTag("draw-start"), visualHeight = 40.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                            Icon(Icons.Rounded.Casino, null, Modifier.size(16.dp))
                            Text(if (state.phase == "error") "重新抽取" else "开始抽取")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawCardBack(index: Int, modifier: Modifier = Modifier) {
    val palette = LocalWebColors.current
    Box(modifier.background(
        Brush.linearGradient(
            listOf(BrandDark, Brand, BrandDark),
        )
    ), contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)))
        Text(if (index % 2 == 0) "♫" else "♪", color = Color.White,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
    }
}

@Composable
private fun DrawSourceCard(network: Boolean, selected: Boolean, onSource: (Boolean) -> Unit) {
    val palette = LocalWebColors.current
    SoftButton(onClick = { onSource(network) }, selected = selected,
        modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp)
            .testTag(if (network) "draw-source-network" else "draw-source-local")
            .semantics { role = Role.RadioButton },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(palette.elevated), Alignment.Center) {
            Icon(if (network) Icons.Rounded.Language else Icons.Rounded.LibraryMusic, null,
                Modifier.size(20.dp), tint = palette.brandText)
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (network) "网络歌单" else "我的歌单", style = MaterialTheme.typography.titleSmall,
                color = palette.text)
            Text(if (network) "发现平台精选歌单" else "从已收藏的歌单里抽取",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp), color = palette.muted)
        }
        RadioButton(selected, onClick = null, modifier = Modifier.size(22.dp),
            colors = RadioButtonDefaults.colors(selectedColor = palette.brandText, unselectedColor = palette.border))
    }
}

/** 纯 Compose 唱片装饰，跟随共用色板；不依赖远端封面或位图资源。 */
@Composable
private fun RecordSleeves(modifier: Modifier = Modifier) {
    val palette = LocalWebColors.current
    Box(modifier, contentAlignment = Alignment.Center) {
        for (index in 0..2) {
            val front = index == 2
            val shape = RoundedCornerShape(9.dp)
            val colors = when (index) {
                0 -> listOf(palette.elevated, palette.elevated)
                1 -> listOf(palette.input, palette.input)
                else -> listOf(palette.actionSelected, palette.panel)
            }
            Column(Modifier.offset(x = when (index) { 0 -> (-52).dp; 1 -> 52.dp; else -> 0.dp },
                y = if (front) (-3).dp else 8.dp)
                .size(if (front) 111.dp else 98.dp, if (front) 124.dp else 111.dp)
                .graphicsLayer { rotationZ = when (index) { 0 -> -14f; 1 -> 14f; else -> -3f } }
                .clip(shape).background(Brush.linearGradient(colors)).padding(10.dp)) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    val radius = size.minDimension / 2f - 1.dp.toPx()
                    drawCircle(palette.brandText.copy(alpha = .45f), radius, style = Stroke(1.dp.toPx()))
                    for (ring in 1..6) drawCircle(palette.brandText.copy(alpha = .12f), radius * ring / 7f,
                        style = Stroke(1.dp.toPx()))
                    drawCircle(palette.brandText.copy(alpha = .75f), radius * .25f)
                    drawCircle(colors.last(), 1.5.dp.toPx())
                }
                if (front) Box(Modifier.padding(top = 8.dp).size(30.dp, 2.dp)
                    .background(palette.brandText.copy(alpha = .35f)))
            }
        }
    }
}
