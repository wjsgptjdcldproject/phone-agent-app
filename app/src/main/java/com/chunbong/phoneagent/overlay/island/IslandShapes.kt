package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.RectX
import kotlin.math.abs
import kotlin.math.min

/**
 * 현재 스프링 값을 사각형으로 바꾼다 — 알약·분리된 버블·카드, 그리고 액체처럼 보이게 하는 squash & stretch.
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §3-1`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Shapes.java @ 4fbf47f
 */
class IslandShapes(private val m: IslandMetrics) {

    /** 알약 — 빨리 넓어지면 납작해지고, 빨리 높아지면 좁아진다. */
    fun pill(sp: IslandSprings): RectX {
        var w = maxOf(0f, sp.width.value())
        var h = maxOf(0f, sp.height.value())
        val squash = PILL_SQUASH * clampUnit(sp.width.velocity() / m.dp(PILL_SQUASH_SPEED_DP))
        val stretch = PILL_STRETCH * clampUnit(sp.height.velocity() / m.dp(PILL_STRETCH_SPEED_DP))
        h *= 1f - squash
        w *= 1f - stretch
        h = min(h, w)
        val left = m.pillLeft(w) + sp.offsetX.value()
        val top = m.pillCenterY() - h / 2f
        return RectX(left, top, left + w, top + h)
    }

    /** 분리 정도 s(0 합쳐짐 ~ 1 완전 분리)에서의 버블 원. */
    fun bubble(main: RectX, s: Float = 1f): RectX {
        val pillRadius = main.height / 2f
        val radius = Easing.lerp(PAUSED_GLOW * pillRadius, m.bubbleR, Easing.clamp01(s))
        val restDistance = m.bubbleGap + pillRadius + m.bubbleR
        if (m.placement == IslandPlacement.TOP_RIGHT) {
            // 오른쪽으로 자라는 알약 — 오른쪽엔 여유가 없어 오른쪽 끝 아래로 떨어진다
            val centerX = main.right - pillRadius
            val centerY = main.centerY + restDistance * s
            return RectX(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
        }
        val centerX = restDistance * s + (main.right - pillRadius)
        val centerY = main.centerY
        return RectX(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
    }

    /** 카드 — 높이 속도에 따른 가로 찌그러짐 + 좌우 마진 클램프 + 스택 드래그(우리는 0). */
    fun card(c: IslandCard, sp: IslandSprings): RectX {
        var h = maxOf(0f, c.h.value())
        var w = maxOf(0f, c.w.value() * (1f - CARD_SQUASH * clampUnit(c.h.velocity() / m.dp(CARD_SQUASH_SPEED_DP))))
        var left = m.centredLeft(w)
        if (w < m.screenW) {
            left = maxOf(min(left, (m.screenW - m.cardMargin) - w), min(m.cardMargin, left))
        }
        var top = c.cy.value() - h / 2f
        if (!c.leaving) {
            val dragY = sp.stackDy.value()
            val stretch = min(m.dp(10f), abs(dragY) * 0.08f)
            top += dragY * (c.order * 0.16f + 1f) - if (dragY <= 0f) stretch else 0f
            h += stretch
            left += swipeOffset(c, sp)
        }
        return RectX(left, top, left + w, top + h)
    }

    private fun swipeOffset(c: IslandCard, sp: IslandSprings): Float =
        sp.stackDx.value() * (1f - c.order * 0.08f) + c.dx.value()

    /** 카드 내용의 뷰 좌표 left. */
    fun contentLeft(c: IslandCard, sp: IslandSprings): Float {
        val left = m.centredLeft(c.width)
        return if (c.leaving) left else left + sp.stackDx.value() * (1f - c.order * 0.08f) + c.dx.value()
    }

    /** 카드가 얼마나 열렸나: 0 = 알약 크기, 1 = 완전히 열림. */
    fun expansion(c: IslandCard): Float {
        val full = maxOf(c.bodyH, m.pillH + 1f)
        return Easing.clamp01((c.h.value() - m.pillH) / (full - m.pillH))
    }

    /** 가장 위(cy 최소) 카드 — 액체 다리가 이 카드에 걸린다. */
    fun topmostCard(cards: List<IslandCard>): IslandCard? = cards.minByOrNull { it.cy.value() }

    companion object {
        const val PILL_SQUASH = 0.12f
        const val PILL_STRETCH = 0.06f
        const val PILL_SQUASH_SPEED_DP = 900f
        const val PILL_STRETCH_SPEED_DP = 400f
        const val CARD_SQUASH = 0.05f
        const val CARD_SQUASH_SPEED_DP = 1200f

        /** 버블이 합쳐질 때의 최소 반지름 비율(원본 `IslandView.PAUSED_GLOW`). */
        const val PAUSED_GLOW = 0.72f

        fun clampUnit(v: Float): Float = maxOf(-1f, min(1f, v))
    }
}
