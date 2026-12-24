package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.RectX
import kotlin.math.sqrt

/**
 * 알약 ↔ 첫 카드 액체 다리 배치(계산만; 그리기는 `IslandPillPainter`).
 * 다리는 알약의 평평한 아래 모서리와 둥근 끝 일부를 타고 나와 카드의 평평한 위 모서리에 내려앉는다.
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §3-4`(원본 `CardBridge.java`).
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/CardBridge.java @ 4fbf47f
 */
object IslandCardBridge {
    /** 알약 둥근 끝에서 다리가 쓸 수 있는 비율 · 카드 쪽에서 더 넓힐 수 있는 배수. */
    const val ROUND_END = 0.55f
    const val CARD_SPREAD = 1.5f
    const val MIN_CARD_HALF_DP = 14f

    /** 다리가 끊기고 다시 합쳐지는 간격. */
    const val BREAK_DP = 6.5f
    const val MERGE_DP = 2.0f

    /** 끊김·합침 순간 알약 높이 스프링에 주는 킥(px = dp×밀도). */
    const val BREAK_KICK_DP = 34f
    const val MERGE_KICK_DP = 26f

    /** 이음새가 안 보이게 양쪽 도형 안쪽으로 들어가는 거리. */
    const val TUCK_DP = 0.75f

    data class Geometry(
        val topX: Float,
        val topY: Float,
        val topHalf: Float,
        val bottomX: Float,
        val bottomY: Float,
        val bottomHalf: Float,
        val breakDistance: Float,
        val mergeDistance: Float,
    )

    fun geometry(pill: RectX, card: RectX, density: Float, cardCornerPx: Float): Geometry {
        val pillRadius = pill.height / 2f
        val flatHalf = maxOf(0f, pill.width / 2f - pillRadius)
        val topHalf = flatHalf + pillRadius * ROUND_END
        val inset = topHalf - flatHalf
        val tuck = TUCK_DP * density
        val topY = pill.centerY + sqrt(maxOf(0f, pillRadius * pillRadius - inset * inset)) - tuck
        val bottomHalf = minOf(
            maxOf(0f, card.width / 2f - cardCornerPx),
            maxOf(topHalf * CARD_SPREAD, MIN_CARD_HALF_DP * density),
        )
        return Geometry(
            topX = pill.centerX,
            topY = topY,
            topHalf = topHalf,
            bottomX = card.centerX,
            bottomY = card.top + tuck,
            bottomHalf = bottomHalf,
            breakDistance = BREAK_DP * density,
            mergeDistance = MERGE_DP * density,
        )
    }

    /** 이번 프레임 다리 갱신 → `LiquidBridge.NONE/BROKE/MERGED`. */
    fun update(bridge: LiquidBridge, geometry: Geometry, now: Long): Int {
        bridge.breakDistance = geometry.breakDistance
        bridge.mergeDistance = geometry.mergeDistance
        return bridge.update(
            now,
            geometry.topX, geometry.topY, geometry.topHalf,
            geometry.bottomX, geometry.bottomY, geometry.bottomHalf,
        )
    }
}
