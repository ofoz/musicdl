package com.dbas.soundflow.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import com.dbas.soundflow.data.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 固定数据验证真实榜单组件，避免网络加载状态掩盖布局回归。 */
class TonalHomeDeviceTest {
    @get:Rule val compose = createComposeRule()
    private fun screenshot(name: String) {
        val image = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, "parity-screenshots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun assertActionsRightAligned() {
        val summary = compose.onNodeWithTag("chart-summary").fetchSemanticsNode().boundsInRoot
        val actions = compose.onNodeWithTag("chart-actions").fetchSemanticsNode().boundsInRoot
        val refresh = compose.onNodeWithContentDescription("刷新榜单").fetchSemanticsNode().boundsInRoot
        val play = compose.onNodeWithText("播放全部").fetchSemanticsNode().boundsInRoot
        assertEquals("榜单操作组必须贴齐内容右侧", summary.right, actions.right, 1f)
        assertTrue("刷新应紧邻播放全部左侧", refresh.right <= play.left + 1f)
        assertTrue("刷新与播放全部保持同排", kotlin.math.abs(refresh.center.y - play.center.y) < 2f)
    }

    @Test fun populatedHomeShowsFiveSongsAndKeepsChartOptionsOnOneRow() {
        val charts = listOf("热歌榜", "飙升榜", "新歌榜", "流行指数榜").mapIndexed { index, title ->
            MusicChart(id = "qq-$index", title = title)
        } + MusicChart(id = "netease", platform = "netease", title = "云音乐热歌榜", sourceLabel = "网易云音乐")
        val tracks = listOf("我不难过", "晴天", "LOVE OPTIONS（恋爱的条件）长文字完整标题", "小半", "晚风").mapIndexed { index, title ->
            Track(songName = title, singers = "示例歌手", identifier = "$index", duration = "03:52", lossless = index < 3)
        }
        var dark by mutableStateOf(false)
        var current by mutableStateOf(charts.first())
        var played = -1
        var refreshed = 0
        var source = ""
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            Surface(color = LocalWebColors.current.page) {
                Box(Modifier.width(320.dp).height(540.dp).testTag("screen")) {
                    ChartsContent(charts, "qq", AppViewModel.ChartState(current,
                        ChartDetail(id = current.id, tracks = tracks), loading = false),
                        {}, { source = it }, { current = it }, { refreshed++ }, { played = it }, { SoftButton({}) { Text("收藏") } })
                }
            }
        } }
        val title = compose.onNodeWithText("今天，听点什么").fetchSemanticsNode().boundsInRoot
        val sourceLabel = compose.onNodeWithText("榜单来源").fetchSemanticsNode().boundsInRoot
        assertTrue("标题与来源必须同一行", kotlin.math.abs(title.center.y - sourceLabel.center.y) < 2)
        assertTrue("标题不能覆盖来源", title.right < sourceLabel.left)
        val first = compose.onNodeWithContentDescription("热歌榜，正在查看").fetchSemanticsNode().boundsInRoot
        val last = compose.onNodeWithContentDescription("流行指数榜，点击查看").fetchSemanticsNode().boundsInRoot
        assertTrue("四个榜单必须同一行", kotlin.math.abs(first.center.y - last.center.y) < 2)
        assertTrue("榜单按钮触控高度至少 40dp", with(compose.density) { first.height.toDp() } >= 40.dp)
        compose.onNodeWithText("晚风").assertIsDisplayed()
        assertActionsRightAligned()
        screenshot("tonal-home-320-light")
        compose.onNodeWithContentDescription("刷新榜单").performClick()
        assertEquals(1, refreshed)
        compose.onNodeWithText("播放全部").performClick()
        assertEquals(0, played)
        compose.onNodeWithText("晚风").performClick()
        assertEquals(4, played)
        compose.onNodeWithContentDescription("飙升榜，点击查看").performClick()
        compose.onNodeWithContentDescription("飙升榜，正在查看").assertIsSelected()
        compose.onNodeWithContentDescription("选择榜单平台", useUnmergedTree = true).performClick()
        compose.onNodeWithText("网易云音乐").performClick()
        assertEquals("netease", source)
        compose.runOnIdle { dark = true }
        compose.onNodeWithText("晚风").assertIsDisplayed()
        assertActionsRightAligned()
        screenshot("tonal-home-320-dark")
    }

    @Test fun sharedActionsKeepDisabledStateAndThemeContrast() {
        var dark by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var clicks = 0
        compose.setContent { SoundFlowTheme(if (dark) "dark" else "light") {
            Surface(color = LocalWebColors.current.page) {
                Column(Modifier.width(320.dp).padding(16.dp).testTag("screen")) {
                    SoftButton({ selected = !selected; clicks++ }, selected = selected) { Text("切换状态") }
                    SoftButton({ clicks++ }, enabled = false) { Text("不可点击") }
                    SoftButton({}, Modifier.fillMaxWidth()) { Text("长按钮文字也要完整显示") }
                }
            }
        } }
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme }
            compose.onNodeWithText("不可点击").assertIsNotEnabled()
            compose.onNodeWithText("切换状态").performClick()
            if (theme) compose.onNodeWithText("切换状态").assertIsNotSelected()
            else compose.onNodeWithText("切换状态").assertIsSelected()
            screenshot("tonal-actions-${if (theme) "dark" else "light"}")
            val palette = WebColors(theme)
            fun contrast(foreground: androidx.compose.ui.graphics.Color, background: androidx.compose.ui.graphics.Color): Float {
                val a = foreground.luminance(); val b = background.luminance()
                return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
            }
            assertTrue(contrast(palette.text, palette.page) >= 4.5f)
            assertTrue(contrast(palette.muted, palette.page) >= 4.5f)
            assertTrue(contrast(palette.actionText, palette.actionStart) >= 4.5f)
            assertTrue(contrast(palette.actionText, palette.actionEnd) >= 4.5f)
        }
        assertEquals(2, clicks)
    }
}
