package com.dbas.soundflow.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/** 全屏扫码页：识别网页端生成的歌单同步二维码（附手动粘贴兜底） */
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

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            CameraQrPreview(onQrFound = onResult)
        } else {
            Text(
                "需要相机权限才能扫码",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Rounded.ArrowBackIosNew, "关闭",
                    tint = Color.White
                )
            }
            Text(
                "将镜头对准网页端「扫码导出」生成的二维码",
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
private fun CameraQrPreview(onQrFound: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analyzerExecutor = remember { Executors.newSingleThreadExecutor() }
    var handled by remember { mutableStateOf(false) }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val scanner = BarcodeScanning.getClient()
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setTargetResolution(android.util.Size(1280, 720))
                        .build()
                    var frameCount = 0
                    analysis.setAnalyzer(analyzerExecutor) { proxy ->
                        frameCount++
                        if (frameCount % 30 == 1) {
                            android.util.Log.d("QrScan", "analyzing frame #$frameCount, size=${proxy.width}x${proxy.height}, rotation=${proxy.imageInfo.rotationDegrees}")
                        }
                        analyzeFrame(scanner, proxy) { value ->
                            android.util.Log.d("QrScan", "detected: $value")
                            if (!handled) {
                                handled = true
                                onQrFound(value)
                            }
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                    )
                    android.util.Log.d("QrScan", "camera bound (preview+analysis)")
                } catch (e: Exception) {
                    android.util.Log.e("QrScan", "camera bind failed", e)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun analyzeFrame(
    scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
    proxy: ImageProxy,
    onResult: (String) -> Unit
) {
    val mediaImage = proxy.image
    if (mediaImage == null) {
        proxy.close()
        return
    }
    val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
    scanner.process(input)
        .addOnSuccessListener { barcodes ->
            if (barcodes.isNotEmpty()) {
                android.util.Log.d("QrScan", "mlkit found ${barcodes.size} barcode(s)")
            }
            // 同步二维码内容是 URL，ML Kit 会判为 TYPE_URL 而非 TYPE_TEXT，
            // 因此只要 rawValue 非空就接受
            barcodes.firstOrNull { !it.rawValue.isNullOrEmpty() }?.let {
                onResult(it.rawValue!!)
            }
        }
        .addOnCompleteListener { proxy.close() }
}
