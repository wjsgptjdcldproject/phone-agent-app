package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * v0.1.6 PA-3 — 잠금화면에서 화면을 켜면 ARMED 가 아니라 PAUSED_LOCKED 로 가야 한다.
 * (v0.1.5 는 state==ARMED 를 먼저 검사해 잠금화면에서도 FLAG_KEEP_SCREEN_ON·WSS 가 유지됐다)
 */
class ScreenOnPolicyTest {

    @Test
    fun keyguardIsCheckedBeforeArmedState() {
        assertEquals(ScreenOnPolicy.Action.LOCK, ScreenOnPolicy.afterScreenOn(AgentState.ARMED, keyguardLocked = true))
        assertEquals(ScreenOnPolicy.Action.LOCK, ScreenOnPolicy.afterScreenOn(AgentState.ARMED_SCREEN_OFF, keyguardLocked = true))
        assertEquals(ScreenOnPolicy.Action.RESUME, ScreenOnPolicy.afterScreenOn(AgentState.ARMED, keyguardLocked = false))
        assertEquals(ScreenOnPolicy.Action.NONE, ScreenOnPolicy.afterScreenOn(AgentState.PAUSED_LOCKED, keyguardLocked = false))
        assertEquals(ScreenOnPolicy.Action.NONE, ScreenOnPolicy.afterScreenOn(AgentState.OFF, keyguardLocked = false))
        assertEquals(ScreenOnPolicy.Action.NONE, ScreenOnPolicy.afterScreenOn(AgentState.STOPPED, keyguardLocked = false))
    }

    @Test
    fun screenOnWhileLockedEndsPausedLockedWithoutKeepScreenOn() {
        val sm = AgentStateMachine()
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        sm.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, sm.state)
        // onScreenOn() 과 같은 순서: SCREEN_ON → (잠금이면) LOCKED · RESUME 하지 않는다
        sm.onEvent(AgentEvent.SCREEN_ON)
        val action = ScreenOnPolicy.afterScreenOn(sm.state, keyguardLocked = true)
        assertEquals(ScreenOnPolicy.Action.LOCK, action)
        sm.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.PAUSED_LOCKED, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))   // 잠금화면에서 화면 꺼짐 방지 즉시 해제
        // 잠금 해제 → ARMED 복귀 (onUserPresent 경로)
        sm.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.ARMED, sm.state)
    }

    @Test
    fun screenOnWhileUnlockedResumesArmedSession() {
        val sm = AgentStateMachine()
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        sm.onEvent(AgentEvent.SCREEN_OFF)
        sm.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, sm.state)
        assertEquals(ScreenOnPolicy.Action.RESUME, ScreenOnPolicy.afterScreenOn(sm.state, keyguardLocked = false))
    }
}
