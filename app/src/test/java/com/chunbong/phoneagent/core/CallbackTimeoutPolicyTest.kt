package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A17 — 스크린샷·제스처 콜백 대기 기한.
 */
class CallbackTimeoutPolicyTest {

    @Test
    fun screenshotTimeoutIsBounded() {
        assertEquals(2_000L, CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS)
        assertTrue(CallbackTimeoutPolicy.SCREENSHOT_TIMEOUT_MS > 0L)
    }

    @Test
    fun gestureTimeoutIsGestureLengthPlusGrace() {
        // 탭 40ms → 1540ms
        assertEquals(1_540L, CallbackTimeoutPolicy.gestureTimeoutMs(40L))
        // 롱프레스 600ms → 2100ms
        assertEquals(2_100L, CallbackTimeoutPolicy.gestureTimeoutMs(600L))
        assertEquals(1_500L + CallbackTimeoutPolicy.GESTURE_GRACE_MS, CallbackTimeoutPolicy.gestureTimeoutMs(1_500L) + 0L)
        // 음수·0 은 여유 시간만
        assertEquals(CallbackTimeoutPolicy.GESTURE_GRACE_MS, CallbackTimeoutPolicy.gestureTimeoutMs(0L))
        assertEquals(CallbackTimeoutPolicy.GESTURE_GRACE_MS, CallbackTimeoutPolicy.gestureTimeoutMs(-100L))
        // 상한을 넘는 요청 길이는 상한으로 잘라 기한이 폭발하지 않는다
        assertEquals(CallbackTimeoutPolicy.GESTURE_MAX_MS + CallbackTimeoutPolicy.GESTURE_GRACE_MS, CallbackTimeoutPolicy.gestureTimeoutMs(10_000_000L))
        assertTrue(CallbackTimeoutPolicy.gestureTimeoutMs(1_000L) > CallbackTimeoutPolicy.gestureTimeoutMs(40L))
    }

    @Test
    fun elapsedBoundaryIsInclusive() {
        assertFalse(CallbackTimeoutPolicy.isTimedOut(999L, 1_000L))
        assertTrue(CallbackTimeoutPolicy.isTimedOut(1_000L, 1_000L))
        assertTrue(CallbackTimeoutPolicy.isTimedOut(1_001L, 1_000L))
    }
}
