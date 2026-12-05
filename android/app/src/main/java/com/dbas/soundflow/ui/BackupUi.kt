package com.dbas.soundflow.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dbas.soundflow.AppViewModel
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*

@Composable
fun BackupCard(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCode by remember { mutableStateOf(false) }
    var offlineCode by remember { mutableStateOf<String?>(null) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val content = vm.backupJson()
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                            ?: error("无法写入所选文件")
                    }
                    vm.notify("歌单备份已导出")
                } catch (e: Exception) { vm.notify(e.message ?: "导出失败") }
            }
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("无法读取文件")
                }
                vm.importSync(text)
            } catch (e: Exception) { vm.notify(e.message ?: "导入失败") }
        }
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(vm::importSync) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1800) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: error("图片无法读取")
                    try { decodeQr(bitmap) } finally { bitmap.recycle() }
                }
                vm.importSync(text)
            } catch (e: Exception) { vm.notify(e.message ?: "没有识别到同步二维码") }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("跨设备同步与备份", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton(onClick = { showCode = true; vm.createSyncCode() }) { Text("生成同步码") }
                SoftButton(onClick = { exportFile.launch("SoundFlow-歌单备份.json") }) { Text("导出备份") }
                SoftButton(onClick = { importFile.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("导入备份") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftButton(onClick = { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("扫描 SoundFlow 歌单同步二维码").setBeepEnabled(false).setOrientationLocked(false)) }) { Text("相机扫码") }
                SoftButton(onClick = { image.launch("image/*") }) { Text("识别二维码图片") }
            }
        }
    }
    offlineCode?.let { raw ->
        val bitmap = remember(raw) { runCatching { BarcodeEncoder().encodeBitmap(raw, BarcodeFormat.QR_CODE, 700, 700) }.getOrNull() }
        AdaptiveAlertDialog(onDismissRequest = { offlineCode = null }, title = { Text("离线歌单二维码") },
            text = { Column { if (bitmap != null) Image(bitmap.asImageBitmap(), "离线同步二维码", Modifier.fillMaxWidth().height(260.dp))
                else Text("歌单较多，二维码容量不足，请使用 JSON 备份或在线同步码。") } },
            confirmButton = { SoftButton(onClick = { offlineCode = null }) { Text("关闭") } })
    }
    if (showCode) {
        val result = vm.exportResult
        var remaining by remember { mutableLongStateOf(0L) }
        LaunchedEffect(vm.exportExpiresAt) { while (true) { remaining = ((vm.exportExpiresAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0); delay(1000) } }
        val bitmap = remember(result?.url) { result?.url?.let { runCatching { BarcodeEncoder().encodeBitmap(it, BarcodeFormat.QR_CODE, 600, 600) }.getOrNull() } }
        AdaptiveAlertDialog(onDismissRequest = { showCode = false }, title = { Text("同步到另一台设备") }, text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.exportLoading) CircularProgressIndicator()
                else if (result != null && remaining > 0) {
                    bitmap?.let { Image(it.asImageBitmap(), "歌单同步二维码", Modifier.size(220.dp)) }
                    Text(result.code, style = MaterialTheme.typography.headlineLarge)
                    Text("剩余 ${remaining / 60} 分 ${remaining % 60} 秒")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoftButton(onClick = { copyText(context, result.code); vm.notify("同步码已复制") }) { Text("复制同步码") }
                        SoftButton(onClick = { copyText(context, result.url); vm.notify("同步链接已复制") }) { Text("复制链接") }
                    }
                } else {
                    Text(if (result == null) "生成失败，可重试或导出离线备份" else "同步码已过期，请重新生成")
                    SoftButton(onClick = {
                        val raw = vm.compactBackup()
                        if (raw.length <= 2200) { showCode = false; offlineCode = raw }
                        else vm.notify("歌单较多，请使用导出备份保存完整数据")
                    }) { Text("生成离线二维码") }
                }
            }
        }, confirmButton = { SoftButton(onClick = { showCode = false }) { Text("关闭") } },
            dismissButton = { SoftButton(onClick = vm::createSyncCode, enabled = !vm.exportLoading) { Text("重新生成") } })
    }
}

private fun copyText(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("SoundFlow 同步", text))
}

private fun decodeQr(bitmap: Bitmap): String {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    var source: LuminanceSource = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    val reader = MultiFormatReader()
    reader.setHints(mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    for (inverted in listOf(false, true)) {
        runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(if (inverted) source.invert() else source))) }
            .getOrNull()?.let { return it.text }
        reader.reset()
    }
    error("没有识别到二维码，请使用清晰的原图或输入六位同步码")
}

/** 使用系统文件选择器保存登录二维码，不额外申请存储权限。 */
@Composable
fun SaveQrButton(bitmap: Bitmap, notify: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "二维码保存失败" }
                    } ?: error("无法写入所选位置")
                }
                notify("二维码已保存，可在官方 App 扫一扫中选图")
            } catch (e: Exception) { notify(e.message ?: "二维码保存失败") }
        }
    }
    SoftButton(onClick = { save.launch("SoundFlow-登录二维码.png") }) { Text("保存二维码") }
}
