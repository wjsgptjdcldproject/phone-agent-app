package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — 재부팅 자동 복귀(BOOT_COMPLETED) 정책 검증.
 *  · 사용자가 ON 으로 켜 둔 의도(resumeAfterBoot) · 페어링 자격 · 상태 OFF 일 때만 복귀.
 *  · OFF·STOP·자동 OFF 로 끈 경우(false)에는 절대 복귀하지 않는다.
 *  · 잠금·화면 꺼짐이면 세션을 열지 않는다(잠금/생체인증 우회 0).
 */
class BootRestorePolicyTest {

    @Test
    fun restoresOnlyWhenUserLeftAgentOnPairedAndOff() {
        assertTrue(BootRestorePolicy.shouldRestore(resumeAfterBoot = true, paired = true, state = AgentState.OFF))
        // 사용자가 OFF·STOP·자동 OFF 로 껐다 → 절대 복귀 안 함
        assertFalse(BootRestorePolicy.shouldRestore(resumeAfterBoot = false, paired = true, state = AgentState.OFF))
        // 페어링 자격 없음 → 복귀 안 함
        assertFalse(BootRestorePolicy.shouldRestore(resumeAfterBoot = true, paired = false, state = AgentState.OFF))
        // 이미 켜져 있거나 STOP 상태 → 이 경로로 재무장하지 않는다
        assertFalse(BootRestorePolicy.shouldRestore(resumeAfterBoot = true, paired = true, state = AgentState.ARMED))
        assertFalse(BootRestorePolicy.shouldRestore(resumeAfterBoot = true, paired = true, state = AgentState.STOPPED))
        assertFalse(BootRestorePolicy.shouldRestore(resumeAfterBoot = true, paired = true, state = AgentState.CONFIRM))
    }

    @Test
    fun sessionOpensOnlyWhenStateMachineEndsUpArmedNotLockedOrScreenOff() {
        // 잠금화면 → PAUSED_LOCKED (세션 열지 않음 · 잠금 해제를 기다린다)
        assertFalse(BootRestorePolicy.mayResumeSession(AgentState.PAUSED_LOCKED))
        // 화면 꺼짐 → ARMED_SCREEN_OFF (화면이 켜질 때까지 기다린다)
        assertFalse(BootRestorePolicy.mayResumeSession(AgentState.ARMED_SCREEN_OFF))
        assertTrue(BootRestorePolicy.mayResumeSession(AgentState.ARMED))
        assertFalse(BootRestorePolicy.mayResumeSession(AgentState.OFF))
        assertFalse(BootRestorePolicy.mayResumeSession(AgentState.STOPPED))
    }

    @Test
    fun defersRestoreUntilAccessibilityServiceConnects() {
        assertTrue(BootRestorePolicy.shouldDeferUntilService(resumeAfterBoot = true, paired = true, state = AgentState.OFF, serviceConnected = false))
        assertFalse(BootRestorePolicy.shouldDeferUntilService(resumeAfterBoot = true, paired = true, state = AgentState.OFF, serviceConnected = true))
        // 복귀 대상이 아니면 보류도 없다
        assertFalse(BootRestorePolicy.shouldDeferUntilService(resumeAfterBoot = false, paired = true, state = AgentState.OFF, serviceConnected = false))
    }

    @Test
    fun stateMachineTurnOnFollowedByLockedOrScreenOffEndsInWaitingWithoutBypass() {
        // 복귀 순서: PHONE_TURN_ON → (실제 잠금이면) LOCKED · (화면 꺼짐이면) SCREEN_OFF
        val locked = AgentStateMachine(initial = AgentState.OFF)
        locked.onEvent(BootRestorePolicy.RESTORE_EVENT)
        assertEquals(AgentState.ARMED, locked.state)
        locked.onEvent(AgentEvent.LOCKED)
        assertEquals(AgentState.PAUSED_LOCKED, locked.state)
        assertFalse(BootRestorePolicy.mayResumeSession(locked.state))
        // 잠금 해제 → ARMED → 그때 세션을 연다
        locked.onEvent(AgentEvent.UNLOCKED)
        assertEquals(AgentState.ARMED, locked.state)
        assertTrue(BootRestorePolicy.mayResumeSession(locked.state))

        val screenOff = AgentStateMachine(initial = AgentState.OFF)
        screenOff.onEvent(BootRestorePolicy.RESTORE_EVENT)
        screenOff.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, screenOff.state)
        assertFalse(BootRestorePolicy.mayResumeSession(screenOff.state))
        screenOff.onEvent(AgentEvent.SCREEN_ON)
        assertEquals(AgentState.ARMED, screenOff.state)
        assertTrue(BootRestorePolicy.mayResumeSession(screenOff.state))

        // 복귀 경로는 폰 ON 스위치와 같은 PHONE_TURN_ON 하나뿐이다
        assertEquals(AgentEvent.PHONE_TURN_ON, BootRestorePolicy.RESTORE_EVENT)
    }
}
