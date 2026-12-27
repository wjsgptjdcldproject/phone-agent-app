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
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * v0.2.2 (N-1 · N-6) — 캡처 결과. `errorCode` 0 = 성공 · 3 = 333ms 스로틀 소진(보안 아님) · -1 = 예외/시간 초과 ·
 * 그 밖은 `AccessibilityService.ERROR_*`(6 = 진짜 보안 창 …).
 */
data class CaptureOutcome(
    val bitmap: Bitmap?,
    val errorCode: Int,
    val attempts: Int,
) {
    val ok: Boolean get() = bitmap != null
}

/**
 * v0.2.3 — 보안 프로브 결과 + 옛 화면 스냅샷(open_app 직전 좌→우 전환 스윕 배경).
 *  · `ok=false` 면 보안 신호(capture_secure) · `ok=true, bitmap=null` 은 스로틀 창 skip 또는 스로틀 실패(허용 · 밴드 온리 폴백).
 */
data class ProbeOutcome(
    val ok: Boolean,
    val bitmap: Bitmap?,
)

/**
 * 접근성 `takeScreenshot`(API 30+) 래퍼.
 * · **보안 확인 캡처(v0.2.0 경량 프로브)**: 매 동작마다 리드타임 안에 1회 시도 — **성공/실패 신호만** 쓰고
 *   하드웨어 버퍼는 즉시 닫는다. v0.1.13 은 여기서 `wrapHardwareBuffer → copy(ARGB_8888)`(1440×3120 ≈ 18MB)를 해서
 *   불리언 하나 때문에 매 동작마다 18MB 를 복사·GC 했다 → v0.2.0 은 **복사 0**(버퍼 close 만).
 * · **v0.2.1 (F2) — 333ms 스로틀 오탐 제거**: 직전 `takeScreenshot` 요청에서 [ScreenshotProbePolicy.SAFE_GAP_MS] 안이면
 *   프로브를 건너뛰고(스로틀 창), `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니라 허용한다.
 *   `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` 등 그 밖의 실패만 `capture_secure`.
 * · **v0.2.2 (N-1 · N-6) — 캡처 경로에도 같은 정책**: 요청 전 안전 간격(380ms)까지 기다리고, onFailure(3) 이면
 *   같은 정책으로 **1회 재시도** + errorCode 로그. 그래도 3 이면 보안 화면과 구분(`CaptureOutcome.errorCode == 3`).
 *   333ms 스로틀을 `capture_secure`(4005)로 오판하던 연속 screenshot 3/24건(12.5%)이 사라진다.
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

    /** v0.2.2 (N-1) — 마지막 캡처 시도의 결과 코드(0 = 성공 · 3 = 스로틀 · -1 = 예외/시간 초과 · 그 밖 ERROR_*). */
    @Volatile
    var lastCaptureErrorCode: Int = 0
        private set

    /** v0.2.2 (N-1) — 마지막 캡처가 몇 번 시도됐는가(1 = 최초 성공, 2 = 스로틀 재시도 성공). */
    @Volatile
    var lastCaptureAttempts: Int = 0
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
            Log.i(TAG, "probe skipped — AOSP ${ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS}ms throttle window (gap=${now - lastShotRequestAtMs}ms, safe=${ScreenshotProbePolicy.SAFE_GAP_MS}ms)")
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

    /**
     * v0.2.3 — **보안 프로브 + 옛 화면 스냅샷 1장**(`open_app` 직전 · 좌→우 전환 스윕의 경계 오른쪽 배경).
     *  · 판정은 [probeSecureSignal] 과 완전히 같은 정책이다: 333ms 스로틀 창이면 건너뛰고 허용(비트맵 null),
     *    `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 허용(비트맵 null), 그 밖의 실패는 `ok=false`(capture_secure).
     *  · 성공하면 워커 스레드에서 최대 폭 [maxWidthPx] 로 축소한 비트맵을 함께 돌려준다 — 호출자(컨트롤러)가
     *    스윕 창에 넘기고 회수(recycle)한다.
     *  · 스로틀 창이라 건너뛰거나 스로틀 실패면 bitmap=null → 스윕은 **밴드 온리** 폴백으로 그려진다(지연 0).
     *  · 재시도·안전 대기(380ms)는 하지 않는다 — 프로브는 동작 리드타임 안에 끝나야 한다(동작 지연 0).
     */
    suspend fun probeSecureSnapshot(maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX): ProbeOutcome {
        val now = SystemClock.uptimeMillis()
        if (ScreenshotProbePolicy.shouldSkipForThrottle(now, lastShotRequestAtMs)) {
            lastProbeSkippedForThrottle = true
            lastProbeErrorCode = 0
            Log.i(TAG, "probe(snapshot) skipped — AOSP ${ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS}ms throttle window (gap=${now - lastShotRequestAtMs}ms, safe=${ScreenshotProbePolicy.SAFE_GAP_MS}ms)")
            return ProbeOutcome(true, null)
        }
        lastProbeSkippedForThrottle = false
        val (bmp, code) = captureAttempt(maxWidthPx, null)
        lastProbeErrorCode = code
        if (bmp != null) {
            Log.i(TAG, "probe(snapshot) ok — old screen ${bmp.width}x${bmp.height} (sweep backdrop)")
            return ProbeOutcome(true, bmp)
        }
        val verdict = ScreenshotProbePolicy.probeVerdict(false, code)
        if (verdict) Log.i(TAG, "probe(snapshot) failure treated as throttle — ${ScreenshotProbePolicy.describe(false, code)}")
        else Log.w(TAG, "probe(snapshot) failed — secure signal (errorCode=$code)")
        return ProbeOutcome(verdict, null)
    }

    /** 요청 시 1회성 스크린샷 — 최대 폭 720px 로 축소해 반환(호출자가 즉시 recycle). 실패·기한 초과면 null. */
    suspend fun captureOnce(
        maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX,
        crop: IntArray? = null,
    ): Bitmap? = captureWithRetry(maxWidthPx, crop).bitmap

    /**
     * v0.2.2 (N-1 · N-6) — 스로틀 안전 대기 + 캡처 1회 + (스로틀 실패 시) 1회 재시도.
     *  · 모든 판정은 [ScreenshotProbePolicy] 하나로 — 프로브 경로와 같은 380ms 안전 창·같은 errorCode 해석.
     *  · errorCode 3 은 "스로틀 소진"(보안 아님) — 호출자가 4005 `capture_secure` 대신 재시도 가능 오류로 돌려준다.
     */
    suspend fun captureWithRetry(
        maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX,
        crop: IntArray? = null,
    ): CaptureOutcome {
        var attempt = 0
        while (true) {
            attempt++
            awaitThrottleGapMs()
            val (bmp, code) = captureAttempt(maxWidthPx, crop)
            lastCaptureErrorCode = code
            lastCaptureAttempts = attempt
            if (bmp != null) return CaptureOutcome(bmp, 0, attempt)
            if (ScreenshotProbePolicy.shouldRetryCapture(code, attempt)) {
                Log.i(
                    TAG,
                    "capture throttled — ${ScreenshotProbePolicy.describe(false, code)} (attempt=$attempt/${ScreenshotProbePolicy.MAX_CAPTURE_ATTEMPTS}) → safe-gap wait & retry once",
                )
                continue
            }
            Log.w(TAG, "capture failed — ${ScreenshotProbePolicy.describe(false, code)} (errorCode=$code attempt=$attempt)")
            return CaptureOutcome(null, code, attempt)
        }
    }

    /** v0.2.2 (N-6) — 직전 요청에서 [ScreenshotProbePolicy.SAFE_GAP_MS] 안이면 남은 시간만큼 기다린다. */
    private suspend fun awaitThrottleGapMs() {
        val waitMs = ScreenshotProbePolicy.waitForSafeGapMs(SystemClock.uptimeMillis(), lastShotRequestAtMs)
        if (waitMs > 0L) {
            Log.i(TAG, "capture wait — AOSP ${ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS}ms throttle window (wait=${waitMs}ms, safe=${ScreenshotProbePolicy.SAFE_GAP_MS}ms)")
            delay(waitMs)
        }
    }

    /** 캡처 1회 시도 — 성공이면 (비트맵, 0), 실패면 (null, errorCode). */
    private suspend fun captureAttempt(maxWidthPx: Int, crop: IntArray?): Pair<Bitmap?, Int> =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine<Pair<Bitmap?, Int>> { cont ->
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
                                        if (cont.isActive) cont.resume(scaled to if (scaled != null) 0 else -1)
                                    }
                                }.onFailure {
                                    runCatching { buffer.close() }
                                    if (cont.isActive) cont.resume(null to -1)
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null to errorCode)
                            }
                        },
                    )
                }.onFailure {
                    if (cont.isActive) cont.resume(null to -1)
                }
            }
        } ?: (null to -1)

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
