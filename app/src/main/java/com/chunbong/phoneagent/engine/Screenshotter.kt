package com.chunbong.phoneagent.engine

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.chunbong.phoneagent.core.CallbackTimeoutPolicy
import com.chunbong.phoneagent.core.FrameHashPolicy
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.ScreenshotProbePolicy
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
 * · **v0.2.1 (F2) — 333ms 스로틀 오탐 제거**: 직전 `takeScreenshot` 요청에서 [ScreenshotProbePolicy.SAFE_GAP_MS] 안이면
 *   프로브를 건너뛰고(스로틀 창), `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니라 허용한다.
 *   `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` 등 그 밖의 실패만 `capture_secure`.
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

    /** v0.2.1 (F2) — 마지막 `takeScreenshot` 요청 시각(단조 uptime ms). AOSP 333ms 간격 제한 추적용. */
    @Volatile
    var lastShotRequestAtMs: Long = 0L
        private set

    /** v0.2.1 (F2) — 마지막 프로브가 스로틀 창이라 건너뛰어졌는가(진단). */
    @Volatile
    var lastProbeSkippedForThrottle: Boolean = false
        private set

    /** v0.2.1 (F2) — 마지막 프로브의 onFailure 코드(0 = 성공·미실행, -1 = 예외·시간 초과). */
    @Volatile
    var lastProbeErrorCode: Int = 0
        private set

    private fun markShotRequest() {
        lastShotRequestAtMs = SystemClock.uptimeMillis()
    }

    /**
     * 보안 확인용 — true = 진행 허용.
     * v0.2.1 (F2): 333ms 스로틀 창이면 건너뛰고 허용 · `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 실패도 허용 ·
     * 그 밖의 실패·시간 초과는 false → 호출자가 즉시 정지(capture_secure).
     */
    suspend fun probeSecureSignal(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (ScreenshotProbePolicy.shouldSkipForThrottle(now, lastShotRequestAtMs)) {
            lastProbeSkippedForThrottle = true
            lastProbeErrorCode = 0
            Log.i(TAG, "probe skipped — AOSP ${ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS}ms throttle window (gap=${now - lastShotRequestAtMs}ms)")
            return true
        }
        lastProbeSkippedForThrottle = false
        val result: Pair<Boolean, Int>? = withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    markShotRequest()
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                // v0.2.0 — 비트맵 복사(18MB) 없이 성공 신호만 쓴다. 버퍼만 즉시 닫는다.
                                runCatching { screenshot.hardwareBuffer.close() }
                                if (cont.isActive) cont.resume(true to 0)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(false to errorCode)
                            }
                        },
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(false to -1)
                }
            }
        }
        if (result == null) {
            lastProbeErrorCode = -1
            Log.w(TAG, "probe timeout — fail closed (capture_secure)")
            return false
        }
        val (success, code) = result
        lastProbeErrorCode = code
        val verdict = ScreenshotProbePolicy.probeVerdict(success, code)
        if (!success) {
            if (verdict) Log.i(TAG, "probe failure treated as throttle — ${ScreenshotProbePolicy.describe(success, code)}")
            else Log.w(TAG, "probe failed — secure signal (errorCode=$code)")
        }
        return verdict
    }

    /** 요청 시 1회성 스크린샷 — 최대 폭 720px 로 축소해 반환(호출자가 즉시 recycle). 실패·기한 초과면 null. */
    suspend fun captureOnce(
        maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX,
        crop: IntArray? = null,
    ): Bitmap? =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    markShotRequest()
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
        private const val TAG = "Screenshotter"

        /** API 30 미만 등 — 프레임 해시 미지원 표시. */
        const val UNSUPPORTED_HASH = 0L

        @Suppress("unused")
        fun supported(): Boolean = Build.VERSION.SDK_INT >= 30
    }
}
