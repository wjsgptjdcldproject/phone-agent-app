package com.chunbong.phoneagent.core

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」 정책 검증.
 * v0.1.5~v0.1.11: ON(ARMED) 내내 유지.
 * **v0.1.12 — 저전력 상시 대기**: 실행 중(PREVIEW · ACTING · VERIFYING · CONFIRM) 과
 * ARMED 의 active window(명령 직후 20초) 에서만 FLAG_KEEP_SCREEN_ON ON,
 * ARMED 저전력 대기(active window 밖) · OFF · STOPPED · 화면 꺼짐/잠금 대기 · 서비스 해제(unbind)에서는 OFF.
 */
class KeepScreenOnPolicyTest {

    @Test
    fun flagConstantMatchesWindowManagerKeepScreenOn() {
        assertEquals(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON)
        assertEquals(0x00000080, KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON)
    }

    @Test
    fun holdsScreenOnlyWhileExecutingOrInsideActiveWindow() {
        // 실행 중 → 유지
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.PREVIEW))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ACTING))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.VERIFYING))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.CONFIRM))

        // v0.1.12 — ARMED 는 active window 안에서만 유지, 대기(idle)에서는 해제
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, activeWindow = true))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, activeWindow = false))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.ARMED)) // 기본값 = 대기

        // OFF · STOP · 화면 꺼짐/잠금 대기 → 해제(대기 중 배터리 소모 0)
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.OFF))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.STOPPED))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.ARMED_SCREEN_OFF))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.PAUSED_LOCKED))
    }

    @Test
    fun serviceLossAlwaysReleasesEvenIfStateStillLooksActive() {
        // onUnbind/onDestroy — 상태가 아직 ARMED(active window 안) 여도 serviceUsable=false 면 즉시 해제
        for (s in AgentState.values()) {
            assertFalse("state=$s", KeepScreenOnPolicy.shouldHold(s, serviceUsable = false, activeWindow = true))
        }
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, serviceUsable = true, activeWindow = true))
    }

    @Test
    fun stateMachineTransitionsToggleKeepScreenOn() {
        val sm = AgentStateMachine()
        var activeUntil = 0L
        val now = 1_000_000L

        // IDLE(OFF) → ON(ARMED): 명령 직후가 아니면 저전력 대기 → 해제
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.ARMED, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(now, activeUntil)))

        // 명령 도착 → active window 20초 → 유지
        activeUntil = StandbyPolicy.activeUntil(now)
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(now, activeUntil)))
        // 20초 뒤 → 다시 저전력 대기(해제)
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(now + StandbyPolicy.ACTIVE_WINDOW_MS, activeUntil)))

        // 동작 체인: ARMED → PREVIEW → ACTING → VERIFYING → ARMED 모두 유지(active window 무관)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.PREVIEW_DONE)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.ACTING_DONE)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.VERIFYING_DONE)
        assertEquals(AgentState.ARMED, sm.state)
        // 완료 직후 active window
        val afterDone = StandbyPolicy.activeUntil(now + 700)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(now + 700, afterDone)))
        // active window 만료 후 대기
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(afterDone, afterDone)))

        // 화면 꺼짐 → 해제 · 화면 켜짐 → 복귀(그때 다시 active window 면 유지)
        sm.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true, activeWindow = false))

        // STOP → 해제
        sm.onEvent(AgentEvent.STOP)
        assertEquals(AgentState.STOPPED, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))

        // 재무장 → active window 전에는 대기 · OFF → 해제
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true, activeWindow = false))
        sm.onEvent(AgentEvent.PHONE_TURN_OFF)
        assertEquals(AgentState.OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
    }

    @Test
    fun shouldChangeOnlyWhenDesiredValueDiffers() {
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = false, AgentState.ARMED, activeWindow = true))
        assertFalse(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.ARMED, activeWindow = true))
        // v0.1.12 — active window 가 끝나면 ARMED 라도 유지 해제로 바꿔야 한다
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.ARMED, activeWindow = false))
        assertFalse(KeepScreenOnPolicy.shouldChange(currentlyHeld = false, AgentState.ARMED, activeWindow = false))
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.OFF))
        assertFalse(KeepScreenOnPolicy.shouldChange(currentlyHeld = false, AgentState.OFF))
        // 서비스 해제(unbind) — 현재 유지 중이었어도 바꿔야 한다
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.ARMED, serviceUsable = false, activeWindow = true))
    }

    @Test
    fun withFlagSetsAndClearsKeepScreenOnBitWithoutTouchingOtherFlags() {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val on = KeepScreenOnPolicy.withFlag(base, hold = true)
        assertTrue(on and KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON != 0)
        // 기존 플래그 비트는 그대로 유지
        assertEquals(base, on and KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON.inv())

        val off = KeepScreenOnPolicy.withFlag(on, hold = false)
        assertEquals(base, off)
        assertEquals(0, off and KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON)

        // 이미 켜진 값에 다시 켜기 — 멱등
        assertEquals(on, KeepScreenOnPolicy.withFlag(on, hold = true))
        // 이미 꺼진 값에 다시 끄기 — 멱등
        assertEquals(off, KeepScreenOnPolicy.withFlag(off, hold = false))
    }

    @Test
    fun activeSessionHoldsScreenOnAndSessionEndReleasesImmediately() {
        // v0.1.13 — active window = 활성 작업 세션의 유휴 마감(기본 60초) · 세션 종료·단절 시 즉시 해제
        var now = 1_000_000L
        val session = ActivitySession()
        fun hold(): Boolean = KeepScreenOnPolicy.shouldHold(
            AgentState.ARMED, serviceUsable = true, activeWindow = StandbyPolicy.isActiveWindow(now, if (session.active) session.idleUntilMs else 0L),
        )
        // 세션 없음(저전력 대기) → 해제
        assertFalse(hold())
        // 첫 명령 → 세션 자동 시작 → 화면 유지
        session.touch(now)
        assertTrue(hold())
        // 유휴 60초 안 — 계속 유지(명령 사이가 벌어져도 아일랜드·화면 유지)
        now += 59_999L
        assertTrue(hold())
        // 60초 유휴 만료 → 세션 종료 → 즉시 해제
        now += 1L
        assertTrue(session.isExpired(now))
        session.end()
        assertFalse(hold())
        // 다시 명령 → 다시 켜짐 · session_end 즉시 해제
        session.touch(now)
        assertTrue(hold())
        session.end()
        assertFalse(hold())
        // 실행 중(PREVIEW~CONFIRM)은 세션과 무관하게 유지
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ACTING, serviceUsable = true, activeWindow = false))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.CONFIRM, serviceUsable = true, activeWindow = false))
    }
}
