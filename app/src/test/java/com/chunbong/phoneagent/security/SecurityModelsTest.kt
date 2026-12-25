package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** RateLimiter · KillSwitch · ApprovalGate · ScreenGuard 검증. */
class SecurityModelsTest {

    @Test
    fun rateLimiterAllowsThirtyPerMinute() {
        var now = 0L
        val limiter = RateLimiter(maxActions = 30, windowMs = 60_000L) { now }
        repeat(30) { assertTrue("action $it should pass", limiter.tryAcquire(now)) }
        assertFalse(limiter.tryAcquire(now))
        assertEquals(0, limiter.remaining(now))
        // 창이 지나면 다시
        now = 60_000L
        assertTrue(limiter.tryAcquire(now))
        assertEquals(29, limiter.remaining(now))
    }

    @Test
    fun killSwitchStopsNewActionsUntilPhoneRearm() {
        val ks = KillSwitch()
        val gen = ks.beginAction()
        assertNotNull(gen)
        assertTrue(ks.isCurrent(gen!!))
        val newGen = ks.stop()
        assertTrue(ks.stopped)
        assertNull(ks.beginAction()) // STOP 후 새 동작 0건
        assertFalse(ks.isCurrent(gen))
        assertTrue(newGen > gen)
        // 원격/비폰 재무장 불가
        ks.rearm(onPhoneSwitch = false)
        assertNull(ks.beginAction())
        // 폰 스위치로만 재무장
        ks.rearm(onPhoneSwitch = true)
        assertNotNull(ks.beginAction())
    }

    @Test
    fun cancelRunningInvalidatesInFlightGenerationWithoutStopping() {
        // v0.1.4 후속: 내부 오류 복구용 — STOP(stopped=true)은 세우지 않고 진행 세대만 무효화한다.
        val ks = KillSwitch()
        val gen = ks.beginAction()!!
        val next = ks.cancelRunning()
        assertTrue(next > gen)
        assertFalse(ks.isCurrent(gen))          // 이미 시작된 파이프라인은 이어서 동작하지 않는다
        assertFalse(ks.stopped)                  // STOP 은 아니다
        val fresh = ks.beginAction()
        assertNotNull(fresh)                     // 새 동작은 계속 받는다(재무장 불필요)
        assertTrue(ks.isCurrent(fresh!!))
        assertFalse(ks.isCurrent(gen))
    }

    @Test
    fun approvalGateIsOneTimeBoundAndExpires() {
        var now = 1_000L
        val gate = ApprovalGate(ttlMs = 60_000L) { now }
        assertFalse(gate.isPending(now))
        val c = gate.request("cmd-1", "com.kakao.talk", ActionKind.TAP, "hash", "fg|win", now)
        assertTrue(gate.isPending(now))
        // 원격 confirm 플래그 개념: deviceAuthPassed=false 는 승인 아님
        assertFalse(gate.approveOnDevice(c.id, "fg|win", deviceAuthPassed = false, now = now))
        assertTrue(gate.isPending(now))
        // 화면이 바뀌면 폐기
        assertFalse(gate.approveOnDevice(c.id, "other-screen", deviceAuthPassed = true, now = now))
        assertNull(gate.current(now))
        // 새 요청 → 일회성 승인
        val c2 = gate.request("cmd-2", "com.kakao.talk", ActionKind.TAP, "hash", "fg|win", now)
        assertTrue(gate.approveOnDevice(c2.id, "fg|win", deviceAuthPassed = true, now = now + 10))
        assertTrue(gate.wasUsed(c2.id))
        assertFalse(gate.approveOnDevice(c2.id, "fg|win", deviceAuthPassed = true, now = now + 11))
        // 60초 만료
        val c3 = gate.request("cmd-3", "com.kakao.talk", ActionKind.TAP, "hash", "fg|win", now)
        assertNull(gate.current(now + 60_000L))
        assertFalse(gate.approveOnDevice(c3.id, "fg|win", deviceAuthPassed = true, now = now + 60_000L))
        // invalidate(STOP·재연결)
        gate.request("cmd-4", "com.kakao.talk", ActionKind.TAP, "hash", "fg|win", now)
        gate.invalidate()
        assertFalse(gate.isPending(now))
    }

    @Test
    fun screenGuardEvaluatesFailClosed() {
        assertEquals(StopReason.SCREEN_OFF, ScreenGuard.evaluate(false, false, false, false, false, false))
        assertEquals(StopReason.LOCKED, ScreenGuard.evaluate(true, true, false, false, false, false))
        assertEquals(StopReason.CONFIRM_ACTIVE, ScreenGuard.evaluate(true, false, false, false, false, false, confirmActive = true))
        assertEquals(StopReason.PASSWORD_FIELD, ScreenGuard.evaluate(true, false, false, false, true, false))
        assertEquals(StopReason.KEYWORD_GUARD, ScreenGuard.evaluate(true, false, false, true, false, false))
        assertEquals(StopReason.CAPTURE_SECURE, ScreenGuard.evaluate(true, false, true, false, false, false))
        assertEquals(StopReason.CAPTURE_SECURE, ScreenGuard.evaluate(true, false, false, false, false, true))
        assertNull(ScreenGuard.evaluate(true, false, false, false, false, false))
        assertTrue(ScreenGuard.hasSecureFlag(0x2000))
        assertFalse(ScreenGuard.hasSecureFlag(0x1000))
    }

    @Test
    fun sensitiveActionsRequireConfirm() {
        assertTrue(ScreenGuard.requiresConfirm(ActionKind.TAP, "결제하기"))
        assertTrue(ScreenGuard.requiresConfirm(ActionKind.TAP, "삭제"))
        assertFalse(ScreenGuard.requiresConfirm(ActionKind.TAP, "메시지 보내기 전 확인" ).not())
        assertTrue(ScreenGuard.requiresConfirm(ActionKind.TAP, "전송"))
        assertFalse(ScreenGuard.requiresConfirm(ActionKind.TAP, "프로필 보기"))
        assertFalse(ScreenGuard.requiresConfirm(ActionKind.TYPE_TEXT, "결제"))
        assertTrue(ScreenGuard.requiresConfirm(ActionKind.TAP, null, isUnknown = true))
    }
}
