package com.dbas.soundflow.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.*
import com.dbas.soundflow.data.favoriteKey
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.NetworkErrors
import com.dbas.soundflow.data.Track
import com.dbas.soundflow.data.AppJson
import kotlinx.serialization.encodeToString
import android.os.Bundle
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 播放器状态快照（供 Compose 订阅） */
data class PlayerState(
    val isPlaying: Boolean = false,
    val currentTrack: Track? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queueSize: Int = 0,
    val queue: List<Track> = emptyList(),
    val mode: String = "loop",
    val volume: Float = 1f,
    val error: String? = null,
    val recovering: Boolean = false
)

/**
 * MediaController 封装：异步连接会话（严禁主线程阻塞等待），
 * 连接前的播放请求会缓存，连接建立后自动执行。
 */
class PlayerController(context: Context) {

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private val preferences = context.getSharedPreferences("soundflow_player", 0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recovery: Job? = null
    private var autoplayRetry: Job? = null
    private var queueVersion = 0
    private var attemptedKey = ""
    private var released = false
    private var controller: MediaController? = null
    private var pendingQueue: Pair<List<Track>, Int>? = null
    /** 当前队列副本：MediaItem.tag 跨会话边界会被丢弃，改用索引回查 */
    private var queue: List<Track> = emptyList()

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                if (released) { c.release(); return@addListener }
                controller = c
                setMode(preferences.getString("mode", "loop") ?: "loop")
                setVolume(preferences.getFloat("volume", 1f))
                c.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.value = _state.value.copy(isPlaying = isPlaying)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        recovery?.cancel()
                        if (queue.getOrNull(c.currentMediaItemIndex)?.favoriteKey() != _state.value.currentTrack?.favoriteKey()) attemptedKey = ""
                        _state.value = _state.value.copy(
                            currentTrack = queue.getOrNull(c.currentMediaItemIndex),
                            positionMs = 0L, error = null, recovering = false,
                            durationMs = c.duration.coerceAtLeast(0L)
                        )
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        retryCurrent(automatic = true)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        _state.value = _state.value.copy(
                            durationMs = c.duration.coerceAtLeast(0L)
                        )
                    }
                })
                // MediaMetadata.extras 跨会话保留，应用重新打开时恢复后台播放队列。
                queue = (0 until c.mediaItemCount).mapNotNull { index ->
                    c.getMediaItemAt(index).mediaMetadata.extras?.getString("soundflow_track")?.let { raw ->
                        runCatching { AppJson.decodeFromString<Track>(raw) }.getOrNull()
                    }
                }
                _state.value = _state.value.copy(queueSize = c.mediaItemCount, queue = queue,
                    currentTrack = queue.getOrNull(c.currentMediaItemIndex), isPlaying = c.isPlaying,
                    durationMs = c.duration.coerceAtLeast(0))
                // 执行连接前缓存的播放请求
                pendingQueue?.let { (tracks, index) ->
                    playQueue(tracks, index)
                    pendingQueue = null
                }
            } catch (_: Exception) {
            }
        }, MoreExecutors.directExecutor())
    }

    /** 播放列表中的某首：整表入队，天然支持下一首/上一首 */
    fun playQueue(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val c = controller
        if (c == null) {
            pendingQueue = tracks to startIndex
            return
        }
        autoplayRetry?.cancel()
        recovery?.cancel()
        queueVersion++
        attemptedKey = ""
        val selectedIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val items = tracks.map { it.toMediaItem() }
        queue = tracks
        c.setMediaItems(items, selectedIndex, 0L)
        c.prepare()
        c.play()
        val version = queueVersion
        autoplayRetry = scope.launch {
            repeat(6) {
                delay(1_000)
                if (queueVersion != version || controller !== c || c.currentMediaItemIndex != selectedIndex || !c.playWhenReady) return@launch
                if (c.isPlaying) return@launch
                c.play()
            }
        }
        _state.value = _state.value.copy(queueSize = items.size, queue = tracks, error = null, recovering = false)
    }

    fun toggle() {
        val c = controller ?: return
        if (_state.value.recovering) { autoplayRetry?.cancel(); recovery?.cancel(); c.pause(); _state.value = _state.value.copy(recovering = false); return }
        if (c.isPlaying) { autoplayRetry?.cancel(); c.pause() } else c.play()
    }

    fun next() { recovery?.cancel(); controller?.seekToNextMediaItem() }
    fun prev() { recovery?.cancel(); controller?.seekToPreviousMediaItem() }
    fun playIndex(index: Int) { if (index in queue.indices) { recovery?.cancel(); controller?.seekToDefaultPosition(index); controller?.play() } }

    fun cycleMode() = setMode(when (_state.value.mode) { "loop" -> "one"; "one" -> "shuffle"; else -> "loop" })
    fun setMode(mode: String) {
        val valid = mode.takeIf { it in listOf("loop", "one", "shuffle") } ?: "loop"
        controller?.repeatMode = if (valid == "one") Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
        controller?.shuffleModeEnabled = valid == "shuffle"
        _state.value = _state.value.copy(mode = valid)
        preferences.edit().putString("mode", valid).apply()
    }
    fun setVolume(volume: Float) {
        val value = volume.coerceIn(0f, 1f)
        controller?.volume = value
        _state.value = _state.value.copy(volume = value)
        preferences.edit().putFloat("volume", value).apply()
    }

    fun retryCurrent(automatic: Boolean = false) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        val track = queue.getOrNull(index) ?: return
        val key = track.favoriteKey()
        if (automatic && attemptedKey == key) {
            advanceAfterFailure(c, index, "当前音源连续失败，已切换下一首")
            return
        }
        recovery?.cancel()
        attemptedKey = key
        val version = queueVersion
        val position = c.currentPosition.coerceAtLeast(0)
        val resume = c.playWhenReady
        _state.value = _state.value.copy(error = null, recovering = true)
        recovery = scope.launch {
            try {
                val resolved = Api.resolve(track)
                if (queueVersion != version || c.currentMediaItemIndex != index) return@launch
                queue = queue.toMutableList().also { it[index] = resolved }
                c.replaceMediaItem(index, resolved.toMediaItem())
                c.seekTo(index, position)
                c.prepare()
                if (resume) c.play()
                _state.value = _state.value.copy(currentTrack = resolved, queue = queue, recovering = false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (automatic) {
                    advanceAfterFailure(c, index, "音源恢复失败，已切换下一首")
                } else {
                    _state.value = _state.value.copy(
                        error = NetworkErrors.message(e, "音源恢复失败，请重试"),
                        recovering = false
                    )
                }
            }
        }
    }

    /**
     * 直链超时或恢复失败时继续播放队列，避免 Media3 停在 Source error。
     * 车机连续播放时某个平台的临时直链失效很常见，下一首通常仍可正常解析。
     */
    private fun advanceAfterFailure(c: MediaController, failedIndex: Int, message: String) {
        if (queue.size <= 1 || c.mediaItemCount <= 1) {
            _state.value = _state.value.copy(error = "当前歌曲暂时无法播放，请稍后重试", recovering = false)
            return
        }
        val next = if (failedIndex + 1 < c.mediaItemCount) failedIndex + 1 else 0
        recovery?.cancel()
        autoplayRetry?.cancel()
        attemptedKey = ""
        c.seekToDefaultPosition(next)
        c.prepare()
        c.play()
        _state.value = _state.value.copy(
            currentTrack = queue.getOrNull(next),
            positionMs = 0L,
            durationMs = 0L,
            error = message,
            recovering = true
        )
    }

    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs)

    /** 实时进度（UI 轮询用） */
    fun currentPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun release() {
        released = true
        autoplayRetry?.cancel()
        scope.cancel()
        controller?.let { runCatching { it.release() } }
        controller = null
    }

    private fun Track.toMediaItem(): MediaItem {
        val stableId = listOf(source, identifier, songName, singers).joinToString("|")
            .ifBlank { streamUrl }
        val meta = MediaMetadata.Builder()
            .setExtras(Bundle().apply {
                putString("soundflow_track", AppJson.encodeToString(this@toMediaItem))
                putLong("soundflow_duration_ms", parseDurationMs(duration))
            })
            .setTitle(songName)
            .setArtist(singers)
            .setAlbumTitle(album.ifEmpty { sourceLabel })
            .setArtworkUri(android.net.Uri.parse(Api.absolute(coverUrl)))
            .build()
        return MediaItem.Builder()
            .setMediaId(stableId)
            .setUri(Api.absolute(streamUrl))
            .setMediaMetadata(meta)
            .setTag(this)
            .build()
    }

    private fun parseDurationMs(value: String): Long {
        if (value.isBlank()) return 0L
        return runCatching {
            val parts = value.split(":").map { it.toDouble() }
            val seconds = when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> value.toDouble()
            }
            (seconds * 1000).toLong().coerceAtLeast(0L)
        }.getOrDefault(0L)
    }
}
