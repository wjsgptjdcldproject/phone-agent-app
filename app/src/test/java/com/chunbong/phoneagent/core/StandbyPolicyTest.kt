package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — 저전력 상시 대기(Idle Standby ↔ Active Execution) 정책 검증.
 */
class StandbyPolicyTest {

    @Test
    fun activeWindowIsTwentySecondsWithinRequestedRange() {
        assertTrue("요구 범위 15~30초", StandbyPolicy.ACTIVE_WINDOW_MS in 15_000L..30_000L)
        assertEquals(20_000L, StandbyPolicy.ACTIVE_WINDOW_MS)
    }

    @Test
    fun activeWindowOpensOnCommandAndExpiresAfterWindow() {
        val now = 100_000L
        val until = StandbyPolicy.activeUntil(now)
        assertEquals(now + StandbyPolicy.ACTIVE_WINDOW_MS, until)
        assertTrue(StandbyPolicy.isActiveWindow(now, until))
        assertTrue(StandbyPolicy.isActiveWindow(now + StandbyPolicy.ACTIVE_WINDOW_MS - 1, until))
        // 만료 경계(now == until) → 대기
        assertFalse(StandbyPolicy.isActiveWindow(now + StandbyPolicy.ACTIVE_WINDOW_MS, until))
        assertFalse(StandbyPolicy.isActiveWindow(now + StandbyPolicy.ACTIVE_WINDOW_MS + 1, until))
        // active window 없음(0) → 대기
        assertFalse(StandbyPolicy.isActiveWindow(now, 0L))
        assertEquals(StandbyPolicy.ACTIVE_WINDOW_MS, StandbyPolicy.remainingMs(now, until))
        assertEquals(1L, StandbyPolicy.remainingMs(until - 1, until))
        assertEquals(0L, StandbyPolicy.remainingMs(until, until))
        assertEquals(0L, StandbyPolicy.remainingMs(until + 500, until))
    }

    @Test
    fun standbyMeansArmedOutsideActiveWindow() {
        val now = 500_000L
        val until = StandbyPolicy.activeUntil(now)
        // 명령 직후 → active, 대기 아님
        assertTrue(StandbyPolicy.isActive(AgentState.ARMED, now, until))
        assertFalse(StandbyPolicy.isStandby(AgentState.ARMED, now, until))
        // 20초 뒤 → 저전력 대기
        val expired = now + StandbyPolicy.ACTIVE_WINDOW_MS
        assertFalse(StandbyPolicy.isActive(AgentState.ARMED, expired, until))
        assertTrue(StandbyPolicy.isStandby(AgentState.ARMED, expired, until))
        // 실행 중·승인 대기는 active window 와 무관하게 active · 대기 아님
        for (s in listOf(AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING, AgentState.CONFIRM)) {
            assertTrue("$s", StandbyPolicy.isActive(s, expired, 0L))
            assertFalse("$s", StandbyPolicy.isStandby(s, expired, 0L))
        }
        // 그 밖의 상태는 active 도 standby 도 아니다
        for (s in listOf(AgentState.OFF, AgentState.STOPPED, AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED)) {
            assertFalse("$s", StandbyPolicy.isActive(s, now, until))
            assertFalse("$s", StandbyPolicy.isStandby(s, now, until))
        }
    }

    @Test
    fun onlyRealCommandsWakeStandbyStatusHelloStopDoNot() {
        // 실제 명령 → active 전환
        for (m in listOf("tree", "screenshot", "tap", "tap_node", "swipe", "key", "type_text", "open_app", "long_press")) {
            assertTrue("$m", StandbyPolicy.shouldWake(m))
        }
        // 조회·인증·STOP 은 깨우지 않는다
        for (m in listOf("hello", "status", "stop")) {
            assertFalse("$m", StandbyPolicy.shouldWake(m))
        }
    }

    @Test
    fun armedKeepsSessionOnScreenOffWhileRunningAndConfirmDoNot() {
        assertTrue(StandbyPolicy.keepsSessionOnScreenOff(AgentState.ARMED))
        for (s in listOf(
            AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING, AgentState.CONFIRM,
            AgentState.OFF, AgentState.STOPPED, AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED,
        )) {
            assertFalse("$s", StandbyPolicy.keepsSessionOnScreenOff(s))
        }
    }

    @Test
    fun autoOffAlwaysSettingDisablesIdleTimeout() {
        // v0.1.12 — 자동 OFF 0(항상 대기) 이면 무동작 시간이 지나도 자동 OFF 되지 않는다.
        val s = AppSettings(autoOffMinutes = AppSettings.AUTO_OFF_ALWAYS)
        assertEquals(0L, s.autoOffMs)
        assertEquals("항상 대기 (자동 OFF 없음)", AppSettings.autoOffLabel(0))
        assertEquals("15분 무동작", AppSettings.autoOffLabel(15))
        assertTrue(AppSettings.AUTO_OFF_CHOICES.contains(0))
        val sm = AgentStateMachine(initial = AgentState.ARMED)
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        assertFalse("항상 대기면 자동 OFF 없음", sm.isIdleTimeoutDue(now = sm.lastActivityAt + 24 * 60 * 60_000L, idleMs = s.autoOffMs))
        // 기본 15분 설정은 그대로 동작
        assertTrue(sm.isIdleTimeoutDue(now = sm.lastActivityAt + 15 * 60_000L, idleMs = AppSettings().autoOffMs))
        assertFalse(sm.isIdleTimeoutDue(now = sm.lastActivityAt + 14 * 60_000L, idleMs = AppSettings().autoOffMs))
    }

    @Test
    fun resumeAfterBootDefaultsOffAndIsPersisted() {
        // 새 필드 기본값 false — v0.1.11 에서 올라온 설정에는 이 값이 없다 → 자동 복귀 없음.
        assertFalse(AppSettings().resumeAfterBoot)
        assertTrue(AppSettings().copy(resumeAfterBoot = true).resumeAfterBoot)
    }
}
