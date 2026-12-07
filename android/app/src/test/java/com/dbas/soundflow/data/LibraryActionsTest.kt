package com.dbas.soundflow.data

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString

class LibraryActionsTest {
    private val song = Track(songName = "晴天", singers = "周杰伦", source = "QQMusicClient", identifier = "123")

    @Test fun favoriteIgnoresMirrorsAndRemovesFromAllLocalLists() {
        val mirror = Playlist("我喜欢", listOf(song), sourceKey = "account")
        val added = toggleFavorite(listOf(mirror), song)
        assertTrue(added.isFavorite(song))
        assertEquals("我的私藏", added.first().name)
        val multiple = added + Playlist("周末", listOf(song.copy(token = "renewed")))
        val removed = toggleFavorite(multiple, song)
        assertFalse(removed.isFavorite(song))
        assertEquals(listOf(song), removed.single { it.sourceKey == "account" }.tracks)
    }

    @Test fun renameRejectsDuplicatesAndMirrorsWithoutLosingTracks() {
        val lists = listOf(Playlist("一", listOf(song)), Playlist("二"), Playlist("镜像", sourceKey = "one"))
        assertTrue(runCatching { renamePlaylist(lists, "local:一", "二") }.isFailure)
        assertTrue(runCatching { renamePlaylist(lists, "account:one", "新名称") }.isFailure)
        assertEquals(song, renamePlaylist(lists, "local:一", "  新名字  ").first().tracks.single())
    }

    @Test fun sortingDoesNotMutateDefaultOrder() {
        val lists = listOf(Playlist("B"), Playlist("A", listOf(song)))
        assertEquals("A", sortedPlaylists(lists, PlaylistSort.NAME).first().name)
        assertEquals("A", sortedPlaylists(lists, PlaylistSort.COUNT).first().name)
        assertEquals("B", sortedPlaylists(lists, PlaylistSort.DEFAULT).first().name)
    }

    @Test fun randomFallbackAndExpandedDeckAlwaysIncludeWinnerFromFullPool() {
        assertTrue(PlaylistDraw.useNetwork(false, listOf(Playlist("空歌单"))))
        assertTrue(PlaylistDraw.useNetwork(false, listOf(Playlist("解析失败", listOf(song), status = "error"))))
        val pool = (0..39).map { Playlist("歌单 $it", listOf(song)) }
        assertFalse(PlaylistDraw.useNetwork(false, pool))
        assertFalse(PlaylistDraw.useNetwork(false, listOf(pool.first().copy(status = ""))))
        assertTrue(PlaylistDraw.useNetwork(true, pool))
        val last = pool.last()
        repeat(30) {
            val deck = PlaylistDraw.deck(pool, last)
            assertEquals(PlaylistDraw.MAX_DECK_SIZE, deck.size)
            assertSame(last, deck.first())
            assertEquals(1, deck.count { it === last })
            assertEquals(PlaylistDraw.MAX_DECK_SIZE, deck.distinct().size)
            assertTrue(PlaylistDraw.choose(pool) in pool)
        }
    }

    @Test fun clearRejectsOldJobsIncludingJobsRestoredAfterRestart() {
        assertFalse(acceptAccountResult(AccountJob(id = "old", startedAt = 100), 101, emptySet()))
        assertFalse(acceptAccountResult(AccountJob(id = "old", startedAt = 200), 101, setOf("old")))
        assertFalse(acceptAccountResult(AccountJob(id = "unknown"), 101, emptySet()))
        assertTrue(acceptAccountResult(AccountJob(id = "new", startedAt = 102), 101, setOf("old")))
        assertTrue(acceptAccountResult(AccountJob(id = "new", startedAt = 90), 101, setOf("old"), setOf("new")))
        assertFalse(acceptAccountResult(AccountJob(id = "old", startedAt = 90), 101, setOf("old"), setOf("old")))
    }

    @Test fun backupRoundTripPreservesMirrorIdentityAndWebPreferences() {
        val raw = """{"playlists":[{"name":"收藏","source_key":"abc","platform":"qq","tracks":[{"song_name":"晴天","identifier":"123"}]}],"preferences":{"format":"flac","include_lrc":true}}"""
        val payload = (SyncContent.parse(raw) as SyncContent.Backup).payload
        val restored = (SyncContent.parse(AppJson.encodeToString(payload)) as SyncContent.Backup).payload
        assertEquals(payload, restored)
        assertEquals("account:abc", restored.playlists.single().stableKey)
        assertTrue(restored.playlists.single().tracks.single().streamUrl.isBlank())
    }

    @Test fun androidCompactCodeIsReadableByWebCompatibleParser() {
        val source = Playlist("中文 + 收藏", listOf(song), sourceKey = "abc", platform = "qq", syncedAt = 123)
        val backup = SyncPayload(listOf(source))
        val restored = (SyncContent.parse(SyncContent.compact(backup)) as SyncContent.Backup).payload
        assertEquals(source.name, restored.playlists.single().name)
        assertEquals(source.sourceKey, restored.playlists.single().sourceKey)
        assertEquals(song.favoriteKey(), restored.playlists.single().tracks.single().favoriteKey())
    }

    @Test fun exportStripsTransientPlaybackDataOnly() {
        val original = Playlist("我的歌单", listOf(song.copy(token = "old", streamUrl = "/api/stream/old", downloadUrl = "/api/download/old", lyric = "歌词", coverUrl = "https://example.com/cover.jpg")))
        val exported = original.forBackup().tracks.single()
        assertTrue(exported.token.isEmpty() && exported.streamUrl.isEmpty() && exported.downloadUrl.isEmpty() && exported.lyric.isEmpty())
        assertEquals(song.favoriteKey(), exported.favoriteKey())
        assertEquals(original.tracks.single().coverUrl, exported.coverUrl)
        assertEquals("old", original.tracks.single().token)
        assertTrue(original.forBackup().id.isNotBlank())
        assertEquals(original.forBackup().id, original.forBackup().id)
        assertNotEquals(Playlist("另一个歌单").forBackup().id, original.forBackup().id)
    }

    @Test fun queuedImportsKeepCustomNamesAndDoNotResurrectDeletedTasks() {
        val pending = Playlist("我的名字", id = "task1", hasCustomName = true, status = "parsing", url = "https://example.com/playlist")
        val parsed = PlaylistParseResult(title = "平台名字", tracks = listOf(song), source = "QQMusicClient")
        val finished = finishPlaylistImport(listOf(pending), "task1", parsed).single()
        assertEquals("我的名字", finished.name)
        assertEquals("ready", finished.status)
        assertEquals("task1", finished.id)
        assertEquals(song, finished.tracks.single())
        assertTrue(finishPlaylistImport(emptyList(), "task1", parsed).isEmpty())
        assertEquals("平台名字", finishPlaylistImport(listOf(pending.copy(hasCustomName = false)), "task1", parsed).single().name)
    }

    @Test fun currentSearchKeepsResolvedStreamWhileSavedListsReactivate() {
        val current = song.copy(streamUrl = "/api/stream/fresh", lossless = true)
        assertFalse(requiresActivation(listOf(current), storedPlaylist = false))
        assertTrue(requiresActivation(listOf(current), storedPlaylist = true))
        assertTrue(requiresActivation(listOf(song), storedPlaylist = false))
    }

    @Test fun partialWarningsDecodeActualServerField() {
        val job = AppJson.decodeFromString<AccountJob>("""{"warnings":[{"name":"汽水收藏","message":"平台标记 20 首，接口可读取 12 首"}]}""")
        assertTrue(job.warnings.single().warning.contains("12"))
    }
}
