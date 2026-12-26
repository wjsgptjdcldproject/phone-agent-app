package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.9 A24 — UI 단일 스냅샷(연결·접근성·페어링) 정책 검증.
 */
class UiSnapshotPolicyTest {

    @Test
    fun canTurnOnRequiresConnectedServiceAndUsablePairing() {
        assertTrue(UiSnapshotPolicy.canTurnOn(UiSnapshot(a11yConnected = true, pairing = PairingState.VERIFIED)))
        // 등록 대기(자격 증명은 있고 첫 인증 전)도 켜기 가능 — 첫 연결에서 확정된다
        assertTrue(UiSnapshotPolicy.canTurnOn(UiSnapshot(a11yConnected = true, pairing = PairingState.AWAITING_VERIFY)))
        // 서비스 미연결(재바인딩 대기·unbind) → 불가
        assertFalse(UiSnapshotPolicy.canTurnOn(UiSnapshot(a11yConnected = false, pairing = PairingState.VERIFIED)))
        // 페어링 미완료·코드 만료 → 불가
        assertFalse(UiSnapshotPolicy.canTurnOn(UiSnapshot(a11yConnected = true, pairing = PairingState.UNPAIRED)))
        assertFalse(UiSnapshotPolicy.canTurnOn(UiSnapshot(a11yConnected = true, pairing = PairingState.CODE_EXPIRED)))
        assertFalse(UiSnapshotPolicy.canTurnOn(UiSnapshot()))
    }

    @Test
    fun linkAndAccessibilityLabelsMapEveryState() {
        assertEquals("연결됨 (아웃바운드 WSS)", UiSnapshotPolicy.linkLabel("AUTHENTICATED"))
        assertEquals("연결 중…", UiSnapshotPolicy.linkLabel("CONNECTING"))
        assertEquals("재연결 대기", UiSnapshotPolicy.linkLabel("RECONNECT_WAIT"))
        assertEquals("꺼짐", UiSnapshotPolicy.linkLabel("STOPPED"))
        assertEquals("대기", UiSnapshotPolicy.linkLabel("IDLE"))
        assertEquals("대기", UiSnapshotPolicy.linkLabel("WHATEVER"))
        assertEquals("켜짐", UiSnapshotPolicy.a11yLabel(true))
        assertEquals("꺼짐 — 권한 탭에서 켜세요", UiSnapshotPolicy.a11yLabel(false))
    }

    @Test
    fun disconnectNoticeExplainsUnbindAndRebindWithoutAutoRearm() {
        // 한 번도 끊긴 적 없음 → 안내 없음
        assertNull(UiSnapshotPolicy.disconnectNotice(UiSnapshot(a11yConnected = true)))
        assertNull(UiSnapshotPolicy.disconnectNotice(UiSnapshot(a11yConnected = false)))
        // unbind 됨(아직 꺼짐) → 접근성 설정으로 안내
        val lost = UiSnapshotPolicy.disconnectNotice(UiSnapshot(a11yConnected = false, lastDisconnect = "onUnbind"))
        assertTrue(lost!!.contains("접근성"))
        // 재바인딩됨 → 다시 켜려면 「에이전트 켜기」를 탭(자동 재무장 아님)
        val rebound = UiSnapshotPolicy.disconnectNotice(UiSnapshot(a11yConnected = true, lastDisconnect = "onUnbind"))
        assertTrue(rebound!!.contains("에이전트 켜기"))
    }
}

/** v0.1.9 ⑥ — 프로세스 재생성 직후 저장 agentOn 정리. */
class StartupReconcilePolicyTest {

    @Test
    fun staleSavedAgentOnIsClearedOnlyWhileActuallyOff() {
        assertTrue(StartupReconcilePolicy.shouldClear(savedAgentOn = true, actualState = AgentState.OFF))
        assertFalse(StartupReconcilePolicy.shouldClear(savedAgentOn = false, actualState = AgentState.OFF))
        assertFalse(StartupReconcilePolicy.shouldClear(savedAgentOn = true, actualState = AgentState.ARMED))
        assertFalse(StartupReconcilePolicy.shouldClear(savedAgentOn = true, actualState = AgentState.STOPPED))
        assertFalse(StartupReconcilePolicy.reconciled(savedAgentOn = true, actualState = AgentState.OFF))
        assertTrue(StartupReconcilePolicy.reconciled(savedAgentOn = true, actualState = AgentState.ARMED))
    }
}

/** v0.1.9 A37 — 페어링 만료 경계(now >= exp = 만료) 단일 규칙. */
class PairingExpiryPolicyTest {

    @Test
    fun expiryIsAnExclusiveUpperBound() {
        assertTrue(PairingExpiryPolicy.isExpired(nowSec = 1000L, expiresAtSec = 1000L))
        assertTrue(PairingExpiryPolicy.isExpired(nowSec = 1001L, expiresAtSec = 1000L))
        assertFalse(PairingExpiryPolicy.isExpired(nowSec = 999L, expiresAtSec = 1000L))
        assertTrue(PairingExpiryPolicy.isValid(nowSec = 999L, expiresAtSec = 1000L))
        assertFalse(PairingExpiryPolicy.isValid(nowSec = 1000L, expiresAtSec = 1000L))
    }
}
