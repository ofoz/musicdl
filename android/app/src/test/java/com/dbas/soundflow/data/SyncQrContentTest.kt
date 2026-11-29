package com.dbas.soundflow.data

import java.net.URLEncoder
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class SyncQrContentTest {
    @Test fun parsesSyncLinksAndCodes() {
        assertEquals(SyncQrContent.Remote(BASE_URL, "123456abcdef"), SyncQrContent.parse("123456abcdef"))
        assertEquals(SyncQrContent.Remote(BASE_URL, "123456abcdef"), SyncQrContent.parse("#sync=123456abcdef"))
        assertEquals(SyncQrContent.Remote("https://music.dbas.fun", "123456abcdef"),
            SyncQrContent.parse("https://music.dbas.fun/#sync=123456abcdef&extra=1"))
    }

    @Test fun parsesWebCompactCodeWithChineseAndLiteralPlus() {
        val json = """{"l":[{"n":"歌单 + 周末","t":[["晴天","周杰伦","QQMusicClient","abc","04:29","叶惠美"]]}],"p":{}}"""
        // encodeURIComponent 把空格编码为 %20，字面加号编码为 %2B。
        val encoded = URLEncoder.encode(json, "UTF-8").replace("+", "%20").encodeUtf8().base64()
        val content = SyncQrContent.parse("SF1:$encoded") as SyncQrContent.Backup
        assertEquals("歌单 + 周末", content.payload.playlists.single().name)
        assertEquals("晴天", content.payload.playlists.single().tracks.single().songName)
        assertEquals("abc", content.payload.playlists.single().tracks.single().identifier)
    }

    @Test fun parsesJsonBackupIgnoringWebOnlyFields() {
        val content = SyncQrContent.parse("""{"playlists":[{"id":"web1","name":"收藏","tracks":[]}],"preferences":{"theme":"dark"}}""") as SyncQrContent.Backup
        assertEquals("收藏", content.payload.playlists.single().name)
    }

    @Test fun rejectsUnrelatedOrBrokenQrContent() {
        for (raw in listOf("", "https://example.com", "javascript:alert(1)#sync=abcdef", "SF1:broken", "{}", "https://user@host/#sync=abcdef")) {
            assertTrue("应拒绝无效内容", runCatching { SyncQrContent.parse(raw) }.isFailure)
        }
    }
}
