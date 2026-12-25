package com.chunbong.phoneagent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.7 A08 — 잠금 해제(USER_PRESENT) 직후 세션 재개는 「잠금 대기 → ARMED」 한 번에만.
 * 이미 ARMED 인 세션(잠금 없이 SCREEN_ON 에서 재개됨)을 다시 연결하지 않는다.
 */
class UserPresentPolicyTest {

    @Test
    fun resumesOnlyWhenUnlockMovesPausedLockedToArmed() {
        assertTrue(UserPresentPolicy.shouldResume(AgentState.PAUSED_LOCKED, AgentState.ARMED))
    }

    @Test
    fun doesNotReconnectAlreadyArmedSession() {
        assertFalse(UserPresentPolicy.shouldResume(AgentState.ARMED, AgentState.ARMED))
    }

    @Test
    fun doesNotResumeWhenStillPausedOrOff() {
        assertFalse(UserPresentPolicy.shouldResume(AgentState.PAUSED_LOCKED, AgentState.PAUSED_LOCKED))
        assertFalse(UserPresentPolicy.shouldResume(AgentState.OFF, AgentState.OFF))
        assertFalse(UserPresentPolicy.shouldResume(AgentState.STOPPED, AgentState.STOPPED))
        assertFalse(UserPresentPolicy.shouldResume(AgentState.PAUSED_LOCKED, AgentState.ARMED_SCREEN_OFF))
    }

    @Test
    fun stateMachineUnlockFromPausedLockedLandsArmedAndPolicyMatches() {
        val sm = AgentStateMachine()
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        sm.onEvent(AgentEvent.SCREEN_OFF)
        sm.onEvent(AgentEvent.SCREEN_ON)
        sm.onEvent(AgentEvent.LOCKED)
        val before = sm.state
        sm.onEvent(AgentEvent.UNLOCKED)
        assertTrue(UserPresentPolicy.shouldResume(before, sm.state))
    }
}
