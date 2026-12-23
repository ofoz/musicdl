package com.dbas.soundflow.playback

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.dbas.soundflow.car.CarPlaybackBridge
import com.dbas.soundflow.car.MediaCenterBridge

/**
 * 后台播放服务：ExoPlayer + MediaSession。
 * 系统通知栏的播放控制（播放/暂停/上一首/下一首）由 Media3 自动生成。
 */
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            // 系统通知与蓝牙的“上一曲”始终切换曲目，播放超过三秒也不回到本曲开头。
            .setMaxSeekToPreviousPositionMs(Long.MAX_VALUE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        CarPlaybackBridge.attach(player)
        MediaCenterBridge.init(this)
        MediaCenterBridge.updateFromPlayer(player)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                MediaCenterBridge.updateFromPlayer(player)
            }
        })
        mediaSession = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    // 同时约束通知栏、锁屏、蓝牙及 App 控制器，避免系统选择按秒跳转按钮。
                    // 保留按曲切换及进度条拖动，由 Media3 根据实际队列决定按钮是否可用。
                    val commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SEEK_BACK)
                        .remove(Player.COMMAND_SEEK_FORWARD)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailablePlayerCommands(commands)
                        .build()
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            CarPlaybackBridge.detach(player as ExoPlayer)
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
