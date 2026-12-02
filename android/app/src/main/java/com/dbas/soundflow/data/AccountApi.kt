package com.dbas.soundflow.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 原生端账号 API。服务端只保存加密的平台凭据，本地仅保存 Keystore 加密的设备会话。 */
class AccountApi(context: Context) {
    private val sessionStore = AccountSessionStore(context.applicationContext)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    @Volatile private var sessionToken: String? = null
    @Volatile private var csrf = ""

    suspend fun overview(): AccountOverview {
        establishSession()
        return get("state")
    }

    suspend fun start(platform: String, channel: String = "qqmusic"): AccountQr =
        post("$platform/start", AccountStartRequest(channel))

    suspend fun poll(platform: String, id: String): AccountPoll =
        post("$platform/poll", AccountIdRequest(id))

    suspend fun cancel(platform: String, id: String) {
        post<AccountEmptyResponse, AccountIdRequest>("$platform/cancel", AccountIdRequest(id))
    }

    suspend fun playlists(platform: String): AccountCatalog =
        post("$platform/playlists", AccountEmptyResponse())

    suspend fun logout(platform: String) {
        post<AccountEmptyResponse, AccountEmptyResponse>("$platform/logout", AccountEmptyResponse())
    }

    suspend fun sync(platform: String, ids: List<String>): AccountJobEnvelope =
        post("$platform/sync", AccountSyncRequest(ids))

    suspend fun job(): AccountJobEnvelope = get("job")

    suspend fun jobResult(): AccountJobResult = get("job/result")

    suspend fun cancelJob() {
        post<AccountSuccessResponse, AccountEmptyResponse>("job/cancel", AccountEmptyResponse())
    }

    private suspend fun establishSession() = withContext(Dispatchers.IO) {
        val previous = sessionStore.read()
        val request = Request.Builder()
            .url("$BASE_URL/api/accounts/session")
            .header("X-SoundFlow-Client", CLIENT_ID)
            .header("Accept", "application/json")
            .apply { previous?.token?.let { header("Cookie", "$SESSION_COOKIE=$it") } }
            .post("{}".toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(readError(body, "账号服务暂时不可用"))
            val result = AppJson.decodeFromString<AccountSessionResponse>(body)
            val issued = response.headers.values("Set-Cookie")
                .firstNotNullOfOrNull { COOKIE_PATTERN.find(it)?.groupValues?.get(1) }
            val token = issued ?: previous?.token
                ?: throw IOException("设备会话建立失败，请重试")
            if (result.csrf.isBlank()) throw IOException("账号请求校验初始化失败")
            sessionStore.write(AccountSessionStore.Credentials(token, result.csrf))
            sessionToken = token
            csrf = result.csrf
        }
    }

    private suspend inline fun <reified T> get(path: String): T = execute(
        accountRequest(path).get().build()
    )

    private suspend inline fun <reified T, reified B> post(path: String, body: B): T {
        val payload = AppJson.encodeToString(body).toRequestBody(JSON)
        return execute(accountRequest(path).post(payload).build())
    }

    private fun accountRequest(path: String): Request.Builder {
        val token = sessionToken ?: throw IllegalStateException("账号会话尚未初始化")
        val csrfToken = csrf
        if (csrfToken.isBlank()) throw IllegalStateException("账号会话尚未初始化")
        return Request.Builder()
            .url("$BASE_URL/api/accounts/$path")
            .header("X-SoundFlow-Client", CLIENT_ID)
            .header("X-SoundFlow-CSRF", csrfToken)
            .header("Cookie", "$SESSION_COOKIE=$token")
            .header("Accept", "application/json")
    }

    private suspend inline fun <reified T> execute(request: Request): T = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(readError(body, "账号请求失败（HTTP ${response.code}）"))
            AppJson.decodeFromString<T>(body.ifBlank { "{}" })
        }
    }

    private fun readError(body: String, fallback: String): String =
        runCatching { AppJson.decodeFromString<AccountErrorResponse>(body).error }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: fallback

    private companion object {
        const val CLIENT_ID = "android"
        const val SESSION_COOKIE = "sf_account_session"
        val JSON = "application/json; charset=utf-8".toMediaType()
        val COOKIE_PATTERN = Regex("(?:^|;\\s*)sf_account_session=([^;]+)")
    }
}

@Serializable private data class AccountSessionResponse(val csrf: String = "")
@Serializable private data class AccountStartRequest(val channel: String = "qqmusic")
@Serializable private data class AccountIdRequest(val id: String)
@Serializable private data class AccountSyncRequest(val ids: List<String>)
@Serializable private data class AccountEmptyResponse(val success: Boolean = false)
@Serializable data class AccountJobEnvelope(val job: AccountJob? = null)
@Serializable private data class AccountSuccessResponse(val success: Boolean = false)
