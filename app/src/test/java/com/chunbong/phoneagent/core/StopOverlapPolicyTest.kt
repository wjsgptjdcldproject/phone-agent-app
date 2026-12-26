package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.overlay.StopPosition
import com.chunbong.phoneagent.overlay.StopSnapPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.10 V19-F2 — ON 세션의 우하단 STOP 플로팅 버튼이 앱 하단 탭바(「테마/설정」)를 덮지 않아야 한다.
 *
 * v0.1.9 실측(diag_03 · 1440×3120 · density 3.75 · navInset 180):
 *  · STOP  210×210 @(1170, 2670) → y 2670..2880
 *  · 탭바  y 2670..2895 (bottom 12dp · height 60dp) · 4번째 셀 x 1053.8..1365 (중심 1209 ∈ STOP)
 *  → 셀의 62.7% 가 STOP 창 안 → 「테마/설정」을 탭하려다 STOP(세션 종료)이 발동.
 * v0.1.10: STOP 이 떠 있는 상태에서는 탭바 bottom 여백에 72dp(STOP 56 + STOP 여백 16)를 더한다 → 탭바가 STOP 위로 올라간다.
 */
class StopOverlapPolicyTest {

    // diag_03 실측 기하 — SM_S928N(1440×3120 · density 3.75 · 내비 인셋 180px)
    private val density = 3.75f
    private val screenW = 1440f
    private val screenH = 3120f
    private val navInsetBottom = 180f
    private val statusBarInset = 120f
    private val stopSize = 56f * density
    private val margin = 16f * density

    private fun planner(screenH: Float = this.screenH, navBottom: Float = navInsetBottom) = StopSnapPlanner(
        screenW = screenW, screenH = screenH, navInsetBottom = navBottom, statusBarInset = statusBarInset,
        stopSize = stopSize, margin = margin,
    )

    private fun tabBarRect(state: AgentState, screenH: Float = this.screenH, navBottom: Float = navInsetBottom): RectX {
        val bottom = screenH - navBottom - StopOverlapPolicy.tabBarBottomPaddingDp(state) * density
        val top = bottom - 60f * density
        return RectX(16f * density, top, screenW - 16f * density, bottom)
    }

    @Test
    fun stopVisibleStatesAddBottomReserve_offAndStoppedDoNot() {
        for (s in listOf(AgentState.OFF, AgentState.STOPPED)) {
            assertFalse(StopOverlapPolicy.stopVisible(s))
            assertEquals(12, StopOverlapPolicy.tabBarBottomPaddingDp(s))
        }
        for (s in listOf(AgentState.ARMED, AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING, AgentState.CONFIRM)) {
            assertTrue("STOP 창이 떠 있는 상태: $s", StopOverlapPolicy.stopVisible(s))
            assertEquals(84, StopOverlapPolicy.tabBarBottomPaddingDp(s)) // 12 + 72
        }
        // 화면 꺼짐·잠금 대기에서는 STOP 창을 숨기고 앱 UI 도 보이지 않는다 → 기본 여백
        assertFalse(StopOverlapPolicy.stopVisible(AgentState.ARMED_SCREEN_OFF))
        assertFalse(StopOverlapPolicy.stopVisible(AgentState.PAUSED_LOCKED))
        assertEquals(12, StopOverlapPolicy.tabBarBottomPaddingDp(AgentState.ARMED_SCREEN_OFF))
        assertEquals(12, StopOverlapPolicy.tabBarBottomPaddingDp(AgentState.PAUSED_LOCKED))
    }

    @Test
    fun armedTabBarDoesNotOverlapStopButton_onMeasuredS24UltraGeometry() {
        val stop = planner().rectFor(StopPosition.BOTTOM_RIGHT)
        assertEquals(1170f, stop.left, 0.01f)
        assertEquals(2670f, stop.top, 0.01f)
        assertEquals(1380f, stop.right, 0.01f)
        assertEquals(2880f, stop.bottom, 0.01f)

        val bar = tabBarRect(AgentState.ARMED)
        assertEquals(2400f, bar.top, 0.01f)
        assertEquals(2625f, bar.bottom, 0.01f) // STOP top(2670) 보다 45px(=12dp) 위
        assertTrue("ON 세션 탭바가 STOP 버튼과 겹치면 안 된다", !bar.intersects(stop))
        // 탭바 실제 보이는 막대(내부 4dp 패딩 포함)도 STOP 위에 있다
        assertTrue(bar.bottom + 4f * density <= stop.top)
    }

    @Test
    fun v019TabBarGeometryDidOverlapStop_soThisTestGuardsTheRegression() {
        // v0.1.9 는 bottom 12dp 고정 → 탭바 y 2670..2895 가 STOP(2670..2880)과 같은 밴드
        val stop = planner().rectFor(StopPosition.BOTTOM_RIGHT)
        val oldBottom = screenH - navInsetBottom - 12f * density // 2895
        val oldTop = oldBottom - 60f * density // 2670
        val oldBar = RectX(16f * density, oldTop, screenW - 16f * density, oldBottom)
        assertEquals(2670f, oldBar.top, 0.01f)
        assertEquals(2895f, oldBar.bottom, 0.01f)
        assertTrue("v0.1.9 탭바는 STOP 과 겹쳤다", oldBar.intersects(stop))
        // 4번째 「테마/설정」 셀 중심(1209, 2794)이 STOP 창 안이었다
        val oldCellWidth = (oldBar.width - 8f * density - 3f * 4f * density) / 4f
        val cell4CenterX = oldBar.left + 4f * density + 3f * (oldCellWidth + 4f * density) + oldCellWidth / 2f
        val cellCenterY = (oldBar.top + oldBar.bottom) / 2f
        assertEquals(1209f, cell4CenterX, 1f)
        assertTrue(stop.intersectsCircle(cell4CenterX, cellCenterY, 1f))
    }

    @Test
    fun tabBarNeverOverlapsStopAcrossCommonScreenGeometries() {
        // 흔한 해상도·인셋 조합에서도 겹침 0 (density 2.75~3.75 · nav 0~60dp)
        val combos = listOf(
            Triple(1080f, 2400f, 2.75f),
            Triple(1080f, 2340f, 2.625f),
            Triple(1440f, 3120f, 3.75f),
            Triple(1440f, 3088f, 3.5f),
            Triple(720f, 1600f, 2f),
        )
        for ((w, h, d) in combos) {
            for (navDp in listOf(0, 24, 48, 60)) {
                val p = StopSnapPlanner(w, h, navDp * d, 24f * d, 56f * d, 16f * d)
                val stop = p.rectFor(StopPosition.BOTTOM_RIGHT)
                val bottom = h - navDp * d - StopOverlapPolicy.tabBarBottomPaddingDp(AgentState.ARMED) * d
                val bar = RectX(16f * d, bottom - 60f * d, w - 16f * d, bottom)
                assertFalse("overlap at ${w}x${h} d=$d nav=${navDp}dp", bar.intersects(stop))
            }
        }
    }

    @Test
    fun sourceMainActivityUsesStopOverlapPolicyForTabBarBottomPadding() {
        val src = File("src/main/java/com/chunbong/phoneagent/ui/MainActivity.kt").readText()
        assertTrue(src.contains("StopOverlapPolicy.tabBarBottomPaddingDp(state)"))
        assertTrue(src.contains("padding(bottom = tabBarBottomPadding)"))
        assertFalse("v0.1.9 고정 bottom 12.dp 가 남아 있으면 안 된다", src.contains("padding(bottom = 12.dp)"))
    }
}
