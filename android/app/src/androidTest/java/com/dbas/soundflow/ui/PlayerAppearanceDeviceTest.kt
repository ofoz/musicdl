package com.dbas.soundflow.ui

import android.graphics.Bitmap
import android.os.Build
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*
import com.dbas.soundflow.playback.PlayerState
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 用确定的曲目与歌词核对真实播放器布局、控制回调和系统栏，独立于网络音源。 */
class PlayerAppearanceDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val track = Track(songName = "沿着晚风，听见下一站的风景", singers = "SoundFlow · 音乐奇遇", sourceLabel = "网易云音乐", ext = "flac", lossless = true)
    private val lyrics = AppViewModel.LyricState(document = Lyrics(listOf(
        LyricLine(0, "风从远方来"), LyricLine(10000, "把今天写成一首歌"),
        LyricLine(20000, "沿着晚风，听见下一站的风景"), LyricLine(30000, "等一束星光落在身旁"),
        LyricLine(40000, "让熟悉的旋律慢慢响起"), LyricLine(50000, "下一首，再出发")
    ), timed = true))
    private var next = 0
    private var previous = 0
    private var toggled = 0
    private var seek = -1L
    private var spatial by mutableStateOf(true)
    private var playerState by mutableStateOf(PlayerState(currentTrack = track, durationMs = 180000, queueSize = 6))

    @Composable private fun Player(onClose: () -> Unit = {}, theme: @Composable () -> Unit = {},
                                   lyricState: AppViewModel.LyricState = lyrics) {
        PlayerContent(playerState, lyricState, 25000, spatial, { spatial = it }, onClose,
            { previous++ }, { toggled++ }, { next++ }, {}, {}, {}, { seek = it }, {}, {}, theme, { Text("收藏") })
    }
    private fun screenshot(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val image = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        val folder = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun compactPlayerMatchesWebDayAndNightWithoutClippingControls() {
        var dark by mutableStateOf(false)
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light", fullscreen = true) {
            Box(Modifier.width(320.dp).fillMaxHeight().testTag("screen")) {
                Player(theme = { SoftIconButton(onClick = { dark = !dark }, modifier = Modifier.size(40.dp), borderless = true) { Icon(Icons.Rounded.LightMode, "测试切换主题") } })
            }
        } }
        compose.onNodeWithTag("player-cover").assertIsDisplayed()
        compose.onNodeWithTag("player-lyrics").assertIsDisplayed()
        listOf("上一首", "播放/暂停", "下一首", "音量", "收起播放器", "列表循环").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        val left = compose.onNodeWithContentDescription("上一首").fetchSemanticsNode().boundsInRoot
        val center = compose.onNodeWithContentDescription("播放/暂停").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithContentDescription("下一首").fetchSemanticsNode().boundsInRoot
        assertTrue("播放按钮居中", kotlin.math.abs(center.center.x - (left.center.x + right.center.x) / 2) < 2)
        compose.onNodeWithContentDescription("下一首").performClick()
        compose.onNodeWithContentDescription("上一首").performClick()
        compose.onNodeWithContentDescription("播放/暂停").performClick()
        assertEquals(1, next); assertEquals(1, previous); assertEquals(1, toggled)
        val lyricArea = compose.onNodeWithTag("player-lyrics").fetchSemanticsNode().boundsInRoot
        val activeLine = compose.onNode(isSelected() and hasText(track.songName)).fetchSemanticsNode().boundsInRoot
        assertTrue("当前歌词应在歌词区域中央", kotlin.math.abs(activeLine.center.y - lyricArea.center.y) < lyricArea.height * .15f)
        screenshot("player-320-light")
        compose.onNodeWithContentDescription("测试切换主题").performClick()
        compose.onNodeWithTag("player-cover").assertDoesNotExist()
        compose.onNodeWithTag("player-spatial-lyrics").assertIsDisplayed()
        screenshot("player-320-dark-3d")
        compose.onNodeWithContentDescription("切换 3D 歌词").performClick()
        compose.onNodeWithTag("player-lyrics").assertIsDisplayed()
        screenshot("player-320-dark-2d")
        compose.onAllNodesWithText("沿着晚风，听见下一站的风景", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun missingAndFailedLyricsHideReloadAndKeepProgressTouchable() {
        var dark by mutableStateOf(false)
        var lyricState by mutableStateOf(AppViewModel.LyricState())
        var touchSlop = 0f
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light", fullscreen = true) {
            touchSlop = LocalViewConfiguration.current.touchSlop
            Box(Modifier.width(320.dp).fillMaxHeight().testTag("screen")) { Player(lyricState = lyricState) }
        } }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme; lyricState = AppViewModel.LyricState(loading = true) }
            compose.onNodeWithText("正在加载歌词…").assertIsDisplayed()
            val emptyStates = listOf(
                "missing" to AppViewModel.LyricState(),
                "empty" to AppViewModel.LyricState(document = Lyrics(emptyList(), timed = false)),
                "failed" to AppViewModel.LyricState(error = "歌词加载失败，请稍后再试")
            )
            for ((name, state) in emptyStates) {
                compose.runOnIdle { lyricState = state }
                compose.onNodeWithText(state.error ?: "纯音乐或暂无歌词").assertIsDisplayed()
                compose.onAllNodes(hasText("重新加载", substring = true)).assertCountEquals(0)
                if (name != "empty") screenshot("player-320-$name-lyrics-${if (theme) "dark" else "light"}")
            }
            val progress = compose.onNodeWithContentDescription("播放进度").assertIsDisplayed()
            val bounds = progress.fetchSemanticsNode().boundsInRoot
            val minimumHeight = with(compose.density) { 40.dp.toPx() }
            assertTrue("去掉圆球后进度条仍保留 40dp 触控高度：实际 "+ bounds.height +"，至少 "+ minimumHeight,
                bounds.height >= minimumHeight - 1f)
            // Material Slider 的无障碍区域会横向扩展，手势坐标以可见轨道为准。
            val trackBounds = compose.onNodeWithTag("player-progress-track", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val screen = compose.onNodeWithTag("screen")
            val screenBounds = screen.fetchSemanticsNode().boundsInRoot
            fun trackPoint(fraction: Float) = Offset(trackBounds.left - screenBounds.left + trackBounds.width * fraction,
                trackBounds.center.y - screenBounds.top)
            screen.performTouchInput { click(trackPoint(.75f)) }
            compose.runOnIdle { assertTrue("点击轨道必须能够定位：实际 $seek，主题 $theme", kotlin.math.abs(seek - 135000L) < 3000L) }
            screen.performTouchInput { swipe(trackPoint(.25f), trackPoint(.65f), 250) }
            // 原生拖动在超过系统触控阈值后开始，允许这一段被消耗的距离。
            val dragSlopMs = (touchSlop / trackBounds.width * 180000).toLong()
            compose.runOnIdle { assertTrue("拖动轨道必须能够定位：实际 $seek，触控阈值折算 $dragSlopMs，主题 $theme",
                seek in (117000L - dragSlopMs - 4000L)..121000L) }
        }
    }

    @Test fun darkPlayerHidesSystemBarsAndRestoresThemOnThemeChangeAndClose() {
        var dark by mutableStateOf(false)
        var opened by mutableStateOf(true)
        lateinit var view: View
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light", fullscreen = opened) {
            view = LocalView.current
            Box(Modifier.fillMaxSize().testTag("screen")) {
                if (opened) Player(onClose = { opened = false }) else Text("已收起播放器")
            }
        } }
        fun assertBars(hidden: Boolean) {
            var observed = "尚未读取窗口状态"
            try {
                compose.waitUntil(5000) {
                    var matched = false
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val decor = view.context.activity()!!.window.decorView
                        val flags = decor.systemUiVisibility
                        val insets = ViewCompat.getRootWindowInsets(view)
                        // Android 10 的 Insets 可见性由预留空间推算，稳定布局下不能代表隐藏状态。
                        // 旧系统读取窗口实际采用的标记；Android 11+ 同时检查原生 Insets 可见性。
                        val actualFlags = decor.windowSystemUiVisibility
                        val statusVisible = if (Build.VERSION.SDK_INT >= 30)
                            insets?.isVisible(WindowInsetsCompat.Type.statusBars())
                        else actualFlags and View.SYSTEM_UI_FLAG_FULLSCREEN == 0
                        val navigationVisible = if (Build.VERSION.SDK_INT >= 30)
                            insets?.isVisible(WindowInsetsCompat.Type.navigationBars())
                        else actualFlags and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0
                        observed = "hidden=$hidden flags=$flags actualFlags=$actualFlags status=$statusVisible navigation=$navigationVisible"
                        val requestMatches = Build.VERSION.SDK_INT >= 30 ||
                            ((flags and View.SYSTEM_UI_FLAG_FULLSCREEN != 0) == hidden &&
                            (flags and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION != 0) == hidden)
                        matched = requestMatches && insets != null &&
                            statusVisible == !hidden && navigationVisible == !hidden
                    }
                    matched
                }
            } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("系统栏状态不符：$observed", failure)
            }
        }
        fun windowScreenshot(name: String) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            // 系统 Insets 先更新，合成器画面随后提交；等待主题重绘与系统栏动画结束。
            compose.waitForIdle()
            instrumentation.waitForIdleSync()
            android.os.SystemClock.sleep(500)
            val folder = File(instrumentation.targetContext.filesDir, "parity-screenshots").apply { mkdirs() }
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull("必须取得包含系统栏的整屏截图", bitmap)
            File(folder, "$name.png").outputStream().use { bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertBars(false)
        windowScreenshot("system-bars-light")
        compose.runOnIdle { dark = true }; assertBars(true)
        windowScreenshot("system-bars-dark-fullscreen")
        compose.runOnIdle { dark = false }; assertBars(false)
        windowScreenshot("system-bars-light-restored")
        compose.runOnIdle { dark = true }; assertBars(true)
        compose.onNodeWithContentDescription("收起播放器").performClick()
        compose.onNodeWithText("已收起播放器").assertIsDisplayed()
        assertBars(false)
        windowScreenshot("system-bars-player-closed")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun widePlayerPlacesCoverBesideLyricsAndPreservesSeeking() {
        var dark by mutableStateOf(false)
        compose.setContent {
            // 同步模拟尺寸与测量环境，避免只覆盖密度时被真实窗口的 Insets 裁切。
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(700.dp, 360.dp))) {
                SoundFlowTheme(if (dark) "dark" else "light", fullscreen = true) {
                    Box(Modifier.size(700.dp, 360.dp).testTag("screen")) { Player() }
                }
            }
        }
        compose.onNodeWithTag("player-cover").assertIsDisplayed()
        compose.onNodeWithTag("player-lyrics").assertIsDisplayed()
        val cover = compose.onNodeWithTag("player-cover").fetchSemanticsNode().boundsInRoot
        val lyric = compose.onNodeWithTag("player-lyrics").fetchSemanticsNode().boundsInRoot
        assertTrue("横屏封面与歌词区域必须非空", cover.width > 0 && cover.height > 0 && lyric.width > 0 && lyric.height > 0)
        assertTrue("横屏封面在歌词左侧", cover.right <= lyric.left)
        compose.onNodeWithContentDescription("播放进度").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.5f) }
        compose.runOnIdle { assertEquals(90000L, seek) }
        screenshot("player-700-landscape-light")
        compose.runOnIdle { dark = true }
        compose.onNodeWithTag("player-cover").assertDoesNotExist()
        screenshot("player-700-landscape-dark")
        compose.onNodeWithTag("player-spatial-lyrics").assertIsDisplayed()
    }
}
