package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 상태기계 전이 검증 — OFF·ARMED·PREVIEW·ACTING·VERIFYING·CONFIRM·ARMED_SCREEN_OFF·PAUSED_LOCKED·STOPPED. */
class AgentStateMachineTest {

    private var now = 0L
    private fun machine() = AgentStateMachine { now }

    @Test
    fun phoneTurnOnArmsOnlyFromOffOrStopped() {
        val m = machine()
        assertEquals(AgentState.OFF, m.state)
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.ARMED, m.state)
        assertTrue(m.state.acceptsRemoteCommands)
        // 명령 수락 → PREVIEW → ACTING → VERIFYING → ARMED
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.PREVIEW, m.state)
        assertTrue(m.state.isRunning)
        assertFalse(m.state.acceptsRemoteCommands)
        // 실행 중 새 명령은 무시
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.PREVIEW, m.state)
        m.onEvent(AgentEvent.PREVIEW_DONE)
        assertEquals(AgentState.ACTING, m.state)
        m.onEvent(AgentEvent.ACTING_DONE)
        assertEquals(AgentState.VERIFYING, m.state)
        m.onEvent(AgentEvent.VERIFYING_DONE)
        assertEquals(AgentState.ARMED, m.state)
    }

    @Test
    fun offMeansNoWindowsAndNoCommands() {
        val m = machine()
        assertFalse(m.state.islandMayShow)
        assertFalse(m.state.stopMayShow)
        assertFalse(m.state.acceptsRemoteCommands)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.OFF, m.state)
    }

    @Test
    fun stopIsSinglePathAndOnlyPhoneSwitchRearms() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.PREVIEW_DONE)
        m.onEvent(AgentEvent.STOP)
        assertEquals(AgentState.STOPPED, m.state)
        // 잠금 해제·화면 켜짐으로 풀리지 않는다
        m.onEvent(AgentEvent.SCREEN_OFF)
        m.onEvent(AgentEvent.SCREEN_ON)
        m.onEvent(AgentEvent.LOCKED)
        m.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.STOPPED, m.state)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.STOPPED, m.state)
        // 폰 ON 스위치로만 재무장
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.ARMED, m.state)
    }

    @Test
    fun screenOffGoesToArmedScreenOffAndRejectsCommands() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, m.state)
        assertFalse(m.state.acceptsRemoteCommands)
        assertFalse(m.state.islandMayShow)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.ARMED_SCREEN_OFF, m.state)
        m.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, m.state)
    }

    @Test
    fun lockPausesAndReturnsOnlyIfPreviouslyArmedFamily() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.ACTING_DONE) // VERIFYING
        m.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.PAUSED_LOCKED, m.state)
        assertFalse(m.state.isRunning)
        m.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.ARMED, m.state)
        // 화면 꺼짐 + 잠금: 화면 켜져도 잠금이면 PAUSED_LOCKED 유지, 해제 후 ARMED
        m.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, m.state)
        m.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.PAUSED_LOCKED, m.state)
        m.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.PAUSED_LOCKED, m.state)
        m.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.ARMED, m.state)
    }

    @Test
    fun lockedFromOffStaysOff() {
        val m = machine()
        m.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.OFF, m.state)
        m.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.OFF, m.state)
    }

    @Test
    fun confirmIsEnteredFromRunningAndResolvesToArmed() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.NEED_CONFIRM)
        assertEquals(AgentState.CONFIRM, m.state)
        assertTrue(m.state.islandMayShow)
        assertFalse(m.state.acceptsRemoteCommands)
        // 확인 중에는 새 명령 거부
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertEquals(AgentState.CONFIRM, m.state)
        m.onEvent(AgentEvent.CONFIRM_RESOLVED)
        assertEquals(AgentState.ARMED, m.state)
        // CONFIRM 중 잠금 → 동작 취소 후 PAUSED_LOCKED
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.NEED_CONFIRM)
        m.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.PAUSED_LOCKED, m.state)
    }

    @Test
    fun blockedReturnsToArmed() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.BLOCKED)
        assertEquals(AgentState.ARMED, m.state)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.VERIFY_FAILED)
        // PREVIEW 에서 VERIFY_FAILED 는 무시
        assertEquals(AgentState.PREVIEW, m.state)
    }

    @Test
    fun idleTimeoutFifteenMinutesIncludesScreenOff() {
        val m = machine()
        now = 1000L
        m.markActivity(now)
        m.onEvent(AgentEvent.PHONE_TURN_ON, now)
        assertFalse(m.isIdleTimeoutDue(now + 15 * 60_000L - 1))
        assertTrue(m.isIdleTimeoutDue(now + 15 * 60_000L))
        m.onEvent(AgentEvent.SCREEN_OFF, now + 15 * 60_000L)
        assertTrue(m.isIdleTimeoutDue(now + 15 * 60_000L))
        m.onEvent(AgentEvent.IDLE_TIMEOUT, now + 15 * 60_000L)
        assertEquals(AgentState.OFF, m.state)
        // 실행 중에는 idle timeout 이 무시된다
        val m2 = machine()
        m2.onEvent(AgentEvent.PHONE_TURN_ON, now)
        m2.onEvent(AgentEvent.COMMAND_ACCEPTED, now)
        assertFalse(m2.isIdleTimeoutDue(now + 60 * 60_000L))
        m2.onEvent(AgentEvent.IDLE_TIMEOUT, now + 60 * 60_000L)
        assertEquals(AgentState.PREVIEW, m2.state)
    }

    @Test
    fun idleTimeoutUsesConfiguredWindowFromSettings() {
        // v0.1.4 후속: 설정 「자동 OFF」(5/15/30/60분)를 실제로 적용한다 — 이전에는 늘 15분 상수였다.
        val m = machine()
        now = 1000L
        m.onEvent(AgentEvent.PHONE_TURN_ON, now)
        val fiveMin = 5 * 60_000L
        assertFalse(m.isIdleTimeoutDue(now + fiveMin - 1, idleMs = fiveMin))
        assertTrue(m.isIdleTimeoutDue(now + fiveMin, idleMs = fiveMin))
        // 30분 설정이면 5분이 지나도 아직이다 · 60분 설정이면 30분이 지나도 아직이다
        assertFalse(m.isIdleTimeoutDue(now + 10 * 60_000L, idleMs = 30 * 60_000L))
        assertFalse(m.isIdleTimeoutDue(now + 45 * 60_000L, idleMs = 60 * 60_000L))
        assertTrue(m.isIdleTimeoutDue(now + 60 * 60_000L, idleMs = 60 * 60_000L))
        // 기본값은 종전 그대로 15분
        assertFalse(m.isIdleTimeoutDue(now + 14 * 60_000L))
        assertTrue(m.isIdleTimeoutDue(now + 15 * 60_000L))
    }

    @Test
    fun phoneTurnOffFromAnyState() {
        val m = machine()
        m.onEvent(AgentEvent.PHONE_TURN_ON)
        m.onEvent(AgentEvent.COMMAND_ACCEPTED)
        m.onEvent(AgentEvent.PHONE_TURN_OFF)
        assertEquals(AgentState.OFF, m.state)
        m.onEvent(AgentEvent.STOP)
        assertEquals(AgentState.OFF, m.state)
    }

    @Test
    fun turnOnWhileLockedOrScreenOffStartsPaused() {
        val a = machine()
        a.onEvent(AgentEvent.SCREEN_OFF)
        a.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.ARMED_SCREEN_OFF, a.state)
        a.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, a.state)

        val b = machine()
        b.onEvent(AgentEvent.LOCKED)
        b.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.PAUSED_LOCKED, b.state)
        b.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.ARMED, b.state)
    }
}
