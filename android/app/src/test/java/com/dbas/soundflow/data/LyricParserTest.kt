package com.dbas.soundflow.data

import org.junit.Assert.*
import org.junit.Test

class LyricParserTest {
    @Test fun parsesAllSupportedFractionsAndSortsRepeatedTimestamps() {
        val result = LyricParser.parse("[00:20.123][00:02]副歌\n[00:01.5]第一句\n[00:03:45]第三句")
        assertTrue(result.timed)
        assertEquals(listOf(1500L, 2000L, 3450L, 20123L), result.lines.map { it.timeMs })
        assertEquals("副歌", result.lines.last().text)
    }

    @Test fun appliesGlobalOffsetEvenWhenTagIsLast() {
        val result = LyricParser.parse("[00:00.1]开场\n[00:01.25]下一句\n[offset:-500]")
        assertEquals(listOf(0L, 750L), result.lines.map { it.timeMs })
        assertEquals(1500L, LyricParser.parse("[offset:500]\n[00:01]一句").lines.single().timeMs)
    }

    @Test fun mergesTranslationsAndStripsWordTiming() {
        val result = LyricParser.parse("[00:01]<00:01.00>Hello <00:01.50>world\n[00:01]你好，世界\n[00:01]你好，世界")
        assertEquals(1, result.lines.size)
        assertEquals("Hello world\n你好，世界", result.lines.single().text)
    }

    @Test fun showsPlainLyricsAndHidesMetadata() {
        val result = LyricParser.parse("\uFEFF[ti:歌名]\r\n[ar:歌手]\r\n第一句\r\n第二句")
        assertFalse(result.timed)
        assertEquals(listOf("第一句", "第二句"), result.lines.map { it.text })
        assertEquals(-1, result.indexAt(1000))
        for (text in listOf("", "null", "NULL", "None", "[ti:纯音乐]\n[00:00]")) {
            assertTrue(LyricParser.parse(text).lines.isEmpty())
        }
    }

    @Test fun resolvesHighlightBeforeFirstLineAtBoundaryAndAfterSeekingBack() {
        val result = LyricParser.parse("[00:22.52]会在何处见到你\n[00:27.26]莫非前尘已注定\n[00:32.12]飞过时空的距离")
        assertEquals(-1, result.indexAt(0))
        assertEquals(0, result.indexAt(22520))
        assertEquals(1, result.indexAt(27260))
        assertEquals(2, result.indexAt(90000))
        assertEquals(0, result.indexAt(25000))
    }

    @Test fun keepsSameNamesByDifferentArtistsSeparate() {
        val a = Track(songName = "同名歌曲", singers = "甲", source = "QQMusicClient", identifier = "1")
        assertNotEquals(a.lyricKey(), a.copy(singers = "乙", identifier = "2").lyricKey())
        assertEquals(a.lyricKey(), a.copy(token = "新播放会话").lyricKey())
    }
}
