package com.dbas.soundflow.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 验证新的内容层级仍保留来源、直达操作和窄屏播放控制。 */
class ContentHierarchyDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val track = Track(songName = "沿着晚风，听见下一站的风景", singers = "层级验证歌手",
        sourceShort = "QQ音乐", duration = "03:30", identifier = "hierarchy")

    private fun screenshot(name: String) {
        val bitmap = compose.onNodeWithTag("hierarchy-screen").captureToImage().asAndroidBitmap()
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "parity-screenshots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun searchKeepsSourceButChartOmitsRepeatedMetadata() {
        compose.setContent { SoundFlowTheme("light") {
            Column(Modifier.width(320.dp)) {
                TrackRow(track, {}, showSource = false, showDuration = false)
                TrackRow(track, {})
            }
        } }
        compose.onNodeWithText("层级验证歌手").assertIsDisplayed()
        compose.onNodeWithText("层级验证歌手 · QQ音乐 · 03:30").assertIsDisplayed()
    }

    @Test fun narrowMiniPlayerKeepsIndependentActionsWithLargerFonts() {
        var dark by mutableStateOf(false)
        var large by mutableStateOf(false)
        var opened = 0; var toggled = 0; var queued = 0; var downloaded = 0
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (large) 1.3f else 1f)) {
                SoundFlowTheme(if (dark) "dark" else "light") {
                    Surface { Box(Modifier.width(320.dp).testTag("hierarchy-screen")) {
                        MiniPlayerContent(track, false, .4f, { opened++ }, { toggled++ }, { queued++ }, {
                            SoftIconButton({ downloaded++ }, Modifier.size(40.dp), borderless = true) {
                                Icon(Icons.Rounded.Download, "验证下载")
                            }
                        })
                    } }
                }
            }
        }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme; large = theme }
            compose.onNodeWithText(track.songName).assertIsDisplayed()
            compose.onNodeWithContentDescription("验证下载").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("播放/暂停").assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("迷你播放器队列").assertIsDisplayed().performClick()
            screenshot("content-mini-320-${if (theme) "dark-large" else "light"}")
        }
        assertEquals(0, opened)
        assertEquals(2, toggled); assertEquals(2, queued); assertEquals(2, downloaded)
        compose.onNodeWithText(track.songName).performClick()
        assertEquals(1, opened)
    }
}
