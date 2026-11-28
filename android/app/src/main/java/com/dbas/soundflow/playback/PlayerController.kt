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
 * 进程内 MediaController 封装：持有会话连接，向 UI 暴露状态流与控制方法。
 */
class PlayerController(context: Context) {

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    val controller: MediaController

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controller = future.get()

        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.value = _state.value.copy(isPlaying = isPlaying)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                _state.value = _state.value.copy(
                    currentTrack = mediaItem?.localConfiguration?.tag as? Track,
                    positionMs = 0L,
                    durationMs = controller.duration.coerceAtLeast(0L)
                )
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.value = _state.value.copy(
                    durationMs = controller.duration.coerceAtLeast(0L)
                )
            }
        })
        _state.value = _state.value.copy(queueSize = controller.mediaItemCount)
    }

    /** 播放列表中的某首：整表入队，天然支持下一首/上一首 */
    fun playQueue(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val items = tracks.map { it.toMediaItem() }
        controller.setMediaItems(items, startIndex.coerceIn(0, items.size - 1), 0L)
        controller.prepare()
        controller.play()
        _state.value = _state.value.copy(queueSize = items.size)
    }

    fun toggle() {
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    fun next() = controller.seekToNextMediaItem()
    fun prev() = controller.seekToPreviousMediaItem()

    fun seekTo(positionMs: Long) = controller.seekTo(positionMs)

    /** 实时进度（UI 轮询用） */
    fun currentPositionMs(): Long = controller.currentPosition.coerceAtLeast(0L)

    fun release() {
        runCatching { controller.release() }
    }

    private fun Track.toMediaItem(): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(songName)
            .setArtist(singers)
            .setAlbumTitle(album.ifEmpty { sourceLabel })
            .setArtworkUri(Api.absolute(coverUrl).let { android.net.Uri.parse(it) })
            .build()
        return MediaItem.Builder()
            .setUri(Api.absolute(streamUrl))
            .setMediaMetadata(meta)
            .setTag(this)
            .build()
    }
}
