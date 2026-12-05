package com.dbas.soundflow.data

import android.app.DownloadManager
import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** 真正交给系统从独立 HTTPS CDN 下载，并比较原文件字节；不经过本站流接口。 */
class DownloadDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val isolated = object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("download_device_test_$name", mode)
    }

    @Test fun systemDownloadsOriginalMp3FlacAndWavWithoutChangingBytes() = runBlocking(Dispatchers.IO) {
        val queue = DownloadQueue(isolated) { true }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val fixtureBase = InstrumentationRegistry.getArguments().getString("downloadFixtureBase")
            ?: "https://raw.githubusercontent.com/ofoz/musicdl/feature/android-apk/android/app/src/androidTest/assets/downloads"
        for (ext in listOf("mp3", "flac", "wav")) {
            val track = Track(source = "Fixture", identifier = "original-$ext", songName = "原始格式设备验收-$ext", singers = "SoundFlow")
            val record = DownloadRecord(DownloadRules.key(track), track, status = "resolving")
            queue.save(record)
            var id = 0L
            try {
                // 故意给错格式提示，必须使用 CDN 响应及文件头判定。
                id = queue.start(record, DownloadTicket("$fixtureBase/original.$ext", ext = if (ext == "mp3") "flac" else "mp3"))
                assertTrue(id > 0)
                withTimeout(90_000) {
                    while (true) {
                        val state = queue.status(id)
                        assertNotEquals("系统下载失败：$state", DownloadManager.STATUS_FAILED, state?.state)
                        if (state?.state == DownloadManager.STATUS_SUCCESSFUL) break
                        delay(500)
                    }
                }
                val uri = manager.getUriForDownloadedFile(id)
                assertNotNull(uri)
                val actual = context.contentResolver.openInputStream(uri!!)!!.use { it.readBytes() }
                val expected = instrumentation.context.assets.open("downloads/original.$ext").use { it.readBytes() }
                assertArrayEquals("必须保留原始 $ext 文件全部字节", expected, actual)
                val saved = queue.record(record.key)!!
                assertTrue(saved.filename.endsWith(".$ext"))
                queue.save(saved.copy(status = "done"))
                assertEquals("重建队列仍需识别已完成的任务", "done", DownloadQueue(isolated).record(record.key)?.status)
                assertEquals("不重复下载相同歌曲", 0, queue.enqueue(listOf(track.copy(token = "renewed"))))
            } finally {
                if (id > 0) manager.remove(id)
                queue.cancel(record.key)
            }
        }
    }

    @Test fun disabledOrCancelledTasksCannotBeResurrectedAndQueueSurvivesRecreation() = runBlocking(Dispatchers.IO) {
        val queue = DownloadQueue(isolated) { false }
        val track = Track(source = "Fixture", identifier = "blocked", songName = "不应下载")
        val resolving = DownloadRecord("blocked-fixture", track, status = "resolving")
        queue.save(resolving)
        try {
            queue.start(resolving, DownloadTicket("https://cdn.example.test/original.mp3"))
            fail("下载关闭时必须停止，不能发起 CDN 请求")
        } catch (_: DownloadDisabledException) { }
        queue.blockWaiting()
        assertEquals("blocked", DownloadQueue(isolated).record(resolving.key)?.status)
        assertNull(queue.updateActive(resolving.key) { it.copy(status = "downloading") })
        val queued = resolving.copy(key = "cancelled-fixture", status = "queued")
        queue.save(queued)
        queue.cancel(queued.key)
        assertNull(queue.updateActive(queued.key) { it.copy(status = "resolving") })
        assertEquals("cancelled", DownloadQueue(isolated).record(queued.key)?.status)
    }
}
