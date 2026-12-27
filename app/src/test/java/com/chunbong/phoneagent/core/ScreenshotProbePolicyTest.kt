package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.1 (F2) → v0.2.2 (N-1 · N-6) — 스크린샷 스로틀 오탐 판정 검증.
 *  · `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니다(허용) — `SECURE_WINDOW(6)` 등은 그대로 차단.
 *  · 직전 요청에서 SAFE_GAP_MS(380ms) 안이면 프로브를 건너뛰고, 캡처는 남은 시간만큼 기다린다.
 *  · 캡처 실패가 스로틀(3)이면 1회 재시도, 재시도까지 스로틀이면 "스로틀 소진"(보안 아님)으로 구분한다.
 */
class ScreenshotProbePolicyTest {

    @Test
    fun throttleWindowSkipsProbe() {
        // 직전 요청에서 380ms 미만 → 건너뛴다
        assertTrue(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 900L))
        assertTrue(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 621L)) // gap 379
        // 380ms 이상 → 프로브 실행
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 620L)) // gap 380
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 500L))
        // 요청 이력이 없으면(0) 건너뛰지 않는다
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 0L))
        // 시계 역전(비정상)도 건너뛰지 않는다
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 1200L))
        // AOSP 상수 정합 — 안전 간격은 서버 최소 간격 333ms 보다 크고, v0.2.2 (N-6) 380ms 여유 창
        assertEquals(333L, ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS)
        assertEquals(380L, ScreenshotProbePolicy.SAFE_GAP_MS)
        assertEquals(47L, ScreenshotProbePolicy.SAFE_MARGIN_MS)
        assertTrue(ScreenshotProbePolicy.SAFE_GAP_MS > ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS)
        assertTrue("여유 47ms 이상(N-6)", ScreenshotProbePolicy.SAFE_MARGIN_MS >= 40L)
    }

    @Test
    fun waitForSafeGapTellsHowLongUntilNextRequestIsAllowed() {
        // 이력 없음·시계 역전 → 기다리지 않는다
        assertEquals(0L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 0L))
        assertEquals(0L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 1200L))
        // 380ms 이상 → 0
        assertEquals(0L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 620L))
        // 380ms 미만 → 남은 간격
        assertEquals(280L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 900L))
        assertEquals(1L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 621L))
        assertEquals(380L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 1000L))
        assertEquals(0L, ScreenshotProbePolicy.waitForSafeGapMs(nowMs = 1000L, lastRequestAtMs = 380L))
    }

    @Test
    fun throttleErrorCodeIsNotASecurityFailure() {
        assertEquals(3, ScreenshotProbePolicy.ERROR_INTERVAL_TIME_SHORT)
        assertEquals(6, ScreenshotProbePolicy.ERROR_SECURE_WINDOW)
        // 스로틀(3)만 보안 아님
        assertFalse(ScreenshotProbePolicy.isSecurityFailure(3))
        // 진짜 보안 창·접근 불가·잘못된 디스플레이/창·내부 오류·예외(-1) → fail-closed
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(6))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(2))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(4))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(5))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(1))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(-1))
        // v0.2.2 (N-1) — 스로틀 코드 판별
        assertTrue(ScreenshotProbePolicy.isThrottleError(3))
        assertFalse(ScreenshotProbePolicy.isThrottleError(6))
        assertFalse(ScreenshotProbePolicy.isThrottleError(-1))
    }

    @Test
    fun captureRetriesOnceOnlyForThrottle() {
        // v0.2.2 (N-1) — 최대 2회 시도(최초 + 1회 재시도)
        assertEquals(2, ScreenshotProbePolicy.MAX_CAPTURE_ATTEMPTS)
        assertTrue(ScreenshotProbePolicy.shouldRetryCapture(errorCode = 3, attempt = 1))
        assertFalse("두 번째 시도 뒤에는 재시도 없음", ScreenshotProbePolicy.shouldRetryCapture(errorCode = 3, attempt = 2))
        // 보안·불가 실패는 재시도하지 않는다(fail-closed)
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(errorCode = 6, attempt = 1))
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(errorCode = 2, attempt = 1))
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(errorCode = -1, attempt = 1))
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(errorCode = 1, attempt = 1))
    }

    @Test
    fun probeVerdictAllowsThrottleAndBlocksRealSecurity() {
        assertTrue(ScreenshotProbePolicy.probeVerdict(success = true, errorCode = 0))
        // 빠른 스크린샷 직후의 프로브 — 333ms 스로틀 실패는 허용(오탐 제거)
        assertTrue(ScreenshotProbePolicy.probeVerdict(success = false, errorCode = 3))
        // FLAG_SECURE 창 등 진짜 보안 신호는 그대로 차단
        assertFalse(ScreenshotProbePolicy.probeVerdict(success = false, errorCode = 6))
        assertFalse(ScreenshotProbePolicy.probeVerdict(success = false, errorCode = 2))
        assertFalse(ScreenshotProbePolicy.probeVerdict(success = false, errorCode = -1))
    }

    @Test
    fun describeGivesReadableDiagnostics() {
        assertEquals("ok", ScreenshotProbePolicy.describe(true, 0))
        assertEquals("throttled_interval_short", ScreenshotProbePolicy.describe(false, 3))
        assertEquals("secure_or_unavailable(code=6)", ScreenshotProbePolicy.describe(false, 6))
    }
}
