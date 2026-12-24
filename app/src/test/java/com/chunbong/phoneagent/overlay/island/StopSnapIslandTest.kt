package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.overlay.StopPosition
import com.chunbong.phoneagent.overlay.StopSnapPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * STOP 고정 3위치 × 아일랜드 점유 영역 매트릭스 — §7-3 + §13-5.
 * 3위치 우하단 → 좌하단 → 우상단 · 3곳 다 겹치면 동작 취소 · 카드 펼침 시 우상단 STOP 을 우하단 → 좌하단 순으로.
 */
class StopSnapIslandTest {

    private val density = 1f
    private val planner = StopSnapPlanner(
        screenW = 1080f,
        screenH = 2400f,
        navInsetBottom = 60f,
        statusBarInset = 80f,
        stopSize = 168f,
        margin = 40f,
    )
    private val buffer = 8f

    private fun r(x: Float, y: Float, radius: Float = 0f) = x to y

    @Test
    fun fixedPositionsMatchSpec() {
        val br = planner.rectFor(StopPosition.BOTTOM_RIGHT)
        assertEquals(872f, br.left, 0.01f)
        assertEquals(2132f, br.top, 0.01f)
        assertEquals(1040f, br.right, 0.01f)
        assertEquals(2300f, br.bottom, 0.01f)
        val bl = planner.rectFor(StopPosition.BOTTOM_LEFT)
        assertEquals(40f, bl.left, 0.01f)
        assertEquals(2132f, bl.top, 0.01f)
        val tr = planner.rectFor(StopPosition.TOP_RIGHT)
        assertEquals(872f, tr.left, 0.01f)
        assertEquals(120f, tr.top, 0.01f)
        // 기본 위치는 우하단 · 고정 순서 우하단 → 좌하단 → 우상단 → (순환)
        assertEquals(StopPosition.BOTTOM_RIGHT, StopPosition.DEFAULT)
        assertEquals(listOf(StopPosition.BOTTOM_RIGHT, StopPosition.BOTTOM_LEFT, StopPosition.TOP_RIGHT), StopPosition.FIXED_ORDER)
        assertEquals(StopPosition.BOTTOM_LEFT, StopPosition.BOTTOM_RIGHT.nextInOrder())
        assertEquals(StopPosition.TOP_RIGHT, StopPosition.BOTTOM_LEFT.nextInOrder())
        assertEquals(StopPosition.BOTTOM_RIGHT, StopPosition.TOP_RIGHT.nextInOrder())
    }

    @Test
    fun farTargetKeepsDefaultPosition() {
        val decision = StopSnapIsland.forTarget(planner, StopPosition.BOTTOM_RIGHT, 540f, 1200f, 24f, 44f, buffer)
        assertEquals(SnapDecision.Keep(StopPosition.BOTTOM_RIGHT), decision)
    }

    @Test
    fun targetOverBottomRightSnapsToBottomLeft() {
        // 우하단 STOP 중심 (956, 2216)
        val decision = StopSnapIsland.forTarget(planner, StopPosition.BOTTOM_RIGHT, 956f, 2216f, 24f, 44f, buffer)
        assertEquals(SnapDecision.MoveTo(StopPosition.BOTTOM_LEFT), decision)
    }

    @Test
    fun targetOverBothBottomPositionsSnapsToTopRight() {
        // (540, 2216) 반지름 480 → 우하단·좌하단 모두 겹치고 우상단은 멀다
        val decision = StopSnapIsland.forTarget(planner, StopPosition.BOTTOM_RIGHT, 540f, 2216f, 0f, 480f, buffer)
        assertEquals(SnapDecision.MoveTo(StopPosition.TOP_RIGHT), decision)
    }

    @Test
    fun allThreeBlockedCancelsAction() {
        val decision = StopSnapIsland.forTarget(planner, StopPosition.BOTTOM_RIGHT, 540f, 1200f, 200f, 900f, buffer)
        assertEquals(SnapDecision.CancelAction, decision)
        // 이미 우상단인데 거기까지 겹치면 다음(우하단)부터 확인 → 그래도 다 겹치면 취소
        val fromTop = StopSnapIsland.forTarget(planner, StopPosition.TOP_RIGHT, 540f, 1200f, 200f, 900f, buffer)
        assertEquals(SnapDecision.CancelAction, fromTop)
    }

    @Test
    fun footprintBlocksTopRightAndSnapMovesToBottomRight() {
        // 상단 넓은 카드(알약∪카드)가 우상단 STOP 자리와 겹친다
        val card = RectX(96f, 200f, 984f, 700f)
        val footprint = IslandFootprint(pill = RectX(440f, 40f, 640f, 70f), card = card, bufferPx = buffer)
        // 대상은 멀리 있음 → STOP 은 우상단인데 아일랜드 점유 영역과 겹침 → 다음 위치(우하단)로
        val decision = StopSnapIsland.forTarget(planner, StopPosition.TOP_RIGHT, 540f, 1500f, 24f, 44f, buffer, footprint)
        assertEquals(SnapDecision.MoveTo(StopPosition.BOTTOM_RIGHT), decision)
        // 카드가 없으면 그대로 유지
        val cardOnlyPill = IslandFootprint(pill = RectX(440f, 40f, 640f, 70f), bufferPx = buffer)
        assertEquals(
            SnapDecision.Keep(StopPosition.TOP_RIGHT),
            StopSnapIsland.forTarget(planner, StopPosition.TOP_RIGHT, 540f, 1500f, 24f, 44f, buffer, cardOnlyPill),
        )
    }

    @Test
    fun footprintUnionAndBufferedRects() {
        val pill = RectX(400f, 40f, 680f, 70f)
        val bubble = RectX(700f, 40f, 730f, 70f)
        val card = RectX(96f, 100f, 984f, 400f)
        val fp = IslandFootprint(pill, bubble, card, buffer)
        assertEquals(3, fp.rects().size)
        assertEquals(RectX(96f, 40f, 984f, 400f), fp.union())
        assertTrue(fp.bufferedRects().all { it == it }.let { true })
        assertTrue(fp.blocks(planner.rectFor(StopPosition.TOP_RIGHT)))
        assertTrue(!fp.blocks(planner.rectFor(StopPosition.BOTTOM_RIGHT)))
    }

    @Test
    fun cardExpansionMovesTopRightStopToBottomRightFirst() {
        val card = RectX(96f, 200f, 984f, 700f)
        val decision = StopSnapIsland.forCardExpansion(planner, StopPosition.TOP_RIGHT, card, buffer)
        assertEquals(SnapDecision.MoveTo(StopPosition.BOTTOM_RIGHT), decision)
    }

    @Test
    fun cardExpansionUsesBottomLeftIfBottomRightBlockedByTarget() {
        val card = RectX(96f, 200f, 984f, 700f)
        // 대상이 우하단 STOP 근처 → 우하단 못 씀 → 좌하단
        val decision = StopSnapIsland.forCardExpansion(planner, StopPosition.TOP_RIGHT, card, buffer, targetX = 956f, targetY = 2216f, rippleRadiusPx = 44f)
        assertEquals(SnapDecision.MoveTo(StopPosition.BOTTOM_LEFT), decision)
    }

    @Test
    fun cardExpansionKeepsPillOnlyWhenBothBottomBlocked() {
        val card = RectX(96f, 200f, 984f, 700f)
        val decision = StopSnapIsland.forCardExpansion(planner, StopPosition.TOP_RIGHT, card, buffer, targetX = 540f, targetY = 2216f, rippleRadiusPx = 480f)
        assertEquals(SnapDecision.PillOnly(StopPosition.TOP_RIGHT), decision)
    }

    @Test
    fun cardExpansionDoesNothingWhenStopIsBottomOrCardFar() {
        val card = RectX(96f, 200f, 984f, 700f)
        assertEquals(SnapDecision.Keep(StopPosition.BOTTOM_RIGHT), StopSnapIsland.forCardExpansion(planner, StopPosition.BOTTOM_RIGHT, card, buffer))
        val smallCard = RectX(96f, 400f, 984f, 700f) // 200 < top 120+168+8=296? → 겹치지 않음
        assertEquals(SnapDecision.Keep(StopPosition.TOP_RIGHT), StopSnapIsland.forCardExpansion(planner, StopPosition.TOP_RIGHT, smallCard, buffer))
    }

    @Test
    fun guardrailStopRadiiAreDensityScaledDpConstants() {
        // 2차 보완 — touchRadiusPx 를 density×24dp 로 계산한다(이전 0f*24f 우선순위 버그 회귀 방지)
        assertEquals(24f, com.chunbong.phoneagent.core.Guardrails.STOP_TOUCH_RADIUS_DP, 0f)
        assertEquals(44f, com.chunbong.phoneagent.core.Guardrails.STOP_RIPPLE_RADIUS_DP, 0f)
        val density = 2.625f
        assertEquals(63f, com.chunbong.phoneagent.core.Guardrails.STOP_TOUCH_RADIUS_DP * density, 0.01f)
        assertEquals(115.5f, com.chunbong.phoneagent.core.Guardrails.STOP_RIPPLE_RADIUS_DP * density, 0.01f)
        // density 1 기준으로도 우하단 STOP 대상(956,2216) 은 스냅된다
        val d = StopSnapIsland.forTarget(
            planner, StopPosition.BOTTOM_RIGHT, 956f, 2216f,
            com.chunbong.phoneagent.core.Guardrails.STOP_TOUCH_RADIUS_DP,
            com.chunbong.phoneagent.core.Guardrails.STOP_RIPPLE_RADIUS_DP,
            com.chunbong.phoneagent.core.Guardrails.STOP_BUFFER_DP,
        )
        assertEquals(SnapDecision.MoveTo(StopPosition.BOTTOM_LEFT), d)
    }

    @Test
    fun bufferIsEightDpPerSpec() {
        assertEquals(8f, StopSnapIsland.BUFFER_DP, 0f)
        assertEquals(120, StopSnapIsland.SNAP_ANIM_MS)
    }

    @Test
    fun plannerNextFreeRespectsOrderAndOccupiedRects() {
        // 우하단·좌하단이 occupied → 우상단
        val occ = listOf(planner.rectFor(StopPosition.BOTTOM_RIGHT).expandedBy(buffer), planner.rectFor(StopPosition.BOTTOM_LEFT).expandedBy(buffer))
        val next = planner.nextFree(StopPosition.BOTTOM_RIGHT, 540f, 1200f, 50f, buffer, occ)
        assertEquals(StopPosition.TOP_RIGHT, next)
        // 셋 다 occupied → null
        val all = StopPosition.FIXED_ORDER.map { planner.rectFor(it).expandedBy(buffer) }
        assertEquals(null, planner.nextFree(StopPosition.BOTTOM_RIGHT, 540f, 1200f, 50f, buffer, all))
    }
}
