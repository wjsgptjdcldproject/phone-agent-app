package com.chunbong.phoneagent.overlay.island

/**
 * 아일랜드 씬 상태 홀더 — 스프링 13종 · 지금 알약/버블 내용 · 카드 1장 목록 · 레이어.
 * 원본 `Scene.java` 에서 불필요한 플래그(iMode·셰이드·held·peekOpen 등)를 걷어냈다.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Scene.java @ 4fbf47f (적응 이식)
 */
class IslandScene {
    val springs = IslandSprings()

    var mode: IslandMode = IslandMode.HIDDEN

    /** 최대 1장(§13-3). */
    val cards = mutableListOf<IslandCard>()

    var mainOut: IslandLayer? = null
    var mainIn: IslandLayer? = null
    var bubbleOut: IslandLayer? = null
    var bubbleIn: IslandLayer? = null

    var content: IslandContent = IslandContent("")
    var bubbleGlyph: ResultGlyph? = null
    var bubbleRingColor: Int = IslandColors.WHITE
    var avatarRing: Boolean = true

    var appearedAt: Long = 0L
    var needsWindowHeightUpdate: Boolean = true

    val visibleAlpha: Float get() = Easing.clamp01(springs.visibility.value())
    val split: Float get() = springs.split.value()
    val pillBlob: Float get() = springs.pillBlob.value()
    val outlineAlpha: Float get() = springs.outlineFade.value()

    fun clearLayers() {
        mainOut = null
        mainIn = null
        bubbleOut = null
        bubbleIn = null
    }
}
