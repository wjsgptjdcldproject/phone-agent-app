package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.1 — 터치 흔적(글래스/글로우 포인터 + 2중 리플) 시각 타임라인 검증.
 *  · 전체 가시 0.85~1.1초(950ms) · 빠른 등장(90ms) · 탭 순간 플래시 + 2중 링 확장 → 부드러운 페이드아웃(300ms).
 *  · **실행 타임라인 불변** — 고속 모드 리드 80ms · 일반 250ms 는 그대로(탭 시점 = leadMs).
 */
class TouchTracePolicyTest {

    @Test
    fun totalVisibleIsWithin085To11Seconds() {
        assertEquals(950L, TouchTracePolicy.TOTAL_VISIBLE_MS)
        assertTrue(TouchTracePolicy.TOTAL_VISIBLE_MS in 850L..1100L)
        assertTrue(TouchTracePolicy.MIN_VISIBLE_MS == 850L && TouchTracePolicy.MAX_VISIBLE_MS == 1100L)
        assertEquals(950L, TouchTracePolicy.plan(80).totalMs)
        assertEquals(950L, TouchTracePolicy.plan(250).totalMs)
    }

    @Test
    fun executionLeadIsNotChangedByVisualPolicy() {
        // 고속 모드 리드 80ms · 일반 250ms — 실행(탭) 시점은 그대로 두고, 시각 잔상만 길어진다.
        val fast = TouchTracePolicy.plan(80)
        assertEquals(80L, fast.tapAtMs)
        assertEquals(80L, fast.ring1StartMs)
        assertTrue(TouchTracePolicy.executionLeadUnchanged(80L, fast))
        val normal = TouchTracePolicy.plan(250)
        assertEquals(250L, normal.tapAtMs)
        assertEquals(250L, normal.ring1StartMs)
        assertTrue(TouchTracePolicy.executionLeadUnchanged(250L, normal))
        // 페이드아웃 시작·종료는 모드와 무관하게 같다.
        val fadeStart = TouchTracePolicy.TOTAL_VISIBLE_MS - TouchTracePolicy.FADE_OUT_MS
        assertEquals(fadeStart, fast.fadeStartMs)
        assertEquals(fadeStart, normal.fadeStartMs)
        assertEquals(TouchTracePolicy.TOTAL_VISIBLE_MS, fast.fadeEndMs)
        // 고속 모드의 시각 잔상 꼬리는 일반 모드보다 길다(실행은 더 빠른데 잔상은 더 오래 남는다).
        assertTrue(fast.totalMs - fast.tapAtMs > normal.totalMs - normal.tapAtMs)
    }

    @Test
    fun twoRingsExpandAndEndBeforeFadeOut() {
        for (lead in listOf(80L, 250L)) {
            val plan = TouchTracePolicy.plan(lead)
            val rings = TouchTracePolicy.rings(plan, 2)
            assertEquals("2중 리플", 2, rings.size)
            assertEquals(plan.tapAtMs, rings[0].startMs)
            assertTrue("둘째 링이 늦게 출발", rings[1].startMs > rings[0].startMs)
            assertTrue("둘째 링이 더 넓게 퍼진다", rings[1].toDp > rings[0].toDp)
            assertTrue("둘째 링이 더 옅다", rings[1].alpha < rings[0].alpha)
            for (r in rings) {
                assertTrue("lead=$lead r=${r.durationMs}", r.startMs + r.durationMs <= plan.fadeStartMs + 50L)
                assertTrue("리플 속도 ≤ 0.6초", r.durationMs <= 600L)
                assertTrue("리플은 바탕을 덮지 않게 반지름 한계", r.toDp <= 110f)
            }
        }
        assertEquals(1, TouchTracePolicy.rings(TouchTracePolicy.plan(80), 1).size)
        assertEquals(3, TouchTracePolicy.rings(TouchTracePolicy.plan(80), 3).size)
        // 테마 리플 속도(preferred) 를 짧게 주면 첫 링이 그만큼 짧아진다(최소 360ms).
        val short = TouchTracePolicy.plan(250, preferredRippleMs = 100)
        assertEquals(360L, short.ring1DurationMs)
        val long = TouchTracePolicy.plan(80, preferredRippleMs = 600)
        assertEquals(TouchTracePolicy.RING_CYCLE_MAX_MS, long.ring1DurationMs)
    }

    @Test
    fun appearIsFastAndFadeOutIsSmooth() {
        val plan = TouchTracePolicy.plan(80)
        assertEquals(0.55f, TouchTracePolicy.appearScale(0L), 0.01f)
        assertEquals(1f, TouchTracePolicy.appearScale(plan.appearMs), 0.02f)
        assertTrue(TouchTracePolicy.appearScale(plan.appearMs / 2) > 0.55f)
        // 페이드아웃 전에는 1.0, 중간은 0과 1 사이, 끝에서는 0
        assertEquals(1f, TouchTracePolicy.globalAlpha(0L, plan), 0.001f)
        assertEquals(1f, TouchTracePolicy.globalAlpha(plan.fadeStartMs - 1, plan), 0.001f)
        val mid = TouchTracePolicy.globalAlpha(plan.fadeStartMs + (plan.totalMs - plan.fadeStartMs) / 2, plan)
        assertTrue(mid > 0f && mid < 1f)
        assertEquals(0f, TouchTracePolicy.globalAlpha(plan.totalMs, plan), 0.001f)
        assertTrue(TouchTracePolicy.isActive(plan.totalMs - 1, plan))
        assertFalse(TouchTracePolicy.isActive(plan.totalMs, plan))
        // 페이드아웃은 연속(smoothstep)이다 — 중간 구간에서 단조 감소.
        var prev = 1f
        var t = plan.fadeStartMs
        while (t <= plan.totalMs) {
            val a = TouchTracePolicy.globalAlpha(t, plan)
            assertTrue("alpha monotonic at $t", a <= prev + 0.0001f)
            prev = a
            t += 25L
        }
    }

    @Test
    fun tapFlashStartsAtTapAndDecays() {
        val plan = TouchTracePolicy.plan(80)
        assertEquals(0f, TouchTracePolicy.tapFlash(0L, plan), 0.001f)
        assertEquals(0f, TouchTracePolicy.tapFlash(plan.tapAtMs - 1, plan), 0.001f)
        assertEquals(1f, TouchTracePolicy.tapFlash(plan.tapAtMs, plan), 0.001f)
        assertTrue(TouchTracePolicy.tapFlash(plan.tapAtMs + TouchTracePolicy.FLASH_MS / 2, plan) in 0.01f..0.99f)
        assertEquals(0f, TouchTracePolicy.tapFlash(plan.tapAtMs + TouchTracePolicy.FLASH_MS, plan), 0.001f)
    }

    @Test
    fun ringProgressAndActivity() {
        val plan = TouchTracePolicy.plan(80)
        val r = TouchTracePolicy.rings(plan, 2)[0]
        assertFalse(TouchTracePolicy.ringActive(r.startMs - 1, r.startMs, r.durationMs))
        assertTrue(TouchTracePolicy.ringActive(r.startMs, r.startMs, r.durationMs))
        assertEquals(0f, TouchTracePolicy.ringProgress(r.startMs, r.startMs, r.durationMs), 0.001f)
        assertEquals(0.5f, TouchTracePolicy.ringProgress(r.startMs + r.durationMs / 2, r.startMs, r.durationMs), 0.01f)
        assertEquals(1f, TouchTracePolicy.ringProgress(r.startMs + r.durationMs, r.startMs, r.durationMs), 0.001f)
        assertFalse(TouchTracePolicy.ringActive(r.startMs + r.durationMs, r.startMs, r.durationMs))
        // 링이 시작되기 전에는 진행률 0
        assertEquals(0f, TouchTracePolicy.ringProgress(0L, r.startMs, r.durationMs), 0.001f)
    }
}
