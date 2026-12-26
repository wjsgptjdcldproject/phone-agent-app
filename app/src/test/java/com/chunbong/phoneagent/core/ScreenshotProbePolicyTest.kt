package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.1 (F2) — 보안 확인 프로브의 333ms 스로틀 오탐 판정 검증.
 *  · `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니다(허용) — `SECURE_WINDOW(6)` 등은 그대로 차단.
 *  · 직전 요청에서 350ms 안이면 프로브를 건너뛴다(허용).
 */
class ScreenshotProbePolicyTest {

    @Test
    fun throttleWindowSkipsProbe() {
        // 직전 요청에서 350ms 미만 → 건너뛴다
        assertTrue(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 900L))
        assertTrue(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 651L))
        // 350ms 이상 → 프로브 실행
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 650L))
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 500L))
        // 요청 이력이 없으면(0) 건너뛰지 않는다
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 0L))
        // 시계 역전(비정상)도 건너뛰지 않는다
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(nowMs = 1000L, lastRequestAtMs = 1200L))
        // AOSP 상수 정합 — 안전 간격은 서버 최소 간격 333ms 보다 크다
        assertEquals(333L, ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS)
        assertTrue(ScreenshotProbePolicy.SAFE_GAP_MS > ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS)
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
