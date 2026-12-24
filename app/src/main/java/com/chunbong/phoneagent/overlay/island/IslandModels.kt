package com.chunbong.phoneagent.overlay.island

/**
 * 아일랜드 색 정본 — `DYNAMIC_ISLAND_DEEP_DIVE.md §4-5`(원본 `graphics/Colors.java`).
 * 0xAARRGGBB Int.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Colors.java @ 4fbf47f
 */
object IslandColors {
    val BLACK: Int = 0xFF000000.toInt()
    val WHITE: Int = 0xFFFFFFFF.toInt()
    val TRACK: Int = 0x2EFFFFFF
    val TEXT_SECONDARY: Int = 0x99FFFFFF.toInt()
    val TEXT_BODY: Int = 0xD9FFFFFF.toInt()
    val TEXT_ARTIST: Int = 0x8CFFFFFF.toInt()
    val CARD_STROKE: Int = 0x40FFFFFF
    val PILL_OUTLINE: Int = 0x47FFFFFF
    val MORPH_OUTLINE: Int = 0x70FFFFFF
    val RIM_TOP: Int = 0x38FFFFFF
    val RIM_BOTTOM: Int = 0x0FFFFFFF
    val DESTRUCTIVE_RED: Int = 0xFFFF3B30.toInt()
    val CALL_GREEN: Int = 0xFF34C759.toInt()
    val CARD_GLASS: Int = 0xFF0E0E10.toInt()
    val CARD_SOLID: Int = 0xFF141416.toInt()

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Easing.clamp01(alpha) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }
}

enum class IslandMode { HIDDEN, COMPACT, EXPANDED }

/** 결과 버블 글리프: ✓ 성공 / ! 멈춤·차단 / ✕ 실패. */
enum class ResultGlyph(val glyph: String) { SUCCESS("✓"), STOPPED("!"), FAILED("✕") }

enum class RowGlyph(val glyph: String) { DONE("✓"), ACTIVE("●"), PENDING("○") }

/** 아일랜드 알약 문구 한 벌 — 문구(알약)·카드 제목·부제. 화이트리스트 문자열만 담는다. */
data class Phrase(val text: String, val title: String, val subtitle: String)

/** 알약 내용: 실시간 액션 문구 + 아바타(누가는 링 색이 말한다). */
data class IslandContent(val text: String, val avatar: AgentMember = AgentMember.CHUNBONG)

data class IslandCardRow(val glyph: RowGlyph, val text: String)

/** 자동으로 펼치는 카드 1장의 내용(§13-3 (3)). */
data class IslandCardData(
    val actor: AgentMember,
    val actorName: String,
    val title: String,
    val subtitle: String,
    val rows: List<IslandCardRow>,
    val footer: String,
) {
    companion object {
        const val HEADER_SUFFIX = "폰-에이전트"
        const val FOOTER_NORMAL = "250ms 미리보기 후 실행 · STOP으로 즉시 중단"
        const val FOOTER_CONFIRM = "폰에서 지문으로 확인해 주세요"
        const val FOOTER_BLOCKED = "동작을 실행하지 않았어요"
        const val FOOTER_STOPPED = "STOP — 새 동작 없음"
    }
}

enum class IslandPlacement { HOLE_CENTER, HANGING }

/** 디자인 탭 「아일랜드」 묶음(§13-8)에서 만들어 Director 에 넘기는 값. */
data class IslandConfig(
    val heightPercent: Int = 100,
    val maxWidthDp: Int = 0,
    val resultHoldMs: Int = 1500,
    val cardAutoExpandMs: Int = 1500,
    val motionSpeedPercent: Int = 100,
    val avatarRing: Boolean = true,
    val placement: IslandPlacement = IslandPlacement.HOLE_CENTER,
    val templates: Map<String, String> = emptyMap(),
) {
    fun clamped(): IslandConfig = copy(
        heightPercent = heightPercent.coerceIn(85, 115),
        maxWidthDp = if (maxWidthDp == 0) 0 else maxWidthDp.coerceIn(64, 232),
        resultHoldMs = resultHoldMs.coerceIn(800, 2500),
        cardAutoExpandMs = cardAutoExpandMs.coerceIn(800, 3000),
        motionSpeedPercent = motionSpeedPercent.coerceIn(50, 200),
    )
}
