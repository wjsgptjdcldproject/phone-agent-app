package com.chunbong.phoneagent.core

/**
 * v0.1.8 A17 — 외부 콜백 대기 기한 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: 접근성 `takeScreenshot` · `dispatchGesture` 콜백을 **기한 없이** 기다려
 *  콜백이 한 번 누락되면 상태가 PREVIEW/ACTING 에 무기한 머물렀다(busy 고착 — 유휴 자동 OFF 대상에서도 빠짐).
 *
 * v0.1.8 해석:
 *  · 캡처(신호 확인·1회성 스크린샷)는 [SCREENSHOT_TIMEOUT_MS] 안에 콜백이 없으면 실패로 끝낸다.
 *  · 제스처는 요청한 길이 + [GESTURE_GRACE_MS] 를 기한으로 둔다. 기한을 넘기면 결과 불명으로 중단한다.
 *  · 늦게 도착한 콜백은 자원만 해제하고 상태를 바꾸지 않는다.
 */
object CallbackTimeoutPolicy {
    /** 접근성 takeScreenshot 콜백을 기다리는 최대 시간(ms). */
    const val SCREENSHOT_TIMEOUT_MS = 2_000L

    /** 제스처 완료 콜백에 더하는 여유 시간(ms). */
    const val GESTURE_GRACE_MS = 1_500L

    /** 제스처 길이 상한(ms) — AccessibiltyBackend.MAX_GESTURE_MS 와 같은 값. */
    const val GESTURE_MAX_MS = 59_000L

    /** 제스처 하나의 완료 기한 = 요청 길이(0~상한) + 여유. */
    fun gestureTimeoutMs(gestureDurationMs: Long): Long =
        gestureDurationMs.coerceIn(0L, GESTURE_MAX_MS) + GESTURE_GRACE_MS

    /** 기한이 지났는가(경과 >= 기한). */
    fun isTimedOut(elapsedMs: Long, timeoutMs: Long): Boolean = elapsedMs >= timeoutMs
}
