package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.7 A03 — 첫 프레임 커밋 기준 리드타임 정책 회귀 테스트.
 *  · 요청 시각이 아니라 커밋 시각이 리드타임의 시작이다.
 *  · 커밋이 늦거나(타임아웃 초과) 없으면 거절한다.
 */
class PreviewLeadPolicyTest {

    @Test
    fun commitMustArriveAfterRequestWithinTimeout() {
        val requested = 10_000L
        // 정상: 요청 직후 ~ 타임아웃 경계까지
        assertTrue(PreviewLeadPolicy.isAcceptableCommit(requested, requested))
        assertTrue(PreviewLeadPolicy.isAcceptableCommit(requested + 120L, requested))
        assertTrue(PreviewLeadPolicy.isAcceptableCommit(requested + PreviewLeadPolicy.COMMIT_TIMEOUT_MS, requested))
        // 거절: 없음(null)·미커밋(0 이하)·요청보다 이른 커밋·타임아웃 초과
        assertFalse(PreviewLeadPolicy.isAcceptableCommit(null, requested))
        assertFalse(PreviewLeadPolicy.isAcceptableCommit(0L, requested))
        assertFalse(PreviewLeadPolicy.isAcceptableCommit(-5L, requested))
        assertFalse(PreviewLeadPolicy.isAcceptableCommit(requested - 1L, requested))
        assertFalse(PreviewLeadPolicy.isAcceptableCommit(requested + PreviewLeadPolicy.COMMIT_TIMEOUT_MS + 1L, requested))
    }

    @Test
    fun timelineIsAnchoredAtCommitTime() {
        val commit = 50_000L
        assertEquals(commit + Guardrails.RECONFIRM_AT_MS, PreviewLeadPolicy.recheckAt(commit))
        assertEquals(commit + Guardrails.LEAD_TIME_MS, PreviewLeadPolicy.dispatchAt(commit))
        assertEquals(270L, PreviewLeadPolicy.recheckAt(commit) - commit)
        assertEquals(250L, PreviewLeadPolicy.dispatchAt(commit) - commit)
    }

    @Test
    fun minimumLeadIsGuaranteedOnlyAfterCommit() {
        val commit = 50_000L
        assertFalse(PreviewLeadPolicy.leadSatisfied(commit, commit + Guardrails.LEAD_TIME_MS - 1L))
        assertTrue(PreviewLeadPolicy.leadSatisfied(commit, commit + Guardrails.LEAD_TIME_MS))
        assertTrue(PreviewLeadPolicy.leadSatisfied(commit, commit + Guardrails.LEAD_TIME_MS + 40L))
        assertEquals(12L, PreviewLeadPolicy.leadElapsedMs(commit, commit + 12L))
    }

    @Test
    fun delayedFirstFrameShiftsTheWholeLeadWindow() {
        // 요청 뒤 120ms 지연 커밋이면, 요청 기준 250ms(커밋 뒤 130ms)에는 아직 리드타임이 덜 찼다.
        val requested = 10_000L
        val commit = requested + 120L
        assertFalse(PreviewLeadPolicy.leadSatisfied(commit, requested + Guardrails.LEAD_TIME_MS))
        assertTrue(PreviewLeadPolicy.leadSatisfied(commit, PreviewLeadPolicy.dispatchAt(commit)))
    }

    @Test
    fun windowHoldKeepsGlassAttachedAfterFadeOut() {
        // 페이드아웃(커밋 + 250 + 150) 뒤에도 재확인 뒤 「표시 유지」 확인을 위해 여유 시간만큼 창을 붙여 둔다.
        assertEquals(1_000L, PreviewLeadPolicy.WINDOW_HOLD_MS)
        assertTrue(PreviewLeadPolicy.WINDOW_HOLD_MS > 0L)
    }
}
