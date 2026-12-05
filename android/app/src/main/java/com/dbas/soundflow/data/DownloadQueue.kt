package com.dbas.soundflow.data

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 只保存任务元数据；文件由系统下载管理器从 CDN 直接传输。 */
class DownloadQueue(private val context: Context,
    private val isAllowed: suspend () -> Boolean = { Api.runtimeConfig().allowDownload }) {
    private val preferences = context.getSharedPreferences("soundflow_downloads", 0)
    private val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun records(): List<DownloadRecord> = preferences.all.values.mapNotNull { value ->
        runCatching { AppJson.decodeFromString<DownloadRecord>(value as String) }.getOrNull()
    }.sortedBy { it.createdAt }

    fun save(record: DownloadRecord) {
        check(preferences.edit().putString(record.key, AppJson.encodeToString(record)).commit()) { "下载任务保存失败，请检查存储空间" }
    }

    fun record(key: String): DownloadRecord? = preferences.getString(key, null)?.let {
        runCatching { AppJson.decodeFromString<DownloadRecord>(it) }.getOrNull()
    }

    fun updateActive(key: String, change: (DownloadRecord) -> DownloadRecord): DownloadRecord? = synchronized(lock) {
        val latest = record(key) ?: return@synchronized null
        if (latest.status !in DownloadRules.active) return@synchronized null
        change(latest).also(::save)
    }

    fun needsStoragePermission() = Build.VERSION.SDK_INT <= 28 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    fun enqueue(tracks: List<Track>): Int {
        check(!needsStoragePermission()) { "请允许存储权限后再下载" }
        var added = 0
        synchronized(lock) {
            tracks.distinctBy(DownloadRules::key).forEach { track ->
                val key = DownloadRules.key(track)
                val old = record(key)
                if (old?.status in DownloadRules.active) return@forEach
                if (old?.status == "done" && exists(old.managerId)) return@forEach
                if (old != null && old.managerId > 0) manager.remove(old.managerId)
                save(DownloadRecord(key, DownloadRules.metadata(track), forceRefresh = old != null))
                added++
            }
            if (added > 0) schedule()
        }
        return added
    }

    fun schedule() {
        val work = OneTimeWorkRequestBuilder<DownloadQueueWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build()
        // 串行批次共享持久化曲目池；等待队列落盘后才向界面报告成功。
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, work).result.get()
    }

    fun blockWaiting() = synchronized(lock) {
        records().filter { it.status in setOf("queued", "resolving") }.forEach {
            save(it.copy(status = "blocked", message = "下载已关闭，重新开放后可重试"))
        }
    }

    fun cancel(key: String) = synchronized(lock) {
        record(key)?.let {
            save(it.copy(status = "cancelled", message = "已取消"))
            if (it.managerId > 0) manager.remove(it.managerId)
        }
    }

    private fun exists(id: Long): Boolean = runCatching {
        val uri = manager.getUriForDownloadedFile(id) ?: return false
        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize != 0L } == true
    }.getOrDefault(false)

    data class Status(val state: Int, val bytes: Long = 0, val total: Long = -1, val reason: Int = 0)

    fun status(id: Long): Status? {
        if (id <= 0) return null
        return manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) null else Status(
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
        }
    }

    suspend fun start(record: DownloadRecord, ticket: DownloadTicket): Long = withContext(Dispatchers.IO) {
        check(DownloadRules.directUrl(ticket.url)) { "未取得音源直链，已停止下载" }
        if (!isAllowed()) throw DownloadDisabledException()
        val ext = CdnAudioProbe.inspect(ticket)
        // 探测后重新校验，防止配置切换或用户取消时继续加入系统下载。
        if (!isAllowed()) throw DownloadDisabledException()
        coroutineContext.ensureActive()
        synchronized(lock) {
            if (this@DownloadQueue.record(record.key)?.status != "resolving") return@withContext 0L
            val filename = DownloadRules.filename(record.track, ext, record.key.take(6) + "_" + System.currentTimeMillis())
            val request = DownloadManager.Request(Uri.parse(ticket.url))
                .setTitle(record.track.songName)
                .setDescription("${record.track.singers} · 原始 ${ext.uppercase()}")
                .setMimeType(when (ext) { "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; else -> "audio/$ext" })
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "SoundFlow/$filename")
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)
            ticket.headers.filterKeys { it.lowercase() in setOf("user-agent", "referer", "accept-encoding") }
                .forEach { (name, value) -> request.addRequestHeader(name, value) }
            @Suppress("DEPRECATION")
            request.allowScanningByMediaScanner()
            val id = manager.enqueue(request)
            try { save(record.copy(status = "downloading", managerId = id, filename = filename)) }
            catch (error: Exception) { manager.remove(id); throw error }
            id
        }
    }

    companion object {
        private val lock = Any()
        private const val WORK_NAME = "soundflow-original-downloads"
    }
}

/** 本机只读取少量文件头，再交给系统下载；从不调用服务器音频转发接口。 */
internal object CdnAudioProbe {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            check(DownloadRules.directUrl(chain.request().url.toString())) { "音源跳转地址不支持直连下载" }
            chain.proceed(chain.request())
        }.build()

    fun inspect(ticket: DownloadTicket): String {
        val builder = Request.Builder().url(ticket.url).header("Range", "bytes=0-63")
        ticket.headers.filterKeys { it.lowercase() in setOf("user-agent", "referer", "accept-encoding") }
            .forEach { (name, value) -> builder.header(name, value) }
        client.newCall(builder.build()).execute().use { response ->
            check(response.isSuccessful) { "音源直链暂时不可用，请重试" }
            val prefix = response.peekBody(64).bytes()
            check(prefix.isNotEmpty()) { "音源返回空文件，请重试" }
            return DownloadRules.extension(prefix, response.header("Content-Type").orEmpty(), response.request.url.toString(), ticket.ext)
        }
    }
}

/** 工作任务只协调系统下载，8 分钟让出调度，重试继续跟踪原下载，不重新传输。 */
class DownloadQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val queue = DownloadQueue(applicationContext)
        val deadline = android.os.SystemClock.elapsedRealtime() + 480_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            coroutineContext.ensureActive()
            val record = queue.records().firstOrNull { it.status in DownloadRules.active } ?: return@withContext Result.success()
            try {
                if (record.status == "downloading") {
                    val status = queue.status(record.managerId)
                    when (status?.state) {
                        DownloadManager.STATUS_SUCCESSFUL -> queue.updateActive(record.key) { it.copy(status = "done", message = "已保存到 Download/SoundFlow") }
                        DownloadManager.STATUS_FAILED, null -> queue.updateActive(record.key) { it.copy(status = "failed", message = downloadFailure(status?.reason)) }
                        else -> delay(1500)
                    }
                } else {
                    if (queue.updateActive(record.key) { it.copy(status = "resolving", message = "正在获取原始音源") } == null) continue
                    val ticket = Api.prepareDownload(record.track, refresh = record.forceRefresh)
                    queue.start(record, ticket)
                }
            } catch (error: CancellationException) { throw error }
            catch (_: DownloadDisabledException) { queue.blockWaiting(); return@withContext Result.success() }
            catch (error: Exception) {
                if (queue.record(record.key)?.status !in DownloadRules.active) continue
                if (NetworkErrors.isConnectionFailure(error) && runAttemptCount < 3) {
                    queue.updateActive(record.key) { it.copy(status = "queued", message = "网络连接失败，等待重试") }
                    return@withContext Result.retry()
                }
                queue.updateActive(record.key) { it.copy(status = "failed", message = NetworkErrors.message(error, "下载失败，请重试")) }
            }
        }
        // 正常让出执行时间不累计网络退避，否则长歌单会越下越慢。
        queue.schedule()
        Result.success()
    }

    private fun downloadFailure(reason: Int?) = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "手机存储空间不足，请清理后重试"
        DownloadManager.ERROR_FILE_ERROR -> "无法保存文件，请检查存储权限和空间"
        401, 403, 404, 410 -> "音源直链已失效，点击重试重新获取"
        else -> "下载失败，请检查网络后重试"
    }
}
