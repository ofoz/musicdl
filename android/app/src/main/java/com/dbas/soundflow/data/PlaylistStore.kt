package com.dbas.soundflow.data

import android.content.Context
import kotlinx.serialization.encodeToString

/** 本地歌单持久化（SharedPreferences + JSON） */
class PlaylistStore(context: Context) {

    private val prefs = context.getSharedPreferences("soundflow_playlists", Context.MODE_PRIVATE)

    fun load(): List<Playlist> {
        val raw = prefs.getString("playlists", null) ?: return emptyList()
        return runCatching { AppJson.decodeFromString<List<Playlist>>(raw) }.getOrDefault(emptyList())
    }

    fun save(playlists: List<Playlist>) {
        prefs.edit().putString("playlists", AppJson.encodeToString(playlists)).apply()
    }

    fun upsert(playlist: Playlist): List<Playlist> {
        val current = load().toMutableList()
        val idx = current.indexOfFirst { it.name == playlist.name }
        if (idx >= 0) current[idx] = playlist else current.add(0, playlist)
        save(current)
        return current
    }

    fun upsertAll(playlists: List<Playlist>): List<Playlist> {
        var current = load()
        for (p in playlists) current = upsert(p)
        return current
    }

    fun delete(name: String): List<Playlist> {
        val current = load().filter { it.name != name }
        save(current)
        return current
    }
}
