package com.dbas.soundflow.data

import org.junit.Assert.*
import org.junit.Test

class PlaylistMergeTest {
    @Test fun preservesSameNameAcrossSourcesAndUpdatesRenamedMirror() {
        val local = Playlist("收藏", listOf(Track(songName = "本地")))
        val first = Playlist("收藏", sourceKey = "one", platform = "netease")
        val second = Playlist("收藏", sourceKey = "two", platform = "qq")
        val merged = mergePlaylists(listOf(local, first), listOf(second))
        assertEquals(3, merged.size)
        val updated = mergePlaylists(merged, listOf(first.copy(name = "新的名字")))
        assertEquals(3, updated.size)
        assertEquals("新的名字", updated.single { it.sourceKey == "one" }.name)
        assertEquals(local, updated.single { it.sourceKey.isBlank() })
    }

    @Test fun replacesMirrorInsteadOfRestoringRemovedSongs() {
        val old = Playlist("收藏", listOf(Track(songName = "已移除")), sourceKey = "one")
        assertTrue(mergePlaylists(listOf(old), listOf(old.copy(tracks = emptyList()))).single().tracks.isEmpty())
    }

    @Test fun oldBackupStillMergesLocalSongs() {
        val old = Playlist("旧歌单", listOf(Track(songName = "甲", identifier = "a")))
        val newer = old.copy(tracks = listOf(Track(songName = "乙", identifier = "b")))
        assertEquals(2, mergePlaylists(listOf(old), listOf(newer)).single().tracks.size)
    }
}
