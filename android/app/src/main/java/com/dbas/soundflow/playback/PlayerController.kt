package com.dbas.soundflow.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.dbas.soundflow.data.Api
import com.dbas.soundflow.data.Track
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 播放器状态快照（供 Compose 订阅） */
data class PlayerState(
    val isPlaying: Boolean = false,
    val currentTrack: Track? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queueSize: Int = 0
)

/**
 * MediaController 封装：异步连接会话（严禁主线程阻塞等待），
 * 连接前的播放请求会缓存，连接建立后自动执行。
 */
class PlayerController(context: Context) {

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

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
                controller = c
                c.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.value = _state.value.copy(isPlaying = isPlaying)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        _state.value = _state.value.copy(
                            currentTrack = queue.getOrNull(c.currentMediaItemIndex),
                            positionMs = 0L,
                            durationMs = c.duration.coerceAtLeast(0L)
                        )
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        _state.value = _state.value.copy(
                            durationMs = c.duration.coerceAtLeast(0L)
                        )
                    }
                })
                _state.value = _state.value.copy(queueSize = c.mediaItemCount)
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
        val items = tracks.map { it.toMediaItem() }
        queue = tracks
        c.setMediaItems(items, startIndex.coerceIn(0, items.size - 1), 0L)
        c.prepare()
        c.play()
        _state.value = _state.value.copy(queueSize = items.size)
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() = controller?.seekToNextMediaItem()
    fun prev() = controller?.seekToPreviousMediaItem()

    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs)

    /** 实时进度（UI 轮询用） */
    fun currentPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun release() {
        controller?.let { runCatching { it.release() } }
        controller = null
    }

    private fun Track.toMediaItem(): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(songName)
            .setArtist(singers)
            .setAlbumTitle(album.ifEmpty { sourceLabel })
            .setArtworkUri(android.net.Uri.parse(Api.absolute(coverUrl)))
            .build()
        return MediaItem.Builder()
            .setUri(Api.absolute(streamUrl))
            .setMediaMetadata(meta)
            .setTag(this)
            .build()
    }
}
