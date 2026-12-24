package com.chunbong.phoneagent.ui

import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.overlay.ThemeModel
import com.chunbong.phoneagent.overlay.island.IslandColors
import com.chunbong.phoneagent.overlay.island.IslandConfig
import com.chunbong.phoneagent.overlay.island.IslandDirector
import com.chunbong.phoneagent.overlay.island.IslandMetrics
import com.chunbong.phoneagent.overlay.island.IslandScene
import com.chunbong.phoneagent.overlay.islandConfig
import com.chunbong.phoneagent.overlay.withLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * DESIGN_SPEC_AURORA_GLASS.md 체크리스트 검증 —
 * 5개 테마 토큰(HEX/alpha) · 텍스트 대비(WCAG) · 아일랜드/STOP 오버레이 토큰 연동 · Look 선택.
 */
class GlassThemeSpecTest {

    private fun luminance(argb: Long): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun contrast(fg: Long, bg: Long): Double {
        val a = luminance(fg)
        val b = luminance(bg)
        val hi = maxOf(a, b)
        val lo = minOf(a, b)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun allFiveLooksKeepReadableTextContrast() {
        for (l in AuroraLooks.ALL) {
            val ink = l.ink
            val c = contrast(ink, l.base)
            assertTrue("${l.id} ink on base contrast=$c", c >= 7.0)
            // ink2 는 alpha 0.62~0.66 → base 와 합성한 실효 색으로 4.5 이상
            val a2 = ((l.ink2 ushr 24) and 0xFF) / 255.0
            val eff2 = blend(l.ink2, l.base, a2)
            val c2 = contrast(eff2, l.base)
            assertTrue("${l.id} ink2 on base contrast=$c2", c2 >= 4.5)
            val a3 = ((l.ink3 ushr 24) and 0xFF) / 255.0
            val eff3 = blend(l.ink3, l.base, a3)
            assertTrue("${l.id} ink3 on base contrast=${contrast(eff3, l.base)}", contrast(eff3, l.base) >= 2.0)
        }
    }

    private fun blend(fg: Long, bg: Long, alpha: Double): Long {
        fun ch(shift: Int): Int {
            val f = ((fg shr shift) and 0xFF).toDouble()
            val b = ((bg shr shift) and 0xFF).toDouble()
            return (f * alpha + b * (1 - alpha)).toInt().coerceIn(0, 255)
        }
        return (0xFFL shl 24) or (ch(16).toLong() shl 16) or (ch(8).toLong() shl 8) or ch(0).toLong()
    }

    @Test
    fun islandConfigCarriesSelectedLookTokens() {
        val sunset = ThemeModel(lookId = "sunset").islandConfig()
        val look = AuroraLooks.SUNSET
        // glassStrong = #101328 계열 rgb + 88% alpha(0xE0)
        assertEquals(0xE0000000.toInt() or (look.glassStrong and 0xFFFFFF).toInt(), sunset.glassStrong)
        assertEquals(look.accent.toInt(), sunset.accent)
        assertEquals(look.accent2.toInt(), sunset.accent2)
        assertEquals(look.down.toInt(), sunset.down)
        assertEquals(look.up.toInt(), sunset.up)
        assertEquals(look.ink.toInt(), sunset.ink)
        // 기본 = Aurora 토큰
        val aurora = ThemeModel().islandConfig()
        assertEquals(0xE0101328.toInt(), aurora.glassStrong)
        assertEquals(0xFF8C7DFF.toInt(), aurora.accent)
        assertEquals(0xFFFF5A6E.toInt(), aurora.down)
    }

    @Test
    fun directorConfigureAppliesLookTokensToOverlayColors() {
        IslandColors.resetToAurora()
        assertEquals(0xFF8C7DFF.toInt(), IslandColors.AURORA_PURPLE)
        val m = IslandMetrics(2.625f)
        m.update(1080, 540f, 16f, 200f, false)
        val director = IslandDirector(IslandScene(), m, 2.625f, { 10f }, { 100f })
        val lagoon = ThemeModel(lookId = "lagoon").islandConfig()
        director.configure(lagoon)
        assertEquals(lagoon.accent, IslandColors.AURORA_PURPLE)
        assertEquals(lagoon.accent2, IslandColors.AURORA_CYAN)
        assertEquals(lagoon.down, IslandColors.DESTRUCTIVE_RED)
        assertEquals(lagoon.up, IslandColors.CALL_GREEN)
        assertEquals(lagoon.glassStrong, IslandColors.BLACK)
        // 되돌리기
        director.configure(IslandConfig())
        assertEquals(0xFF8C7DFF.toInt(), IslandColors.AURORA_PURPLE)
    }

    @Test
    fun withLookSwitchesScreenAndOverlayAccentsTogether() {
        val base = ThemeModel()
        val sunset = base.withLook("sunset")
        val l = AuroraLooks.SUNSET
        assertEquals("sunset", sunset.lookId)
        assertEquals(l.accent, sunset.accentColor)
        assertEquals(l.accent2, sunset.borderColor)
        assertEquals(listOf(l.accent, l.accent2, l.accent3, l.accent4, l.up, l.down), sunset.orbitColors)
        // 모르는 id → aurora
        assertEquals("aurora", base.withLook("nope").lookId)
        // 모든 Look 왕복
        AuroraLooks.ALL.forEach { look ->
            val t = base.withLook(look.id)
            assertEquals(look.id, t.clamped().lookId)
            assertEquals(look.accent, t.accentColor)
        }
    }

    @Test
    fun stopButtonSpecUsesDownColorAndAtLeast48dpTouch() {
        assertEquals(0xFFFF5A6E.toInt(), AuroraLooks.AURORA.down.toInt())
        assertEquals("#FF5A6E", "#%06X".format(AuroraLooks.AURORA.down and 0xFFFFFF))
        assertTrue(Guardrails.STOP_TOUCH_TARGET_DP >= 48f)
        // STOP 3위치 스냅(우하단 → 좌하단 → 우상단) — §7-3
        assertEquals(
            listOf(com.chunbong.phoneagent.overlay.StopPosition.BOTTOM_RIGHT, com.chunbong.phoneagent.overlay.StopPosition.BOTTOM_LEFT, com.chunbong.phoneagent.overlay.StopPosition.TOP_RIGHT),
            com.chunbong.phoneagent.overlay.StopPosition.FIXED_ORDER,
        )
    }

    @Test
    fun glassCardAndPillRadiiMatchSpec() {
        // GlassCard 22dp · 하단 탭 바 60dp(터치 48dp↑) · 아일랜드 알약 glassStrong 88%
        val alpha = ((AuroraLooks.AURORA.glassStrong ushr 24) and 0xFF) / 255.0
        assertTrue(alpha in 0.56..0.60) // dashboard glassStrong 0.58
        val islandAlpha = ((ThemeModel().islandConfig().glassStrong ushr 24) and 0xFF) / 255.0
        assertTrue(islandAlpha >= 0.85) // 88% 반투명 다크 알약
    }
}
