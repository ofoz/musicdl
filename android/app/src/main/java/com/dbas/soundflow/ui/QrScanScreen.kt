package com.dbas.soundflow.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.dbas.soundflow.data.SyncQrContent
import com.dbas.soundflow.scan.JsQrDecoder
import com.dbas.soundflow.scan.QrFrame
import com.dbas.soundflow.scan.ZxingQrDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 原生取景与交互；复用网页 jsQR 解码器，保留原生快速解码路径。 */
@Composable
fun QrScanScreen(onResult: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val currentResult by rememberUpdatedState(onResult)
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) { if (!hasPermission) permission.launch(Manifest.permission.CAMERA) }
    BackHandler(onBack = onClose)

    var manualInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("将二维码完整放入画面，轻触画面对焦") }
    val active = remember { AtomicBoolean(true) }
    val delivered = remember { AtomicBoolean(false) }
    val deliver: (String) -> Unit = remember {
        { value ->
            if (active.get() && !delivered.get()) {
                try {
                    SyncQrContent.parse(value)
                    if (delivered.compareAndSet(false, true)) currentResult(value)
                } catch (e: Exception) {
                    status = e.message ?: "二维码内容无效，请扫描歌单同步码"
                }
            }
        }
    }
    val jsDecoder = remember(context) {
        JsQrDecoder(context, onResult = deliver, onError = { if (active.get()) status = it })
    }
    DisposableEffect(jsDecoder) {
        onDispose { active.set(false); jsDecoder.close() }
    }
    val scope = rememberCoroutineScope()
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            status = "正在识别图片…"
            try {
                val (frame, result) = withContext(Dispatchers.IO) {
                    val frame = loadQrImage(context, uri)
                    frame to ZxingQrDecoder().decode(frame)
                }
                if (result != null) deliver(result)
                else if (jsDecoder.submit(frame)) status = "正在识别图片，请稍候；也可继续对准二维码"
                else status = "图片暂未识别，请重试或粘贴同步链接"
            } catch (_: Exception) {
                status = "无法读取所选图片，请换一张二维码图片"
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (hasPermission) {
            CameraQrPreview(jsDecoder, deliver) { if (active.get()) status = it }
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("需要相机权限才能扫码，也可以从相册导入", color = Color.White)
                TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("允许使用相机") }
            }
        }
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = .55f)).padding(12.dp)) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBackIosNew, "关闭扫码", tint = Color.White) }
            Text(status, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = .75f)).imePadding().padding(16.dp)) {
            OutlinedButton(onClick = { gallery.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Image, null)
                Spacer(Modifier.width(8.dp))
                Text("从相册识别二维码", color = Color.White)
            }
            OutlinedTextField(
                value = manualInput, onValueChange = { manualInput = it }, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("粘贴同步链接或同步码", color = Color.White.copy(alpha = .6f)) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White), singleLine = true
            )
            Button(onClick = { deliver(manualInput.trim()) }, enabled = manualInput.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("导入歌单")
            }
        }
    }
}

@Composable
private fun CameraQrPreview(jsDecoder: JsQrDecoder, onQrFound: (String) -> Unit, onStatus: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val currentFound by rememberUpdatedState(onQrFound)
    val currentStatus by rememberUpdatedState(onStatus)
    // TextureView 能与 Compose 遮罩稳定合成，也便于验证实际取景画面。
    val previewView = remember(context) { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    DisposableEffect(previewView, lifecycle, jsDecoder) {
        val executor = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        val active = AtomicBoolean(true)
        val decoder = ZxingQrDecoder()
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build())
            .build()
        var lastFrame = 0L
        var frameCount = 0
        analysis.setAnalyzer(executor) { proxy ->
            try {
                val now = SystemClock.elapsedRealtime()
                if (active.get() && now - lastFrame >= 180) {
                    lastFrame = now
                    val crop = proxy.cropRect
                    val plane = proxy.planes[0]
                    val frame = QrFrame.fromPlane(plane.buffer, plane.rowStride, plane.pixelStride,
                        crop.left, crop.top, crop.width(), crop.height())
                    if (++frameCount % 30 == 1) Log.w("SoundFlowQr", "分析帧 $frameCount ${frame.width}x${frame.height}")
                    val text = decoder.decode(frame)
                    if (text != null) main.post { if (active.get()) currentFound(text) }
                    else jsDecoder.submit(frame)
                }
            } catch (e: Exception) {
                Log.w("SoundFlowQr", "相机帧分析失败", e)
            } finally {
                proxy.close()
            }
        }
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (active.get()) {
                try {
                    provider = future.get()
                    camera = provider!!.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    previewView.post {
                        if (active.get() && previewView.width > 0) {
                            val point = previewView.meteringPointFactory.createPoint(previewView.width / 2f, previewView.height / 2f)
                            camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                        }
                    }
                } catch (e: Exception) {
                    currentStatus("相机启动失败，请重新进入扫码页或从相册导入")
                    Log.w("SoundFlowQr", "相机绑定失败", e)
                }
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            active.set(false)
            analysis.clearAnalyzer()
            provider?.unbind(preview, analysis)
            camera = null
            main.removeCallbacksAndMessages(null)
            executor.shutdown()
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize().pointerInput(camera) {
            detectTapGestures { point ->
                val focus = previewView.meteringPointFactory.createPoint(point.x, point.y)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(focus).build())
            }
        })
        if (camera?.cameraInfo?.hasFlashUnit() == true) {
            FilledIconButton(onClick = {
                torchOn = !torchOn
                camera?.cameraControl?.enableTorch(torchOn)
            }, modifier = Modifier.align(Alignment.CenterEnd).padding(16.dp)) {
                Icon(if (torchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff, "手电筒", tint = Color.White)
            }
        }
    }
}

/** 相册图片限制最长边，避免大图解码造成内存峰值；不申请存储权限。 */
private fun loadQrImage(context: Context, uri: Uri): QrFrame {
    val resolver = context.contentResolver
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    val bitmap = resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalArgumentException("图片读取失败")
    try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val gray = ByteArray(pixels.size) { index ->
            val color = pixels[index]
            ((77 * ((color shr 16) and 255) + 150 * ((color shr 8) and 255) + 29 * (color and 255)) shr 8).toByte()
        }
        return QrFrame(bitmap.width, bitmap.height, gray)
    } finally {
        bitmap.recycle()
    }
}
