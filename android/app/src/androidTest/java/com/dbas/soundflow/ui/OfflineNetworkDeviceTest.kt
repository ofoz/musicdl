package com.dbas.soundflow.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.SoundFlowApp
import com.dbas.soundflow.data.NetworkErrors
import com.dbas.soundflow.data.Playlist
import com.dbas.soundflow.data.PlaylistStore
import com.dbas.soundflow.data.Track
import java.io.File
import org.junit.*
import org.junit.Assert.*

/** CI 先关闭模拟器 Wi-Fi 和移动数据；使用真实请求验证冷启动与歌单页。 */
class OfflineNetworkDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = ViewModelStore()
    private lateinit var vm: AppViewModel
    private val application = object : Application() {
        init { attachBaseContext(context) }
        override fun getSharedPreferences(name: String, mode: Int) =
            context.getSharedPreferences("offline_test_$name", mode)
    }
    private val saved = listOf(
        Playlist("断网保留的本地歌单", tracks = listOf(Track(songName = "本地收藏")), id = "offline-saved"),
        Playlist("历史导入任务", id = "offline-error", status = "error",
            errorMsg = "Unable to resolve host music.example: No address associated with hostname")
    )

    @Before fun prepare() {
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
        compose.setContent { SoundFlowTheme(vm.theme) {
            Box(Modifier.width(320.dp)) { SoundFlowApp(vm) }
        } }
        compose.waitUntil(60000) { vm.chartState.value.error != null }
        assertEquals(NetworkErrors.MESSAGE, vm.chartState.value.error)
    }

    @After fun cleanup() { compose.runOnUiThread { store.clear() } }

    private fun assertNoTechnicalDetails() {
        listOf("Unable to resolve host", "UnknownHostException", "music.example", "No address associated").forEach {
            compose.onAllNodes(hasText(it, substring = true, ignoreCase = true)).assertCountEquals(0)
        }
        assertEquals(saved, vm.playlists.value)
        assertEquals(saved, PlaylistStore(application).load())
        assertNull(vm.syncMessage.value)
    }

    private fun verifyDialogInBothThemes(page: String) {
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { vm.chooseTheme(theme) }
            compose.onAllNodesWithTag("network-failure-dialog").assertCountEquals(1)
            compose.onNodeWithText("请检查网络连接后重试。").assertIsDisplayed()
            compose.onNodeWithText("知道了").assertIsDisplayed()
            assertNoTechnicalDetails()
            val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val directory = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
            File(directory, "offline-$page-320-$theme.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        compose.onNodeWithText("知道了").performClick()
        compose.onNodeWithTag("network-failure-dialog").assertDoesNotExist()
        assertNoTechnicalDetails()
    }

    @Test fun coldHomeMergesConcurrentNetworkFailuresIntoOneDialog() {
        compose.runOnIdle { vm.loadPlatformAccounts(force = true) }
        compose.waitUntil(60000) { vm.accountUi.value.message == NetworkErrors.MESSAGE && !vm.accountUi.value.loading }
        verifyDialogInBothThemes("home")
    }

    @Test fun playlistPageShowsFriendlyDialogAndKeepsSavedLibrary() {
        compose.onNodeWithText("知道了").performClick()
        compose.onNodeWithText("我的歌单").performClick()
        compose.onNodeWithTag("network-failure-dialog").assertDoesNotExist()
        compose.onNodeWithText("导入与管理").performClick()
        compose.waitUntil(60000) { vm.accountUi.value.message == NetworkErrors.MESSAGE && !vm.accountUi.value.loading }
        verifyDialogInBothThemes("library")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("返回我的歌单").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("历史导入任务"))
        compose.onNodeWithText("历史导入任务").assertIsDisplayed()
        assertNoTechnicalDetails()
    }
}
