package com.chunbong.phoneagent.overlay.island

/**
 * 펼친 카드 1장(최대 1장) — 내용·치수와 중심/크기/가로 오프셋 스프링.
 * 카드 스프링: `cy`·`w`·`h` (0.45, 0.75, 임계 0.4) · `dx` (0.42, 0.50, 임계 0.3).
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §2-3` · `Card.java`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Card.java @ 4fbf47f
 */
class IslandCard(
    val data: IslandCardData,
    val bodyW: Float,
    val bodyH: Float,
    val cornerRadiusPx: Float,
) {
    val cy = Spring(0f, 0.45f, 0.75f).setValueThreshold(0.4f)
    val w = Spring(0f, 0.45f, 0.75f).setValueThreshold(0.4f)
    val h = Spring(0f, 0.45f, 0.75f).setValueThreshold(0.4f)

    /** 가로 스와이프(우리 v1.2 는 터치 없음 → 0 유지). */
    val dx = Spring(0f, 0.42f, 0.5f).setValueThreshold(0.3f)

    var order: Int = 0
    var startAt: Long = 0L
    var contentStart: Long = 0L
    var launched: Boolean = false
    var leaving: Boolean = false
    var leaveAt: Long = 0L
    var targetCy: Float = 0f
    var targetH: Float = bodyH
    var targetW: Float = bodyW
    var leaveFromH: Float = 0f
    var leaveFromW: Float = 0f
    var leaveContentAlpha: Float = 1f
    var handoff: IslandContentHandoff? = null

    /** 알약↔카드 액체 다리(Android 그리기에서 `AndroidBridgePath` 로 주입). 단위 테스트는 null. */
    var bridge: LiquidBridge? = null

    /** 카드의 내용 기준 폭. */
    val width: Float get() = if (targetW > 0f) targetW else bodyW

    val cornerRadius: Float get() = minOf(cornerRadiusPx, bodyH / 2f)

    fun animating(): Boolean = !cy.isAtRest || !w.isAtRest || !h.isAtRest

    fun step(dt: Float): Boolean {
        var moving = cy.step(dt)
        moving = w.step(dt) || moving
        moving = h.step(dt) || moving
        return moving
    }

    /** 접히는 진행도: 0 = 다 펼쳐짐, 1 = 다 접힘. */
    fun foldProgress(): Float {
        if (!leaving || leaveFromH <= 1f) return 0f
        return Easing.clamp01(1f - h.value() / leaveFromH)
    }

    /** 내용 알파: 열림 `opening/0.25`, 접힘 `leaveContentAlpha × (1 − easeInOut(fold/0.38))`. */
    fun contentAlpha(opening: Float): Float {
        if (!leaving) return Easing.clamp01(opening / IslandStackPainter.OPEN_FADE_TO)
        val p = Easing.easeInOut(Easing.clamp01(foldProgress() / IslandStackPainter.FOLD_FADE_TO))
        return leaveContentAlpha * (1f - p)
    }
}
