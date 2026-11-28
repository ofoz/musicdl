package com.dbas.soundflow.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

/**
 * 全屏扫码页：识别网页端生成的歌单同步二维码（附手动粘贴兜底）。
 * 解码使用 ZXing 纯 Java 实现，不依赖 Google Play Services。
 */
@Composable
fun QrScanScreen(onResult: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var manualInput by remember { mutableStateOf("") }
    var scanStatus by remember { mutableStateOf("启动相机…") }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            CameraQrPreview(onQrFound = onResult, onStatus = { scanStatus = it })
        } else {
            Text(
                "需要相机权限才能扫码",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // 实时诊断信息
        Text(
            scanStatus,
            color = Color(0xFF7DFFA0),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 96.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        )

        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Rounded.ArrowBackIosNew, "关闭",
                    tint = Color.White
                )
            }
            Text(
                "对准二维码后轻触屏幕对焦；距离以二维码占画面约 1/4 为宜",
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }

        // 手动粘贴兜底
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(16.dp)
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = manualInput,
                onValueChange = { manualInput = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("扫码失败？可粘贴同步链接或同步码", color = Color.White.copy(alpha = 0.6f)) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White),
                singleLine = true,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            )
            androidx.compose.material3.Button(
                onClick = { if (manualInput.isNotBlank()) onResult(manualInput.trim()) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
                Text("手动导入")
            }
        }
    }
}

@Composable
private fun CameraQrPreview(onQrFound: (String) -> Unit, onStatus: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true
                )
            )
        }
    }
    var handled by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var torchOn by remember { mutableStateOf(false) }

    Box {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                previewViewRef = previewView
                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    try {
                        val provider = future.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setOutputImageRotationEnabled(true) // 输出已转正的帧，免除自行旋转
                            // 与 web 端 getUserMedia 一致用 720p：该机传感器在更高分辨率
                            // 模式下连续对焦不收敛（全帧失焦模糊），720p 对焦正常
                            .setResolutionSelector(
                                ResolutionSelector.Builder()
                                    .setResolutionStrategy(
                                        ResolutionStrategy(
                                            android.util.Size(1280, 720),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                        )
                                    )
                                    .build()
                            )
                            .build()
                        var frameCount = 0
                        analysis.setAnalyzer(analyzerExecutor) { proxy ->
                            frameCount++
                            if (frameCount % 10 == 1) {
                                onStatus("帧#$frameCount ${proxy.width}x${proxy.height} 解码中…")
                            }
                            // 第 3/60 帧导出原始数据供离线诊断（对比对焦收敛前后画质）
                            if (frameCount == 3 || frameCount == 60) {
                                dumpFrame(ctx, proxy, onStatus, frameCount)
                            }
                            analyzeFrame(reader, proxy, onStatus) { value ->
                                if (!handled) {
                                    handled = true
                                    onQrFound(value)
                                }
                            }
                        }
                        provider.unbindAll()
                        cameraRef = provider.bindToLifecycle(
                            lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                        )
                        onStatus("相机已绑定")
                    } catch (e: Exception) {
                        onStatus("绑定失败: ${e.message}")
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // 点击画面任意位置触发对焦（解决暗场景连续对焦拉风箱导致的失焦模糊）
                    detectTapGestures { offset ->
                        val pv = previewViewRef ?: return@detectTapGestures
                        val camera = cameraRef ?: return@detectTapGestures
                        val point = pv.meteringPointFactory.createPoint(offset.x, offset.y)
                        camera.cameraControl.startFocusAndMetering(
                            FocusMeteringAction.Builder(point).build()
                        )
                        onStatus("对焦中…请保持稳定")
                    }
                }
        )

        // 手电筒开关
        androidx.compose.material3.FilledIconButton(
            onClick = {
                torchOn = !torchOn
                cameraRef?.cameraControl?.enableTorch(torchOn)
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 12.dp)
        ) {
            Icon(
                Icons.Rounded.FlashlightOff,
                contentDescription = "手电筒",
                tint = Color.White
            )
        }
    }
}

/** 把第 N 帧的 NV21 原样导出到 cacheDir，供 adb 取出离线分析 */
private fun dumpFrame(
    ctx: android.content.Context,
    proxy: ImageProxy,
    onStatus: (String) -> Unit,
    frameNo: Int
) {
    try {
        val nv21 = proxy.toNv21()
        val out = java.io.File(ctx.cacheDir, "frame_dump_$frameNo.yuv")
        java.io.FileOutputStream(out).use { fos ->
            fos.write("${proxy.width} ${proxy.height}\n".toByteArray())
            fos.write(nv21)
        }
        onStatus("已导出采样帧#$frameNo ${proxy.width}x${proxy.height}")
    } catch (e: Exception) {
        onStatus("导出失败: ${e.message}")
    }
}

private fun analyzeFrame(
    reader: MultiFormatReader,
    proxy: ImageProxy,
    onStatus: (String) -> Unit,
    onResult: (String) -> Unit
) {
    val mediaImage = proxy.image
    if (mediaImage == null) {
        onStatus("帧 image=null")
        proxy.close()
        return
    }
    try {
        val nv21 = proxy.toNv21()
        val w = proxy.width
        val h = proxy.height

        // CameraX 已按屏幕方向转正输出，先按原方向解码（最快路径）；
        // 未命中再顺时针旋转 90° 兜底一次，避免方向异常时扫不到。
        var text = decodeYPlane(nv21, w, h, reader)
        if (text == null) {
            val rotated = rotate90(nv21.copyOf(ySize(w, h)), w, h)
            text = decodeYPlane(rotated, h, w, reader)
        }
        if (text != null) {
            onResult(text)
        }
    } catch (e: Exception) {
        onStatus("解码异常: ${e.javaClass.simpleName}: ${e.message}")
    } finally {
        proxy.close()
    }
}

/** 对 Y 平面数据做一次 ZXing 解码，未命中返回 null */
private fun decodeYPlane(
    yData: ByteArray,
    width: Int,
    height: Int,
    reader: MultiFormatReader
): String? {
    return try {
        // ZXing 只读 Y 平面计算亮度，色度区零填充即可
        val full = ByteArray(width * height + 2 * (width / 2) * (height / 2))
        System.arraycopy(yData, 0, full, 0, yData.size)
        val source = PlanarYUVLuminanceSource(full, width, height, 0, 0, width, height, false)
        val result = reader.decode(BinaryBitmap(HybridBinarizer(source)))
        result.text
    } catch (_: NotFoundException) {
        null
    } finally {
        reader.reset()
    }
}

private fun ySize(w: Int, h: Int) = w * h

/** Y 平面顺时针旋转 90°（宽高互换） */
private fun rotate90(y: ByteArray, w: Int, h: Int): ByteArray {
    val dst = ByteArray(w * h)
    for (r in 0 until h) {
        for (c in 0 until w) {
            // dst[c][h-1-r] = src[r][c]，dst 尺寸为 h 行 x w 列（宽 h，高 w）
            dst[c * h + (h - 1 - r)] = y[r * w + c]
        }
    }
    return dst
}

/** CameraX YUV_420_888 → NV21（严格处理 rowStride / pixelStride） */
private fun ImageProxy.toNv21(): ByteArray {
    val w = width
    val h = height
    val yPlane = planes[0]
    val uPlane = planes[1]
    val vPlane = planes[2]
    val ySize = w * h
    val chromaWidth = w / 2
    val chromaHeight = h / 2
    val nv21 = ByteArray(ySize + 2 * chromaWidth * chromaHeight)

    // Y 平面
    val yBuf = yPlane.buffer
    yBuf.rewind()
    if (yPlane.pixelStride == 1 && yPlane.rowStride == w) {
        yBuf.get(nv21, 0, ySize)
    } else {
        var pos = 0
        val row = ByteArray(w)
        for (r in 0 until h) {
            yBuf.position(r * yPlane.rowStride)
            yBuf.get(row, 0, w)
            System.arraycopy(row, 0, nv21, pos, w)
            pos += w
        }
    }

    // VU 交错（NV21 = Y + V interleaved U）
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer
    var pos = ySize
    if (uPlane.pixelStride == 2 && vPlane.pixelStride == 2) {
        // semi-planar：VU 已交错，逐像素拷贝（跳过 rowStride 补齐位）
        for (r in 0 until chromaHeight) {
            val vRow = r * vPlane.rowStride
            val uRow = r * uPlane.rowStride
            for (c in 0 until chromaWidth) {
                nv21[pos++] = vBuf.get(vRow + c * 2)
                nv21[pos++] = uBuf.get(uRow + c * 2)
            }
        }
    } else {
        // planar 布局：U/V 独立平面，拷出后交错
        val uBytes = ByteArray(chromaWidth * chromaHeight)
        val vBytes = ByteArray(chromaWidth * chromaHeight)
        uBuf.rewind()
        vBuf.rewind()
        if (uPlane.pixelStride == 1 && uPlane.rowStride == chromaWidth &&
            vPlane.pixelStride == 1 && vPlane.rowStride == chromaWidth
        ) {
            uBuf.get(uBytes, 0, uBytes.size)
            vBuf.get(vBytes, 0, vBytes.size)
        } else {
            val row = ByteArray(chromaWidth)
            for (r in 0 until chromaHeight) {
                uBuf.position(r * uPlane.rowStride)
                uBuf.get(row, 0, chromaWidth)
                System.arraycopy(row, 0, uBytes, r * chromaWidth, chromaWidth)
                vBuf.position(r * vPlane.rowStride)
                vBuf.get(row, 0, chromaWidth)
                System.arraycopy(row, 0, vBytes, r * chromaWidth, chromaWidth)
            }
        }
        for (i in 0 until chromaWidth * chromaHeight) {
            nv21[pos++] = vBytes[i]
            nv21[pos++] = uBytes[i]
        }
    }
    return nv21
}
