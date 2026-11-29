package com.dbas.soundflow.data

import android.content.Context
import kotlinx.serialization.encodeToString
import java.io.IOException

/** 本地歌单持久化（SharedPreferences + JSON） */
class PlaylistStore(context: Context, preferenceName: String = "soundflow_playlists") {

    private val prefs = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)

    fun load(): List<Playlist> {
        val raw = prefs.getString("playlists", null) ?: return emptyList()
        return runCatching { AppJson.decodeFromString<List<Playlist>>(raw) }.getOrDefault(emptyList())
    }

    fun save(playlists: List<Playlist>) {
        // 调用方在 IO 线程执行；确认落盘后再提示导入成功。
        if (!prefs.edit().putString("playlists", AppJson.encodeToString(playlists)).commit()) {
            throw IOException("歌单保存失败，请检查手机存储空间后重试")
        }
    }

    fun upsert(playlist: Playlist): List<Playlist> {
        val current = load().toMutableList()
        val idx = current.indexOfFirst { it.name == playlist.name }
        if (idx >= 0) current[idx] = playlist else current.add(0, playlist)
        save(current)
        return current
    }

    fun upsertAll(playlists: List<Playlist>): List<Playlist> {
        val current = load().toMutableList()
        for (playlist in playlists) {
            val index = current.indexOfFirst { it.name == playlist.name }
            if (index >= 0) {
                val tracks = (current[index].tracks + playlist.tracks).distinctBy {
                    if (it.identifier.isNotBlank()) "${it.source}|${it.identifier}"
                    else "${it.source}|${it.songName}|${it.singers}"
                }
                current[index] = playlist.copy(tracks = tracks)
            } else current.add(0, playlist)
        }
        save(current)
        return current
    }

    fun delete(name: String): List<Playlist> {
        val current = load().filter { it.name != name }
        save(current)
        return current
    }
}
