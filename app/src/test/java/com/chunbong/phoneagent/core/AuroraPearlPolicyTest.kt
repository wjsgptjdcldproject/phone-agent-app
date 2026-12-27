package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sin

/**
 * v0.2.3 — 「C · 펄 글래스 오로라」 정책 검증.
 *  · 치수·팔레트·스윕 수식이 시안 정본(`aurora.js` CONCEPTS.C · drawPearlTouch · drawPearlSwipe)과 같다.
 *  · 프레임 값은 전부 v0.2.1 [TouchTracePolicy] 타임라인(고속 리드 80ms · 총 950ms · 페이드 650→950)에서 나온다.
 */
class AuroraPearlPolicyTest {

    @Test
    fun conceptIsC_pearlGlassAuroraWithConceptPalette() {
        assertEquals("C", AuroraPearlPolicy.CONCEPT_ID)
        assertEquals("펄 글래스 오로라", AuroraPearlPolicy.CONCEPT_NAME)
        // 시각 정본 aurora.js CONCEPTS.C.colors
        assertEquals(0xFFFFF9F4.toInt(), AuroraPearlPolicy.COLOR_PEARL)
        assertEquals(0xFFFFA6CE.toInt(), AuroraPearlPolicy.COLOR_PINK)
        assertEquals(0xFF68E4DA.toInt(), AuroraPearlPolicy.COLOR_AQUA)
        assertEquals(0xFFB79EFF.toInt(), AuroraPearlPolicy.COLOR_LAV)
        assertEquals(0xFFFFD084.toInt(), AuroraPearlPolicy.COLOR_GOLD)
        assertEquals(0xFF98ECC0.toInt(), AuroraPearlPolicy.COLOR_MINT)
    }

    @Test
    fun coreIs172pxAprox57dpWith15pxRimAnd232dpWindow() {
        // Ø172px ≈ 57dp · 1.5px 림(≈0.5dp) · 232dp bounding 창
        assertEquals(86f, AuroraPearlPolicy.CORE_RADIUS_PX, 0.001f)
        assertEquals(172f / 3f, AuroraPearlPolicy.CORE_DIAMETER_DP, 0.01f)
        assertTrue(AuroraPearlPolicy.CORE_DIAMETER_DP in 56.5f..58f)
        assertEquals(1.5f, AuroraPearlPolicy.RIM_THICKNESS_PX, 0.001f)
        assertEquals(232f, AuroraPearlPolicy.WINDOW_DP, 0.001f)
        assertEquals(696, AuroraPearlPolicy.windowSizePx(3f))
        assertEquals(812, AuroraPearlPolicy.windowSizePx(3.5f))
        assertEquals(1f, AuroraPearlPolicy.pxScale(3f), 0.0001f)
        assertEquals(3.5f / 3f, AuroraPearlPolicy.pxScale(3.5f), 0.0001f)
    }

    @Test
    fun windowOriginCentersOnTapAndStaysOnScreen() {
        // 1440×3120 화면 · 232dp 창(812px): 터치점이 창 한가운데
        val origin = AuroraPearlPolicy.windowOrigin(700, 1500, 1440, 3120, 812)
        assertEquals(700 - 406, origin[0])
        assertEquals(1500 - 406, origin[1])
        // 가장자리 터치는 화면 밖으로 나가지 않게 자른다
        val tl = AuroraPearlPolicy.windowOrigin(10, 20, 1440, 3120, 812)
        assertEquals(0, tl[0]); assertEquals(0, tl[1])
        val br = AuroraPearlPolicy.windowOrigin(1430, 3110, 1440, 3120, 812)
        assertEquals(1440 - 812, br[0]); assertEquals(3120 - 812, br[1])
        // 중심은 창 안에 그대로 남는다
        assertEquals(10f, (10 - tl[0]).toFloat(), 0.001f)
        assertTrue(br[0] + 812 <= 1440 && br[1] + 812 <= 3120)
    }

    @Test
    fun rippleIsTwoRingsAt420msOnTheSameTouchTraceTimeline() {
        assertEquals(420, AuroraPearlPolicy.RIPPLE_SPEED_MS)
        assertEquals(2, AuroraPearlPolicy.RIPPLE_RINGS)
        // 타임라인 불변 — TouchTracePolicy 그대로
        assertEquals(950L, TouchTracePolicy.TOTAL_VISIBLE_MS)
        assertEquals(90L, TouchTracePolicy.APPEAR_MS)
        assertEquals(300L, TouchTracePolicy.FADE_OUT_MS)
        val plan = TouchTracePolicy.plan(80L, AuroraPearlPolicy.RIPPLE_SPEED_MS.toLong())
        assertEquals(80L, plan.tapAtMs)               // 고속 리드 불변
        assertEquals(420L, plan.ring1DurationMs)      // C 정본 리플 속도
        assertEquals(2, TouchTracePolicy.rings(plan, AuroraPearlPolicy.RIPPLE_RINGS).size)
        // 테마 리플 설정 → 링 수(최대 C 정본 2겹)
        assertEquals(0, AuroraPearlPolicy.ringCountFor("none", 2))
        assertEquals(1, AuroraPearlPolicy.ringCountFor("pulse", 1))
        assertEquals(2, AuroraPearlPolicy.ringCountFor("pulse", 2))
        assertEquals(2, AuroraPearlPolicy.ringCountFor("comet", 3))
    }

    @Test
    fun frameDelegatesEveryTimelineValueToTouchTracePolicy() {
        val plan = TouchTracePolicy.plan(80L, 420L)
        val density = 3.5f
        for (t in listOf(0L, 40L, 80L, 120L, 320L, 649L, 650L, 800L, 949L, 950L)) {
            val f = AuroraPearlPolicy.frame(t, plan, 2, density)
            assertEquals(TouchTracePolicy.globalAlpha(t, plan), f.alpha, 0.0001f)
            assertEquals(TouchTracePolicy.appearScale(t, plan.appearMs), f.scale, 0.0001f)
            assertEquals(TouchTracePolicy.tapFlash(t, plan), f.flash, 0.0001f)
            assertEquals(t * 0.0012f + 0.35f, f.rot, 0.0001f)
            assertEquals(TouchTracePolicy.isActive(t, plan) && f.alpha > 0.003f, f.visible)
        }
        // 탭 전에는 리플 없음 · 탭 순간 첫 링은 12dp 에서 출발
        val before = AuroraPearlPolicy.frame(79L, plan, 2, density)
        assertEquals(-1f, before.ring1T, 0.0001f)
        assertEquals(-1f, before.ring2T, 0.0001f)
        val atTap = AuroraPearlPolicy.frame(80L, plan, 2, density)
        assertEquals(0f, atTap.ring1T, 0.0001f)
        assertEquals(12f * density, atTap.ring1R, 0.01f)
        assertEquals(0.95f, atTap.ring1A, 0.001f)     // alpha 1 × ring.alpha 0.95 × (1−0)
        assertEquals(-1f, atTap.ring2T, 0.0001f)      // 둘째 링은 늦게 출발
        // 중반: 첫 링은 ease-out 으로 커지고, 둘째 링도 떠 있다
        val mid = AuroraPearlPolicy.frame(80L + 210L, plan, 2, density)
        val eased = 1f - (1f - 0.5f) * (1f - 0.5f)
        assertEquals(0.5f, mid.ring1T, 0.001f)
        assertEquals((12f + (56f - 12f) * eased) * density, mid.ring1R, 0.05f)
        assertTrue(mid.ring2T >= 0f)
        assertTrue(mid.ring2R > mid.ring1R - 25f * density)
        assertTrue(mid.ring1A < 0.5f && mid.ring1A > 0f)
        // 페이드아웃 끝에서는 안 보인다
        val end = AuroraPearlPolicy.frame(950L, plan, 2, density)
        assertFalse(end.visible)
        // 링 없음(rippleStyle none)
        val none = AuroraPearlPolicy.frame(120L, plan, 0, density)
        assertEquals(-1f, none.ring1T, 0.0001f)
        assertEquals(-1f, none.ring2T, 0.0001f)
    }

    @Test
    fun sweepFormulaMatchesConceptC() {
        assertEquals(720L, AuroraPearlPolicy.SWEEP_MS)
        assertTrue(AuroraPearlPolicy.sweepActive(0L))
        assertTrue(AuroraPearlPolicy.sweepActive(719L))
        assertFalse(AuroraPearlPolicy.sweepActive(720L))
        assertEquals(0f, AuroraPearlPolicy.sweepProgress(0L), 0.0001f)
        assertEquals(0.5f, AuroraPearlPolicy.sweepProgress(360L), 0.0001f)
        assertEquals(1f, AuroraPearlPolicy.sweepProgress(720L), 0.0001f)
        assertEquals(1f, AuroraPearlPolicy.sweepProgress(9999L), 0.0001f)
        // front(p) = 20 + 1100·p^0.92
        assertEquals(20f, AuroraPearlPolicy.sweepFrontPx(0f), 0.01f)
        assertEquals(1120f, AuroraPearlPolicy.sweepFrontPx(1f), 0.01f)
        assertEquals(20f + 1100f * 0.5f.toDouble().pow(0.92).toFloat(), AuroraPearlPolicy.sweepFrontPx(0.5f), 0.05f)
        var prev = -1f
        for (i in 0..20) {
            val x = AuroraPearlPolicy.sweepFrontPx(i / 20f)
            assertTrue("front 는 단조 증가", x > prev)
            prev = x
        }
        // 새 화면 −76 → 0 슬라이드 · 옛 화면 0 → +58 패럴랙스 (easeOutCubic)
        assertEquals(-76f, AuroraPearlPolicy.sweepNewOffsetPx(0f), 0.01f)
        assertEquals(0f, AuroraPearlPolicy.sweepNewOffsetPx(1f), 0.01f)
        assertEquals(0f, AuroraPearlPolicy.sweepOldOffsetPx(0f), 0.01f)
        assertEquals(58f, AuroraPearlPolicy.sweepOldOffsetPx(1f), 0.01f)
        assertEquals(0.875f, AuroraPearlPolicy.sweepEnterEase(0.5f), 0.001f)
        assertEquals(-9.5f, AuroraPearlPolicy.sweepNewOffsetPx(0.5f), 0.001f)
        assertEquals(50.75f, AuroraPearlPolicy.sweepOldOffsetPx(0.5f), 0.01f)
    }

    @Test
    fun sweepBoundaryCurveIsThePlusMinus13pxSineRibbon() {
        // 58·(0.5 − y/H) + 13·sin(2.2π·y/H + 0.4)
        assertEquals(58f * 0.5f + 13f * sin(0.4f), AuroraPearlPolicy.sweepBoundaryOffsetPx(0f), 0.01f)
        assertEquals(13f * sin(0.5f * 3.14159265f * 2.2f + 0.4f), AuroraPearlPolicy.sweepBoundaryOffsetPx(0.5f), 0.01f)
        assertEquals(-58f * 0.5f + 13f * sin(3.14159265f * 2.2f + 0.4f), AuroraPearlPolicy.sweepBoundaryOffsetPx(1f), 0.01f)
        // 진폭은 기울기 ±29 + 파동 ±13 안
        for (i in 0..100) {
            val y = i / 100f
            val off = AuroraPearlPolicy.sweepBoundaryOffsetPx(y)
            assertTrue("y=$y off=$off", off in -42.01f..42.01f)
        }
        // 경계선 = 전진 경계 + 곡선 오프셋
        assertEquals(100f + AuroraPearlPolicy.sweepBoundaryOffsetPx(0.25f), AuroraPearlPolicy.sweepBoundaryX(0.25f, 100f), 0.01f)
    }

    @Test
    fun sweepSparklesAreDeterministicAndFlowWithProgress() {
        // 글린트 12점 y — p 와 함께 700px 흐르고 화면 높이(2400) 안으로 감긴다
        for (s in 0 until AuroraPearlPolicy.SWEEP_SPARKLE_COUNT) {
            val y0 = AuroraPearlPolicy.sweepSparkleYConcept(s, 0f)
            val y1 = AuroraPearlPolicy.sweepSparkleYConcept(s, 1f)
            assertTrue(y0 in -30.01f..2370.01f)
            assertTrue(y1 in -30.01f..2370.01f)
            // 결정론적(같은 입력 → 같은 출력)
            assertEquals(y0, AuroraPearlPolicy.sweepSparkleYConcept(s, 0f), 0.0001f)
            // 경계에서 왼쪽으로 76 + (s%3)·50
            val x = AuroraPearlPolicy.sweepSparkleXConcept(s, 500f)
            assertEquals(500f - 76f - (s % 3) * 50f, x, 0.001f)
        }
    }
}
