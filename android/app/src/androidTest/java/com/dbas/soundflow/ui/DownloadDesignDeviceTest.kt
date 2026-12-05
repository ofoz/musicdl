package com.dbas.soundflow.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelStore
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*
import java.io.File
import org.junit.*
import org.junit.Assert.*

class DownloadDesignDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tracks = listOf(
        Track(source = "QQMusicClient", identifier = "mp3", songName = "晴天", singers = "示例歌手", ext = "mp3"),
        Track(source = "NeteaseMusicClient", identifier = "flac", songName = "夜色中的歌 · 超长标题用于检查窄屏下载布局", singers = "示例歌手 / 合作艺人", ext = "flac", lossless = true),
        Track(source = "KuwoMusicClient", identifier = "third", songName = "晚风", singers = "示例歌手")
    )

    private fun screenshot(tag: String, name: String) {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val directory = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun multiSelectAndOriginalDownloadFitNarrowDayAndNight() {
        var dark by mutableStateOf(false)
        var selected by mutableStateOf(tracks.map(DownloadRules::key).toSet())
        var submitted = 0
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            Box(Modifier.width(320.dp)) {
                DownloadPicker("我的私藏 · 原始音质", tracks, selected,
                    onSelect = { key -> selected = if (key in selected) selected - key else selected + key },
                    onSelectAll = { selected = if (selected.isEmpty()) tracks.map(DownloadRules::key).toSet() else emptySet() },
                    onDismiss = {}, onDownload = { submitted = selected.size })
            }
        } }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark = theme == "dark" }
            compose.onNodeWithText("批量下载").assertIsDisplayed()
            compose.onNodeWithText("下载（3）").assertIsDisplayed().assertIsEnabled()
            screenshot("download-picker", "download-batch-320-$theme")
        }
        compose.onNodeWithText("取消全选").performClick()
        compose.onNodeWithText("下载（0）").assertIsNotEnabled()
        compose.onNodeWithText("晴天").performClick()
        compose.onNodeWithText("下载（1）").performClick()
        assertEquals(1, submitted)
    }

    @Test fun downloadRecordsShowProgressRetryAndRuntimeDisabledState() {
        var dark by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var retried = ""
        var cancelled = ""
        val records = listOf(
            AppViewModel.DownloadItem(DownloadRecord("done", tracks[0], status = "done", filename = "晴天.mp3", message = "已保存到 Download/SoundFlow"), null),
            AppViewModel.DownloadItem(DownloadRecord("active", tracks[1], status = "downloading", filename = "夜色中的歌.flac"), DownloadQueue.Status(android.app.DownloadManager.STATUS_RUNNING, 48, 100)),
            AppViewModel.DownloadItem(DownloadRecord("failed", tracks[2], status = "failed", message = "音源直链已失效，点击重试重新获取"), null)
        )
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            DownloadsPanel(records, enabled, { cancelled = it }, { retried = it.songName }, {}, {})
        } }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark = theme == "dark" }
            compose.onNodeWithText("正在下载 48%").assertIsDisplayed()
            screenshot("download-records", "download-records-$theme")
        }
        compose.onNodeWithText("取消下载").performClick()
        assertEquals("active", cancelled)
        compose.onNodeWithText("重试").performScrollTo().performClick()
        assertEquals("晚风", retried)
        compose.runOnIdle { enabled = false }
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.onNodeWithText("下载已关闭，已开始的文件继续完成。").assertIsDisplayed()
        screenshot("download-records", "download-disabled-dark")
    }

    @Test fun actualHomeAndPlaylistExposeDownloadsAndCloseSelectionWhenDisabled() {
        val application = object : Application() {
            init { attachBaseContext(context) }
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences("download_ui_test_$name", mode)
        }
        val store = ViewModelStore()
        lateinit var vm: AppViewModel
        compose.runOnUiThread { vm = AppViewModel(application); store.put("download-test", vm); vm.updateDownloadAvailability(true) }
        var library by mutableStateOf(false)
        var dark by mutableStateOf(false)
        val chart = MusicChart(id = "fixture", title = "热歌榜")
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            Surface(Modifier.safeDrawingPadding()) { Box(Modifier.width(320.dp).height(570.dp).testTag("download-home")) {
                if (library) PlaylistScreen(vm) else ChartsContent(listOf(chart), "qq",
                    AppViewModel.ChartState(chart, ChartDetail(tracks = tracks), false), {}, {}, {}, {}, {},
                    { FavoriteActions(vm, it) }, batchActions = { BatchDownloadButton(vm, "热歌榜", tracks) })
            } }
            vm.downloadSelection?.let { DownloadSelectionDialog(vm, it) }
        } }
        try {
            for (theme in listOf("light", "dark")) {
                compose.runOnIdle { dark = theme == "dark" }
                compose.onNodeWithContentDescription("下载《晴天》").assertIsDisplayed()
                compose.onNodeWithContentDescription("批量下载热歌榜").assertIsDisplayed()
                screenshot("download-home", "download-home-320-$theme")
            }
            compose.onNodeWithContentDescription("批量下载热歌榜").performClick()
            compose.onNodeWithText("下载（3）").assertIsDisplayed()
            compose.runOnIdle { vm.updateDownloadAvailability(false) }
            compose.onNodeWithText("下载（3）").assertDoesNotExist()
            compose.onNodeWithContentDescription("下载《晴天》").assertDoesNotExist()
            compose.runOnIdle {
                vm.updateDownloadAvailability(true)
                vm.createPlaylist("下载验收歌单", tracks[0])
                library = true
            }
            compose.waitUntil(5000) { vm.playlists.value.any { it.name == "下载验收歌单" } }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("下载验收歌单"))
            compose.onNodeWithContentDescription("歌单操作").performClick()
            compose.onNodeWithText("批量下载").assertIsDisplayed().performClick()
            compose.onNodeWithText("下载原始音频").assertIsDisplayed()
            screenshot("download-picker", "download-playlist-single-dark")
        } finally { compose.runOnUiThread { store.clear() } }
    }
}
