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
}
