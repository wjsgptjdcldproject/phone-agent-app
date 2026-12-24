package com.chunbong.phoneagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import com.chunbong.phoneagent.overlay.ThemePresets

/**
 * Aurora Glass — `📊 [통합 대시보드]`(`work/glass-stats-dashboard/app/src/glass-admin-web/looks.ts`)의
 * 5개 Look 토큰을 Compose 로 그대로 옮긴 것. (2026-12-24 혜성 님 지시: "이거랑 디자인 똑같이 해줘 에이전트 앱도")
 *
 *  · 배경: 딥 트와일라잇 base + 보라·청록·마젠타 3개 방사형 글로우 + 미세 점 그리드
 *  · 카드/시트: 반투명 프로스티드 글라스(둥근 22~26dp · 1dp 밝은 테두리 · 내부 하이라이트 · 부드러운 그림자)
 *  · 포인트: 시안·퍼플·핑크·에메랄드(정상)·레드(STOP) 발광 뱃지/링
 *  · Look 5종: Aurora(기본) · Daylight · Sunset · Lagoon · Graphite
 */
data class AuroraLook(
    val id: String,
    val label: String,
    val ko: String,
    val dark: Boolean,
    val base: Long,
    val light1: Long,
    val light2: Long,
    val light3: Long,
    val glass: Long,
    val glassStrong: Long,
    val rim: Long,
    val edge: Long,
    val shadow: Long,
    val ink: Long,
    val ink2: Long,
    val ink3: Long,
    val line: Long,
    val well: Long,
    val accent: Long,
    val accent2: Long,
    val accent3: Long,
    val accent4: Long,
    val up: Long,
    val down: Long,
) {
    val baseColor: Color get() = Color(base)
    val light1Color: Color get() = Color(light1)
    val light2Color: Color get() = Color(light2)
    val light3Color: Color get() = Color(light3)
    val glassColor: Color get() = Color(glass)
    val glassStrongColor: Color get() = Color(glassStrong)
    val rimColor: Color get() = Color(rim)
    val edgeColor: Color get() = Color(edge)
    val shadowColor: Color get() = Color(shadow)
    val inkColor: Color get() = Color(ink)
    val ink2Color: Color get() = Color(ink2)
    val ink3Color: Color get() = Color(ink3)
    val lineColor: Color get() = Color(line)
    val wellColor: Color get() = Color(well)
    val accentColor: Color get() = Color(accent)
    val accent2Color: Color get() = Color(accent2)
    val accent3Color: Color get() = Color(accent3)
    val accent4Color: Color get() = Color(accent4)
    val upColor: Color get() = Color(up)
    val downColor: Color get() = Color(down)

    /**
     * 테마 선택 원형 칩 스와치 — 그 테마 자신의 `base` · `lights(1~3)` · `accent` 5색.
     * (칩 5개가 현재 테마 색을 돌려쓰지 않고 각 테마 고유 색으로 구분되게 한다)
     */
    fun chipSwatchColors(): List<Long> = listOf(base, light1, light2, light3, accent)
}

object AuroraLooks {
    val AURORA = AuroraLook(
        id = "aurora", label = "Aurora", ko = "오로라", dark = true,
        base = 0xFF070A18, light1 = 0xFF5B4BFF, light2 = 0xFF13B8D6, light3 = 0xFFD9468F,
        glass = 0x6B161A34, glassStrong = 0x94101328, rim = 0x1FFFFFFF, edge = 0x38FFFFFF, shadow = 0x8C02030E,
        ink = 0xFFF4F5FF, ink2 = 0xA8E4E7FF, ink3 = 0x66E4E7FF, line = 0x14FFFFFF, well = 0x0FFFFFFF,
        accent = 0xFF8C7DFF, accent2 = 0xFF3DD6F0, accent3 = 0xFFFF6FB1, accent4 = 0xFFFFC25C,
        up = 0xFF34D399, down = 0xFFFF5A6E,
    )

    val DAYLIGHT = AuroraLook(
        id = "daylight", label = "Daylight", ko = "데이라이트", dark = false,
        base = 0xFFE9EEF9, light1 = 0xFF9FB4FF, light2 = 0xFFFFC2DD, light3 = 0xFF9BE3F2,
        glass = 0x85FFFFFF, glassStrong = 0xADFFFFFF, rim = 0xD9FFFFFF, edge = 0xFFFFFFFF, shadow = 0x2928346E,
        ink = 0xFF0D1226, ink2 = 0x9E0D1226, ink3 = 0x660D1226, line = 0x120D1226, well = 0x0D0D1226,
        accent = 0xFF4F46E5, accent2 = 0xFF0EA5E9, accent3 = 0xFFEC4899, accent4 = 0xFFF59E0B,
        up = 0xFF16A34A, down = 0xFFE11D48,
    )

    val SUNSET = AuroraLook(
        id = "sunset", label = "Sunset", ko = "선셋", dark = true,
        base = 0xFF130A0F, light1 = 0xFFFF6A3D, light2 = 0xFFC2337A, light3 = 0xFF6D3CE0,
        glass = 0x6B2C141E, glassStrong = 0x99220F18, rim = 0x21FFE4D6, edge = 0x3DFFE4D6, shadow = 0x8C0A0206,
        ink = 0xFFFFF4EE, ink2 = 0xA8FFECE2, ink3 = 0x66FFECE2, line = 0x14FFECE2, well = 0x0FFFECE2,
        accent = 0xFFFF8A4C, accent2 = 0xFFFFC163, accent3 = 0xFFFF5C9A, accent4 = 0xFFB48CFF,
        up = 0xFF4ADE80, down = 0xFFFF4D5E,
    )

    val LAGOON = AuroraLook(
        id = "lagoon", label = "Lagoon", ko = "라군", dark = false,
        base = 0xFFE4F2F1, light1 = 0xFF7EE3D0, light2 = 0xFF9CC9FF, light3 = 0xFFE7F59A,
        glass = 0x80FFFFFF, glassStrong = 0xA8FFFFFF, rim = 0xD9FFFFFF, edge = 0xFFFFFFFF, shadow = 0x26124A46,
        ink = 0xFF08201E, ink2 = 0x9E08201E, ink3 = 0x6608201E, line = 0x1208201E, well = 0x0D08201E,
        accent = 0xFF0E8F82, accent2 = 0xFF2F7CF6, accent3 = 0xFFE2683C, accent4 = 0xFF9A62F0,
        up = 0xFF15A34A, down = 0xFFDC2F45,
    )

    val GRAPHITE = AuroraLook(
        id = "graphite", label = "Graphite", ko = "그래파이트", dark = true,
        base = 0xFF0A0B0D, light1 = 0xFF2B3A55, light2 = 0xFF1F4FA8, light3 = 0xFF3A3F48,
        glass = 0x6B26282E, glassStrong = 0x9E1C1E23, rim = 0x1AFFFFFF, edge = 0x33FFFFFF, shadow = 0x99000000,
        ink = 0xFFF5F5F7, ink2 = 0x9EEBEBF5, ink3 = 0x61EBEBF5, line = 0x12FFFFFF, well = 0x0FFFFFFF,
        accent = 0xFF0A84FF, accent2 = 0xFF64D2FF, accent3 = 0xFFBF5AF2, accent4 = 0xFFFFD60A,
        up = 0xFF30D158, down = 0xFFFF453A,
    )

    val ALL: List<AuroraLook> = listOf(AURORA, DAYLIGHT, SUNSET, LAGOON, GRAPHITE)
    val DEFAULT: AuroraLook = AURORA
    val IDS: List<String> = ALL.map { it.id }

    fun byId(id: String?): AuroraLook = ALL.firstOrNull { it.id == id } ?: DEFAULT
}

val LocalAurora = staticCompositionLocalOf { AuroraLooks.DEFAULT }

/**
 * 하위 호환 별칭 — 옛 화면 코드가 참조하던 이름. 실제 색은 Aurora Look 에서 읽는다(정적 기본값 = Aurora).
 */
@Deprecated("AuroraGlass — LocalAurora 의 look 토큰을 쓰세요", ReplaceWith("LocalAurora.current"))
object PickleColors {
    val Ceramic = AuroraLooks.AURORA.baseColor
    val SilverRing = AuroraLooks.AURORA.rimColor
    val Orbit6 = ThemePresets.ORBIT_SIX.map { Color(it) }
    val Ink = AuroraLooks.AURORA.inkColor
    val InkMuted = AuroraLooks.AURORA.ink2Color
    val ChunbongGreen = AuroraLooks.AURORA.upColor
    val StopRed = AuroraLooks.AURORA.downColor
    val CardWhite = AuroraLooks.AURORA.glassColor
}

@Composable
fun AuroraTheme(look: AuroraLook = AuroraLooks.DEFAULT, content: @Composable () -> Unit) {
    val scheme = if (look.dark) {
        darkColorScheme(
            primary = look.accentColor,
            onPrimary = Color.White,
            secondary = look.accent2Color,
            onSecondary = Color(0xFF04121A),
            tertiary = look.accent3Color,
            background = look.baseColor,
            onBackground = look.inkColor,
            surface = Color(0xFF141830),
            onSurface = look.inkColor,
            surfaceVariant = Color(0xFF1B2040),
            onSurfaceVariant = look.ink2Color,
            outline = look.rimColor,
            error = look.downColor,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = look.accentColor,
            onPrimary = Color.White,
            secondary = look.accent2Color,
            onSecondary = Color.White,
            tertiary = look.accent3Color,
            background = look.baseColor,
            onBackground = look.inkColor,
            surface = Color.White,
            onSurface = look.inkColor,
            surfaceVariant = Color(0xFFF2F5FC),
            onSurfaceVariant = look.ink2Color,
            outline = Color(look.ink).copy(alpha = 0.14f),
            error = look.downColor,
            onError = Color.White,
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAurora provides look) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Aurora 메쉬 그라데이션 배경 — base + 방사형 글로우 3개 + 미세 점 그리드. */
@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val look = LocalAurora.current
    Box(modifier.fillMaxSize().background(look.baseColor)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun glow(cx: Float, cy: Float, r: Float, color: Color, alpha: Float) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.45f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = r,
                    ),
                    radius = r,
                    center = Offset(cx, cy),
                )
            }
            glow(w * 0.10f, h * 0.08f, w * 0.98f, look.light1Color, if (look.dark) 0.42f else 0.38f)
            glow(w * 0.98f, h * 0.16f, w * 0.88f, look.light2Color, if (look.dark) 0.34f else 0.32f)
            glow(w * 0.20f, h * 0.96f, w * 0.92f, look.light3Color, if (look.dark) 0.30f else 0.28f)
            // 미세 점 그리드
            val dotColor = look.lineColor
            val step = 22.dp.toPx()
            val r = 0.7.dp.toPx()
            var y = step
            while (y < h) {
                var x = step
                while (x < w) {
                    drawCircle(dotColor, radius = r, center = Offset(x, y))
                    x += step
                }
                y += step
            }
        }
        content()
    }
}

/** 반투명 프로스티드 글라스 카드 — 22dp(strong 26dp) · 1dp 밝은 테두리 · 상단 하이라이트 · 부드러운 그림자. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    shape: Shape = RoundedCornerShape(if (strong) 26.dp else 22.dp),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalSpacing: androidx.compose.ui.unit.Dp = 6.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalAurora.current
    val fill = if (strong) look.glassStrongColor else look.glassColor
    val rimBrush = Brush.verticalGradient(listOf(look.edgeColor, look.rimColor))
    Column(
        modifier = modifier
            .shadow(elevation = 16.dp, shape = shape, ambientColor = look.shadowColor, spotColor = look.shadowColor)
            .clip(shape)
            .background(fill, shape)
            .background(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (look.dark) 0.10f else 0.35f),
                    0.45f to Color.Transparent,
                ),
                shape,
            )
            .border(1.dp, rimBrush, shape)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        content = content,
    )
}

/** 발광 뱃지 — 반투명 배경 + 색 텍스트(대시보드 `.ga-pill`). */
@Composable
fun GlowPill(text: String, color: Color, modifier: Modifier = Modifier) {
    val look = LocalAurora.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = if (look.dark) 0.18f else 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        androidx.compose.material3.Text(text = text, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

/** 상태 점 — 발광 링(대시보드 `.ga-online`). */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(2.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.24f))
            .padding(3.dp)
            .clip(RoundedCornerShape(50))
            .background(color)
            .padding(4.dp),
    )
}

/** 테마 탭 5개 원형 컬러 칩 — 오로라 · 데이라이트 · 선셋 · 라군 · 그래파이트(실시간 전환). */
@Composable
fun LookChipRow(
    currentId: String,
    onPick: (AuroraLook) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalAurora.current
    androidx.compose.foundation.layout.Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AuroraLooks.ALL.forEach { l ->
            val selected = currentId == l.id
            Column(
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !selected) { onPick(l) }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                // 각 테마 자신의 base → lights 3색 → accent 그라데이션(칩마다 자기 색).
                val swatch = l.chipSwatchColors()
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .shadow(if (selected) 12.dp else 0.dp, androidx.compose.foundation.shape.CircleShape, ambientColor = l.light1Color, spotColor = l.light1Color)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(
                            Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.00f to Color(swatch[0]),
                                    0.18f to Color(swatch[1]),
                                    0.46f to Color(swatch[2]),
                                    0.72f to Color(swatch[3]),
                                    1.00f to Color(swatch[4]),
                                ),
                            ),
                            androidx.compose.foundation.shape.CircleShape,
                        )
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) look.inkColor else look.rimColor,
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ),
                )
                androidx.compose.foundation.layout.Spacer(Modifier.height(3.dp))
                androidx.compose.material3.Text(
                    text = l.ko,
                    fontSize = androidx.compose.ui.unit.TextUnit(10.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                    fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                    color = if (selected) look.inkColor else look.ink2Color,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 스펙 정본 이름 — `GlassTheme` (= AuroraTheme). */
@Composable
fun GlassTheme(look: AuroraLook = AuroraLooks.DEFAULT, content: @Composable () -> Unit) = AuroraTheme(look, content)
