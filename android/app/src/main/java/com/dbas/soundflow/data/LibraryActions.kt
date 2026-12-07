package com.dbas.soundflow.data

import java.security.SecureRandom

/** 与网页相同的曲目身份，避免重复收藏与平台镜像误编辑。 */
fun Track.favoriteKey(): String = if (identifier.isNotBlank()) "${source.trim()}|${identifier.trim()}"
    else "${source.trim()}|${songName.trim()}|${singers.trim()}"

fun List<Playlist>.isFavorite(track: Track): Boolean = any { playlist ->
    playlist.sourceKey.isBlank() && playlist.tracks.any { it.favoriteKey() == track.favoriteKey() }
}

fun toggleFavorite(playlists: List<Playlist>, track: Track): List<Playlist> {
    val key = track.favoriteKey()
    if (playlists.isFavorite(track)) return playlists.map { playlist ->
        if (playlist.sourceKey.isNotBlank()) playlist else playlist.copy(tracks = playlist.tracks.filter { it.favoriteKey() != key })
    }
    val target = playlists.firstOrNull { it.sourceKey.isBlank() && it.name == "我的私藏" }
        ?: Playlist("我的私藏", id = "pl_" + java.util.UUID.randomUUID(), hasCustomName = true)
    val updated = target.copy(tracks = listOf(track) + target.tracks)
    return if (target in playlists) playlists.map { if (it == target) updated else it } else listOf(updated) + playlists
}

enum class PlaylistSort(val label: String) { DEFAULT("默认排序"), NAME("名称"), COUNT("曲目数量"), SOURCE("来源平台") }
fun sortedPlaylists(playlists: List<Playlist>, mode: PlaylistSort): List<Playlist> = when (mode) {
    PlaylistSort.DEFAULT -> playlists
    PlaylistSort.NAME -> playlists.sortedWith(Comparator { a, b -> java.text.Collator.getInstance(java.util.Locale.CHINA).compare(a.name, b.name) })
    PlaylistSort.COUNT -> playlists.sortedByDescending { it.tracks.size }
    PlaylistSort.SOURCE -> playlists.sortedBy { it.platform.ifBlank { it.sourceLabel.ifBlank { it.source } } }
}

fun renamePlaylist(playlists: List<Playlist>, key: String, name: String): List<Playlist> {
    val clean = name.trim()
    require(clean.isNotEmpty() && clean.length <= 40) { "歌单名称需为 1～40 个字" }
    val target = playlists.first { it.stableKey == key }
    require(target.sourceKey.isBlank()) { "平台镜像请在原平台修改" }
    require(playlists.none { it.stableKey != key && it.sourceKey.isBlank() && it.name == clean }) { "已有同名本地歌单" }
    return playlists.map { if (it.stableKey == key) it.copy(name = clean, hasCustomName = true) else it }
}

object PlaylistDraw {
    private val random = SecureRandom()
    const val SHUFFLE_TICKS = 10
    const val SHUFFLE_INTERVAL_MS = 300L
    const val SHUFFLE_DURATION_MS = SHUFFLE_TICKS * SHUFFLE_INTERVAL_MS
    const val REVEAL_DURATION_MS = 800L
    const val MAX_DECK_SIZE = 36
    fun playable(playlists: List<Playlist>) = playlists.filter { it.status in listOf("", "ready") && it.tracks.any { t -> t.songName.isNotBlank() } }
    fun useNetwork(requestNetwork: Boolean, playlists: List<Playlist>) = requestNetwork || playable(playlists).isEmpty()
    fun choose(pool: List<Playlist>): Playlist { require(pool.isNotEmpty()) { "没有可抽取的歌单" }; return pool[random.nextInt(pool.size)] }
    fun deck(pool: List<Playlist>, winner: Playlist): List<Playlist> =
        listOf(winner) + pool.filter { it !== winner }.shuffled().take(MAX_DECK_SIZE - 1)
}

/** 清空设备歌单后，拒绝恢复旧任务的快照。 */
fun acceptAccountResult(job: AccountJob?, clearedAt: Long, blockedIds: Set<String>, startedIds: Set<String> = emptySet()): Boolean =
    job != null && job.id !in blockedIds && (job.id in startedIds || clearedAt == 0L || job.startedAt > clearedAt)

/** 导出纯元数据，避免把过期的流地址、会话令牌及大段歌词带到另一台设备。 */
fun Playlist.forBackup() = copy(
    // 网页的删除、重命名和抽卡按 id 操作；旧安卓歌单也必须补齐稳定标识。
    id = id.ifBlank { if (sourceKey.isNotBlank()) "account_$sourceKey" else "pl_android_" + java.util.UUID.nameUUIDFromBytes(stableKey.toByteArray(Charsets.UTF_8)) },
    tracks = tracks.map { it.copy(token = "", streamUrl = "", downloadUrl = "", lyric = "") }
)

/** 导入只替换仍在本机的任务，删除或清空后到达的响应不能恢复歌单。 */
fun finishPlaylistImport(current: List<Playlist>, taskId: String, parsed: PlaylistParseResult): List<Playlist> {
    val task = current.firstOrNull { it.id == taskId } ?: return current
    val ready = task.copy(name = if (task.hasCustomName) task.name else parsed.title.ifBlank { task.name },
        tracks = parsed.tracks, source = parsed.source, sourceLabel = parsed.sourceLabel, status = "ready", errorMsg = "")
    return mergePlaylists(current.filter { it.id != taskId }, listOf(ready), replaceLocal = true)
}

/** 搜索/榜单的当前流地址保留音源与音质；存储的元数据歌单重新激活。 */
fun requiresActivation(tracks: List<Track>, storedPlaylist: Boolean): Boolean =
    storedPlaylist || tracks.any { it.streamUrl.isBlank() }
