package com.dbas.soundflow.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun acceptsSixDigitsAndPreservesLeadingZeros() {
        val content = SyncContent.parse("000123") as SyncContent.Remote
        assertEquals("000123", content.token)
        assertEquals(BASE_URL, content.baseUrl)
    }

    @Test fun importedPlaylistsAreWrittenToDiskAndMerged() {
        val name = "sync_device_test"
        val prefs = context.getSharedPreferences(name, 0)
        prefs.edit().clear().commit()
        try {
            val content = SyncContent.parse("""{"playlists":[{"name":"测试歌单","tracks":[]}]}""") as SyncContent.Backup
            PlaylistStore(context, name).upsertAll(content.payload.playlists)
            PlaylistStore(context, name).upsert(Playlist("第二个歌单"))
            PlaylistStore(context, name).upsertAll(listOf(Playlist("测试歌单", listOf(Track(songName = "原有曲目")))))
            PlaylistStore(context, name).upsertAll(listOf(Playlist("测试歌单", listOf(Track(songName = "新增曲目")))))
            assertEquals(2, PlaylistStore(context, name).load().first { it.name == "测试歌单" }.tracks.size)
            assertEquals(2, PlaylistStore(context, name).load().size)
            assertTrue(File(context.applicationInfo.dataDir, "shared_prefs/$name.xml").readText().contains("playlists"))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    /** adb 分两次启动测试进程，验证进程退出后仍可读取；不写入用户正式歌单。 */
    @Test fun survivesProcessRestartWhenRequested() {
        val phase = InstrumentationRegistry.getArguments().getString("persistencePhase") ?: return
        val name = "sync_restart_test"
        val store = PlaylistStore(context, name)
        if (phase == "write") store.upsertAll(listOf(Playlist("跨进程保存验证")))
        if (phase == "read") {
            try { assertEquals("跨进程保存验证", store.load().single().name) }
            finally { context.getSharedPreferences(name, 0).edit().clear().commit() }
        }
    }
}
