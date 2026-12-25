package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.1.7 A14 — 페어링 상태를 「등록 대기 · 인증 완료 · 재발급 필요 · 미완료」로 나눈다. */
class PairingStatusPolicyTest {

    @Test
    fun unpairedWhenNoCredentials() {
        assertEquals(PairingState.UNPAIRED, PairingStatusPolicy.resolve(hasCredentials = false, verified = false, pendingCodeValid = false))
        assertEquals(PairingState.UNPAIRED, PairingStatusPolicy.resolve(hasCredentials = false, verified = true, pendingCodeValid = true))
    }

    @Test
    fun awaitingVerifyWhileFirstConnectionIsPending() {
        assertEquals(PairingState.AWAITING_VERIFY, PairingStatusPolicy.resolve(hasCredentials = true, verified = false, pendingCodeValid = true))
    }

    @Test
    fun verifiedAfterServerHelloAuthentication() {
        assertEquals(PairingState.VERIFIED, PairingStatusPolicy.resolve(hasCredentials = true, verified = true, pendingCodeValid = false))
        assertEquals(PairingState.VERIFIED, PairingStatusPolicy.resolve(hasCredentials = true, verified = true, pendingCodeValid = true))
    }

    @Test
    fun needsReissueWhenCodeExpiredBeforeVerification() {
        assertEquals(PairingState.CODE_EXPIRED, PairingStatusPolicy.resolve(hasCredentials = true, verified = false, pendingCodeValid = false))
    }

    @Test
    fun labelsAreDistinctAndNameTheHost() {
        val host = "desktop-pn4ejcq.tail829baf.ts.net"
        val labels = PairingState.values().map { PairingStatusPolicy.label(it, host) }
        assertEquals(labels.size, labels.distinct().size)
        // 미완료 문구는 호스트가 없고, 나머지 세 상태는 어느 서버인지 호스트를 함께 보여 준다.
        assertTrue(!PairingStatusPolicy.label(PairingState.UNPAIRED, host).contains(host))
        for (s in listOf(PairingState.AWAITING_VERIFY, PairingState.VERIFIED, PairingState.CODE_EXPIRED)) {
            assertTrue(PairingStatusPolicy.label(s, host).contains(host))
        }
        assertTrue(PairingStatusPolicy.label(PairingState.AWAITING_VERIFY, host).contains("등록 대기"))
        assertTrue(PairingStatusPolicy.label(PairingState.VERIFIED, host).contains("인증 완료"))
        assertTrue(PairingStatusPolicy.label(PairingState.CODE_EXPIRED, host).contains("재발급"))
    }
}
