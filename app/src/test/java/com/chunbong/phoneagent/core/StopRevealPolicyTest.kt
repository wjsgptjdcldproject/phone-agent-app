package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.11 — 우측 상단 엣지 숨김형 STOP 오버레이: 접힘/펼침 상태 머신 · 4초 자동 접힘 · 기하 · 터치 판정.
 */
class StopRevealPolicyTest {

    private val density = 3.75f
    private val s24u = StopEdgeGeometry(screenW = 1440f, screenH = 3120f, statusBarInset = 120f, density = density)

    // ------------------------------------------------------------ 상태 머신

    @Test
    fun dockedByDefault_andTapOrSwipeLeftExpands() {
        val tapSm = StopRevealStateMachine()
        assertEquals(StopRevealState.DOCKED, tapSm.state)
        assertFalse(tapSm.isExpanded)
        assertEquals(StopRevealState.EXPANDED, tapSm.dispatch(StopRevealEvent.HANDLE_TAP, 1_000L))
        assertTrue(tapSm.isExpanded)

        val swipeSm = StopRevealStateMachine()
        assertEquals(StopRevealState.EXPANDED, swipeSm.dispatch(StopRevealEvent.HANDLE_SWIPE_LEFT, 1_000L))
        // 이미 펼친 상태에서 좌측 스와이프는 펼침 유지
        assertEquals(StopRevealState.EXPANDED, swipeSm.dispatch(StopRevealEvent.HANDLE_SWIPE_LEFT, 1_200L))
    }

    @Test
    fun stopTapCollapseTapAndOutsideTouchAllReturnToDocked() {
        for (event in listOf(StopRevealEvent.STOP_TAP, StopRevealEvent.COLLAPSE_TAP, StopRevealEvent.OUTSIDE_TOUCH)) {
            val sm = StopRevealStateMachine()
            sm.dispatch(StopRevealEvent.HANDLE_TAP, 1_000L)
            assertEquals(StopRevealState.DOCKED, sm.dispatch(event, 1_500L))
            assertFalse(sm.isExpanded)
        }
        // 접힌 상태에서의 바깥 터치·접기 탭은 접힘 유지(STOP 발동 아님)
        val dockedSm = StopRevealStateMachine()
        assertEquals(StopRevealState.DOCKED, dockedSm.dispatch(StopRevealEvent.OUTSIDE_TOUCH, 1_000L))
        assertEquals(StopRevealState.DOCKED, dockedSm.dispatch(StopRevealEvent.COLLAPSE_TAP, 1_100L))
        // 접힌 핸들의 탭 토글: EXPANDED → DOCKED
        dockedSm.dispatch(StopRevealEvent.HANDLE_TAP, 2_000L)
        assertEquals(StopRevealState.DOCKED, dockedSm.dispatch(StopRevealEvent.HANDLE_TAP, 2_100L))
    }

    @Test
    fun autoCollapseAfterFourSecondsOfInactivity() {
        assertEquals(4_000L, StopRevealPolicy.AUTO_COLLAPSE_MS)
        val sm = StopRevealStateMachine()
        sm.dispatch(StopRevealEvent.HANDLE_TAP, 10_000L)
        // 4초 직전까지는 펼침 유지
        assertEquals(StopRevealState.EXPANDED, sm.onTick(13_999L))
        assertTrue(sm.isExpanded)
        // 정확히 4초에 자동 접힘
        assertEquals(StopRevealState.DOCKED, sm.onTick(14_000L))
        assertFalse(sm.isExpanded)
        // 이미 접힌 뒤에는 아무리 지나도 그대로
        assertEquals(StopRevealState.DOCKED, sm.onTick(99_999L))
    }

    @Test
    fun touchActivityResetsAutoCollapseClock() {
        val sm = StopRevealStateMachine()
        sm.dispatch(StopRevealEvent.HANDLE_TAP, 10_000L)
        sm.onTouchActivity(12_000L) // 만지는 동안 시계 재시작
        assertEquals(StopRevealState.EXPANDED, sm.onTick(15_999L))
        assertEquals(StopRevealState.DOCKED, sm.onTick(16_000L))
        // 접힌 상태의 onTouchActivity 는 아무것도 하지 않는다
        sm.onTouchActivity(50_000L)
        assertEquals(StopRevealState.DOCKED, sm.onTick(100_000L))
    }

    @Test
    fun dockedStateNeverAutoCollapsesEvenWithHugeIdle() {
        val sm = StopRevealStateMachine()
        assertEquals(StopRevealState.DOCKED, sm.onTick(Long.MAX_VALUE / 2))
        assertFalse(StopRevealPolicy.shouldAutoCollapse(StopRevealState.DOCKED, 1_000_000L))
        assertTrue(StopRevealPolicy.shouldAutoCollapse(StopRevealState.EXPANDED, 4_000L))
        assertFalse(StopRevealPolicy.shouldAutoCollapse(StopRevealState.EXPANDED, 3_999L))
    }

    @Test
    fun resetReturnsToDockedAndClearsTimer() {
        val sm = StopRevealStateMachine()
        sm.dispatch(StopRevealEvent.HANDLE_TAP, 1_000L)
        sm.reset()
        assertEquals(StopRevealState.DOCKED, sm.state)
        sm.dispatch(StopRevealEvent.HANDLE_TAP, 5_000L)
        // reset 뒤 새 펼침 시각이 기준(이전 시각이 아님)
        assertEquals(StopRevealState.EXPANDED, sm.onTick(8_999L))
        assertEquals(StopRevealState.DOCKED, sm.onTick(9_000L))
    }

    // ------------------------------------------------------------ 기하

    @Test
    fun handleDimensionsMatchBrief_andExpandedWidthIsStopPlusGapPlusHandle() {
        assertTrue("핸들 폭 16~20dp", StopRevealPolicy.HANDLE_WIDTH_DP in 16f..20f)
        assertTrue("핸들 높이 52~60dp", StopRevealPolicy.HANDLE_HEIGHT_DP in 52f..60f)
        assertEquals(56f, StopRevealPolicy.STOP_SIZE_DP, 0f)
        assertEquals(82f, StopRevealPolicy.EXPANDED_WIDTH_DP, 0f)
        assertEquals(
            StopRevealPolicy.STOP_SIZE_DP + StopRevealPolicy.STOP_GAP_DP + StopRevealPolicy.HANDLE_WIDTH_DP,
            StopRevealPolicy.EXPANDED_WIDTH_DP,
            0f,
        )
    }

    @Test
    fun s24Ultra_dockedHandleAtRightEdge_belowStatusBarAndIsland() {
        val top = StopRevealPolicy.dockedTopPx(s24u)
        // 0.53×120(63.6) + (65.75 + 12)×3.75(291.5625) = 355.16px
        assertEquals(355.16f, top, 0.1f)
        // 상태바(120px) + 32dp(120px) 아래 — 상태바 아이콘 영역과 겹치지 않는다
        assertTrue(top > 120f + 32f * density)
        // 아일랜드 최대 아래 끝(310.16px) + 12dp(45px)
        assertTrue(top >= 0.53f * 120f + 65.75f * density + 12f * density - 0.01f)
        // 화면 위쪽 절반 안 — 본문 가운데·하단을 가리지 않는다
        assertTrue(top + 56f * density < 3120f / 2f)

        val docked = StopRevealPolicy.dockedRect(s24u)
        assertEquals(1440f - 18f * density, docked.left, 0.01f)
        assertEquals(1440f, docked.right, 0.01f)
        assertEquals(top, docked.top, 0.01f)
        assertEquals(top + 56f * density, docked.bottom, 0.01f)

        val expanded = StopRevealPolicy.expandedRect(s24u)
        assertEquals(1440f - 82f * density, expanded.left, 0.01f)
        assertEquals(1440f, expanded.right, 0.01f)
        assertEquals(docked.top, expanded.top, 0.01f)
        assertEquals(docked.height, expanded.height, 0.01f)
        // 펼침은 접힘보다 왼쪽으로만 자란다(오른쪽 엣지 고정)
        assertTrue(expanded.left < docked.left)
        assertEquals(StopRevealPolicy.rectFor(StopRevealState.DOCKED, s24u), docked)
        assertEquals(StopRevealPolicy.rectFor(StopRevealState.EXPANDED, s24u), expanded)
    }

    @Test
    fun dockedTopScalesWithStatusBarAndClampsToSmallScreens() {
        val smallBar = StopRevealPolicy.dockedTopPx(StopEdgeGeometry(1080f, 2400f, 24f * 2.75f, 2.75f))
        val bigBar = StopRevealPolicy.dockedTopPx(StopEdgeGeometry(1080f, 2400f, 36f * 2.75f, 2.75f))
        assertTrue(bigBar > smallBar)
        // 아주 작은 화면: 하단 8dp 위로는 넘지 않는다
        val tiny = StopRevealPolicy.dockedTopPx(StopEdgeGeometry(320f, 120f, 24f, 1f))
        assertEquals(120f - (56f + 8f), tiny, 0.01f)
    }

    @Test
    fun expandedWidthIsScreenEdgeAnchoredAtEveryAnimationStep() {
        val dockedW = 18f * density
        val expandedW = 82f * density
        assertEquals(0f, StopRevealPolicy.fractionForWidth(dockedW, density), 0.001f)
        assertEquals(1f, StopRevealPolicy.fractionForWidth(expandedW, density), 0.001f)
        assertEquals(0.5f, StopRevealPolicy.fractionForWidth((dockedW + expandedW) / 2f, density), 0.001f)
        // 범위 밖은 0..1 로 클램프
        assertEquals(0f, StopRevealPolicy.fractionForWidth(1f, density), 0f)
        assertEquals(1f, StopRevealPolicy.fractionForWidth(9999f, density), 0f)
        // 진행도 → 폭 왕복
        for (f in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val w = StopRevealPolicy.widthForFraction(f, density)
            assertEquals(f, StopRevealPolicy.fractionForWidth(w, density), 0.001f)
        }
    }

    // ------------------------------------------------------------ 터치 판정

    @Test
    fun hitTestExpanded_stopCircleLeftAndCollapseStripRight() {
        val d = density
        val width = 82f * d
        // STOP 원 영역(왼쪽 64dp) — 30dp 중심 포함
        assertEquals(StopHitArea.STOP, StopRevealPolicy.hitTestExpanded(10f * d, width, d))
        assertEquals(StopHitArea.STOP, StopRevealPolicy.hitTestExpanded(30f * d, width, d))
        assertEquals(StopHitArea.STOP, StopRevealPolicy.hitTestExpanded(63.9f * d, width, d))
        // 접기 띠(오른쪽 18dp) — 경계와 끝 포함
        assertEquals(StopHitArea.COLLAPSE, StopRevealPolicy.hitTestExpanded(64f * d, width, d))
        assertEquals(StopHitArea.COLLAPSE, StopRevealPolicy.hitTestExpanded(72f * d, width, d))
        assertEquals(StopHitArea.COLLAPSE, StopRevealPolicy.hitTestExpanded(81.9f * d, width, d))
        // 접힌 창(18dp)에서는 경계가 0 → 항상 접기 띠(접힘 상태에선 이 판정을 쓰지 않지만 안전)
        assertEquals(StopHitArea.COLLAPSE, StopRevealPolicy.hitTestExpanded(0f, 18f * d, d))
    }

    @Test
    fun swipeLeftAndTapThresholds() {
        val d = density
        assertTrue(StopRevealPolicy.isSwipeLeft(-24f * d, 4f * d, d))
        assertTrue(StopRevealPolicy.isSwipeLeft(-60f * d, 20f * d, d))
        assertFalse("오른쪽 스와이프는 펼침 아님", StopRevealPolicy.isSwipeLeft(24f * d, 0f, d))
        assertFalse("임계값 미만", StopRevealPolicy.isSwipeLeft(-23.9f * d, 0f, d))
        assertFalse("세로 스와이프는 아님", StopRevealPolicy.isSwipeLeft(-30f * d, 60f * d, d))

        assertTrue(StopRevealPolicy.isTap(0f, 0f, d))
        assertTrue(StopRevealPolicy.isTap(7.9f * d, -7.9f * d, d))
        assertFalse("8dp 넘게 움직이면 탭 아님", StopRevealPolicy.isTap(8.1f * d, 0f, d))
    }

    // ------------------------------------------------------------ 소스 가드(접근성·안전 불변식 · 배선)

    @Test
    fun source_stopWindowKeepsNotFocusableAndWatchesOutsideTouch() {
        val src = File("src/main/java/com/chunbong/phoneagent/overlay/StopWindow.kt").readText()
        assertTrue("FLAG_NOT_FOCUSABLE 유지", src.contains("FLAG_NOT_FOCUSABLE"))
        assertTrue("바깥 터치 접힘용 FLAG_WATCH_OUTSIDE_TOUCH", src.contains("FLAG_WATCH_OUTSIDE_TOUCH"))
        assertFalse("FLAG_NOT_TOUCHABLE 이면 핸들을 만질 수 없다", src.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue("TYPE_ACCESSIBILITY_OVERLAY 유지", src.contains("TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue("show() 가 부착 결과를 돌려준다(A02)", src.contains("fun show(): Boolean"))
        assertTrue("핸들 탭 → expand", src.contains("v.onHandleTap = { expand() }"))
        assertTrue("좌측 스와이프 → expand", src.contains("v.onHandleSwipeLeft = { expand() }"))
        assertTrue("STOP 탭 → 단일 중단 경로", src.contains("v.onStopPressed = { stopFromButton() }"))
        assertTrue("접기 띠 → collapse", src.contains("v.onCollapseRequested = { collapse() }"))
        assertTrue("바깥 터치 시에만 접힘", src.contains("if (revealSm.isExpanded) collapse()"))
        assertTrue("4초 자동 접힘 예약", src.contains("StopRevealPolicy.AUTO_COLLAPSE_MS"))
        assertFalse("옛 3위치 스냅 이동이 남아 있으면 안 된다", src.contains("moveTo(StopPosition"))
        assertFalse(src.contains("plannerProvider"))
    }

    @Test
    fun source_agentControllerWiresEdgeGeometryAndRemovesSnapRelocation() {
        val src = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
        assertTrue(src.contains("geometryProvider = { service.stopEdgeGeometry() }"))
        assertTrue("STOP 창 부착 성공만 ON 유지(A02)", src.contains("val stopAttached = stopWindow?.show() ?: false"))
        assertTrue(src.contains("SessionStartPolicy.mayKeepSessionOn(stopAttached, svc.isUsable())"))
        assertFalse("옛 스냅 계획 호출이 남아 있으면 안 된다", src.contains("stopSnapPlanner()"))
        assertFalse(src.contains("planStopForTarget"))
        assertFalse(src.contains("planStopForCardExpansion"))
        assertFalse(src.contains("scheduleReturnToDefault"))
    }

    @Test
    fun source_accessibilityServiceProvidesEdgeGeometry() {
        val src = File("src/main/java/com/chunbong/phoneagent/service/AgentAccessibilityService.kt").readText()
        assertTrue(src.contains("fun stopEdgeGeometry(): StopEdgeGeometry?"))
        assertTrue(src.contains("statusBarInset = g.statusBarInset"))
        assertFalse(src.contains("fun stopSnapPlanner"))
    }

    @Test
    fun source_stopViewRoutesTouchByRevealState() {
        val src = File("src/main/java/com/chunbong/phoneagent/overlay/StopWindow.kt").readText()
        assertTrue(src.contains("StopRevealPolicy.isSwipeLeft(dx, dy, density)"))
        assertTrue(src.contains("StopRevealPolicy.isTap(dx, dy, density)"))
        assertTrue(src.contains("StopRevealPolicy.hitTestExpanded(event.x, width.toFloat(), density)"))
        assertTrue(src.contains("MotionEvent.ACTION_OUTSIDE"))
    }
}
