package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.security.KillSwitch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.1.6 PA-5 — 「에이전트 끄기」·「페어링 해제」는 STOP 과 같은 규칙으로 진행 중 세대를 무효화한다. */
class SessionEndPolicyTest {

    @Test
    fun turningOffOrUnpairingInvalidatesInFlightGeneration() {
        val ks = KillSwitch()
        val gen = ks.beginAction()!!
        SessionEndPolicy.invalidateInFlight(ks)   // setAgentOn(false) · unpair() 가 부르는 경로
        assertFalse(ks.isCurrent(gen))
        assertNull(ks.beginAction())
        // 폰 ON 스위치로 재무장하면 새 세대가 발급된다
        ks.rearm(onPhoneSwitch = true)
        val fresh = ks.beginAction()
        assertNotNull(fresh)
        assertTrue(ks.isCurrent(fresh!!))
    }

    @Test
    fun screenOffOrLockAbortsInFlightWithoutStoppingSession() {
        // v0.1.7 A01 — 화면 꺼짐·잠금은 세대만 올려 진행 중 동작을 끊는다(STOPPED 로 만들지 않아 재무장 불필요).
        val ks = KillSwitch()
        val gen = ks.beginAction()!!
        SessionEndPolicy.abortInFlight(ks)
        assertFalse(ks.isCurrent(gen))
        assertFalse(ks.stopped)              // STOP 아님 — 화면이 돌아오면 계속 받는다
        val fresh = ks.beginAction()
        assertNotNull(fresh)
        assertTrue(ks.isCurrent(fresh!!))
        assertFalse(ks.isCurrent(gen))
    }
}
