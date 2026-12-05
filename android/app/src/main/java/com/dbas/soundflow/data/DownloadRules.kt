package com.dbas.soundflow.data

import java.net.URI
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RuntimeConfig(@SerialName("allow_download") val allowDownload: Boolean = false)

@Serializable
data class DownloadTicket(val url: String = "", val headers: Map<String, String> = emptyMap(), val ext: String = "")

class DownloadDisabledException : IllegalStateException("本站已关闭下载，仅支持在线收听")

@Serializable
data class DownloadRecord(
    val key: String,
    val track: Track,
    val status: String = "queued",
    val managerId: Long = 0,
    val filename: String = "",
    val message: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val forceRefresh: Boolean = false
)

object DownloadRules {
    private val extensions = setOf("mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "ape", "webm", "aiff")
    val active = setOf("queued", "resolving", "downloading")

    fun key(track: Track): String = MessageDigest.getInstance("SHA-256")
        .digest(track.favoriteKey().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    // 不保存歌词、过期地址或大段搜索结果，避免后台任务数据超限。
    fun metadata(track: Track) = Track(token = track.token, source = track.source, identifier = track.identifier,
        songName = track.songName, singers = track.singers, album = track.album, ext = track.ext)

    fun directUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        val server = URI(BASE_URL).host
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.host != server && uri.userInfo == null &&
            !uri.path.orEmpty().startsWith("/api/") && uri.host !in setOf("localhost", "127.0.0.1", "::1")
    }.getOrDefault(false)

    /** 文件签名优先，避免把 FLAC 只改后缀存成 MP3；不进行转码。 */
    fun extension(prefix: ByteArray, contentType: String, url: String, hint: String): String {
        fun starts(value: String, offset: Int = 0) = prefix.size >= offset + value.length &&
            value.indices.all { prefix[it + offset].toInt() and 255 == value[it].code }
        val signed = when {
            starts("fLaC") -> "flac"
            starts("ID3") -> "mp3"
            starts("RIFF") && starts("WAVE", 8) -> "wav"
            starts("OggS") -> if (String(prefix, Charsets.ISO_8859_1).contains("OpusHead")) "opus" else "ogg"
            starts("MAC ") -> "ape"
            starts("FORM") && (starts("AIFF", 8) || starts("AIFC", 8)) -> "aiff"
            starts("ftyp", 4) -> "m4a"
            prefix.size >= 2 && prefix[0].toInt() and 255 == 255 && prefix[1].toInt() and 0xf6 == 0xf0 -> "aac"
            prefix.size >= 2 && prefix[0].toInt() and 255 == 255 && prefix[1].toInt() and 0xe0 == 0xe0 -> "mp3"
            else -> ""
        }
        if (signed.isNotBlank()) return signed
        val text = String(prefix, Charsets.ISO_8859_1).trimStart()
        require(!text.startsWith("<") && !text.startsWith("{") && !text.startsWith("#EXTM3U")) { "音源没有返回可下载的音频文件" }
        val mime = contentType.substringBefore(';').trim().lowercase()
        require(!mime.startsWith("text/") && !mime.contains("json") && !mime.contains("mpegurl")) { "音源没有返回可下载的音频文件" }
        val byType = when (mime) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
            "audio/aac", "audio/aacp" -> "aac"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/ape", "audio/x-ape" -> "ape"
            "audio/webm" -> "webm"
            "audio/aiff", "audio/x-aiff" -> "aiff"
            else -> ""
        }
        if (byType.isNotBlank()) return byType
        val pathExt = runCatching { URI(url).path.substringAfterLast('.').lowercase() }.getOrDefault("")
        return pathExt.takeIf { it in extensions } ?: hint.lowercase().takeIf { it in extensions }
            ?: error("无法识别原始音频格式，请稍后重试")
    }

    fun filename(track: Track, ext: String, suffix: String): String {
        require(ext in extensions)
        fun clean(value: String) = value.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }
            .joinToString("").trim().trim('.')
        fun limit(value: String, bytes: Int): String {
            val result = StringBuilder()
            var used = 0
            var offset = 0
            while (offset < value.length) {
                val point = value.codePointAt(offset)
                val chars = String(Character.toChars(point))
                val count = chars.toByteArray(Charsets.UTF_8).size
                if (used + count > bytes) break
                result.append(chars); used += count; offset += Character.charCount(point)
            }
            return result.toString()
        }
        val title = limit(clean(track.songName).ifBlank { "未知曲目" }, 120)
        val singer = limit(clean(track.singers), 80)
        return listOf(title, singer).filter { it.isNotBlank() }.joinToString(" - ") + "_$suffix.$ext"
    }
}
