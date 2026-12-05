package com.dbas.soundflow.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.SoundFlowApp
import com.dbas.soundflow.data.*
import com.dbas.soundflow.playback.PlayerState
import java.io.File
import org.junit.*
import org.junit.Assert.*

/** 仅由 CI 在 1440×1920 / 1920×1440 的真实模拟器窗口中执行。 */
class CarDisplayDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = ViewModelStore()
    private lateinit var vm: AppViewModel
    private var playerPreview by mutableStateOf(false)
    private var systemFontScale by mutableStateOf(1f)
    private var effectiveDensity = 0f
    private var effectiveFontScale = 0f
    private var next = 0
    private var toggled = 0
    private var showNetworkDialog by mutableStateOf(false)
    private val titleProblems = mutableListOf<String>()
    private val track = Track(songName = "沿着晚风，听见下一站的风景", singers = "车机适配验证", duration = "03:30")
    private val saved = listOf(Playlist("车机验证歌单", tracks = listOf(track), id = "car-fixture"))
    private val application = object : Application() {
        init { attachBaseContext(context) }
        override fun getSharedPreferences(name: String, mode: Int) =
            context.getSharedPreferences("car_display_test_$name", mode)
    }

    @Before fun prepare() {
        assertTrue("车机用例必须运行于大屏配置", context.resources.configuration.smallestScreenWidthDp >= 600)
        listOf("soundflow_playlists", "soundflow_preferences", "soundflow_player", "soundflow_charts").forEach {
            application.getSharedPreferences(it, 0).edit().clear().commit()
        }
        PlaylistStore(application).save(saved)
        compose.runOnUiThread {
            vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return AppViewModel(application) as T
                }
            })[AppViewModel::class.java]
        }
        compose.setContent {
            val original = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(original.density, systemFontScale)) {
                SoundFlowTheme(vm.theme, fullscreen = playerPreview, displayMode = vm.displayMode) {
                    val adjusted = LocalDensity.current
                    SideEffect { effectiveDensity = adjusted.density; effectiveFontScale = adjusted.fontScale }
                    Box(Modifier.fillMaxSize().testTag("car-screen")) {
                        if (playerPreview) {
                            val lyrics = AppViewModel.LyricState(document = Lyrics(listOf(
                                LyricLine(0, "风从远方来"), LyricLine(10000, track.songName),
                                LyricLine(20000, "让熟悉的旋律慢慢响起")), timed = true))
                            PlayerContent(PlayerState(currentTrack = track, durationMs = 180000, queueSize = 1),
                                lyrics, 10000, false, {}, {}, {}, { toggled++ }, { next++ }, {}, {}, {}, {}, {}, {},
                                { ThemeButton(vm) }, { Text("收藏") })
                        } else SoundFlowApp(vm)
                    }
                    if (showNetworkDialog) NetworkFailureDialog { showNetworkDialog = false }
                }
            }
        }
        compose.waitUntil(60000) { !vm.chartState.value.loading }
        compose.runOnIdle { vm.dismissNetworkFailure() }
    }

    @After fun cleanup() { compose.runOnUiThread { store.clear() } }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val config = context.resources.configuration
        val prefix = "car-${config.screenWidthDp}x${config.screenHeightDp}-${config.densityDpi}"
        val directory = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
        // 从 Compose 窗口捕获已绘制帧，避免日夜切换后读到上一帧。
        val target = when {
            name == "display-settings" -> "display-settings-dialog"
            name == "display-menu" -> "adaptive-dropdown-menu"
            name.startsWith("random-dialog") -> "random-playlist-dialog"
            name.startsWith("network-dialog") -> "network-failure-dialog"
            else -> "car-screen"
        }
        val bitmap = compose.onNodeWithTag(target).captureToImage().asAndroidBitmap()
        File(directory, "$prefix-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertTitleReadable(minimumPixels: Float) {
        compose.onNodeWithText("今天，听点什么").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val values = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                action(values)
                val layout = values.single()
                // 单行不换行文本的段落可能保留父布局宽度，按实际字形边界检查裁切。
                val clipped = layout.didOverflowHeight || layout.lineCount != 1 ||
                    layout.isLineEllipsized(0) || layout.getLineEnd(0, visibleEnd = true) != layout.layoutInput.text.length ||
                    layout.getLineLeft(0) < -.5f || layout.getLineRight(0) > layout.size.width + .5f
                if (clipped) titleProblems +=
                    "${vm.displayMode}/${vm.theme}: size=${layout.size}, line=${layout.getLineLeft(0)}..${layout.getLineRight(0)}, " +
                    "height=${layout.didOverflowHeight}, end=${layout.getLineEnd(0, visibleEnd = true)}"
                assertTrue("车机标题字号必须明显放大", with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toPx() } >= minimumPixels)
            }
        val title = compose.onNodeWithText("今天，听点什么").fetchSemanticsNode().boundsInRoot
        val source = compose.onNodeWithText("榜单来源").fetchSemanticsNode().boundsInRoot
        val screen = compose.onNodeWithTag("car-screen").fetchSemanticsNode().boundsInRoot
        assertTrue("同排标题不得遮挡来源", title.right <= source.left)
        assertTrue("来源不得超出屏幕", source.right <= screen.right)
        val play = compose.onNodeWithText("播放全部").fetchSemanticsNode().boundsInRoot
        assertTrue("按钮需同步放大真实触控区域", play.height >= 40f * effectiveDensity - 1f)
        val summary = compose.onNodeWithTag("chart-summary").fetchSemanticsNode().boundsInRoot
        val actions = compose.onNodeWithTag("chart-actions").fetchSemanticsNode().boundsInRoot
        val refresh = compose.onNodeWithContentDescription("刷新榜单").fetchSemanticsNode().boundsInRoot
        assertEquals("大屏榜单操作组必须贴齐右侧", summary.right, actions.right, 1f)
        assertTrue("刷新应位于播放全部左侧", refresh.right <= play.left + 1f)
    }

    @Test fun realHomeEnlargesBothThemesAndDisplaySelectionPersists() {
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            assertTitleReadable(36f)
            screenshot("home-auto-$theme")
        }
        compose.onNodeWithContentDescription("切换日夜模式").performClick()
        assertTrue("下拉菜单点击区域必须随页面放大",
            compose.onNodeWithText("显示大小").fetchSemanticsNode().boundsInRoot.height >= 48f * effectiveDensity - 1f)
        screenshot("display-menu")
        compose.onNodeWithText("显示大小").performClick()
        compose.onNodeWithTag("display-mode-auto").assertIsSelected()
        compose.onNodeWithTag("display-mode-car").performScrollTo().performClick()
        compose.onNodeWithTag("display-mode-car").assertIsSelected()
        compose.runOnIdle { assertEquals(DisplayMode.CAR, vm.displayMode) }
        assertEquals("car", application.getSharedPreferences("soundflow_preferences", 0).getString("display_mode", null))
        compose.onNodeWithTag("display-mode-car").performScrollTo()
        screenshot("display-settings")
        val optionHeight = compose.onNodeWithTag("display-mode-car").fetchSemanticsNode().boundsInRoot.height
        assertTrue("设置弹窗的选项必须完整放大：实际 $optionHeight，至少 ${56f * effectiveDensity}",
            optionHeight >= 56f * effectiveDensity - 1f)
        compose.onNodeWithText("完成").performClick()
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            assertTitleReadable(42f)
            screenshot("home-car-$theme")
        }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme); systemFontScale = 1.3f }
            compose.onNodeWithContentDescription("随机歌单").performClick()
            compose.onNodeWithText("取消").assertIsDisplayed()
            compose.onNodeWithTag("draw-start").assertIsDisplayed()
            screenshot("random-dialog-$theme")
            compose.onNodeWithTag("draw-source-network").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithText("取消").performClick()
            compose.runOnIdle { assertFalse(vm.draw.open) }
        }
        compose.runOnIdle { systemFontScale = 1f }
        compose.runOnIdle { vm.chooseDisplayMode(DisplayMode.STANDARD) }
        compose.waitForIdle()
        assertEquals(context.resources.displayMetrics.density, effectiveDensity, .01f)
        screenshot("home-standard")
        assertTrue("标题必须完整显示：$titleProblems", titleProblems.isEmpty())
    }

    @Test fun savedPlaylistsRemainAccessibleInCarMode() {
        compose.runOnIdle { vm.chooseDisplayMode(DisplayMode.CAR) }
        compose.onNodeWithText("我的歌单").performClick()
        compose.waitUntil(60000) { !vm.accountUi.value.loading }
        compose.runOnIdle { vm.dismissNetworkFailure() }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("车机验证歌单"))
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            compose.onNodeWithText("车机验证歌单").assertIsDisplayed()
            screenshot("library-car-$theme")
        }
        assertEquals(saved, PlaylistStore(application).load())
    }

    @Test fun playerAndDialogsKeepControlsReachableWithLargerSystemFonts() {
        compose.runOnIdle { vm.chooseDisplayMode(DisplayMode.CAR); systemFontScale = 1.3f; playerPreview = true }
        compose.waitForIdle()
        assertEquals(1.3f, effectiveFontScale, .001f)
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            listOf("上一首", "播放/暂停", "下一首", "音量", "收起播放器").forEach {
                compose.onNodeWithContentDescription(it).assertIsDisplayed()
            }
            compose.onNodeWithContentDescription("下一首").performClick()
            compose.onNodeWithContentDescription("播放/暂停").performClick()
            listOf("00:10", "03:00").forEach { time ->
                compose.onNodeWithText(time).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                        val values = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                        action(values)
                        val layout = values.single()
                        assertEquals("大字体下播放时间保持单行", 1, layout.lineCount)
                        assertEquals("播放时间不可省略", time.length, layout.getLineEnd(0, visibleEnd = true))
                        assertTrue("播放时间必须完整显示", layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width + .5f)
                    }
            }
            screenshot("player-car-font130-$theme")
        }
        assertEquals(2, next); assertEquals(2, toggled)
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme); showNetworkDialog = true }
            compose.onNodeWithText("请检查网络连接后重试。").assertIsDisplayed()
            val confirm = compose.onNodeWithText("知道了").assertIsDisplayed()
            assertTrue("网络提示的按钮必须随页面放大", confirm.fetchSemanticsNode().boundsInRoot.height >= 40f * effectiveDensity - 1f)
            screenshot("network-dialog-$theme")
            confirm.performClick()
            compose.onNodeWithTag("network-failure-dialog").assertDoesNotExist()
        }
    }
}
