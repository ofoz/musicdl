package com.dbas.soundflow.data

/** 平台镜像完整替换，避免恢复已在平台删除的曲目；本地歌单保留合并行为。 */
internal fun mergePlaylists(current: List<Playlist>, incoming: List<Playlist>, replaceLocal: Boolean = false): List<Playlist> {
    val result = current.toMutableList()
    for (playlist in incoming) {
        val index = result.indexOfFirst { it.stableKey == playlist.stableKey }
        if (index < 0) result.add(0, playlist)
        else if (playlist.sourceKey.isNotBlank() || replaceLocal) result[index] = playlist
        else {
            val tracks = (result[index].tracks + playlist.tracks).distinctBy {
                if (it.identifier.isNotBlank()) "${it.source}|${it.identifier}"
                else "${it.source}|${it.songName}|${it.singers}"
            }
            result[index] = playlist.copy(tracks = tracks)
        }
    }
    return result
}
