package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.overlay.StopPosition
import com.chunbong.phoneagent.overlay.StopSnapPlanner

/**
 * 아일랜드 점유 영역 = 알약 ∪ 버블 ∪ 펼친 카드 + 8dp 버퍼(원본 `Footprint.coverage` 방식).
 */
data class IslandFootprint(
    val pill: RectX,
    val bubble: RectX? = null,
    val card: RectX? = null,
    val bufferPx: Float,
) {
    fun rects(): List<RectX> = listOfNotNull(pill, bubble, card)

    /** 이 STOP 사각형이 아일랜드(+버퍼)와 겹치는가. */
    fun blocks(stopRect: RectX): Boolean = rects().any { stopRect.intersects(it.expandedBy(bufferPx)) }

    /** 점유 사각형마다 8dp 버퍼를 더한 목록(플래너에 넘길 용도). */
    fun bufferedRects(): List<RectX> = rects().map { it.expandedBy(bufferPx) }

    fun union(): RectX = rects().reduce { a, b -> a.union(b) }
}

/** STOP 스냅 결정(§7-3 + §13-5 확장). */
sealed interface SnapDecision {
    /** 지금 위치 유지. */
    data class Keep(val position: StopPosition) : SnapDecision

    /** 다음 고정 위치로 이동(≤120ms, alpha 0.6 → 1). 이동이 끝난 뒤 첫 프레임·리드타임 시작. */
    data class MoveTo(val position: StopPosition, val animateMs: Int = StopSnapIsland.SNAP_ANIM_MS) : SnapDecision

    /** 3곳 모두 대상·아일랜드와 겹침 → 동작 취소(fail-closed). */
    data object CancelAction : SnapDecision

    /** 카드만 펼치지 않고 알약 + 버블 유지(동작은 취소하지 않음). */
    data class PillOnly(val position: StopPosition) : SnapDecision
}

/**
 * STOP 무충돌 규칙(v1.2 §13-5) — v1.1-final §7-3 스냅 규칙에 아일랜드 점유 영역을 더한 판정. 순수 Kotlin.
 *
 * 1. 다음 동작의 대상 원(+터치 반경 + 리플 반경 + 8dp)이 STOP 또는 아일랜드 점유 영역과 겹치면
 *    고정 순서(우하단→좌하단→우상단)의 다음 위치로 스냅. 셋 다 겹치면 동작 취소.
 * 2. 카드 펼침 직전: STOP 이 「우상단」에 있고 카드(+8dp)와 겹칠 예정이면 STOP 을 우하단(비면) → 좌하단 순으로 먼저 옮기고 카드를 펼친다.
 *    둘 다 겹치면(대상 좌표 등) 카드만 펼치지 않고 알약 + 버블 유지 — 아일랜드 때문에 동작을 취소하지 않는다.
 * 3. 알약·버블 확장으로 STOP 과 겹치는 경우는 상단 알약 대비 사실상 우상단 STOP + 넓은 카드뿐 → 2번으로 처리.
 * 4. 아일랜드는 FLAG_NOT_TOUCHABLE · STOP 창은 나중에 add(z 위) · 원격은 아일랜드·STOP 위치를 바꿀 수 없다.
 */
object StopSnapIsland {
    const val SNAP_ANIM_MS = 120
    const val BUFFER_DP = 8f

    /** 규칙 1: 다음 동작 대상의 STOP 스냅 판정. */
    fun forTarget(
        planner: StopSnapPlanner,
        current: StopPosition,
        targetX: Float,
        targetY: Float,
        touchRadiusPx: Float,
        rippleRadiusPx: Float,
        bufferPx: Float,
        footprint: IslandFootprint? = null,
    ): SnapDecision {
        val radius = touchRadiusPx + rippleRadiusPx
        fun blocked(pos: StopPosition): Boolean {
            if (planner.circleOverlaps(pos, targetX, targetY, radius, bufferPx)) return true
            if (footprint != null && footprint.blocks(planner.rectFor(pos))) return true
            return false
        }
        if (!blocked(current)) return SnapDecision.Keep(current)
        val next = planner.nextFree(
            current = current,
            x = targetX,
            y = targetY,
            radius = radius,
            buffer = bufferPx,
            occupiedRects = footprint?.bufferedRects() ?: emptyList(),
        )
        return if (next != null) SnapDecision.MoveTo(next) else SnapDecision.CancelAction
    }

    /** 규칙 2: 카드 펼침 직전 STOP 스냅 판정. */
    fun forCardExpansion(
        planner: StopSnapPlanner,
        current: StopPosition,
        cardRect: RectX,
        bufferPx: Float,
        targetX: Float? = null,
        targetY: Float? = null,
        touchRadiusPx: Float = 0f,
        rippleRadiusPx: Float = 0f,
    ): SnapDecision {
        val cardBlock = cardRect.expandedBy(bufferPx)
        if (current != StopPosition.TOP_RIGHT) return SnapDecision.Keep(current)
        if (!planner.rectFor(current).intersects(cardBlock)) return SnapDecision.Keep(current)

        // 우하단(비면) → 좌하단 순. 우상단(현재)은 카드와 겹치므로 제외.
        for (pos in listOf(StopPosition.BOTTOM_RIGHT, StopPosition.BOTTOM_LEFT)) {
            if (planner.rectFor(pos).intersects(cardBlock)) continue
            if (targetX != null && targetY != null &&
                planner.circleOverlaps(pos, targetX, targetY, touchRadiusPx + rippleRadiusPx, bufferPx)
            ) {
                continue
            }
            return SnapDecision.MoveTo(pos)
        }
        return SnapDecision.PillOnly(current)
    }
}
