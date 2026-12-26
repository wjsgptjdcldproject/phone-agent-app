package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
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
}
