package com.chunbong.phoneagent.engine

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.view.Display
import com.chunbong.phoneagent.core.CallbackTimeoutPolicy
import com.chunbong.phoneagent.core.Guardrails
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 접근성 `takeScreenshot`(API 30+) 래퍼.
 * · **보안 확인 캡처**: 매 동작마다 리드타임 안에 1회 시도 — **성공/실패 신호만** 쓰고 비트맵은 즉시 폐기(전송·저장 0).
 *   캡처 실패는 무조건 정지(fail-closed). API 30~33 보안 창 오류 코드 동작은 `[미확인]`.
 * · **요청 시 1회성 스크린샷**: 최대 폭 720px 로 축소 · 연속 스트리밍 금지 · 판단 직후 폐기.
 * · 캡처 이미지에서만 오버레이(유리판·STOP·아일랜드)를 숨긴다 — 접근성 `takeScreenshot` 은 앱 창만 담는다.
 * · v0.1.8 A17 — 콜백을 기한([CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS]) 안에 받지 못하면 실패로 끝낸다.
 *   (늦게 온 콜백은 `cont.isActive == false` 라 상태를 바꾸지 않고 자원만 해제한다.)
 */
class Screenshotter(private val service: AccessibilityService) {

    /** 보안 확인용 — 성공하면 true(비트맵은 바로 recycle). 실패·기한 초과면 false → 호출자가 즉시 정지. */
    suspend fun probeSecureSignal(): Boolean =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val bitmap = runCatching {
                                    Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)?.let {
                                        it.copy(Bitmap.Config.ARGB_8888, false)
                                    }
                                }.getOrNull()
                                runCatching { buffer.close() }
                                bitmap?.recycle()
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
    suspend fun captureOnce(maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX): Bitmap? =
        withTimeoutOrNull(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    service.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        service.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                var full: Bitmap? = null
                                val scaled: Bitmap? = runCatching {
                                    full = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                                    val src = full ?: return@runCatching null
                                    val (w, h) = DisplayScale.scaledSize(src.width, src.height, maxWidthPx)
                                    val out = if (w == src.width && h == src.height) src.copy(Bitmap.Config.ARGB_8888, false) else Bitmap.createScaledBitmap(src, w, h, true)
                                    out
                                }.getOrNull()
                                runCatching { buffer.close() }
                                if (full != null && full !== scaled) runCatching { full?.recycle() }
                                if (cont.isActive) cont.resume(scaled)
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
}
