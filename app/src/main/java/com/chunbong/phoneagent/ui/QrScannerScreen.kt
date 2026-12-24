package com.chunbong.phoneagent.ui

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * QR 카메라 스캔 — CameraX `PreviewView` + `ImageAnalysis` → [QrDecoder](ZXing core).
 * · QR 내용(`phoneagent://pair?...`)을 읽으면 1회만 [onDecoded] 로 넘긴다.
 * · 카메라 권한이 없거나 카메라가 없으면 [onFailure] → 수동 코드 입력으로 대체.
 * · 화면(영상)은 저장하지 않는다 — QR 문자열만 꺼낸다.
 */
@Composable
fun QrScannerScreen(
    onDecoded: (String) -> Unit,
    onFailure: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner
    val previewView = remember { PreviewView(context) }
    val done = remember { AtomicBoolean(false) }
    var status by remember { mutableStateOf("QR 코드를 사각형 안에 맞춰 주세요") }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    Box(
        modifier = Modifier.fillMaxWidth().background(LocalAurora.current.glassStrongColor, RoundedCornerShape(22.dp)).padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("QR 페어링 스캔", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Box(
                modifier = Modifier.fillMaxWidth().height(260.dp).background(Color.Black, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (lifecycleOwner == null) {
                    Text("이 화면에서는 카메라를 열 수 없어요 — 아래 수동 코드를 쓰세요", color = LocalAurora.current.downColor, fontSize = 13.sp)
                } else {
                    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().height(260.dp))
                }
            }
            Text(status, color = LocalAurora.current.ink2Color, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    done.set(true)
                    provider?.unbindAll()
                    onCancel()
                }) { Text("닫기 · 수동 입력") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    LaunchedEffect(lifecycleOwner) {
        if (lifecycleOwner == null) {
            status = "카메라를 열 수 없어요"
            return@LaunchedEffect
        }
        val mainExecutor = ContextCompat.getMainExecutor(context)
        runCatching {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                runCatching {
                    val p = future.get()
                    provider = p
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { image ->
                        if (done.get()) {
                            image.close()
                            return@setAnalyzer
                        }
                        val text = decodeImage(image)
                        image.close()
                        if (text != null && done.compareAndSet(false, true)) {
                            mainExecutor.execute { onDecoded(text) }
                        }
                    }
                    p.unbindAll()
                    p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onFailure {
                    status = "카메라를 열지 못했어요 — 수동 코드로 입력하세요"
                    onFailure(it.message ?: "camera_bind_failed")
                }
            }, mainExecutor)
        }.onFailure {
            status = "카메라를 열지 못했어요 — 수동 코드로 입력하세요"
            onFailure(it.message ?: "camera_unavailable")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            done.set(true)
            runCatching { provider?.unbindAll() }
            analysisExecutor.shutdownNow()
        }
    }
}

/** ImageProxy(YUV_420_888) Y 평면 → QR 문자열. 화면 내용은 버린다. */
internal fun decodeImage(image: ImageProxy): String? = runCatching {
    val plane = image.planes.firstOrNull() ?: return null
    val packed = QrDecoder.copyYPacked(
        planeBuffer = plane.buffer,
        width = image.width,
        height = image.height,
        rowStride = plane.rowStride,
        pixelStride = plane.pixelStride,
    )
    QrDecoder.decodeLuminance(packed, image.width, image.height, image.imageInfo.rotationDegrees)
}.getOrNull()

/** 카메라 권한 상태 확인 헬퍼(컴포저블에서 호출). */
fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
