package com.dbas.soundflow.playback

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 直接验证生产播放服务和系统媒体会话；静音音频在缓存中生成，不读写用户歌单。 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class MediaControlsDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun awaitState(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            var matched = false
            onMain { matched = condition() }
            if (matched) return
            Thread.sleep(100)
        }
        fail(message)
    }

    private fun silentAudio(): File {
        val samples = 8000 * 30
        val buffer = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + samples * 2)
        buffer.put("WAVEfmt ".toByteArray()).putInt(16)
        buffer.putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
        buffer.put("data".toByteArray()).putInt(samples * 2)
        return File(context.cacheDir, "media-controls-test.wav").apply { writeBytes(buffer.array()) }
    }

    @Test fun systemButtonsSwitchTracksAndKeepScrubbingWithoutTimeSkipActions() {
        val audio = silentAudio()
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token)
            .setApplicationLooper(Looper.getMainLooper())
            .buildAsync()
        var controller: MediaController? = null
        try {
            // 等待在测试线程进行，不能阻塞播放器主线程。
            val player = future.get(15, TimeUnit.SECONDS)
            controller = player
            val items = (1..3).map { index ->
                MediaItem.Builder()
                    .setMediaId("media-control-$index")
                    .setUri(Uri.fromFile(audio))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle("切歌验证 $index").build())
                    .build()
            }
            onMain {
                player.setMediaItems(items, 1, 0L)
                player.prepare()
                player.play()
            }
            awaitState("测试音频未开始播放") { player.isPlaying }
            onMain {
                assertFalse(player.availableCommands.contains(Player.COMMAND_SEEK_BACK))
                assertFalse(player.availableCommands.contains(Player.COMMAND_SEEK_FORWARD))
                assertTrue(player.availableCommands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                assertTrue(player.availableCommands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
                assertTrue(player.availableCommands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
            }

            // 读取本应用通知携带的系统会话令牌，无需枚举其他应用的媒体会话权限。
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            var systemToken: MediaSession.Token? = null
            awaitState("媒体通知未提供系统会话令牌") {
                systemToken = manager.activeNotifications.firstNotNullOfOrNull {
                    it.notification.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                }
                systemToken != null
            }
            val system = android.media.session.MediaController(context, systemToken!!)
            val actions = system.playbackState!!.actions
            assertEquals(0L, actions and PlaybackState.ACTION_FAST_FORWARD)
            assertEquals(0L, actions and PlaybackState.ACTION_REWIND)
            assertTrue(actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
            assertTrue(actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
            assertTrue(actions and PlaybackState.ACTION_SEEK_TO != 0L)

            // 可选短暂停留，供 adb 截图核对通知栏/锁屏；默认自动化不等待。
            val inspectionMs = InstrumentationRegistry.getArguments().getString("inspectionMs")
                ?.toLongOrNull()?.coerceIn(0L, 30000L) ?: 0L
            if (inspectionMs > 0) Thread.sleep(inspectionMs)

            // 通过与锁屏相同的 Android 系统控制器发送指令，而非直接调用 App 按钮。
            system.transportControls.skipToNext()
            awaitState("系统下一曲没有切换队列") { player.currentMediaItemIndex == 2 }
            system.transportControls.seekTo(5000L)
            awaitState("系统进度条拖动失效") { player.currentPosition in 5000L..10000L }
            system.transportControls.skipToPrevious()
            awaitState("播放数秒后系统上一曲没有切换队列") { player.currentMediaItemIndex == 1 }
            system.transportControls.pause()
            awaitState("系统暂停失效") { !player.playWhenReady }
        } finally {
            onMain {
                controller?.let { it.stop(); it.clearMediaItems() }
                MediaController.releaseFuture(future)
            }
            context.stopService(Intent(context, PlaybackService::class.java))
            audio.delete()
        }
    }
}
