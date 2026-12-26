package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.PostVerifyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — 「고속 모드」 타이밍 정책 검증.
 *  · 일반 모드(기본) = v0.1.13 타임라인 그대로(리드 250 · 재확인 270 · 후검증 650 · 폴링 100/최대 800).
 *  · 고속 모드 = 리드 80 · 재확인 40 · 후검증 고정 대기 0(이벤트 기반) · 관측 최대 350 · 재사용 120.
 *  · 해석: 세션 토글(session_start.fast_mode) 우선, 없으면 폰 로컬 설정(AppSettings.fastMode).
 */
class FastModePolicyTest {

    @Test
    fun normalTimelineMatchesV0113GuardrailsExactly() {
        val n = FastModePolicy.NORMAL
        assertFalse(n.fast)
        assertEquals(Guardrails.LEAD_TIME_MS, n.leadMs)
        assertEquals(Guardrails.RECONFIRM_AT_MS, n.reconfirmAtMs)
        assertEquals(Guardrails.POST_VERIFY_AT_MS, n.postVerifyAtMs)
        assertEquals(PostVerifyPolicy.OBSERVE_TIMEOUT_MS, n.observeTimeoutMs)
        assertEquals(PostVerifyPolicy.OBSERVE_INTERVAL_MS, n.observeIntervalMs)
        assertEquals(0L, n.reuseSnapshotMs)
        assertTrue(FastModePolicy.keepsFullLead(n))
    }

    @Test
    fun fastTimelineCutsFixedWaitsAndKeepsSafetyInvariants() {
        val f = FastModePolicy.FAST
        assertTrue(f.fast)
        assertEquals(80L, f.leadMs)
        assertEquals(40L, f.reconfirmAtMs)
        assertTrue("고속 모드는 재확인 시점 < 리드타임", f.reconfirmAtMs < f.leadMs)
        assertEquals("고정 650ms 후검증 대기 제거", 0L, f.postVerifyAtMs)
        assertEquals(350L, f.observeTimeoutMs)
        assertEquals(40L, f.observeIntervalMs)
        assertEquals(60L, f.quietMs)
        assertEquals(120L, f.reuseSnapshotMs)
        // 고속 모드는 기본 안전 불변식(리드 ≥ 200ms) 대상이 아니다 — 폰 로컬 토글에서만.
        assertFalse(FastModePolicy.keepsFullLead(f))
        // 목표치 sanity: 고속 이론 하한(리드+제스처 70) < 330ms 목표 상한
        assertTrue(f.leadMs + 70L <= 330L)
    }

    @Test
    fun resolvePrefersSessionToggleOverSettingAndFallsBackToSetting() {
        // 세션 토글 없음(null) → 설정 따름
        assertFalse(FastModePolicy.resolve(settingsFastMode = false, sessionFastMode = null))
        assertTrue(FastModePolicy.resolve(settingsFastMode = true, sessionFastMode = null))
        // 세션 토글이 있으면 그것이 우선(세션 동안만 — 해제 시 설정으로 복귀)
        assertTrue(FastModePolicy.resolve(settingsFastMode = false, sessionFastMode = true))
        assertFalse(FastModePolicy.resolve(settingsFastMode = true, sessionFastMode = false))
        assertEquals(FastModePolicy.FAST, FastModePolicy.timingOf(true))
        assertEquals(FastModePolicy.NORMAL, FastModePolicy.timingOf(false))
        assertEquals(FastModePolicy.FAST, FastModePolicy.timingFor(false, true))
        assertEquals(FastModePolicy.NORMAL, FastModePolicy.timingFor(false, null))
    }

    @Test
    fun fastModeSettingDefaultsOff() {
        assertFalse(AppSettings().fastMode)
    }
}
