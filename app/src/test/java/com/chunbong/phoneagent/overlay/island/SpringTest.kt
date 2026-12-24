package com.chunbong.phoneagent.overlay.island

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Spring.java(원문) 닫힌 해 이식 검증 — §13-7 스프링 수치 정본. */
class SpringTest {

    @After
    fun tearDown() {
        Spring.resetPace()
    }

    @Test
    fun underdampedClosedFormMatchesAnalyticSolution() {
        val spring = Spring(0f, 0.42f, 0.6f)
        spring.animateTo(100f)
        // x0 = value - target = -100, v0 = 0
        val omega = 2.0 * Math.PI / 0.42
        val zeta = 0.6
        val damped = omega * kotlin.math.sqrt(1.0 - zeta * zeta)
        val rate = zeta * omega
        val x0 = -100.0
        val sinWeight = (rate * x0) / damped
        val dt = 0.016
        spring.step(dt.toFloat())
        val expectedOffset = exp(-rate * dt) * (x0 * cos(damped * dt) + sinWeight * sin(damped * dt))
        val expectedValue = (100.0 + expectedOffset).toFloat()
        assertEquals(expectedValue, spring.value(), 0.05f)
    }

    @Test
    fun underdampedOvershootsTarget() {
        val spring = Spring(0f, 0.42f, 0.6f)
        spring.animateTo(100f)
        var maxValue = 0f
        var guard = 0
        while (!spring.isAtRest && guard++ < 2000) {
            spring.step(0.016f)
            maxValue = maxOf(maxValue, spring.value())
        }
        // ζ=0.6 → 약 9.5% 오버슈트
        assertTrue("expected overshoot above 100 but was $maxValue", maxValue > 100f)
        assertTrue("overshoot should stay under 120%: $maxValue", maxValue < 120f)
    }

    @Test
    fun criticallyDampedDoesNotOvershootAndRests() {
        val spring = Spring(0f, 0.4f, 1.0f)
        spring.animateTo(50f)
        var maxValue = 0f
        var steps = 0
        while (!spring.isAtRest && steps++ < 5000) {
            spring.step(0.016f)
            maxValue = maxOf(maxValue, spring.value())
        }
        assertTrue(spring.isAtRest)
        assertEquals(50f, spring.value(), 0.001f)
        assertTrue("critical damping must not overshoot: $maxValue", maxValue <= 50.001f)
    }

    @Test
    fun overdampedCreepsWithoutOvershoot() {
        val spring = Spring(0f, 0.4f, 1.6f)
        spring.animateTo(30f)
        var maxValue = 0f
        var steps = 0
        while (!spring.isAtRest && steps++ < 8000) {
            spring.step(0.016f)
            maxValue = maxOf(maxValue, spring.value())
        }
        assertTrue(spring.isAtRest)
        assertEquals(30f, spring.value(), 0.001f)
        assertTrue(maxValue <= 30.001f)
    }

    @Test
    fun stepIsCappedAt64Ms() {
        val a = Spring(0f, 0.5f, 0.7f)
        a.animateTo(100f)
        a.step(1.0f)
        val b = Spring(0f, 0.5f, 0.7f)
        b.animateTo(100f)
        b.step(0.064f)
        assertEquals(a.value(), b.value(), 0.0001f)
    }

    @Test
    fun restReturnsFalseAndStopsFrames() {
        val spring = Spring(0f, 0.2f, 1.0f).setValueThreshold(0.5f)
        assertFalse(spring.step(0.016f)) // already at rest → no work
        spring.animateTo(10f)
        var steps = 0
        while (steps++ < 1000) {
            if (!spring.step(0.016f)) break
        }
        assertTrue(spring.isAtRest)
        assertFalse(spring.step(0.016f))
    }

    @Test
    fun impulseKicksSpringAndWakesIt() {
        val spring = Spring(0f, 0.3f, 0.55f).setValueThreshold(5.0E-4f)
        spring.impulse(1.6f)
        assertFalse(spring.isAtRest)
        assertEquals(1.6f, spring.velocity(), 0.0001f)
        spring.step(0.016f)
        assertTrue(spring.value() > 0f)
    }

    @Test
    fun animateToSameTargetIsNoOpWhenResting() {
        val spring = Spring(5f, 0.3f, 0.8f)
        spring.animateTo(5f)
        assertTrue(spring.isAtRest)
        assertFalse(spring.step(0.016f))
    }

    @Test
    fun snapToJumpsAndStops() {
        val spring = Spring(0f, 0.4f, 0.8f)
        spring.animateTo(100f)
        spring.step(0.016f)
        spring.snapTo(42f)
        assertEquals(42f, spring.value(), 0f)
        assertEquals(42f, spring.target(), 0f)
        assertEquals(0f, spring.velocity(), 0f)
        assertTrue(spring.isAtRest)
    }

    @Test
    fun paceClampsBetweenHalfAndDoubleAndScalesPacedMs() {
        Spring.setPace(2f)
        assertEquals(2f, Spring.pace(), 0f)
        assertEquals(50L, Spring.paced(100L))
        Spring.setPace(10f)
        assertEquals(2f, Spring.pace(), 0f)
        Spring.setPace(0.1f)
        assertEquals(0.5f, Spring.pace(), 0f)
        assertEquals(200L, Spring.paced(100L))
    }

    @Test
    fun steadySpringIgnoresPace() {
        Spring.setPace(2f)
        val pacedSpring = Spring(0f, 0.5f, 0.8f)
        pacedSpring.animateTo(100f)
        pacedSpring.step(0.016f)
        val steadySpring = Spring(0f, 0.5f, 0.8f).steady()
        steadySpring.animateTo(100f)
        steadySpring.step(0.016f)
        // pace 2배인 스프링이 같은 dt 에 더 멀리 간다
        assertTrue(pacedSpring.value() > steadySpring.value())
    }

    @Test
    fun motionPresetsMatchDeepDiveTable() {
        assertEquals(16, Motion.ALL.size)
        // 표 정본 대조: PILL_GROW 0.42/0.6 · PILL_DROP 0.36/0.55 · CARD_DROP 0.5/0.66 · BUBBLE_SPLIT 0.46/0.56
        assertEquals(0.42f, Motion.PILL_GROW.response, 0f)
        assertEquals(0.6f, Motion.PILL_GROW.damping, 0f)
        assertEquals(0.36f, Motion.PILL_DROP.response, 0f)
        assertEquals(0.55f, Motion.PILL_DROP.damping, 0f)
        assertEquals(0.5f, Motion.CARD_DROP.response, 0f)
        assertEquals(0.66f, Motion.CARD_DROP.damping, 0f)
        assertEquals(0.46f, Motion.BUBBLE_SPLIT.response, 0f)
        assertEquals(0.56f, Motion.BUBBLE_SPLIT.damping, 0f)
        assertEquals(0.3f, Motion.CARD_RETURN.response, 0f)
        assertEquals(0.9f, Motion.CARD_RETURN.damping, 0f)
        assertEquals(0.16f, Motion.PILL_GROW.faster(2.625f).response, 0.0001f)
    }

    @Test
    fun sixteenMotionPresetsHavePositiveParameters() {
        for (m in Motion.ALL) {
            assertTrue(m.response > 0f)
            assertTrue(m.damping > 0f)
        }
        // 16개 프리셋 — CARD_RETURN·CARD_FOLD 는 같은 수치(0.3/0.9)를 의도적으로 공유한다
        assertTrue(Motion.ALL.map { it.response to it.damping }.distinct().size >= 15)
    }

    @Test
    fun easeOutBackOvershootsAndSettles() {
        assertEquals(0f, Easing.easeOutBack(0f), 0.001f)
        assertEquals(1f, Easing.easeOutBack(1f), 0.001f)
        assertTrue(Easing.easeOutBack(0.7f) > 1f)
        assertEquals(0f, Easing.easeInOut(0f), 0.0001f)
        assertEquals(0.5f, Easing.easeInOut(0.5f), 0.0001f)
        assertEquals(1f, Easing.easeInOut(1f), 0.0001f)
        assertEquals(1f, Easing.easeOutCubic(1f), 0.0001f)
        assertTrue(Easing.easeOutCubic(0.5f) > 0.5f)
        assertEquals(1f, Easing.blobFalloff(0f), 0.0001f)
        assertTrue(Easing.blobFalloff(0.55f) in 0.35f..0.47f)
        assertEquals(0f, Easing.blobFalloff(1f), 0.0001f)
        val r = Easing.rubber(1000f, 100f)
        assertTrue(r > 0f && r < 100f && abs(r - 99f) < 20f)
    }

    @Test
    fun springsCollectionStepsAllThirteen() {
        val springs = IslandSprings()
        assertEquals(13, springs.springCount)
        assertFalse(springs.animating())
        springs.width.animateTo(200f)
        assertTrue(springs.animating())
        var moving = true
        var steps = 0
        while (moving && steps++ < 2000) moving = springs.step(0.016f)
        assertFalse(springs.animating())
        assertEquals(200f, springs.width.value(), 0.001f)
    }

    @Test
    fun defaultThresholdUsesHalfUnit() {
        // |x| < 0.5 && |v| < 30 에서 스냅. 0.8 차이는 아직 움직임
        val spring = Spring(0f, 0.2f, 1.0f)
        spring.animateTo(0.8f)
        assertTrue(spring.step(0.016f))
    }
}
