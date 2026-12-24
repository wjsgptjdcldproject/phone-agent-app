package com.chunbong.phoneagent.overlay

import android.content.Context
import com.chunbong.phoneagent.overlay.island.IslandConfig
import com.chunbong.phoneagent.overlay.island.IslandPlacement
import com.chunbong.phoneagent.security.KeystoreVault
import com.chunbong.phoneagent.ui.AuroraLooks
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 디자인 탭 「아일랜드」 묶음(§13-8) — 테마 JSON 내보내기/가져오기에 포함된다. */
@Serializable
data class IslandDesign(
    val heightPercent: Int = 100,
    val maxWidthDp: Int = 0,
    val resultHoldMs: Int = 1500,
    val cardAutoExpandMs: Int = 1500,
    val motionSpeedPercent: Int = 100,
    val avatarRing: Boolean = true,
    /** `TOP_RIGHT`(기본) = 최상단·중앙에서 우측 / `HOLE_CENTER` = 홀 중심 대칭 / `HANGING` = 홀 아래. */
    val placement: String = "TOP_RIGHT",
    val templates: Map<String, String> = emptyMap(),
) {
    fun toConfig(): IslandConfig = IslandConfig(
        heightPercent = heightPercent,
        maxWidthDp = maxWidthDp,
        resultHoldMs = resultHoldMs,
        cardAutoExpandMs = cardAutoExpandMs,
        motionSpeedPercent = motionSpeedPercent,
        avatarRing = avatarRing,
        placement = when (placement) {
            "HANGING" -> IslandPlacement.HANGING
            "HOLE_CENTER" -> IslandPlacement.HOLE_CENTER
            else -> IslandPlacement.TOP_RIGHT
        },
        templates = templates,
    ).clamped()
}

/** 선택 Look 토큰을 아일랜드 설정에 실어 보낸다 — glassStrong 88% + accent/accent2/down/up/ink. */
fun ThemeModel.islandConfig(): IslandConfig {
    val look = AuroraLooks.byId(lookId)
    return island.toConfig().copy(
        glassStrong = 0xE0000000.toInt() or (look.glassStrong and 0x00FFFFFF).toInt(),
        accent = look.accent.toInt(),
        accent2 = look.accent2.toInt(),
        down = look.down.toInt(),
        up = look.up.toInt(),
        ink = look.ink.toInt(),
    )
}

/** Look 을 고르면 화면 토큰과 오버레이 강조색(ripple·border·orbit)을 함께 바꾼다. */
fun ThemeModel.withLook(id: String): ThemeModel {
    val l = AuroraLooks.byId(id)
    return copy(
        lookId = l.id,
        accentColor = l.accent,
        borderColor = l.accent2,
        orbitColors = listOf(l.accent, l.accent2, l.accent3, l.accent4, l.up, l.down),
    )
}

@Serializable
data class ThemeModel(
    val presetId: String = ThemePresets.PICKLE_FRIENDS_ID,
    /** 화면 Look — Aurora Glass 5종(`aurora` 기본 · `daylight` · `sunset` · `lagoon` · `graphite`). */
    val lookId: String = ThemePresets.DEFAULT_LOOK_ID,
    /** 리플·빛 테두리·배너 강조색 — 기본 Aurora 퍼플(#8C7DFF). */
    val accentColor: Long = 0xFF8C7DFF,
    /** 궤도 6색. */
    val orbitColors: List<Long> = ThemePresets.ORBIT_SIX,
    /** 점·링·십자·업로드 또는 공식 AI 커서 7종(`avatar:CHUNBONG` …). */
    val cursorStyle: String = "avatar:CHUNBONG",
    val cursorSizeDp: Int = 40,
    /** pulse / ripple / comet / none. */
    val rippleStyle: String = "pulse",
    val rippleRings: Int = 2,
    val rippleThicknessDp: Int = 3,
    /** ≤ 600ms. */
    val rippleSpeedMs: Int = 400,
    val bannerEnabled: Boolean = true,
    /** top / bottom. */
    val bannerPosition: String = "bottom",
    val bannerTemplate: String = "{누가} {무엇} 누르는 중…",
    /** 2~8dp. */
    val borderWidthDp: Int = 4,
    val borderColor: Long = 0xFF34C759,
    val reducedMotion: Boolean = false,
    val island: IslandDesign = IslandDesign(),
) {
    /** 범위를 벗어난 값을 제안 범위로 강제(§7-3·§13-8). */
    fun clamped(): ThemeModel = copy(
        lookId = if (lookId in ThemePresets.LOOK_IDS) lookId else ThemePresets.DEFAULT_LOOK_ID,
        cursorSizeDp = cursorSizeDp.coerceIn(24, 120),
        rippleRings = rippleRings.coerceIn(1, 3),
        rippleSpeedMs = rippleSpeedMs.coerceIn(100, 600),
        borderWidthDp = borderWidthDp.coerceIn(2, 8),
        bannerPosition = if (bannerPosition == "top") "top" else "bottom",
        rippleStyle = if (rippleStyle in setOf("pulse", "ripple", "comet", "none")) rippleStyle else "pulse",
        cursorStyle = if (cursorStyle in ThemePresets.CURSOR_STYLES) cursorStyle else "avatar:CHUNBONG",
        island = island.copy(
            heightPercent = island.heightPercent.coerceIn(85, 115),
            maxWidthDp = if (island.maxWidthDp == 0) 0 else island.maxWidthDp.coerceIn(64, 232),
            resultHoldMs = island.resultHoldMs.coerceIn(800, 2500),
            cardAutoExpandMs = island.cardAutoExpandMs.coerceIn(800, 3000),
            motionSpeedPercent = island.motionSpeedPercent.coerceIn(50, 200),
        ),
    )
}

object ThemePresets {
    const val PICKLE_FRIENDS_ID = "pickle_friends"
    const val CHUNBONG_GREEN_ID = "chunbong_green"
    const val MINIMAL_WHITE_ID = "minimal_white"
    const val NEON_ID = "neon"
    const val CUSTOM_ID = "custom"

    /** Aurora Glass 5 Look — `work/glass-stats-dashboard` looks.ts 와 동일한 id. */
    const val DEFAULT_LOOK_ID = "aurora"
    val LOOK_IDS: Set<String> = setOf("aurora", "daylight", "sunset", "lagoon", "graphite")

    /** 화이트 세라믹 바탕 · 링 실버. */
    const val CERAMIC_BG = 0xFFF7F8FA
    const val RING_SILVER = 0xFFC8CCD4

    /** 「피클과 아이들」 6 AI 궤도 링 톤 — 공식 3번 아이콘에서 눈으로 고른 제안값(픽셀 추출 아님). */
    val ORBIT_SIX: List<Long> = listOf(
        0xFF34C759, // 초록
        0xFF1F2937, // 차콜
        0xFFF2F2F4, // 펄
        0xFF2563EB, // 블루
        0xFFE5533D, // 코랄
        0xFFF2B705, // 골드
    )

    val CURSOR_STYLES: Set<String> = setOf(
        "dot", "ring", "cross", "upload",
        "avatar:CHUNBONG", "avatar:CHUNSAM", "avatar:MUSE", "avatar:CLAUDE",
        "avatar:CODEX", "avatar:GEMINI", "avatar:GROK",
    )

    val PICKLE_FRIENDS = ThemeModel(
        presetId = PICKLE_FRIENDS_ID,
        lookId = DEFAULT_LOOK_ID,
        accentColor = 0xFF8C7DFF,
        orbitColors = ORBIT_SIX,
        cursorStyle = "avatar:CHUNBONG",
        borderColor = 0xFF3DD6F0,
    )

    val CHUNBONG_GREEN = ThemeModel(
        presetId = CHUNBONG_GREEN_ID,
        accentColor = 0xFF22C55E,
        orbitColors = listOf(0xFF22C55E, 0xFF16A34A, 0xFF4ADE80, 0xFF86EFAC, 0xFF15803D, 0xFFBBF7D0),
        cursorStyle = "avatar:CHUNBONG",
        borderColor = 0xFF4ADE80,
    )

    val MINIMAL_WHITE = ThemeModel(
        presetId = MINIMAL_WHITE_ID,
        accentColor = 0xFF111827,
        orbitColors = listOf(0xFF111827, 0xFF6B7280, 0xFF9CA3AF, 0xFFD1D5DB, 0xFFE5E7EB, 0xFFF9FAFB),
        cursorStyle = "dot",
        rippleStyle = "ripple",
        rippleRings = 1,
        borderColor = 0xFF111827,
    )

    val NEON = ThemeModel(
        presetId = NEON_ID,
        accentColor = 0xFF00E5FF,
        orbitColors = listOf(0xFF00E5FF, 0xFFFF00A8, 0xFF7C4DFF, 0xFF00FF85, 0xFFFFEA00, 0xFFFF5722),
        cursorStyle = "comet".let { "ring" },
        rippleStyle = "comet",
        rippleRings = 3,
        borderColor = 0xFF00E5FF,
        bannerPosition = "top",
    )

    val ALL: List<ThemeModel> = listOf(PICKLE_FRIENDS, CHUNBONG_GREEN, MINIMAL_WHITE, NEON)

    fun byId(id: String): ThemeModel = ALL.firstOrNull { it.presetId == id } ?: PICKLE_FRIENDS
}

/** 테마 JSON 내보내기/가져오기 인코더(SAF 파일 내용). */
object ThemeCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun encode(theme: ThemeModel): String = json.encodeToString(theme.clamped())

    fun decode(text: String): Result<ThemeModel> = runCatching {
        json.decodeFromString<ThemeModel>(text).clamped()
    }
}

/** 테마 저장소 — AndroidKeyStore AES-GCM(Base64) → SharedPreferences. */
class ThemeRepository(
    context: Context,
    private val vault: KeystoreVault = KeystoreVault(ALIAS),
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): ThemeModel {
        val enc = prefs.getString(KEY_THEME_ENC, null) ?: return ThemePresets.PICKLE_FRIENDS
        val plain = vault.decryptFromBase64(enc) ?: return ThemePresets.PICKLE_FRIENDS
        return ThemeCodec.decode(plain).getOrDefault(ThemePresets.PICKLE_FRIENDS)
    }

    fun save(theme: ThemeModel) {
        val enc = runCatching { vault.encryptToBase64(ThemeCodec.encode(theme)) }.getOrNull() ?: return
        prefs.edit().putString(KEY_THEME_ENC, enc).apply()
    }

    fun export(): String = ThemeCodec.encode(load())

    fun import(text: String): Result<ThemeModel> = ThemeCodec.decode(text).onSuccess { save(it) }

    companion object {
        private const val ALIAS = "phone_agent_theme_key"
        private const val PREFS = "phone_agent_theme"
        private const val KEY_THEME_ENC = "theme_enc_v1"
    }
}
