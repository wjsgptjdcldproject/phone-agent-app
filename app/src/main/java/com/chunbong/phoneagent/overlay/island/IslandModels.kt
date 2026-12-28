package com.chunbong.phoneagent.overlay.island

/**
 * 아일랜드 색 정본 — `DYNAMIC_ISLAND_DEEP_DIVE.md §4-5`(원본 `graphics/Colors.java`).
 * 0xAARRGGBB Int.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Colors.java @ 4fbf47f
 */
object IslandColors {
    // Aurora Glass 톤(2026-12-24 혜성 님 지시 · DESIGN_SPEC_AURORA_GLASS.md) — 선택 테마 토큰에 연동된다.
    var BLACK: Int = 0xFF101328.toInt()
        private set
    var WHITE: Int = 0xFFFFFFFF.toInt()
    val TRACK: Int = 0x2EFFFFFF
    var TEXT_SECONDARY: Int = 0x99FFFFFF.toInt()
        private set
    var TEXT_BODY: Int = 0xD9FFFFFF.toInt()
        private set
    var TEXT_ARTIST: Int = 0x8CFFFFFF.toInt()
        private set
    var CARD_STROKE: Int = 0x40FFFFFF
        private set
    var PILL_OUTLINE: Int = 0x52FFFFFF.toInt()
        private set
    var MORPH_OUTLINE: Int = 0x80FFFFFF.toInt()
        private set
    val RIM_TOP: Int = 0x38FFFFFF
    val RIM_BOTTOM: Int = 0x0FFFFFFF
    var DESTRUCTIVE_RED: Int = 0xFFFF5A6E.toInt()
        private set
    var CALL_GREEN: Int = 0xFF34D399.toInt()
        private set
    var AURORA_PURPLE: Int = 0xFF8C7DFF.toInt()
        private set
    var AURORA_CYAN: Int = 0xFF3DD6F0.toInt()
        private set
    var AURORA_PINK: Int = 0xFFFF6FB1.toInt()
        private set
    var WARNING_AMBER: Int = 0xFFFFC46B.toInt()
        private set
    var CARD_GLASS: Int = 0xFF0C1024.toInt()
        private set
    var CARD_SOLID: Int = 0xFF101328.toInt()
        private set

    /** 선택 테마 토큰(glassStrong·accent·accent2·down·up·ink)을 아일랜드 색에 반영한다. */
    fun applyLook(glassStrong: Int, accent: Int, accent2: Int, down: Int, up: Int, ink: Int) {
        BLACK = glassStrong
        CARD_GLASS = glassStrong
        CARD_SOLID = glassStrong
        PILL_OUTLINE = withAlpha(ink, 0.34f)
        MORPH_OUTLINE = withAlpha(ink, 0.50f)
        CARD_STROKE = withAlpha(ink, 0.25f)
        TEXT_BODY = withAlpha(ink, 0.85f)
        TEXT_SECONDARY = withAlpha(ink, 0.60f)
        TEXT_ARTIST = withAlpha(ink, 0.55f)
        AURORA_PURPLE = accent
        AURORA_CYAN = accent2
        DESTRUCTIVE_RED = down
        CALL_GREEN = up
    }

    /** 기본값(Aurora)으로 되돌린다(테스트·초기 상태). */
    fun resetToAurora() = applyLook(
        glassStrong = 0xE0101328.toInt(), accent = 0xFF8C7DFF.toInt(), accent2 = 0xFF3DD6F0.toInt(),
        down = 0xFFFF5A6E.toInt(), up = 0xFF34D399.toInt(), ink = 0xFFF4F5FF.toInt(),
    )

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Easing.clamp01(alpha) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }
}

enum class IslandMode { HIDDEN, COMPACT, EXPANDED }

/**
 * v0.2.7 — 미니멀 캡슐 상태 아이슬랜드. 앞자리 상탰 점의 의미.
 *  · IDLE 대기 · WORKING 동작 중 · SUCCESS 완료 · STOPPED 멈춤 · ERROR 실패
 */
enum class IslandStatus { IDLE, WORKING, SUCCESS, STOPPED, ERROR }

/**
 * v0.2.7 — 미니멀 캡슐 스타일 정본(순수 상수·순수 함수 · 단위 테스트 대상).
 *
 * 바꿄 것(실기기 지적 「아일랜드가 조잡하다」):
 *  · 발광 2겹(퍼플·시안 글로우) 제거 → 단색 다크 유리 캡슐 + 1px 해어라인 림만.
 *  · 아바타 원본 이미지 + 컬러 링 제거 → 앞자리 **상탰 점**(동작 중=악센트·완료=초록·실패=빨강·정지=암버·대기=흰 점).
 *  · 결과 분리 버블·액체 목(메타볼) 제거 → 결과 글리프(✓/!/✕)는 캡슐 앞자리 배지로.
 *  · 문구 타이포: 14.5sp 세미볼드 → **13.5sp 미디엄** · 좌상도 넓은 자간 · 한 줄 말줌임.
 */
object IslandCapsuleStyle {
    /** 캡슐 몸체 불투명도(0xE0 다크 유리 × 0.94). */
    const val FILL_ALPHA = 0.94f
    /** 헤어라인 림 불투명도 계수(기존 PILL_OUTLINE × 이 값). */
    const val RIM_ALPHA = 0.62f
    /** 림 두께 계수(기존 outlineW × 이 값 ≈ 0.5dp). */
    const val RIM_WIDTH_SCALE = 0.8f

    /** 상탰 점 반지름 = leadSize × 이 값(≈ 10dp). */
    const val DOT_RADIUS_RATIO = 0.26f
    /** 상탰 점 광홀 반지름 = leadSize × 이 값. */
    const val DOT_HALO_RATIO = 0.62f
    /** 결과 배지 반지름 = leadSize × 0.5. */
    const val BADGE_RADIUS_RATIO = 0.5f
    /** 결과 배지 글리프 크기 = 배지 반지름 × 이 값. */
    const val BADGE_GLYPH_SCALE = 1.15f
    /** 배지 링 굵기(dp). */
    const val BADGE_STROKE_DP = 1.4f

    /** 캡슐 문구 크기(sp). */
    const val TEXT_SP = 13.5f
    /** 캡슐 문구 불투명도. */
    const val TEXT_ALPHA = 0.96f

    /** 지금 상탰 — 결과 글리프가 있으면 그것, 없으면 동작 중 여부로. */
    fun statusOf(glyph: ResultGlyph?, working: Boolean): IslandStatus = when {
        glyph == ResultGlyph.SUCCESS -> IslandStatus.SUCCESS
        glyph == ResultGlyph.STOPPED -> IslandStatus.STOPPED
        glyph == ResultGlyph.FAILED -> IslandStatus.ERROR
        working -> IslandStatus.WORKING
        else -> IslandStatus.IDLE
    }

    /** 상탰 색 — 선택 테마 토큰(accent·accent2·up·down)과 앰버를 그대로 쓴다. */
    fun colorOf(status: IslandStatus): Int = when (status) {
        IslandStatus.IDLE -> IslandColors.withAlpha(IslandColors.WHITE, 0.62f)
        IslandStatus.WORKING -> IslandColors.AURORA_PURPLE
        IslandStatus.SUCCESS -> IslandColors.CALL_GREEN
        IslandStatus.STOPPED -> IslandColors.WARNING_AMBER
        IslandStatus.ERROR -> IslandColors.DESTRUCTIVE_RED
    }
}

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

/**
 * 아일랜드 표시 위치.
 * · `TOP_RIGHT`(기본) — 「휴대폰 기준 가장 최상단, 중앙에서 우측」: 상태바 높이(최상단)의 카메라 홀 오른쪽 모서리에서 시작해 오른쪽으로 자란다.
 * · `HOLE_CENTER` — 카메라 홀 중심에 대칭(원본 dynamicisland).
 * · `HANGING` — 상태바 아이콘에 가리는 기기의 폴백(홀 아래).
 */
enum class IslandPlacement { TOP_RIGHT, HOLE_CENTER, HANGING }

/** 디자인 탭 「아일랜드」 묶음(§13-8)에서 만들어 Director 에 넘기는 값. */
data class IslandConfig(
    val heightPercent: Int = 100,
    val maxWidthDp: Int = 0,
    val resultHoldMs: Int = 1500,
    val cardAutoExpandMs: Int = 1500,
    val motionSpeedPercent: Int = 100,
    val avatarRing: Boolean = true,
    val placement: IslandPlacement = IslandPlacement.TOP_RIGHT,
    val templates: Map<String, String> = emptyMap(),
    /** 선택 테마(Aurora Glass) 토큰 — 오버레이 색 연동(기본값 Aurora). */
    val glassStrong: Int = 0xE0101328.toInt(),
    val accent: Int = 0xFF8C7DFF.toInt(),
    val accent2: Int = 0xFF3DD6F0.toInt(),
    val down: Int = 0xFFFF5A6E.toInt(),
    val up: Int = 0xFF34D399.toInt(),
    val ink: Int = 0xFFF4F5FF.toInt(),
) {
    fun clamped(): IslandConfig = copy(
        heightPercent = heightPercent.coerceIn(85, 115),
        maxWidthDp = if (maxWidthDp == 0) 0 else maxWidthDp.coerceIn(64, 232),
        resultHoldMs = resultHoldMs.coerceIn(800, 2500),
        cardAutoExpandMs = cardAutoExpandMs.coerceIn(800, 3000),
        motionSpeedPercent = motionSpeedPercent.coerceIn(50, 200),
    )
}
