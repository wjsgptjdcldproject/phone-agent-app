package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.security.ApprovalGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.6 PA-1 — CONFIRM 무기한 고착 + FLAG_KEEP_SCREEN_ON 계속 켜짐 결함 회귀 테스트.
 *  · CONFIRM → 60초 TTL → (감시) CONFIRM_RESOLVED → ARMED
 *  · 승인 실패(approveOnDevice false) → CONFIRM_RESOLVED → ARMED
 *  · isIdleTimeoutDue 에 CONFIRM 포함(감시 유실 시 최소 유휴 시간 뒤 자동 OFF)
 */
class ConfirmWatchPolicyTest {

    @Test
    fun watchDelayIsConfirmTtlPlusGrace() {
        assertEquals(Guardrails.CONFIRM_TTL_MS + ConfirmWatchPolicy.GRACE_MS, ConfirmWatchPolicy.watchDelayMs())
        assertEquals(60_250L, ConfirmWatchPolicy.watchDelayMs())
    }

    @Test
    fun confirmExpiresToArmedAfterSixtySecondsInsteadOfStuck() {
        var now = 1_000L
        val sm = AgentStateMachine { now }
        val gate = ApprovalGate(ttlMs = Guardrails.CONFIRM_TTL_MS) { now }
        sm.onEvent(AgentEvent.PHONE_TURN_ON, now)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED, now)
        gate.request("cmd-1", "com.kakao.talk", ActionKind.TAP, "h", "com.kakao.talk|com.kakao.talk", now)
        sm.onEvent(AgentEvent.NEED_CONFIRM, now)
        assertEquals(AgentState.CONFIRM, sm.state)
        // CONFIRM 에 있는 동안에도 화면 유지 정책은 유지 상태다(활성 작동) — 다만 60초 뒤 반드시 빠져나와야 한다.
        assertTrue(KeepScreenOnPolicy.shouldHold(sm.state))

        // TTL 직전: 승인 항목이 아직 유효 → 감시는 아무것도 하지 않는다
        now = 1_000L + Guardrails.CONFIRM_TTL_MS - 1
        assertTrue(gate.isPending(now))
        assertFalse(ConfirmWatchPolicy.shouldResolveOnTimeout(sm.state, gate.isPending(now)))
        assertEquals(AgentState.CONFIRM, sm.state)

        // TTL 경과 = 감시 코루틴이 깨어나는 시점: 승인 항목 만료(current()=null) → CONFIRM_RESOLVED → ARMED
        now = 1_000L + ConfirmWatchPolicy.watchDelayMs()
        assertNull(gate.current(now))
        assertTrue(ConfirmWatchPolicy.shouldResolveOnTimeout(sm.state, gate.isPending(now)))
        sm.onEvent(AgentEvent.CONFIRM_RESOLVED, now)
        assertEquals(AgentState.ARMED, sm.state)
        assertTrue(sm.state.acceptsRemoteCommands)
        // ARMED 복귀 후에는 새 원격 명령을 다시 받는다(4003 CONFIRM_ACTIVE 고착 해소)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED, now)
        assertEquals(AgentState.PREVIEW, sm.state)
    }

    @Test
    fun confirmStillReleasedWhenScreenTurnsOffWhileWaiting() {
        val sm = AgentStateMachine { 0L }
        sm.onEvent(AgentEvent.PHONE_TURN_ON)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED)
        sm.onEvent(AgentEvent.NEED_CONFIRM)
        assertEquals(AgentState.CONFIRM, sm.state)
        sm.onEvent(AgentEvent.SCREEN_OFF)
        assertEquals(AgentState.ARMED_SCREEN_OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
    }

    @Test
    fun failedDeviceAuthResolvesToArmedInsteadOfLeavingConfirm() {
        var now = 5_000L
        val sm = AgentStateMachine { now }
        val gate = ApprovalGate(ttlMs = Guardrails.CONFIRM_TTL_MS) { now }
        sm.onEvent(AgentEvent.PHONE_TURN_ON, now)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED, now)
        val c = gate.request("cmd-2", "com.kakao.talk", ActionKind.TAP, "h", "com.kakao.talk|com.kakao.talk", now)
        sm.onEvent(AgentEvent.NEED_CONFIRM, now)
        // 컨트롤러 approveConfirm(!ok) 경로와 같은 규칙: 승인 실패 → 게이트 폐기 + CONFIRM_RESOLVED → ARMED
        assertFalse(gate.approveOnDevice(c.id, "com.kakao.talk|com.kakao.talk", deviceAuthPassed = false, now = now))
        gate.invalidate()
        sm.onEvent(AgentEvent.CONFIRM_RESOLVED, now)
        assertEquals(AgentState.ARMED, sm.state)
        assertFalse(gate.isPending(now))
        assertFalse(gate.wasUsed(c.id))
    }

    @Test
    fun idleTimeoutIncludesConfirmSoAutoOffStillReleasesStuckConfirm() {
        var now = 1_000L
        val sm = AgentStateMachine { now }
        sm.onEvent(AgentEvent.PHONE_TURN_ON, now)
        sm.onEvent(AgentEvent.COMMAND_ACCEPTED, now)
        sm.onEvent(AgentEvent.NEED_CONFIRM, now)
        assertEquals(AgentState.CONFIRM, sm.state)
        val idle = 15 * 60_000L
        assertFalse(sm.isIdleTimeoutDue(now + idle - 1, idle))
        assertTrue(sm.isIdleTimeoutDue(now + idle, idle))
        sm.onEvent(AgentEvent.IDLE_TIMEOUT, now + idle)
        assertEquals(AgentState.OFF, sm.state)
        assertFalse(KeepScreenOnPolicy.shouldHold(sm.state))
    }
}
