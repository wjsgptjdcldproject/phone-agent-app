package com.chunbong.phoneagent.core

/**
 * v0.2.1 (F2) → v0.2.2 (N-1 · N-6) — **스크린샷 스로틀 오탐 판정의 단일 정책**(순수 로직 · 단위 테스트 대상).
 *
 * 실기기 심화 QA(2026-12-26) 확정: `capture_secure` 오탐은 화면의 FLAG_SECURE 가 아니라 **AOSP 서버측 간격 제한**이었다.
 *  · `AccessibilityService.ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS = 333` — 직전 `takeScreenshot` 요청에서
 *    333ms 안에 다시 요청하면 시스템이 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 로 즉시 실패시킨다.
 *  · v0.2.0 은 onFailure 를 전부 "보안 화면"으로 봤다 → 작은/빠른 스크린샷(벽시계 178·221ms) 직후의 tap 이 0~100ms 뒤
 *    프로브를 돌리면 333ms 창에 걸려 100% `capture_secure` 오탐(2/2 재현).
 *  · v0.2.1 은 **프로브 경로에만** 이 정책을 적용했다 → `screenshot` 명령의 `captureOnce()` 는 여전히 onFailure 를
 *    구분 없이 null → 4005 `capture_secure` (연속 screenshot 3/24 = 12.5% 오판 · SM_S928N v0.2.1 QA S03_04/S03_05/S04_02).
 *
 * v0.2.2 해석(이 파일 하나로 프로브·캡처 두 경로를 모두 판정한다):
 *  · **N-6 안전 창 확대** — 실측 skip gap 267~345ms 가 350ms 경계에 붙어 있었다 → [SAFE_GAP_MS] **380ms**
 *    (AOSP 333ms + 47ms 여유 · 콜백·스케줄러 지연 흡수).
 *  · **N-1 캡처 경로도 같은 정책** — 요청 전 [waitForSafeGapMs] 만큼 안전 간격까지 기다린 뒤 요청하고,
 *    `onFailure(3)` 이면 [shouldRetryCapture] 로 **안전 대기 후 1회 재시도**. 그래도 3 이면 [isThrottleError] 로
 *    "스로틀 소진"을 보안 화면과 구분한다(호출자가 4005 대신 재시도 가능 오류로 돌려준다).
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

    /**
     * 벽시계·콜백 지연 여유를 더한 안전 간격(ms) — 이보다 가깝게 연속 요청하면 프로브를 건너뛰고,
     * 캡처는 요청 전에 남은 시간만큼 기다린다.
     * v0.2.2 (N-6): 350 → **380ms** (실측 경계 267~345ms · 서버 최소 간격 + 47ms 여유).
     */
    const val SAFE_GAP_MS = 380L

    /** 안전 여유(ms) — [SAFE_GAP_MS] − [SERVER_MIN_INTERVAL_MS]. */
    const val SAFE_MARGIN_MS = SAFE_GAP_MS - SERVER_MIN_INTERVAL_MS

    /** v0.2.2 (N-1) — 스로틀 실패 시 캡처 최대 시도 횟수(최초 1회 + 재시도 1회). */
    const val MAX_CAPTURE_ATTEMPTS = 2

    /** 마지막 스크린샷 요청에서 [SAFE_GAP_MS] 안이면 프로브를 건너뛴다(스로틀 창). 시계 역전·이력 없음은 false. */
    fun shouldSkipForThrottle(nowMs: Long, lastRequestAtMs: Long): Boolean {
        if (lastRequestAtMs <= 0L) return false
        val gap = nowMs - lastRequestAtMs
        return gap in 0 until SAFE_GAP_MS
    }

    /**
     * v0.2.2 (N-1 · N-6) — 다음 `takeScreenshot` 요청까지 기다려야 할 시간(ms).
     *  · 이력 없음(0)·시계 역전 → 0
     *  · 직전 요청에서 [SAFE_GAP_MS] 미만 → 남은 간격(1ms 이상)
     *  · 그 밖 → 0
     */
    fun waitForSafeGapMs(nowMs: Long, lastRequestAtMs: Long): Long {
        if (lastRequestAtMs <= 0L) return 0L
        val gap = nowMs - lastRequestAtMs
        if (gap < 0L) return 0L
        if (gap >= SAFE_GAP_MS) return 0L
        return (SAFE_GAP_MS - gap).coerceAtLeast(1L)
    }

    /** v0.2.2 (N-1) — 이 실패 코드가 333ms 스로틀인가(보안 화면이 아니다). */
    fun isThrottleError(errorCode: Int): Boolean = errorCode == ERROR_INTERVAL_TIME_SHORT

    /**
     * v0.2.2 (N-1) — 스로틀 실패 뒤 한 번 더 시도할 것인가. `attempt` 는 방금 끝난 시도 번호(1부터).
     *  · 스로틀(3)이고 아직 [MAX_CAPTURE_ATTEMPTS] 미만이면 true(최초 + 1회 재시도)
     *  · 그 밖의 실패·이미 재시도했으면 false
     */
    fun shouldRetryCapture(errorCode: Int, attempt: Int): Boolean =
        isThrottleError(errorCode) && attempt < MAX_CAPTURE_ATTEMPTS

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
