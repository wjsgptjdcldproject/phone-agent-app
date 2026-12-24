package com.chunbong.phoneagent.overlay

import com.chunbong.phoneagent.overlay.island.AgentMember
import com.chunbong.phoneagent.overlay.island.IslandPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ThemeModel · 프리셋 · 클램프 · 코덱 · STOP 스냅 플래너 검증. */
class ThemeModelTest {

    @Test
    fun fourPresetsExistAndPickleFriendsUsesCeramicAndOrbitSix() {
        assertEquals(4, ThemePresets.ALL.size)
        assertEquals(listOf("pickle_friends", "chunbong_green", "minimal_white", "neon"), ThemePresets.ALL.map { it.presetId })
        val pickle = ThemePresets.byId("pickle_friends")
        assertEquals(0xFFF7F8FA, ThemePresets.CERAMIC_BG)
        assertEquals(0xFFC8CCD4, ThemePresets.RING_SILVER)
        assertEquals(listOf(0xFF34C759, 0xFF1F2937, 0xFFF2F2F4, 0xFF2563EB, 0xFFE5533D, 0xFFF2B705), pickle.orbitColors)
        assertEquals(6, pickle.orbitColors.size)
        assertEquals("avatar:CHUNBONG", pickle.cursorStyle)
        assertEquals(ThemePresets.PICKLE_FRIENDS, ThemePresets.byId("unknown"))
    }

    @Test
    fun sevenOfficialAvatarsEightMembersWithColorRings() {
        assertEquals(7, AgentMember.entries.size)
        assertEquals(7, AgentMember.entries.map { it.avatarResName }.distinct().size)
        assertEquals(7, AgentMember.entries.map { it.ringColor }.distinct().size)
        assertEquals(AgentMember.AVATAR_COUNT, 7)
        assertEquals(AgentMember.MEMBER_COUNT, 8)
        assertEquals(0xFF4ADE80, AgentMember.CHUNBONG.ringColor)
        assertEquals(0xFF22C55E, AgentMember.CHUNBONG.baseColor)
        assertEquals(0xFFFACC15, AgentMember.CHUNSAM.ringColor)
        assertEquals(0xFF3B82F6, AgentMember.MUSE.ringColor)
        assertEquals(0xFFD97757, AgentMember.CLAUDE.baseColor)
        assertEquals(0xFF2F2F2F, AgentMember.CODEX.ringColor)
        assertEquals(0xFFCBD5E1, AgentMember.GEMINI.ringColor)
        assertEquals(0xFF16181D, AgentMember.GROK.baseColor)
        for (m in AgentMember.entries) {
            assertTrue(m.avatarResName.startsWith("avatar_"))
            assertTrue(ThemePresets.CURSOR_STYLES.contains("avatar:${m.name}"))
        }
        assertEquals("춘봉", AgentMember.DEFAULT.displayName)
        assertEquals("폰-에이전트", com.chunbong.phoneagent.overlay.island.IslandCardData.HEADER_SUFFIX)
    }

    @Test
    fun clampEnforcesDesignTabRanges() {
        val wild = ThemeModel(
            cursorSizeDp = 999, rippleRings = 9, rippleSpeedMs = 5000, borderWidthDp = 40,
            rippleStyle = "bogus", cursorStyle = "nope", bannerPosition = "middle",
            island = IslandDesign(heightPercent = 500, maxWidthDp = 999, resultHoldMs = 9000, cardAutoExpandMs = 10, motionSpeedPercent = 999),
        ).clamped()
        assertEquals(120, wild.cursorSizeDp)
        assertEquals(3, wild.rippleRings)
        assertEquals(600, wild.rippleSpeedMs)
        assertEquals(8, wild.borderWidthDp)
        assertEquals("pulse", wild.rippleStyle)
        assertEquals("avatar:CHUNBONG", wild.cursorStyle)
        assertEquals("bottom", wild.bannerPosition)
        assertEquals(115, wild.island.heightPercent)
        assertEquals(232, wild.island.maxWidthDp)
        assertEquals(2500, wild.island.resultHoldMs)
        assertEquals(800, wild.island.cardAutoExpandMs)
        assertEquals(200, wild.island.motionSpeedPercent)
        val low = IslandDesign(heightPercent = 1, maxWidthDp = 0, resultHoldMs = 1, cardAutoExpandMs = 1, motionSpeedPercent = 1).let { ThemeModel(island = it).clamped() }
        assertEquals(85, low.island.heightPercent)
        assertEquals(0, low.island.maxWidthDp)
        assertEquals(800, low.island.resultHoldMs)
        assertEquals(50, low.island.motionSpeedPercent)
    }

    @Test
    fun islandDesignConvertsToDirectorConfig() {
        val design = IslandDesign(heightPercent = 110, resultHoldMs = 1800, cardAutoExpandMs = 1200, motionSpeedPercent = 150, placement = "HANGING", templates = mapOf("tap" to "{앱} 누르는 중…"))
        val cfg = design.toConfig()
        assertEquals(110, cfg.heightPercent)
        assertEquals(1800, cfg.resultHoldMs)
        assertEquals(1200, cfg.cardAutoExpandMs)
        assertEquals(150, cfg.motionSpeedPercent)
        assertEquals(IslandPlacement.HANGING, cfg.placement)
        assertEquals("{앱} 누르는 중…", cfg.templates["tap"])
        val codec = ThemeCodec.encode(ThemePresets.PICKLE_FRIENDS.copy(island = design))
        val back = ThemeCodec.decode(codec).getOrThrow()
        assertEquals(design, back.island)
        assertTrue(ThemeCodec.decode("not json").isFailure)
    }

    @Test
    fun stopSnapPlannerBaseGeometryAndCircleOverlap() {
        val planner = StopSnapPlanner(1080f, 2400f, 60f, 80f, 168f, 40f)
        val br = planner.rectFor(StopPosition.BOTTOM_RIGHT)
        assertEquals(168f, br.width, 0.01f)
        assertEquals(168f, br.height, 0.01f)
        assertTrue(planner.circleOverlaps(StopPosition.BOTTOM_RIGHT, 956f, 2216f, 24f, 8f))
        assertFalse(planner.circleOverlaps(StopPosition.BOTTOM_RIGHT, 540f, 1200f, 24f, 8f))
        assertEquals(StopPosition.BOTTOM_LEFT, planner.nextFree(StopPosition.BOTTOM_RIGHT, 956f, 2216f, 68f, 8f))
        // 3곳 다 겹치면 null
        assertEquals(null, planner.nextFree(StopPosition.BOTTOM_RIGHT, 540f, 1200f, 2200f, 8f))
        // 우상단이 막히면 순환해서 우하단
        assertEquals(StopPosition.BOTTOM_RIGHT, planner.nextFree(StopPosition.TOP_RIGHT, 956f, 204f, 68f, 8f))
    }
}
