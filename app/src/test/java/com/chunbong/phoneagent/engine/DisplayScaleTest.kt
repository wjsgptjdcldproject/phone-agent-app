package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.Guardrails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayScaleTest {

    @Test
    fun remoteCanNeverShortenLeadTime() {
        assertEquals(250L, DisplayScale.effectiveLeadTimeMs(null))
        assertEquals(250L, DisplayScale.effectiveLeadTimeMs(0L))
        assertEquals(250L, DisplayScale.effectiveLeadTimeMs(50L))
        assertEquals(250L, DisplayScale.effectiveLeadTimeMs(9_999L))
        assertEquals(200L, DisplayScale.clampLeadTimeRange(10L))
        assertEquals(300L, DisplayScale.clampLeadTimeRange(5000L))
        assertEquals(250L, DisplayScale.clampLeadTimeRange(250L))
        assertEquals(Guardrails.LEAD_TIME_MS, DisplayScale.effectiveLeadTimeMs(null))
    }

    @Test
    fun screenshotScalingCapsAt720Px() {
        assertEquals(720 to 1600, DisplayScale.scaledSize(1080, 2400, 720))
        assertEquals(720 to 1600, DisplayScale.scaledSize(1080, 2400))
        assertEquals(500 to 800, DisplayScale.scaledSize(500, 800, 720))
        assertEquals(0 to 0, DisplayScale.scaledSize(0, 100, 720))
        assertEquals(720, DisplayScale.scaledSize(1440, 3200, 720).first)
    }

    @Test
    fun coordinateClampAndScaleHelpers() {
        assertEquals(0 to 0, DisplayScale.clampToScreen(-10, -20, 1080, 2400))
        assertEquals(1079 to 2399, DisplayScale.clampToScreen(5000, 9000, 1080, 2400))
        assertEquals(500 to 1000, DisplayScale.clampToScreen(500, 1000, 1080, 2400))
        assertEquals(0 to 0, DisplayScale.clampToScreen(5, 5, 0, 0))
        assertEquals(2f, DisplayScale.dpToPx(1f, 2f), 0.0001f)
        assertEquals(1f, DisplayScale.pxToDp(2f, 2f), 0.0001f)
        assertEquals(0f, DisplayScale.pxToDp(2f, 0f), 0.0001f)
        assertEquals(50f to 70f, DisplayScale.toScreen(10f, 20f, 40f, 50f))
        assertEquals(60f to 90f, DisplayScale.toScreen(10f, 20f, 40f, 50f, 2f, 2f))
        assertEquals(50 to 50, DisplayScale.centerOf(0, 0, 100, 100))
        assertEquals(270L, DisplayScale.recheckAtMs())
        assertEquals(650L, DisplayScale.postVerifyAtMs())
    }

    @Test
    fun guardrailConstantsKeepOrdering() {
        // 타임라인: 0.25 리드타임 · 0.27 재확인 · 0.28~0.35 실제 동작 · 0.65 후검증
        assertTrue(Guardrails.LEAD_TIME_MS >= Guardrails.LEAD_TIME_MIN_MS)
        assertTrue(Guardrails.LEAD_TIME_MS <= Guardrails.LEAD_TIME_MAX_MS)
        assertTrue(Guardrails.RECONFIRM_AT_MS > Guardrails.LEAD_TIME_MS)
        assertTrue(Guardrails.POST_VERIFY_AT_MS > Guardrails.RECONFIRM_AT_MS)
    }
}
