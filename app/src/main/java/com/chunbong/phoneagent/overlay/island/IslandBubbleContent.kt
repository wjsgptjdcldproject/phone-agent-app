package com.chunbong.phoneagent.overlay.island

/**
 * 결과 버블 내용 — 글리프(✓ 성공 / ! 멈춤·차단 / ✕ 실패) + 결과 링(2.5dp).
 * 내용은 분리 진행도(split) 0.55 부터 페이드인(범위 0.4).
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/BubbleContent.java @ 4fbf47f (적응 이식)
 */
object IslandBubbleContent {
    const val ICON_RATIO = 0.56f
    const val ICON_RATIO_WITH_RING = 0.44f
    const val RING_WIDTH_DP = 2.5f
    const val CONTENT_FROM = 0.55f
    const val CONTENT_RANGE = 0.4f

    fun glyphText(glyph: ResultGlyph): String = glyph.glyph

    /** 분리 진행도 → 글리프 알파(0.55 미만 0, 0.95 이상 1). */
    fun contentAlpha(split: Float): Float = Easing.clamp01((split - CONTENT_FROM) / CONTENT_RANGE)
}
