package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — 키워드 가드 PROSE 마스킹용 스크린샷 가리기 계산 검증.
 * 1440×3120 화면 → 720×1560 축소 비트맵(비율 0.5), density 3.5.
 */
class RedactionPolicyTest {

    private val screenW = 1440
    private val screenH = 3120
    private val bmpW = 720
    private val bmpH = 1560
    private val density = 3.5f // 4dp = 14px

    @Test
    fun scalesScreenBoundsToScaledBitmapWithPadding() {
        // 사각형 (100,1000)-(500,1100) · 여유 14px → (86,986)-(514,1114) → ×0.5 = (43,493)-(257,557)
        val box = RedactionPolicy.toBitmapBox(RectX(100f, 1000f, 500f, 1100f), screenW, screenH, bmpW, bmpH, density)
        assertNotNull(box)
        assertEquals(43, box!!.left)
        assertEquals(493, box.top)
        assertEquals(257, box.right)
        assertEquals(557, box.bottom)
        assertEquals(214, box.width)
        assertEquals(64, box.height)
    }

    @Test
    fun clampsToBitmapEdgesAndRejectsEmptyOrUnknownGeometry() {
        // 화면 밖으로 나가는 사각형은 비트맵 경계로 자른다
        val edge = RedactionPolicy.toBitmapBox(RectX(-500f, 3000f, 2000f, 4000f), screenW, screenH, bmpW, bmpH, density)
        assertNotNull(edge)
        assertEquals(0, edge!!.left)
        assertEquals(1493, edge.top) // (3000-14) × 0.5
        assertEquals(bmpW, edge.right)
        assertEquals(bmpH, edge.bottom)
        assertTrue(edge.top in 1 until bmpH)

        // 0 크기·기하 없음 → null
        assertNull(RedactionPolicy.toBitmapBox(RectX(0f, 0f, 0f, 0f), screenW, screenH, bmpW, bmpH, density))
        assertNull(RedactionPolicy.toBitmapBox(RectX(10f, 10f, 100f, 100f), 0, screenH, bmpW, bmpH, density))
        assertNull(RedactionPolicy.toBitmapBox(RectX(10f, 10f, 100f, 100f), screenW, screenH, 0, bmpH, density))
        // 화면 완전히 밖 → null
        assertNull(RedactionPolicy.toBitmapBox(RectX(-5000f, -5000f, -4000f, -4000f), screenW, screenH, bmpW, bmpH, density))
    }

    @Test
    fun mapsManyBoundsAndSkipsInvalidOnes() {
        val boxes = RedactionPolicy.toBitmapBoxes(
            listOf(
                RectX(0f, 0f, 100f, 100f),
                RectX(0f, 0f, 0f, 0f),
                RectX(400f, 400f, 600f, 500f),
            ),
            screenW, screenH, bmpW, bmpH, density,
        )
        assertEquals(2, boxes.size)
        // 첫 상자 left = (0-14)*0.5 = -7 → 0 으로 잘림, right = (100+14)*0.5 = 57
        assertEquals(0, boxes[0].left)
        assertEquals(57, boxes[0].right)
        // 셋째 상자 (400-14)*0.5=193, (400-14)*0.5=193, (600+14)*0.5=307, (500+14)*0.5=257
        assertEquals(193, boxes[1].left)
        assertEquals(193, boxes[1].top)
        assertEquals(307, boxes[1].right)
        assertEquals(257, boxes[1].bottom)
    }

    // ------------------------------------------------------------ v0.1.13 화면 밖/0크기 노드 마스킹

    @Test
    fun zeroSizeOrOffscreenFlaggedNodesAreInvisibleNotFailClosed() {
        // 0크기(가로 0 · 세로 0) → INVISIBLE
        assertEquals(RedactionPolicy.Outcome.INVISIBLE to null, RedactionPolicy.classify(RectX(0f, 0f, 0f, 0f), screenW, screenH, bmpW, bmpH, density))
        assertEquals(RedactionPolicy.Outcome.INVISIBLE to null, RedactionPolicy.classify(RectX(10f, 10f, 10f, 500f), screenW, screenH, bmpW, bmpH, density))
        assertEquals(RedactionPolicy.Outcome.INVISIBLE to null, RedactionPolicy.classify(RectX(10f, 10f, 300f, 10f), screenW, screenH, bmpW, bmpH, density))
        // 화면 완전히 밖(아래 · 왼쪽) → INVISIBLE
        assertEquals(RedactionPolicy.Outcome.INVISIBLE to null, RedactionPolicy.classify(RectX(0f, 4000f, 100f, 4200f), screenW, screenH, bmpW, bmpH, density))
        assertEquals(RedactionPolicy.Outcome.INVISIBLE to null, RedactionPolicy.classify(RectX(-300f, 0f, -1f, 100f), screenW, screenH, bmpW, bmpH, density))
        // 보이는 노드 → MASKED
        val (outcome, box) = RedactionPolicy.classify(RectX(100f, 1000f, 500f, 1100f), screenW, screenH, bmpW, bmpH, density)
        assertEquals(RedactionPolicy.Outcome.MASKED, outcome)
        assertNotNull(box)
    }

    @Test
    fun planMasksVisibleNodesAndSkipsInvisibleWithoutFailingTheCapture() {
        // 실전 재현(2026-12-26 17:00 KST 당근 검색 결과): 일치 노드 1건이 0크기 → 이제 실패시키지 않고 캡처를 내보낸다.
        val onlyZero = RedactionPolicy.plan(listOf(RectX(0f, 0f, 0f, 0f)), screenW, screenH, bmpW, bmpH, density)
        assertTrue(onlyZero.safe)
        assertEquals(0, onlyZero.maskedRegions)
        assertEquals(1, onlyZero.invisible)
        assertEquals(0, onlyZero.uncovered)

        val onlyOffscreen = RedactionPolicy.plan(listOf(RectX(0f, 5000f, 100f, 5200f)), screenW, screenH, bmpW, bmpH, density)
        assertTrue(onlyOffscreen.safe)
        assertEquals(0, onlyOffscreen.maskedRegions)
        assertEquals(1, onlyOffscreen.invisible)

        // 보이는 노드 1건 + 안 보이는 노드 2건 → 보이는 것만 검게 덮는다.
        val mixed = RedactionPolicy.plan(
            listOf(
                RectX(100f, 1000f, 500f, 1100f),
                RectX(0f, 5000f, 50f, 5100f),
                RectX(12f, 12f, 12f, 40f),
            ),
            screenW, screenH, bmpW, bmpH, density,
        )
        assertTrue(mixed.safe)
        assertEquals(1, mixed.maskedRegions)
        assertEquals(2, mixed.invisible)
        assertEquals(0, mixed.uncovered)
        assertEquals(43, mixed.boxes[0].left)
        assertEquals(493, mixed.boxes[0].top)

        // 부분적으로 보이는 노드(화면 경계를 걸침)는 보이는 부분을 덮는다.
        val partial = RedactionPolicy.plan(listOf(RectX(-500f, 3000f, 2000f, 4000f)), screenW, screenH, bmpW, bmpH, density)
        assertTrue(partial.safe)
        assertEquals(1, partial.maskedRegions)
    }

    @Test
    fun damagedOrUncoverableVisibleNodeStaysFailClosed() {
        // 뒤집힌(음수 크기) 손상 사각형 → UNCOVERED
        assertEquals(RedactionPolicy.Outcome.UNCOVERED, RedactionPolicy.classify(RectX(300f, 300f, 100f, 100f), screenW, screenH, bmpW, bmpH, density).first)
        // NaN 좌표 → UNCOVERED
        assertEquals(RedactionPolicy.Outcome.UNCOVERED, RedactionPolicy.classify(RectX(Float.NaN, 10f, 100f, 100f), screenW, screenH, bmpW, bmpH, density).first)
        // 기하 없음 · 비트맵 없음 → UNCOVERED
        assertEquals(RedactionPolicy.Outcome.UNCOVERED, RedactionPolicy.classify(RectX(10f, 10f, 100f, 100f), 0, screenH, bmpW, bmpH, density).first)
        assertEquals(RedactionPolicy.Outcome.UNCOVERED, RedactionPolicy.classify(RectX(10f, 10f, 100f, 100f), screenW, screenH, 0, bmpH, density).first)
        // 보이는 노드 + 손상 노드가 섞이면 fail-closed
        val plan = RedactionPolicy.plan(
            listOf(RectX(100f, 1000f, 500f, 1100f), RectX(300f, 300f, 100f, 100f)),
            screenW, screenH, bmpW, bmpH, density,
        )
        assertFalse(plan.safe)
        assertEquals(1, plan.uncovered)
        assertEquals(1, plan.maskedRegions)
    }
}
