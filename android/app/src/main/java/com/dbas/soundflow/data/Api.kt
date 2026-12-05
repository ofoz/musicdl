package com.dbas.soundflow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** 后端地址（已部署服务器） */
const val BASE_URL = "https://music.dbas.fun"

object Api {

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** SSE 需要关闭读超时 */
    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun absolute(url: String): String = when {
        url.startsWith("http") -> url
        url.startsWith("/") -> BASE_URL + url
        else -> "$BASE_URL/$url"
    }

    private suspend inline fun <reified T> getChartJson(path: String): T = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url("$BASE_URL$path").build()).execute().use { response ->
            val raw = response.body?.string() ?: error("服务返回空数据，请重试")
            check(response.isSuccessful) {
                runCatching { json.decodeFromString<AccountErrorResponse>(raw).error }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: "内容暂时无法加载，请稍后重试"
            }
            json.decodeFromString<T>(raw)
        }
    }

    suspend fun charts(): List<MusicChart> = getChartJson<ChartsResponse>("/api/charts").charts

    suspend fun runtimeConfig(): RuntimeConfig = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url("$BASE_URL/api/config").header("Cache-Control", "no-cache").build())
        call.timeout().timeout(5, TimeUnit.SECONDS)
        call.execute().use { response ->
            check(response.isSuccessful) { "配置暂不可用" }
            json.decodeFromString<RuntimeConfig>(response.body?.string().orEmpty())
        }
    }

    suspend fun prepareDownload(track: Track, refresh: Boolean = false): DownloadTicket = withContext(Dispatchers.IO) {
        val payload = JsonObject(json.encodeToJsonElement(DownloadRules.metadata(track)).jsonObject +
            ("refresh" to JsonPrimitive(refresh)))
        client.newCall(Request.Builder().url("$BASE_URL/api/download/prepare")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()).execute().use { response ->
            if (response.code == 403) throw DownloadDisabledException()
            check(response.code != 404) { "服务器尚未更新下载功能，请先更新服务器" }
            val raw = response.body?.string().orEmpty()
            check(response.isSuccessful) { "这首歌暂时无法下载，请稍后重试" }
            json.decodeFromString<DownloadTicket>(raw).also {
                check(DownloadRules.directUrl(it.url)) { "未取得音源直链，已停止下载" }
            }
        }
    }

    suspend fun chart(id: String): ChartDetail = getChartJson("/api/charts/$id")

    suspend fun discover(): List<Playlist> = getChartJson<DiscoveryResponse>("/api/discover/playlists").playlists
    suspend fun discoveryDetail(id: String): Playlist {
        require(id.matches(Regex("[0-9]+"))) { "歌单编号无效" }
        return getChartJson("/api/discover/playlists/$id")
    }

    private suspend inline fun <reified T> postJson(path: String, body: String): T = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url("$BASE_URL$path")
            .post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            check(response.isSuccessful) { "请求失败（HTTP ${response.code}），请重试" }
            json.decodeFromString<T>(raw)
        }
    }

    suspend fun activate(tracks: List<Track>): List<Track> {
        val result = postJson<TracksResponse>("/api/playlist/activate", json.encodeToString(TracksResponse(tracks)))
        check(result.tracks.size == tracks.size) { result.error ?: "歌单曲目加载不完整，请重试" }
        return result.tracks
    }

    suspend fun resolve(track: Track): Track {
        val result = postJson<ResolveResponse>("/api/track/resolve", json.encodeToString(track))
        return result.track ?: error(result.error ?: "这首歌暂时无法播放")
    }

    suspend fun syncCreate(payload: SyncPayload): SyncCreateResponse {
        val result = postJson<SyncCreateResponse>("/api/sync/create", json.encodeToString(payload))
        check(result.success && result.code.matches(Regex("[0-9]{6}")) && result.url.isNotBlank()) {
            result.error ?: "同步码生成失败，请重试"
        }
        return result
    }

    /** 携带曲目元数据，服务器重启或旧歌单 token 失效时也能查找歌词。 */
    suspend fun lyrics(track: Track): String = withContext(Dispatchers.IO) {
        val url = HttpUrlCompat.build("$BASE_URL/api/lyric/${track.token.ifBlank { "metadata" }}", mapOf(
            "source" to track.source,
            "song_name" to track.songName,
            "singers" to track.singers,
            "song_id" to track.identifier
        ))
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful) { "歌词加载失败，请重试" }
            json.decodeFromString<LyricResponse>(response.body?.string() ?: error("歌词返回空数据")).lyric
        }
    }

    /** 音源列表 */
    suspend fun sources(): List<Source> = getChartJson<SourcesResponse>("/api/sources").sources

    /** SSE 流式搜索：逐条回调结果，直到 done */
    fun searchStream(keyword: String, sources: List<String> = emptyList()): Flow<SseEvent> =
        callbackFlow {
            val urlBuilder = HttpUrlCompat.build("$BASE_URL/api/search/stream", mapOf(
                "q" to keyword,
                "sources" to sources.joinToString(",")
            ))
            val call = sseClient.newCall(Request.Builder().url(urlBuilder).build())

            val thread = Thread {
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            trySend(SseEvent.Error("搜索失败 HTTP ${resp.code}"))
                            close()
                            return@use
                        }
                        val src = resp.body!!.source()
                        var event = ""
                        while (true) {
                            val line = src.readUtf8Line() ?: break
                            when {
                                line.startsWith("event: ") -> event = line.substring(7).trim()
                                line.startsWith("data: ") -> {
                                    val data = line.substring(6)
                                    when (event) {
                                        "result" -> runCatching {
                                            json.decodeFromString<Track>(data)
                                        }.onSuccess { trySend(SseEvent.Result(it)) }
                                        "done" -> {
                                            trySend(SseEvent.Done)
                                            close()
                                            return@use
                                        }
                                    }
                                    event = ""
                                }
                            }
                        }
                        trySend(SseEvent.Done)
                        close()
                    }
                } catch (e: Exception) {
                    if (!call.isCanceled()) trySend(SseEvent.Error(NetworkErrors.message(e, "搜索失败，请重试")))
                    close()
                }
            }
            thread.isDaemon = true
            thread.start()

            awaitClose { call.cancel() }
        }

    /** 解析第三方歌单链接 */
    suspend fun parsePlaylist(url: String): PlaylistParseResult = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(PlayUrlRequest(url.trim()))
            val resp = client.newCall(
                Request.Builder()
                    .url("$BASE_URL/api/playlist/parse")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
            ).execute()
            resp.use { r ->
                json.decodeFromString<PlaylistParseResult>(r.body?.string() ?: "{}")
            }
        }.getOrElse { PlaylistParseResult(error = NetworkErrors.message(it, "解析失败")) }
    }

    /** 扫码同步：通过短 token 拉取歌单配置（baseUrl 支持二维码内的任意 host） */
    suspend fun syncGet(token: String, baseUrl: String = BASE_URL): SyncGetResponse =
        withContext(Dispatchers.IO) {
            runCatching {
                val resp = client.newCall(
                    Request.Builder().url("$baseUrl/api/sync/get/$token").build()
                ).execute()
                resp.use { r ->
                    json.decodeFromString<SyncGetResponse>(r.body?.string() ?: "{}")
                }
            }.getOrElse { SyncGetResponse(error = NetworkErrors.message(it, "同步失败")) }
        }

    sealed class SseEvent {
        data class Result(val track: Track) : SseEvent()
        object Done : SseEvent()
        data class Error(val message: String) : SseEvent()
    }
}

@Serializable
private class SourcesResponse(val sources: List<Source> = emptyList())

@Serializable
private data class LyricResponse(val lyric: String = "")

/** java.net.URLEncoder 的简单封装（避免 import 冲突） */
private object HttpUrlCompat {
    fun build(base: String, params: Map<String, String>): String {
        val query = params.entries
            .filter { it.value.isNotEmpty() }
            .joinToString("&") {
                "${java.net.URLEncoder.encode(it.key, "UTF-8")}=${java.net.URLEncoder.encode(it.value, "UTF-8")}"
            }
        return if (query.isEmpty()) base else "$base?$query"
    }
}
