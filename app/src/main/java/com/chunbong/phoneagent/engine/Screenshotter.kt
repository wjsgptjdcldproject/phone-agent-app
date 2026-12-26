package com.chunbong.phoneagent.engine

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import com.chunbong.phoneagent.core.CallbackTimeoutPolicy
import com.chunbong.phoneagent.core.FrameHashPolicy
import com.chunbong.phoneagent.core.Guardrails
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * 접근성 `takeScreenshot`(API 30+) 래퍼.
 * · **보안 확인 캡처(v0.2.0 경량 프로브)**: 매 동작마다 리드타임 안에 1회 시도 — **성공/실패 신호만** 쓰고
 *   하드웨어 버퍼는 즉시 닫는다. v0.1.13 은 여기서 `wrapHardwareBuffer → copy(ARGB_8888)`(1440×3120 ≈ 18MB)를 해서
 *   불리언 하나 때문에 매 동작마다 18MB 를 복사·GC 했다 → v0.2.0 은 **복사 0**(버퍼 close 만).
 * · **요청 시 1회성 스크린샷**: 최대 폭 720px 축소 · 품질(q) · 크롭(crop) 선택 · 복사·축소·인코딩은 전용 워커 스레드에서.
 *   64×64 격자 **프레임 해시**를 함께 계산해 `if_none_match` 해시 스킵에 쓴다.
 * · 연속 스트리밍 금지 · 판단 직후 폐기 · 캡처 이미지에서만 오버레이를 숨긴다(접근성 takeScreenshot 은 앱 창만 담는다).
 * · v0.1.8 A17 — 콜백을 기한([CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS]) 안에 받지 못하면 실패로 끝낸다.
 */
class Screenshotter(private val service: AccessibilityService) {

    /** 비트맵 가공(복사·축소·해시·압축) 전용 워커 — 메인 스레드 블로킹 0(B6). */
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "phone-agent-shot-worker").apply { isDaemon = true }
    }

    /** 마지막으로 성공한 스크린샷의 64bit 프레임 해시(0 = 아직 없음). */
    @Volatile
    var lastFrameHash: Long = 0L
        private set

    /** 마지막 스크린샷의 rev(컨트롤러가 snapshotRev 를 넘겨 준다). */
    @Volatile
    var lastRev: Long = 0L

    /** 보안 확인용 — 성공하면 true. 비트맵 복사 없이 하드웨어 버퍼만 닫는다. 실패·기한 초과면 false → 호출자가 즉시 정지. */
    suspend fun probeSecureSignal(): Boolean =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                // v0.2.0 — 비트맵 복사(18MB) 없이 성공 신호만 쓴다. 버퍼만 즉시 닫는다.
                                runCatching { screenshot.hardwareBuffer.close() }
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(false)
                            }
                        },
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false

    /** 요청 시 1회성 스크린샷 — 최대 폭 720px 로 축소해 반환(호출자가 즉시 recycle). 실패·기한 초과면 null. */
    suspend fun captureOnce(
        maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX,
        crop: IntArray? = null,
    ): Bitmap? =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val ws = screenshot.colorSpace
                                // 복사·축소는 워커 스레드에서(메인 스레드 블로킹 0).
                                runCatching {
                                    worker.execute {
                                        val scaled: Bitmap? = runCatching {
                                            val full = Bitmap.wrapHardwareBuffer(buffer, ws)?.copy(Bitmap.Config.ARGB_8888, false)
                                            runCatching { buffer.close() }
                                            val src = full ?: return@runCatching null
                                            val (w, h) = DisplayScale.scaledSize(src.width, src.height, maxWidthPx)
                                            val base = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true)
                                            if (base !== src) runCatching { src.recycle() }
                                            // 64×64 격자 프레임 해시(축소 비트맵 기준)
                                            lastFrameHash = FrameHashPolicy.hashOf(base.width, base.height) { x, y ->
                                                FrameHashPolicy.luminance(base.getPixel(x, y))
                                            }
                                            // 선택 크롭 — 화면 좌표(전체 해상도)를 축소 비트맵 좌표로 바꾼 뒤 잘라낸다.
                                            if (crop != null && crop.size == 4 && full != null) {
                                                val sx = base.width.toFloat() / full.width.toFloat()
                                                val sy = base.height.toFloat() / full.height.toFloat()
                                                val l = (crop[0] * sx).toInt().coerceIn(0, base.width - 1)
                                                val t = (crop[1] * sy).toInt().coerceIn(0, base.height - 1)
                                                val r = (crop[2] * sx).toInt().coerceIn(l + 1, base.width)
                                                val b = (crop[3] * sy).toInt().coerceIn(t + 1, base.height)
                                                Bitmap.createBitmap(base, l, t, r - l, b - t).also { if (it !== base) base.recycle() }
                                            } else {
                                                base
                                            }
                                        }.getOrNull()
                                        if (cont.isActive) cont.resume(scaled)
                                    }
                                }.onFailure {
                                    runCatching { buffer.close() }
                                    if (cont.isActive) cont.resume(null)
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    /** 서비스 해제 시 워커 정리. */
    fun shutdown() {
        runCatching { worker.shutdownNow() }
    }

    companion object {
        /** API 30 미만 등 — 프레임 해시 미지원 표시. */
        const val UNSUPPORTED_HASH = 0L

        @Suppress("unused")
        fun supported(): Boolean = Build.VERSION.SDK_INT >= 30
    }
}
