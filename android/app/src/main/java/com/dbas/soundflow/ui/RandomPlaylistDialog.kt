package com.dbas.soundflow.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.Api
import kotlinx.coroutines.delay
import kotlin.math.abs

/** 封面展开、聚拢洗牌、翻牌揭晓；离开弹窗即取消动画、音效和未开始的播放。 */
@Composable
fun RandomPlaylistDialog(vm: AppViewModel) {
    val state = vm.draw
    val audio = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { audio?.release() } }
    LaunchedEffect(state.phase, vm.drawSound) {
        if (!vm.drawSound) { audio?.stopTone(); return@LaunchedEffect }
        when (state.phase) {
            "shuffle" -> repeat(12) { audio?.startTone(ToneGenerator.TONE_PROP_BEEP, 65); delay(220) }
            "reveal" -> { audio?.startTone(ToneGenerator.TONE_PROP_ACK, 350) }
            else -> audio?.stopTone()
        }
    }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.phase) {
        if (state.phase == "shuffle") repeat(12) { tick = it; delay(220) }
    }
    AdaptiveDialog(onDismissRequest = vm::closeDraw, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(16.dp).testTag("random-playlist-dialog"), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (state.phase == "choose") "这一次，想去哪里？" else "把下一首，交给一点运气", style = MaterialTheme.typography.titleLarge)
                if (state.phase == "choose") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SoftButton(onClick = { vm.selectDrawSource(false) }, modifier = Modifier.weight(1f).height(76.dp), selected = !state.network) { Text("我的歌单") }
                        SoftButton(onClick = { vm.selectDrawSource(true) }, modifier = Modifier.weight(1f).height(76.dp), selected = state.network) { Text("网络歌单") }
                    }
                    Text("默认抽取我的歌单；没有可播放的歌单时，自动使用网络歌单。", style = MaterialTheme.typography.bodySmall)
                } else if (state.deck.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().height(310.dp), contentAlignment = Alignment.Center) {
                        val cardWidth = (maxWidth - 24.dp) / 4
                        state.deck.forEachIndexed { index, playlist ->
                            val winner = playlist === state.winner
                            val revealed = state.phase == "reveal"
                            val stacked = state.phase == "shuffle" && tick % 3 != 0
                            val x by animateDpAsState(
                                if (revealed || stacked) 0.dp else (cardWidth + 6.dp) * ((index % 4) - 1.5f), tween(240), label = "封面横移")
                            val y by animateDpAsState(
                                if (revealed || stacked) 0.dp else 92.dp * ((index / 4) - 1f), tween(240), label = "封面纵移")
                            val scale by animateFloatAsState(if (revealed && winner) 2.0f else 1f, tween(550), label = "抽中放大")
                            val flip by animateFloatAsState(if (revealed && winner) 360f else if (stacked) 180f else 0f, tween(600), label = "卡牌翻转")
                            val angle by animateFloatAsState(if (stacked) ((index + tick) % 7 - 3) * 5f else 0f, tween(240), label = "洗牌旋转")
                            Column(Modifier.offset(x, y).width(cardWidth).graphicsLayer {
                                rotationZ = angle; rotationY = flip; scaleX = scale; scaleY = scale
                                alpha = if (revealed && !winner) 0f else 1f
                                cameraDistance = 12 * density
                            }.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface)
                                .border(if (winner && revealed) 2.dp else 1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                .padding(3.dp)) {
                                Box(Modifier.fillMaxWidth().height(58.dp).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
                                    Text("♫", style = MaterialTheme.typography.headlineMedium)
                                    if (abs(flip % 360) < 90 || abs(flip % 360) > 270) {
                                        val cover = playlist.coverUrl.ifBlank { playlist.tracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty() }
                                        if (cover.isNotBlank()) AsyncImage(Api.absolute(cover), playlist.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    }
                                }
                                Text(playlist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (state.phase == "loading") CircularProgressIndicator(Modifier.size(26.dp))
                if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoftButton(onClick = vm::toggleDrawSound) { Text(if (vm.drawSound) "音效：开" else "音效：关") }
                    Spacer(Modifier.weight(1f))
                    SoftButton(onClick = vm::closeDraw) { Text("关闭") }
                    if (state.phase in listOf("choose", "error")) SoftButton(onClick = vm::startDraw) { Text(if (state.phase == "error") "重新抽取" else "开始抽取") }
                }
                if (state.phase == "error") SoftButton(onClick = { vm.selectDrawSource(state.network) }) { Text("重新选择来源") }
            }
        }
    }
}
