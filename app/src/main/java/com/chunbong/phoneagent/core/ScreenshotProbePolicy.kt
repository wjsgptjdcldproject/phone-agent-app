package com.chunbong.phoneagent.core

/**
 * v0.2.1 (F2) — **보안 확인 프로브의 스로틀 오탐 판정**(순수 로직 · 단위 테스트 대상).
 *
 * 실기기 심화 QA(2026-12-26) 확정: `capture_secure` 오탐은 화면의 FLAG_SECURE 가 아니라 **AOSP 서버측 간격 제한**이었다.
 *  · `AccessibilityService.ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS = 333` — 직전 `takeScreenshot` 요청에서
 *    333ms 안에 다시 요청하면 시스템이 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 로 즉시 실패시킨다.
 *  · v0.2.0 은 onFailure 를 전부 "보안 화면"으로 봤다 → 작은/빠른 스크린샷(벽시계 178·221ms) 직후의 tap 이 0~100ms 뒤
 *    프로브를 돌리면 333ms 창에 걸려 100% `capture_secure` 오탐(2/2 재현).
 *
 * 판정:
 *  · 요청 간격이 [SAFE_GAP_MS] 미만이면 프로브를 **건너뛴다**(스로틀은 보안 신호가 아니다 · 바로 허용).
 *  · 요청했는데 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 로 실패하면 **보안 아님** → 허용.
 *  · 그 밖의 실패(`ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` · `NO_ACCESSIBILITY_ACCESS(2)` · `INVALID_DISPLAY(4)` ·
 *    `INVALID_WINDOW(5)` · `INTERNAL_ERROR(1)` · 예외/시간 초과)는 지금처럼 **fail-closed**(capture_secure).
 */
object ScreenshotProbePolicy {
    /** `AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT` — 서버측 333ms 간격 제한. */
    const val ERROR_INTERVAL_TIME_SHORT = 3

    /** `AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` — 진짜 보안 창. */
    const val ERROR_SECURE_WINDOW = 6

    /** AOSP `ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` = 333ms. */
    const val SERVER_MIN_INTERVAL_MS = 333L

    /** 벽시계·콜백 지연 여유를 더한 안전 간격(ms) — 이보다 가깝게 연속 요청하면 프로브를 건너뛴다. */
    const val SAFE_GAP_MS = 350L

    /** 마지막 스크린샷 요청에서 [SAFE_GAP_MS] 안이면 프로브를 건너뛴다(스로틀 창). */
    fun shouldSkipForThrottle(nowMs: Long, lastRequestAtMs: Long): Boolean {
        if (lastRequestAtMs <= 0L) return false
        val gap = nowMs - lastRequestAtMs
        return gap in 0 until SAFE_GAP_MS
    }

    /** onFailure(errorCode) 가 **보안 위험 신호**인가 — 스로틀(3)만 보안 아님(false), 나머지는 fail-closed(true). */
    fun isSecurityFailure(errorCode: Int): Boolean = errorCode != ERROR_INTERVAL_TIME_SHORT

    /**
     * 프로브 판정 — true = 진행 허용.
     *  · onSuccess → true(화면을 캡처할 수 있었다 = 보안 창 아님)
     *  · onFailure(3 스로틀) → true(보안 신호 아님)
     *  · onFailure(그 밖) → false(capture_secure)
     */
    fun probeVerdict(success: Boolean, errorCode: Int): Boolean = success || !isSecurityFailure(errorCode)

    /** 진단 문구(로그용). */
    fun describe(success: Boolean, errorCode: Int): String = when {
        success -> "ok"
        errorCode == ERROR_INTERVAL_TIME_SHORT -> "throttled_interval_short"
        else -> "secure_or_unavailable(code=$errorCode)"
    }
}
