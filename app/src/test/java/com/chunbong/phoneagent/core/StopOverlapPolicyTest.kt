package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.overlay.island.IslandGeometry
import com.chunbong.phoneagent.overlay.island.IslandMetrics
import com.chunbong.phoneagent.overlay.island.IslandPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.11 — STOP 이 우측 상단 엣지 숨김형 핸들(접힘 18×56dp ↔ 펼침 82×56dp)로 이동한 뒤의
 * 하단 탭바 복원(예약 84dp → 0dp · 기본 12dp)과 아일랜드(TOP_RIGHT) 비충돌 기하를 고정한다.
 *
 * v0.1.10 V19-F2: 우하단 STOP(210×210 @1170,2670)이 「테마/설정」 탭(중심 1209, 2794)을 62.7% 가려
 *  ON 세션에서 탭바 아래 여유를 84dp 로 올렸다.
 * v0.1.11: STOP 이 화면 위쪽으로 가서 하단 탭바와 겹치지 않으므로 탭바는 모든 상태에서 12dp 로 돌아온다.
 */
class StopOverlapPolicyTest {

    // diag_03 실측 기하 — SM_S928N(1440×3120 · density 3.75 · 내비 인셋 180px · 상태바 120px)
    private val density = 3.75f
    private val screenW = 1440f
    private val screenH = 3120f
    private val navInsetBottom = 180f
    private val statusBarInset = 120f
    private val s24u = StopEdgeGeometry(screenW, screenH, statusBarInset, density)

    private fun tabBarRect(
        state: AgentState,
        w: Float = screenW,
        h: Float = screenH,
        d: Float = density,
        navBottomPx: Float = navInsetBottom,
    ): RectX {
        val bottom = h - navBottomPx - StopOverlapPolicy.tabBarBottomPaddingDp(state) * d
        val top = bottom - 60f * d
        return RectX(16f * d, top, w - 16f * d, bottom)
    }

    // ------------------------------------------------------------ 탭바 복원

    @Test
    fun tabBarRestored_noBottomReserveInAnyState() {
        val all = AgentState.entries
        for (s in all) {
            assertEquals("STOP 하단 예약은 모든 상태 0dp: $s", 0, StopOverlapPolicy.tabBarStopReserveDp(s))
            assertEquals("탭바 아래 여백은 모든 상태 기본 12dp: $s", 12, StopOverlapPolicy.tabBarBottomPaddingDp(s))
            assertTrue("84dp 예약이 남아 있으면 안 된다", StopOverlapPolicy.tabBarBottomPaddingDp(s) != 84)
        }
        // STOP 창이 떠 있는 상태 판정 자체는 그대로(우측 상단 핸들 표시 상태)
        for (s in listOf(AgentState.ARMED, AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING, AgentState.CONFIRM)) {
            assertTrue("STOP 핸들이 떠 있는 상태: $s", StopOverlapPolicy.stopVisible(s))
        }
        for (s in listOf(AgentState.OFF, AgentState.STOPPED, AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED)) {
            assertFalse("STOP 핸들이 숨는 상태: $s", StopOverlapPolicy.stopVisible(s))
        }
    }

    @Test
    fun s24Ultra_stopHandleIsAtTopRightEdgeBelowIsland_andTabBarNoLongerTouchesIt() {
        val docked = StopRevealPolicy.dockedRect(s24u)
        // 오른쪽 엣지 고정 · 18dp × 56dp
        assertEquals(1440f, docked.right, 0.01f)
        assertEquals(1440f - 18f * density, docked.left, 0.01f) // 1372.5
        assertEquals(56f * density, docked.height, 0.01f) // 210
        // 아일랜드(TOP_RIGHT) 최대 아래 끝(중심 + 65.75dp = 310.16px) 아래 12dp(45px)
        val islandBottom = 0.53f * statusBarInset + 65.75f * density
        assertEquals(310.16f, islandBottom, 0.05f)
        assertEquals(355.16f, docked.top, 0.1f)
        assertTrue("핸들은 아일랜드 아래 12dp 이상", docked.top >= islandBottom + 12f * density - 0.01f)
        assertTrue("핸들은 상태바(120px) 아래", docked.top > statusBarInset + 32f * density)

        // 펼친 STOP 캡슐 — 오른쪽 엣지는 그대로, 왼쪽으로 82dp
        val expanded = StopRevealPolicy.expandedRect(s24u)
        assertEquals(1440f, expanded.right, 0.01f)
        assertEquals(1440f - 82f * density, expanded.left, 0.01f) // 1132.5
        assertEquals(docked.top, expanded.top, 0.01f)
        assertEquals(docked.height, expanded.height, 0.01f)

        // 탭바(v0.1.10: y 2670..2895 · bottom 84dp) 는 v0.1.11 에서 y 2670..2895 → bottom 12dp 로 복원
        val bar = tabBarRect(AgentState.ARMED)
        assertEquals(2670f, bar.top, 0.01f)
        assertEquals(2895f, bar.bottom, 0.01f) // 화면 3120 − 내비 180 − 12dp(45)
        assertFalse("ON 세션 탭바가 접힌 핸들과 겹치면 안 된다", bar.intersects(docked))
        assertFalse("ON 세션 탭바가 펼친 STOP 과 겹치면 안 된다", bar.intersects(expanded))
        assertTrue(bar.top > expanded.bottom)
    }

    @Test
    fun islandMetrics_s24Ultra_topRightPillAndBubbleStayAboveStopHandle() {
        val m = IslandMetrics(density)
        m.update(screenW.toInt(), 720f, IslandGeometry.centerY(statusBarInset, density), 53.04f, false)
        m.applyPlacement(IslandPlacement.TOP_RIGHT)
        fun islandBottom(): Float =
            m.pillCenterY() + m.pillH / 2f + maxOf(m.windowMargin, m.bubbleGap + 2f * m.bubbleR + 8f * density)

        val docked = StopRevealPolicy.dockedRect(s24u)
        assertTrue("100% 알약·결과 버블 아래에 핸들", docked.top >= islandBottom() + 12f * density - 0.01f)

        m.applySize(115, 0) // 디자인 탭 최대 알약 높이 115%
        assertTrue("115% 알약·결과 버블 아래에도 핸들", docked.top >= islandBottom() + 12f * density - 0.01f)
        // 펼친 STOP 도 같은 y 라 아일랜드와 겹치지 않는다
        assertTrue(StopRevealPolicy.expandedRect(s24u).top >= islandBottom() + 12f * density - 0.01f)
    }

    @Test
    fun tabBarNeverOverlapsStopEdgeAcrossCommonScreenGeometries() {
        val combos = listOf(
            Triple(1080f, 2400f, 2.75f),
            Triple(1080f, 2340f, 2.625f),
            Triple(1440f, 3120f, 3.75f),
            Triple(1440f, 3088f, 3.5f),
            Triple(720f, 1600f, 2f),
        )
        for ((w, h, d) in combos) {
            for (navDp in listOf(0, 24, 48, 60)) {
                for (sbDp in listOf(24, 28, 32, 36)) {
                    val g = StopEdgeGeometry(w, h, sbDp * d, d)
                    val docked = StopRevealPolicy.dockedRect(g)
                    val expanded = StopRevealPolicy.expandedRect(g)
                    assertEquals(w, docked.right, 0.01f)
                    assertEquals(18f * d, docked.width, 0.01f)
                    assertEquals(82f * d, expanded.width, 0.01f)
                    assertEquals(56f * d, docked.height, 0.01f)
                    assertTrue("핸들 top 이 화면 안: ${w}x${h}", docked.top >= 0f && docked.bottom <= h)
                    val bar = tabBarRect(AgentState.ARMED, w, h, d, navDp * d)
                    assertFalse("docked overlap at ${w}x${h} d=$d nav=${navDp}dp sb=${sbDp}dp", bar.intersects(docked))
                    assertFalse("expanded overlap at ${w}x${h} d=$d nav=${navDp}dp sb=${sbDp}dp", bar.intersects(expanded))
                }
            }
        }
    }

    @Test
    fun v0110BottomReserveWasRemoved_soThisTestGuardsTheRegression() {
        // v0.1.10: ON 세션 탭바 bottom 84dp → y 2400..2625 (STOP 위로 올라감)
        val v0110Bottom = screenH - navInsetBottom - 84f * density
        assertEquals(2625f, v0110Bottom, 0.01f)
        // v0.1.11: 12dp 로 복원 → y 2670..2895 (원래 자리)
        assertEquals(2895f, screenH - navInsetBottom - StopOverlapPolicy.tabBarBottomPaddingDp(AgentState.ARMED) * density, 0.01f)
        val policySrc = File("src/main/java/com/chunbong/phoneagent/core/StopOverlapPolicy.kt").readText()
        assertFalse("v0.1.10 84dp 예약 계산이 남아 있으면 안 된다", policySrc.contains("STOP_RESERVE_DP + TAB_BAR_GAP_DP"))
        assertTrue(policySrc.contains("TAB_BAR_STOP_RESERVE_DP = 0"))
    }

    @Test
    fun sourceMainActivityUsesStopOverlapPolicyForTabBarBottomPadding() {
        val src = File("src/main/java/com/chunbong/phoneagent/ui/MainActivity.kt").readText()
        assertTrue(src.contains("StopOverlapPolicy.tabBarBottomPaddingDp(state)"))
        assertTrue(src.contains("padding(bottom = tabBarBottomPadding)"))
        assertFalse("v0.1.9 고정 bottom 12.dp 가 남아 있으면 안 된다", src.contains("padding(bottom = 12.dp)"))
        assertFalse("v0.1.10 예약 계산이 MainActivity 에 남아 있으면 안 된다", src.contains("STOP_RESERVE_DP") || src.contains("TAB_BAR_GAP_DP"))
    }
}
