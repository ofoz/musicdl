package com.dbas.soundflow.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.SoundFlowApp
import com.dbas.soundflow.data.*
import java.io.File
import org.junit.*
import org.junit.Assert.*

/** 独立偏好空间验证界面和数据操作，不改动用户正式歌单。 */
class FeatureParityDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ViewModelStore()
    private lateinit var vm: AppViewModel
    private val testApplication = object : Application() {
        init { attachBaseContext(context) }
        override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences("parity_test_$name", mode)
    }

    @Before fun prepare() {
        listOf("soundflow_playlists", "soundflow_preferences", "soundflow_player", "soundflow_charts").forEach {
            testApplication.getSharedPreferences(it, 0).edit().clear().commit()
        }
        compose.runOnUiThread {
            vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return AppViewModel(testApplication) as T
                }
            })[AppViewModel::class.java]
        }
    }
    @After fun cleanup() { compose.runOnUiThread { store.clear() } }

    private fun screenshot(name: String) {
        val bitmap = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        val dir = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun compactHomeFitsDayAndNightAndRandomDialogCanBeCancelled() {
        var dark by mutableStateOf(false)
        compose.setContent {
            SoundFlowTheme(if (dark) "dark" else "light") {
                Surface { Box(Modifier.width(320.dp).testTag("screen")) { ChartsHome(vm) } }
                if (vm.draw.open) RandomPlaylistDialog(vm)
            }
        }
        screenshot("home-320-light")
        compose.onNodeWithText("今天，听点什么").assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            action(results)
            val layout = results.single()
            // maxLines=1 的段落测量宽度可大于实际文字，用字形边界验证可见内容。
            assertEquals(1, layout.lineCount)
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(0))
            assertTrue("标题末字不能裁切", layout.getBoundingBox(layout.layoutInput.text.length - 1).right <= layout.size.width + 1)
            assertTrue("标题首字不能裁切", layout.getBoundingBox(0).left >= 0)
        }
        compose.onNodeWithText("榜单来源").assertIsDisplayed()
        val title = compose.onNodeWithText("今天，听点什么").fetchSemanticsNode().boundsInRoot
        val dice = compose.onNodeWithContentDescription("随机歌单").fetchSemanticsNode().boundsInRoot
        val source = compose.onNodeWithText("榜单来源").fetchSemanticsNode().boundsInRoot
        assertTrue("骰子应位于标题之后", dice.center.x > title.center.x)
        assertTrue("标题和来源需同一行", kotlin.math.abs(title.center.y - source.center.y) < 20)
        screenshot("home-320-light")
        compose.runOnIdle { dark = true }
        screenshot("home-320-dark")
        compose.onNodeWithContentDescription("随机歌单").performClick()
        compose.onNodeWithText("下一首，交给一点运气").assertIsDisplayed()
        compose.onNodeWithTag("draw-source-local").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("draw-source-network").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("draw-sound").assertIsOn().performClick().assertIsOff()
        compose.runOnIdle {
            assertTrue(vm.draw.network)
            assertFalse(vm.drawSound)
            assertFalse(testApplication.getSharedPreferences("soundflow_preferences", 0).getBoolean("draw_sound", true))
        }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertFalse(vm.draw.open); assertFalse(vm.showFullPlayer) }
        compose.onNodeWithContentDescription("随机歌单").performClick()
        compose.onNodeWithTag("draw-sound").assertIsOff()
        compose.onNodeWithTag("draw-source-local").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("关闭随机歌单").performClick()
        compose.runOnIdle { assertFalse(vm.draw.open) }
    }

    @Test fun playlistManagementUsesSameControlsInBothThemes() {
        var dark by mutableStateOf(false)
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            Surface { Box(Modifier.width(320.dp).testTag("screen")) { PlaylistScreen(vm) } }
        } }
        compose.onNodeWithText("导入与管理").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("跨设备同步与备份"))
        compose.onNodeWithText("跨设备同步与备份").assertIsDisplayed()
        compose.onNodeWithText("导出备份").assertIsDisplayed()
        screenshot("library-320-light")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("返回我的歌单").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("新建歌单"))
        compose.onNodeWithText("新建歌单").performClick()
        compose.onNodeWithText("歌单名称").performTextInput("原生操作测试")
        compose.onNodeWithText("保存").performClick()
        compose.waitUntil(5000) { vm.playlists.value.any { it.name == "原生操作测试" } }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("原生操作测试"))
        compose.onNodeWithText("原生操作测试").assertIsDisplayed()
        compose.runOnIdle { dark = true }
        screenshot("library-320-dark")
    }

    @Test fun realAppScaffoldInheritsWebTextColorInBothThemes() {
        compose.setContent { SoundFlowTheme(vm.theme) {
            Box(Modifier.width(360.dp).testTag("screen")) { SoundFlowApp(vm) }
        } }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            for (label in listOf("今天，听点什么", "榜单来源")) {
                compose.onNodeWithText(label).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                        action(results)
                        assertEquals("实际页面的标题和标签必须继承 Web 主题文字色",
                            WebColors(theme == "dark").text, results.single().layoutInput.style.color)
                    }
            }
            screenshot("app-home-360-$theme")
        }
    }

    @Test fun favoriteRenameBackupAndClearSurvivePersistence() {
        val song = Track(songName = "设备测试歌曲", source = "QQMusicClient", identifier = "fixture")
        compose.runOnIdle { vm.toggleFavorite(song) }
        compose.waitUntil(5000) { vm.playlists.value.isFavorite(song) }
        compose.runOnIdle { vm.renamePlaylist("local:我的私藏", "设备测试歌单") }
        compose.waitUntil(5000) { vm.playlists.value.firstOrNull()?.name == "设备测试歌单" }
        val backup = vm.backupJson()
        assertEquals("设备测试歌单", (SyncContent.parse(backup) as SyncContent.Backup).payload.playlists.single().name)
        compose.runOnIdle { vm.clearPlaylists() }
        compose.waitUntil(5000) { vm.playlists.value.isEmpty() }
        assertTrue(PlaylistStore(testApplication).load().isEmpty())
        compose.runOnIdle { vm.importSync(backup) }
        compose.waitUntil(5000) { vm.playlists.value.size == 1 }
        assertEquals(song, PlaylistStore(testApplication).load().single().tracks.single())
    }

    @Test fun closingDrawWhileShufflingNeverStartsPlayback() {
        compose.runOnIdle { vm.createPlaylist("抽卡取消测试", Track(songName = "不会播放")) }
        compose.waitUntil(5000) { vm.playlists.value.isNotEmpty() }
        compose.runOnIdle { vm.openDraw(); vm.startDraw() }
        compose.waitUntil(5000) { vm.draw.phase == "shuffle" }
        compose.runOnIdle { vm.closeDraw() }
        Thread.sleep(3200)
        compose.runOnIdle { assertFalse(vm.draw.open); assertFalse(vm.showFullPlayer); assertEquals(0, vm.player.state.value.queueSize) }
    }
}
