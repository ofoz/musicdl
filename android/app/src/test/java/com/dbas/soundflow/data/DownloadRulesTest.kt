package com.dbas.soundflow.data

import org.junit.Assert.*
import org.junit.Test

class DownloadRulesTest {
    @Test fun actualFileSignatureBeatsStaleTrackAndResponseMetadata() {
        assertEquals("flac", DownloadRules.extension("fLaCxxxx".toByteArray(), "audio/mpeg", "https://cdn.test/a.mp3", "mp3"))
        assertEquals("mp3", DownloadRules.extension("ID3xxxxx".toByteArray(), "audio/flac", "https://cdn.test/a.flac", "flac"))
        assertEquals("wav", DownloadRules.extension("RIFF0000WAVE".toByteArray(), "", "https://cdn.test/audio", "mp3"))
        assertEquals("m4a", DownloadRules.extension(byteArrayOf(0, 0, 0, 32) + "ftypM4A ".toByteArray(), "", "https://cdn.test/a", "mp3"))
        assertEquals("ogg", DownloadRules.extension("OggSdata".toByteArray(), "", "https://cdn.test/a", ""))
        assertEquals("opus", DownloadRules.extension("OggS0000OpusHead".toByteArray(), "", "https://cdn.test/a", ""))
        assertEquals("aac", DownloadRules.extension(byteArrayOf(0xff.toByte(), 0xf1.toByte()), "", "https://cdn.test/a", ""))
    }

    @Test fun genericResponsesUseOriginalExtensionAndNeverTranscode() {
        assertEquals("flac", DownloadRules.extension(byteArrayOf(1), "application/octet-stream", "https://cdn.test/a.FLAC?key=1", "mp3"))
        assertEquals("aac", DownloadRules.extension(byteArrayOf(1), "audio/aac", "https://cdn.test/audio", "mp3"))
        assertEquals("ape", DownloadRules.extension(byteArrayOf(1), "", "https://cdn.test/audio", "ape"))
        for (type in listOf("text/html", "application/json", "application/vnd.apple.mpegurl")) {
            try { DownloadRules.extension("error".toByteArray(), type, "https://cdn.test/a.mp3", "mp3"); fail("不能把错误页保存成歌曲") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun downloadIdentitySurvivesTokenRefreshAndRemainsSourceSpecific() {
        val song = Track(source = "QQMusicClient", identifier = "mid", songName = "歌曲")
        assertEquals(DownloadRules.key(song), DownloadRules.key(song.copy(token = "new", ext = "flac")))
        assertNotEquals(DownloadRules.key(song), DownloadRules.key(song.copy(source = "NeteaseMusicClient")))
        assertEquals(1, listOf(song, song.copy(token = "new")).distinctBy(DownloadRules::key).size)
        assertTrue(DownloadRules.metadata(song.copy(lyric = "歌词", downloadUrl = "secret")).lyric.isEmpty())
    }

    @Test fun rejectsServerRelayAndUsesSafeOriginalFilename() {
        assertTrue(DownloadRules.directUrl("https://cdn.example.test/audio.flac"))
        for (url in listOf("$BASE_URL/api/stream/token?download=1", "https://cdn.test/api/stream/t", "http://cdn.test/a", "file:///a", "https://localhost/a")) {
            assertFalse(DownloadRules.directUrl(url))
        }
        val filename = DownloadRules.filename(Track(songName = "../a:b/测试", singers = "歌手\n<>"), "flac", "test")
        assertTrue(filename.endsWith(".flac"))
        assertFalse(filename.contains('/'))
        assertFalse(filename.contains(':'))
        assertFalse(filename.contains('\n'))
        val longName = DownloadRules.filename(Track(songName = "中文😀".repeat(100), singers = "演唱者😀".repeat(100)), "flac", "abcdef_1765023456789")
        assertTrue(longName.toByteArray(Charsets.UTF_8).size <= 255)
        assertTrue(longName.endsWith(".flac"))
    }
}
