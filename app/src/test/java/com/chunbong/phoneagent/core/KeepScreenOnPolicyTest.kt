package com.chunbong.phoneagent.core

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.5 — 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」 정책 검증.
 * 활성 작동(ON=ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM)에서만 FLAG_KEEP_SCREEN_ON ON,
 * OFF · STOPPED · 화면 꺼짐/잠금 대기 · 서비스 해제(unbind)에서는 OFF.
 */
class KeepScreenOnPolicyTest {

    @Test
    fun flagConstantMatchesWindowManagerKeepScreenOn() {
        assertEquals(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON)
        assertEquals(0x00000080, KeepScreenOnPolicy.FLAG_KEEP_SCREEN_ON)
    }

    @Test
    fun holdsScreenOnlyWhileAgentIsActivelyOn() {
        // ON(READY) · 동작 · CONFIRM → 유지
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ARMED))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.PREVIEW))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ACTING))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.VERIFYING))
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.CONFIRM))

        // OFF · STOP · 화면 꺼짐/잠금 대기 → 해제(대기 중 배터리 소모 0)
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.OFF))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.STOPPED))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.ARMED_SCREEN_OFF))
        assertFalse(KeepScreenOnPolicy.shouldHold(AgentState.PAUSED_LOCKED))
    }

    @Test
    fun serviceLossAlwaysReleasesEvenIfStateStillLooksActive() {
        // onUnbind/onDestroy — 상태가 아직 ARMED 여도 serviceUsable=false 면 즉시 해제
        for (s in AgentState.values()) {
            assertFalse("state=$s", KeepScreenOnPolicy.shouldHold(s, serviceUsable = false))
        }
        assertTrue(KeepScreenOnPolicy.shouldHold(AgentState.ARMED, serviceUsable = true))
    }

    @Test
    fun stateMachineTransitionsToggleKeepScreenOn() {
        val sm = AgentStateMachine()
        // IDLE(OFF) → ON(ARMED): 켜짐
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        assertEquals(AgentState.ARMED, sm.state)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state, serviceUsable = true))

        // 동작 체인: ARMED → PREVIEW → ACTING → VERIFYING → ARMED 모두 유지
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.PREVIEW_DONE)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.ACTING_DONE)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.VERIFYING_DONE)
        assertEquals(AgentState.ARMED, sm.state)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))

        // 화면 꺼짐 → 해제 · 화면 켜짐 → 복귀 유지
        sm.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, sm.state)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))

        // STOP → 해제
        sm.onEvent(AgentEvent.STOP)
        assertEquals(AgentState.STOPPED, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))

        // 재무장 → 다시 유지 · OFF → 해제
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))
        sm.onEvent(AgentEvent.PHONE_TURN_OFF)
        assertEquals(AgentState.OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
    }

    @Test
    fun shouldChangeOnlyWhenDesiredValueDiffers() {
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = false, AgentState.ARMED))
        assertFalse(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.ARMED))
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.OFF))
        assertFalse(KeepScreenOnPolicy.shouldChange(currentlyHeld = false, AgentState.OFF))
        // 서비스 해제(unbind) — 현재 유지 중이었어도 바꿔야 한다
        assertTrue(KeepScreenOnPolicy.shouldChange(currentlyHeld = true, AgentState.ARMED, serviceUsable = false))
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
}
