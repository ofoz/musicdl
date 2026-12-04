package com.dbas.soundflow.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 音源信息 */
@Serializable
data class Source(
    val id: String = "",
    val label: String = "",
    val short: String = "",
    val category: String = "",
    @kotlinx.serialization.SerialName("default") val isDefault: Boolean = false
)

/** 曲目（搜索结果 / 歌单曲目通用结构，字段与后端 track_to_payload 对齐） */
@Serializable
data class Track(
    val token: String = "",
    val source: String = "",
    @kotlinx.serialization.SerialName("source_label") val sourceLabel: String = "",
    @kotlinx.serialization.SerialName("source_short") val sourceShort: String = "",
    @kotlinx.serialization.SerialName("song_name") val songName: String = "未知曲目",
    val singers: String = "未知艺人",
    val album: String = "",
    val duration: String = "",
    @kotlinx.serialization.SerialName("file_size") val fileSize: String = "",
    val ext: String = "mp3",
    val lossless: Boolean = false,
    @kotlinx.serialization.SerialName("quality_type") val qualityType: String = "",
    @kotlinx.serialization.SerialName("quality_label") val qualityLabel: String = "",
    val identifier: String = "",
    @kotlinx.serialization.SerialName("cover_url") val coverUrl: String = "",
    @kotlinx.serialization.SerialName("has_lyric") val hasLyric: Boolean = false,
    val lyric: String = "",
    @kotlinx.serialization.SerialName("stream_url") val streamUrl: String = "",
    @kotlinx.serialization.SerialName("download_url") val downloadUrl: String = ""
)

/** 歌单 */
@Serializable
data class Playlist(
    val name: String = "未命名歌单",
    val tracks: List<Track> = emptyList(),
    val id: String = "",
    val source: String = "",
    @kotlinx.serialization.SerialName("source_label") val sourceLabel: String = "",
    @kotlinx.serialization.SerialName("cover_url") val coverUrl: String = "",
    val status: String = "ready",
    val hasCustomName: Boolean = false,
    val url: String = "",
    val errorMsg: String = "",
    @kotlinx.serialization.SerialName("source_key") val sourceKey: String = "",
    val platform: String = "",
    @kotlinx.serialization.SerialName("account_id") val accountId: String = "",
    @kotlinx.serialization.SerialName("platform_playlist_id") val platformPlaylistId: String = "",
    val relation: String = "",
    @kotlinx.serialization.SerialName("synced_at") val syncedAt: Long = 0
) {
    // 旧歌单继续按名称识别；平台镜像允许与本地歌单、其他来源同名。
    val stableKey: String get() = if (sourceKey.isNotBlank()) "account:$sourceKey" else "local:$name"
}

/** 第三方歌单解析结果 */
@Serializable
data class PlaylistParseResult(
    val source: String = "",
    @kotlinx.serialization.SerialName("source_label") val sourceLabel: String = "",
    val title: String = "",
    val count: Int = 0,
    val tracks: List<Track> = emptyList(),
    val error: String? = null
)

/** 第三方歌单解析请求体 */
@Serializable
data class PlayUrlRequest(val url: String)

/** 公开排行榜及可播放曲目，使用与搜索结果一致的音频接口。 */
@Serializable
data class MusicChart(
    val id: String = "",
    val platform: String = "qq",
    val tone: String = "mint",
    val title: String = "",
    val subtitle: String = "",
    val color: String = "#177e70",
    @kotlinx.serialization.SerialName("source_label") val sourceLabel: String = "QQ音乐"
)

@Serializable
data class ChartsResponse(val charts: List<MusicChart> = emptyList())

@Serializable
data class ChartDetail(
    val id: String = "",
    val title: String = "",
    val tracks: List<Track> = emptyList(),
    @kotlinx.serialization.SerialName("update_time") val updateTime: String = "",
    val stale: Boolean = false
)

/** 扫码同步数据（网页端 getFullBackupPayload 的结构） */
@Serializable
data class SyncPayload(
    val playlists: List<Playlist> = emptyList(),
    val preferences: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap())
)

@Serializable
data class SyncGetResponse(
    val success: Boolean = false,
    val data: SyncPayload? = null,
    val error: String? = null
)

/** 平台账号目录只含展示信息，不包含平台登录凭据。 */
@Serializable
data class AccountProfile(val id: String = "", val name: String = "")

@Serializable
data class AccountPlaylist(
    val id: String = "",
    val name: String = "",
    val kind: String = "",
    val count: Int? = null,
    @kotlinx.serialization.SerialName("cover_url") val coverUrl: String = ""
)

@Serializable
data class AccountPlatform(
    val id: String = "",
    val label: String = "",
    val profile: AccountProfile? = null,
    val catalog: List<AccountPlaylist> = emptyList()
)

@Serializable
data class AccountOverview(
    val platforms: List<AccountPlatform> = emptyList(),
    val job: AccountJob? = null
)

@Serializable
data class AccountQr(
    val id: String = "",
    val image: String = "",
    @kotlinx.serialization.SerialName("expires_at") val expiresAt: Long = 0,
    @kotlinx.serialization.SerialName("app_authorize_url") val appAuthorizeUrl: String? = null,
    val hint: String = ""
)

@Serializable
data class AccountPoll(val status: String = "", val profile: AccountProfile? = null)

@Serializable
data class AccountCatalog(val playlists: List<AccountPlaylist> = emptyList())

@Serializable
data class AccountJob(
    val id: String = "",
    val platform: String = "",
    val status: String = "",
    val total: Int = 0,
    val completed: Int = 0,
    val current: String = "",
    val tracks: Int = 0,
    val error: String = "",
    val errors: List<AccountJobError> = emptyList(),
    val warnings: List<AccountJobWarning> = emptyList(),
    @kotlinx.serialization.SerialName("started_at") val startedAt: Long = 0,
    val keys: List<String> = emptyList()
)

@Serializable
data class AccountJobError(val name: String = "", val error: String = "")

@Serializable
data class AccountJobResult(val job: AccountJob? = null, val playlists: List<Playlist> = emptyList())

@Serializable
data class AccountErrorResponse(val error: String = "")

val AppJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

@Serializable
data class AccountJobWarning(val name: String = "", @kotlinx.serialization.SerialName("message") val warning: String = "")

@Serializable
data class DiscoveryResponse(val playlists: List<Playlist> = emptyList())

@Serializable
data class TracksResponse(val tracks: List<Track> = emptyList(), val error: String? = null)

@Serializable
data class ResolveResponse(val track: Track? = null, val error: String? = null)

@Serializable
data class SyncCreateResponse(
    val success: Boolean = false,
    @kotlinx.serialization.SerialName("sync_code") val code: String = "",
    @kotlinx.serialization.SerialName("sync_url") val url: String = "",
    @kotlinx.serialization.SerialName("expires_in") val expiresIn: Int = 900,
    val error: String? = null
)
