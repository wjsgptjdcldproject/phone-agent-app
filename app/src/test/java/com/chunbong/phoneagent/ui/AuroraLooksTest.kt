package com.chunbong.phoneagent.ui

import com.chunbong.phoneagent.overlay.ThemeModel
import com.chunbong.phoneagent.overlay.ThemePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aurora Glass 토큰이 `work/glass-stats-dashboard/app/src/glass-admin-web/looks.ts` 와 같은지 고정한다.
 * (2026-12-24 혜성 님 지시 — 에이전트 앱 디자인을 대시보드와 똑같이)
 */
class AuroraLooksTest {

    @Test
    fun fiveLooksInDashboardOrder() {
        assertEquals(listOf("aurora", "daylight", "sunset", "lagoon", "graphite"), AuroraLooks.ALL.map { it.id })
        assertEquals(listOf("오로라", "데이라이트", "선셋", "라군", "그래파이트"), AuroraLooks.ALL.map { it.ko })
        assertEquals(listOf("Aurora", "Daylight", "Sunset", "Lagoon", "Graphite"), AuroraLooks.ALL.map { it.label })
        assertEquals(listOf(true, false, true, false, true), AuroraLooks.ALL.map { it.dark })
        assertEquals(AuroraLooks.AURORA, AuroraLooks.DEFAULT)
        assertEquals(AuroraLooks.AURORA, AuroraLooks.byId("nope"))
        assertEquals(AuroraLooks.AURORA, AuroraLooks.byId(null))
    }

    @Test
    fun auroraTokensMatchLooksTs() {
        val a = AuroraLooks.AURORA
        assertEquals(0xFF070A18, a.base)
        assertEquals(0xFF5B4BFF, a.light1)
        assertEquals(0xFF13B8D6, a.light2)
        assertEquals(0xFFD9468F, a.light3)
        // rgba(22,26,52,0.42) · rgba(16,19,40,0.58)
        assertEquals(0x6B161A34, a.glass)
        assertEquals(0x94101328, a.glassStrong)
        assertEquals(0x1FFFFFFF, a.rim)   // rgba(255,255,255,0.12)
        assertEquals(0x38FFFFFF, a.edge)  // rgba(255,255,255,0.22)
        assertEquals(0xFFF4F5FF, a.ink)
        assertEquals(0xFF8C7DFF, a.accent)
        assertEquals(0xFF3DD6F0, a.accent2)
        assertEquals(0xFFFF6FB1, a.accent3)
        assertEquals(0xFFFFC25C, a.accent4)
        assertEquals(0xFF34D399, a.up)
        assertEquals(0xFFFF5A6E, a.down)
    }

    @Test
    fun daylightSunsetLagoonGraphiteTokensMatchLooksTs() {
        val d = AuroraLooks.DAYLIGHT
        assertEquals(0xFFE9EEF9, d.base)
        assertEquals(0x85FFFFFF, d.glass) // rgba(255,255,255,0.52)
        assertEquals(0xFF0D1226, d.ink)
        assertEquals(0xFF4F46E5, d.accent)
        val s = AuroraLooks.SUNSET
        assertEquals(0xFF130A0F, s.base)
        assertEquals(0x6B2C141E, s.glass)
        assertEquals(0xFFFF8A4C, s.accent)
        val l = AuroraLooks.LAGOON
        assertEquals(0xFFE4F2F1, l.base)
        assertEquals(0xFF0E8F82, l.accent)
        val g = AuroraLooks.GRAPHITE
        assertEquals(0xFF0A0B0D, g.base)
        assertEquals(0xFF0A84FF, g.accent)
    }

    @Test
    fun lookChipSwatchesUseEachThemesOwnBaseLightsAndAccent() {
        // 테마 탭 원형 칩 5개 — 각 테마 자신의 base + lights(1~3) + accent 순서여야 한다.
        AuroraLooks.ALL.forEach { l ->
            assertEquals(listOf(l.base, l.light1, l.light2, l.light3, l.accent), l.chipSwatchColors())
        }
        val swatches = AuroraLooks.ALL.map { it.chipSwatchColors() }
        // 칩 5개가 같은 그라데이션을 돌려쓰지 않는다(서로 구분).
        assertEquals(5, swatches.toSet().size)
        assertEquals(5, swatches.map { it.first() }.toSet().size) // base
        assertEquals(5, swatches.map { it.last() }.toSet().size)  // accent
    }

    @Test
    fun themeLookIdDefaultsToAuroraAndClampsUnknown() {
        assertEquals("aurora", ThemePresets.DEFAULT_LOOK_ID)
        assertEquals(setOf("aurora", "daylight", "sunset", "lagoon", "graphite"), ThemePresets.LOOK_IDS)
        assertEquals("aurora", ThemeModel().lookId)
        assertEquals("aurora", ThemeModel(lookId = "bogus").clamped().lookId)
        assertEquals("sunset", ThemeModel(lookId = "sunset").clamped().lookId)
        // 기본 테마 강조색 = Aurora 퍼플 · 빛 테두리 시안
        assertEquals(0xFF8C7DFF, ThemePresets.PICKLE_FRIENDS.accentColor)
        assertEquals(0xFF3DD6F0, ThemePresets.PICKLE_FRIENDS.borderColor)
        // 직렬화 왕복에도 lookId 유지
        val back = com.chunbong.phoneagent.overlay.ThemeCodec.decode(
            com.chunbong.phoneagent.overlay.ThemeCodec.encode(ThemePresets.PICKLE_FRIENDS.copy(lookId = "lagoon"))
        ).getOrThrow()
        assertEquals("lagoon", back.lookId)
        assertTrue(AuroraLooks.ALL.all { it.id in ThemePresets.LOOK_IDS })
    }
}
