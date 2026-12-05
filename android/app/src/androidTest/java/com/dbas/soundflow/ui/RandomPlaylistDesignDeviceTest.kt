package com.dbas.soundflow.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.AppViewModel
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** 真实弹窗窗口中核对已确认的唱片叠影布局，不依赖线上歌单内容。 */
class RandomPlaylistDesignDeviceTest {
    @get:Rule val compose = createComposeRule()
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var shortWindow by mutableStateOf(false)
    private var visible by mutableStateOf(true)
    private var draw by mutableStateOf(AppViewModel.DrawState(open = true))
    private var sound by mutableStateOf(true)
    private var starts = 0

    private fun render() {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                SoundFlowTheme(if (dark) "dark" else "light") {
                    if (visible) AdaptiveDialog({ visible = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Box(Modifier.width(320.dp).heightIn(max = if (shortWindow) 300.dp else 660.dp)) {
                            RandomPlaylistPanel(draw, sound, onSource = { draw = AppViewModel.DrawState(open = true, network = it) },
                                onSound = { sound = !sound }, onClose = { visible = false }, onStart = { starts++ })
                        }
                    }
                }
            }
        }
    }

    private fun screenshot(name: String) {
        val bitmap = compose.onNodeWithTag("random-playlist-dialog").captureToImage().asAndroidBitmap()
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir,
            "parity-screenshots").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertTextFits(text: String) {
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val values = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                action(values)
                val layout = values.single()
                val details = "$text: size=" + layout.size + ", lines=" + layout.lineCount
                // 单行段落的保留测量宽度不代表字形被裁切，按每行实际绘制边界检查。
                assertFalse("文字高度不可裁切：$details", layout.didOverflowHeight)
                for (line in 0 until layout.lineCount) {
                    assertFalse("文字不可省略：$details", layout.isLineEllipsized(line))
                    assertTrue("文字左侧不可裁切：$details", layout.getLineLeft(line) >= -1f)
                    assertTrue("文字右侧不可裁切：$details, right=" + layout.getLineRight(line),
                        layout.getLineRight(line) <= layout.size.width + 1f)
                }
                assertEquals("文字必须完整显示：$details", text.length,
                    layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
            }
    }

    @Test fun approvedDesignFitsNarrowScreenBothThemesAndLargeFonts() {
        render()
        for (largeFont in listOf(false, true)) for (night in listOf(false, true)) {
            compose.runOnIdle { dark = night; fontScale = if (largeFont) 1.3f else 1f; draw = AppViewModel.DrawState(open = true) }
            compose.onNodeWithText("下一首，交给一点运气").performScrollTo()
            screenshot("draw-320-" + (if (night) "dark" else "light") + (if (largeFont) "-font130" else ""))
            assertTextFits("下一首，交给一点运气")
            compose.onNodeWithTag("draw-source-local").performScrollTo().assertIsSelected()
            assertTextFits("从已收藏的歌单里抽取")
            compose.onNodeWithTag("draw-source-network").performScrollTo().performClick().assertIsSelected()
            assertTextFits("发现平台精选歌单")
            val local = compose.onNodeWithTag("draw-source-local").fetchSemanticsNode().boundsInRoot
            val network = compose.onNodeWithTag("draw-source-network").fetchSemanticsNode().boundsInRoot
            assertTrue("两张来源卡片必须上下排列", network.top >= local.bottom - 1f)
            compose.onNodeWithTag("draw-source-local").assertIsNotSelected()
            compose.onNodeWithTag("draw-sound").assertIsOn().performClick().assertIsOff()
            compose.onNodeWithTag("draw-sound").performClick().assertIsOn()
            compose.onNodeWithTag("draw-start").assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(4, starts); assertTrue(draw.network) }
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.onNodeWithTag("random-playlist-dialog").assertDoesNotExist()
    }

    @Test fun shortWindowKeepsActionsVisibleAndErrorCanSelectAgain() {
        shortWindow = true
        fontScale = 1.6f
        render()
        for (night in listOf(false, true)) {
            compose.runOnIdle { dark = night }
            screenshot("draw-short-font160-" + if (night) "dark" else "light")
            compose.onNodeWithText("取消").assertIsDisplayed()
            compose.onNodeWithTag("draw-start").assertIsDisplayed()
            assertTextFits("开始抽取")
            compose.onNodeWithTag("draw-sound").assertIsDisplayed()
            compose.onNodeWithTag("draw-source-network").performScrollTo().performClick().assertIsSelected()
            screenshot("draw-short-font160-" + if (night) "dark" else "light")
        }
        compose.runOnIdle { draw = draw.copy(phase = "loading", message = "正在准备封面…") }
        compose.onNodeWithTag("draw-start").assertDoesNotExist()
        compose.onNodeWithText("关闭").assertIsDisplayed()
        compose.runOnIdle { draw = draw.copy(phase = "error", message = "抽取失败，请重试") }
        compose.onNodeWithText("重新抽取").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, starts) }
        compose.onNodeWithText("重新选择来源").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("choose", draw.phase); assertTrue(draw.network) }
        compose.onNodeWithContentDescription("关闭随机歌单").performClick()
        compose.onNodeWithTag("random-playlist-dialog").assertDoesNotExist()
    }
}
