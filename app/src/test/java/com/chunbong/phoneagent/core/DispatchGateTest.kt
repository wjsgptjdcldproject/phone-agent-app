package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v0.1.7 A01 — 실제 동작 직전 마지막 관문 회귀 테스트.
 * 재확인(suspend) 뒤 세대·상태·서비스·화면·시각화 중 하나라도 어긋나면 실행하지 않는다.
 */
class DispatchGateTest {

    private fun decide(
        generationCurrent: Boolean = true,
        state: AgentState = AgentState.PREVIEW,
        serviceSame: Boolean = true,
        screenInteractive: Boolean = true,
        keyguardLocked: Boolean = false,
        previewVisible: Boolean = true,
    ): StopReason? = DispatchGate.decide(generationCurrent, state, serviceSame, screenInteractive, keyguardLocked, previewVisible)

    @Test
    fun allowsOnlyWhenEverythingStillMatchesPreview() {
        assertNull(decide())
    }

    @Test
    fun invalidatedGenerationIsRejectedAsStopped() {
        assertEquals(StopReason.STOPPED_BY_USER, decide(generationCurrent = false))
    }

    @Test
    fun sessionLeftPreviewIsRejected() {
        // OFF·STOPPED·ARMED_SCREEN_OFF·PAUSED_LOCKED·ARMED 등 PREVIEW 가 아니면 실행 금지
        for (s in AgentState.values()) {
            if (s == AgentState.PREVIEW) continue
            assertEquals("state=$s", StopReason.STOPPED_BY_USER, decide(state = s))
        }
    }

    @Test
    fun serviceSwapIsRejected() {
        // v0.2.1 (F3) — UNKNOWN 대신 원인별 키(service_changed)
        assertEquals(StopReason.SERVICE_CHANGED, decide(serviceSame = false))
        assertEquals("service_changed", StopReason.SERVICE_CHANGED.key)
    }

    @Test
    fun screenOffIsRejectedWithScreenOffReason() {
        assertEquals(StopReason.SCREEN_OFF, decide(screenInteractive = false))
    }

    @Test
    fun lockedScreenIsRejectedWithLockedReason() {
        assertEquals(StopReason.LOCKED, decide(keyguardLocked = true))
    }

    @Test
    fun dismissedPreviewIsRejected() {
        // 유리판 창이 내려갔으면(표시 유지 실패) 탭하지 않는다
        // v0.2.1 (F3) — UNKNOWN 대신 원인별 키(preview_lost)
        assertEquals(StopReason.PREVIEW_LOST, decide(previewVisible = false))
        assertEquals("preview_lost", StopReason.PREVIEW_LOST.key)
    }

    @Test
    fun gateReasonsAreDistinguishedFromUnknown() {
        // v0.2.1 (F3) — 두 분기가 서로 다른 키이고, UNKNOWN 과도 다르다.
        assertEquals(false, StopReason.PREVIEW_LOST == StopReason.SERVICE_CHANGED)
        assertEquals(false, StopReason.PREVIEW_LOST == StopReason.UNKNOWN)
        assertEquals(false, StopReason.SERVICE_CHANGED == StopReason.UNKNOWN)
        // 서비스 교체가 유리판 소실보다 먼저다(둘 다 거짓이면 service_changed).
        assertEquals(StopReason.SERVICE_CHANGED, decide(serviceSame = false, previewVisible = false))
    }

    @Test
    fun screenOffWinsOverLockedBecauseBothMeanNoTap() {
        // 화면 꺼짐 + 잠금이 동시에 와도 거절 — 화면 꺼짐 사유가 먼저다
        assertEquals(StopReason.SCREEN_OFF, decide(screenInteractive = false, keyguardLocked = true))
    }
}
