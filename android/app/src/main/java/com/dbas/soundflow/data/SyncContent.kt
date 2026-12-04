package com.dbas.soundflow.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okio.ByteString.Companion.decodeBase64
import java.net.URLEncoder
import okio.ByteString.Companion.encodeUtf8
import kotlinx.serialization.json.*
import java.net.URI
import java.net.URLDecoder

/** 与网页 handleScannedResult 对齐：云端同步链接、SF1 紧凑码、JSON 备份。 */
internal sealed class SyncContent {
    data class Remote(val baseUrl: String, val token: String) : SyncContent()
    data class Backup(val payload: SyncPayload) : SyncContent()

    companion object {
        fun compact(payload: SyncPayload): String {
            val root = buildJsonObject {
                put("p", payload.preferences)
                putJsonArray("l") {
                    payload.playlists.forEach { playlist -> add(buildJsonObject {
                        put("n", playlist.name); put("k", playlist.sourceKey); put("s", playlist.platform)
                        put("a", playlist.accountId); put("i", playlist.platformPlaylistId)
                        put("r", playlist.relation); put("u", playlist.syncedAt)
                        putJsonArray("t") { playlist.tracks.forEach { track -> add(buildJsonArray {
                            add(track.songName); add(track.singers); add(track.source); add(track.identifier); add(track.duration); add(track.album)
                        }) } }
                    }) }
                }
            }
            return "SF1:" + URLEncoder.encode(root.toString(), "UTF-8").replace("+", "%20").encodeUtf8().base64()
        }

        fun parse(raw: String): SyncContent {
            val text = raw.trim()
            require(text.isNotEmpty()) { "请输入六位数字同步码或同步链接" }
            if (text.startsWith("SF1:")) {
                val bytes = text.removePrefix("SF1:").decodeBase64()
                    ?: throw IllegalArgumentException("离线歌单二维码内容不完整")
                // 网页使用 btoa(encodeURIComponent(JSON.stringify(payload)))，不是直接编码 JSON。
                val compact = AppJson.parseToJsonElement(URLDecoder.decode(bytes.utf8(), "UTF-8")) as? JsonObject
                    ?: throw IllegalArgumentException("离线歌单格式无效")
                val lists = compact["l"] as? JsonArray ?: throw IllegalArgumentException("二维码中没有歌单")
                val playlists = lists.mapIndexed { index, element ->
                    val pl = element as? JsonObject ?: throw IllegalArgumentException("歌单内容无效")
                    val tracks = (pl["t"] as? JsonArray).orEmpty().map { track ->
                        val values = track as? JsonArray ?: throw IllegalArgumentException("曲目内容无效")
                        fun value(i: Int, fallback: String = "") =
                            (values.getOrNull(i) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallback
                        Track(songName = value(0, "未知曲目"), singers = value(1, "未知歌手"),
                            source = value(2, "QQMusicClient"), identifier = value(3),
                            duration = value(4, "00:00"), album = value(5))
                    }
                    fun field(key: String) = (pl[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val sourceKey = field("k")
                    Playlist(name = field("n").ifBlank { "同步歌单 ${index + 1}" }, tracks = tracks,
                        id = if (sourceKey.isNotBlank()) "account_$sourceKey" else "",
                        sourceKey = sourceKey, platform = field("s"), accountId = field("a"),
                        platformPlaylistId = field("i"), relation = field("r"), syncedAt = field("u").toLongOrNull() ?: 0)
                }
                return Backup(SyncPayload(playlists, compact["p"] as? JsonObject ?: JsonObject(emptyMap())))
            }
            if (text.startsWith("{")) {
                val root = AppJson.parseToJsonElement(text) as? JsonObject
                require(root?.get("playlists") is JsonArray) { "二维码中没有歌单数据" }
                return Backup(AppJson.decodeFromString<SyncPayload>(text))
            }
            if (text.contains("#sync=")) {
                val token = text.substringAfter("#sync=").substringBefore('&').trim()
                require(token.matches(Regex("[a-zA-Z0-9_-]{6,128}"))) { "同步码格式无效" }
                val base = if (text.startsWith("#sync=")) BASE_URL else {
                    val uri = URI(text)
                    require(uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                        "同步链接地址无效"
                    }
                    "${uri.scheme}://${uri.rawAuthority}${uri.rawPath.orEmpty().trimEnd('/')}"
                }
                return Remote(base, token)
            }
            if (text.matches(Regex("(?:[0-9]{6}|[a-fA-F0-9]{12})"))) return Remote(BASE_URL, text)
            throw IllegalArgumentException("请输入六位数字同步码或完整同步链接")
        }
    }
}
