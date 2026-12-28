package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.chunbong.phoneagent.overlay.island.IslandCapsuleStyle
import com.chunbong.phoneagent.overlay.island.IslandStatus
import com.chunbong.phoneagent.overlay.island.ResultGlyph
import java.io.File

/**
 * v0.2.7 — X21 `ambiguous_window` 과잉 차단 수정 회귀 테스트.
 * 실기기 근거(SM_S928N · 2026-12-29 02:04 · 인스타그램 계정 전환 바텀시트):
 *  `AgentController: window binding ambiguous — windows=1 bound=(5255, 0) → 동작 차단`
 */
class V027WindowPolicyTest {

    private fun win(
        id: Int,
        display: Int = 0,
        pkg: String = "com.instagram.android",
        type: String = V024GuardPolicy.WINDOW_TYPE_APPLICATION,
        focused: Boolean = false,
    ) = V024GuardPolicy.WindowMeta(windowId = id, displayId = display, packageName = pkg, type = type, focused = focused)

    @Test
    fun sameAppBottomSheetIsNotAmbiguousAndRebindsToActiveWindow() {
        // 인스타 계정 전환 바텀시트 — 같은 패키지 앱 창 2개(메인 + 시트). 활성(root)은 시트(101).
        val two = listOf(win(100), win(101, focused = true))
        val v = V027WindowPolicy.evaluate(two, boundWindow = 100 to 0, activeWindowId = 101)
        assertNull("같은 앱 서브 창은 차단하지 않는다", v.code)
        assertEquals("활성 창(바텀시트)으로 재결합", 101 to 0, v.bindTo)
        assertTrue(V027WindowPolicy.isSameAppSubWindows(two))
        assertEquals(1, V027WindowPolicy.packageCount(two))
    }

    @Test
    fun windowIdChangeInsideSameAppRebindsInsteadOfBlocking() {
        // 실기기 로그 그대로: 앱 창 1개인데 결합 창(5255)이 사라지고 새 창 id(5300)로 바뀐 경우
        val single = listOf(win(5300))
        val v = V027WindowPolicy.evaluate(single, boundWindow = 5255 to 0, activeWindowId = 5300)
        assertNull("같은 패키지 창 id 변경 — ambiguous_window 아님", v.code)
        assertEquals(5300 to 0, v.bindTo)
        // 활성 id 를 모르면 focused → 첫 창 순으로 고른다
        val v2 = V027WindowPolicy.evaluate(single, boundWindow = 5255 to 0, activeWindowId = null)
        assertNull(v2.code)
        assertEquals(5300 to 0, v2.bindTo)
    }

    @Test
    fun activeWindowPrefersRootWindowIdThenFocusedThenFirst() {
        val wins = listOf(win(1), win(2, focused = true), win(3, focused = false))
        assertEquals(2, V027WindowPolicy.activeWindow(wins, activeWindowId = 2)!!.windowId)
        assertEquals(3, V027WindowPolicy.activeWindow(wins, activeWindowId = 3)!!.windowId)
        // activeWindowId 가 앱 창에 없으면 focused
        assertEquals(2, V027WindowPolicy.activeWindow(wins, activeWindowId = 99)!!.windowId)
        // focused 도 없으면 첫 앱 창
        val none = listOf(win(7), win(8))
        assertEquals(7, V027WindowPolicy.activeWindow(none, activeWindowId = null)!!.windowId)
        assertNull(V027WindowPolicy.activeWindow(emptyList(), null))
    }

    @Test
    fun differentPackagesSplitScreenStillAmbiguousUnlessBoundMatches() {
        // 분할 화면(서로 다른 앱 창 2개) — 기존 X21 규칙 유지
        val split = listOf(win(1, pkg = "com.towneers.www"), win(2, pkg = "com.kakao.talk", focused = true))
        assertEquals("ambiguous_window", V027WindowPolicy.evaluate(split, boundWindow = null, activeWindowId = 1).code)
        assertEquals("ambiguous_window", V027WindowPolicy.evaluate(split, boundWindow = 1 to 2, activeWindowId = 1).code)
        assertNull(V027WindowPolicy.evaluate(split, boundWindow = 1 to 0, activeWindowId = 1).code)
        assertFalse(V027WindowPolicy.isSameAppSubWindows(split))
        assertEquals(2, V027WindowPolicy.packageCount(split))
    }

    @Test
    fun imeAndOverlayWindowsAreNotAppWindowsAndEmptyListPasses() {
        val wins = listOf(
            win(11),
            win(5, pkg = "com.samsung.android.honeyboard", type = V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD),
            win(9, pkg = "", type = V024GuardPolicy.WINDOW_TYPE_OVERLAY),
        )
        assertEquals(1, V024GuardPolicy.appWindows(wins).size)
        assertNull(V027WindowPolicy.evaluate(wins, boundWindow = 11 to 0, activeWindowId = 11).code)
        assertFalse(V027WindowPolicy.isSameAppSubWindows(wins))
        // 앱 창 0개 — 차단하지 않는다(기존 가드가 처리)
        val onlyIme = listOf(win(5, pkg = "com.samsung.android.honeyboard", type = V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD))
        assertNull(V027WindowPolicy.evaluate(onlyIme, boundWindow = 11 to 0, activeWindowId = null).code)
        // 같은 창이 두 번 겹쳐도(비정상) 같은 패키지 창 id 가 같으면 활성으로 결합 — 구 정책과 달리 차단하지 않는다
        val dup = listOf(win(11), win(11))
        assertNull(V027WindowPolicy.evaluate(dup, boundWindow = 11 to 0, activeWindowId = 11).code)
        // 코드 어휘는 옛 타입과 같다
        assertEquals("ambiguous_window", V027WindowPolicy.CODE_AMBIGUOUS_WINDOW)
        assertEquals(V024GuardPolicy.CODE_AMBIGUOUS_WINDOW, V027WindowPolicy.CODE_AMBIGUOUS_WINDOW)
    }

    @Test
    fun foregroundGuardRebindsOnlyWhenGivenRef() {
        val g = ForegroundGuard()
        g.onSessionStart(epoch = 1, expectedPackage = listOf("com.instagram.android"))
        assertNull(g.boundWindow)
        g.rebindWindow(101 to 0)
        assertEquals(101 to 0, g.boundWindow)
        g.rebindWindow(null) // null 은 무시(결합 유지)
        assertEquals(101 to 0, g.boundWindow)
        // 새 세션은 결합 초기화
        g.onSessionStart(epoch = 2, expectedPackage = listOf("com.instagram.android"))
        assertNull(g.boundWindow)
    }

    @Test
    fun controllerWiresV027WindowPolicyAndRebinds() {
        val c = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
        val fn = c.substringAfter("private fun windowAmbiguityResponse(").substringBefore("private fun docNodesOf(")
        assertTrue(fn.contains("V027WindowPolicy.evaluate(windows, foregroundGuard.boundWindow, activeWindowId)"))
        assertTrue(fn.contains("foregroundGuard.rebindWindow(decision.bindTo)"))
        assertTrue(fn.contains("service?.rootWindowId()"))
        assertTrue("차단 시 기존 코드 ambiguous_window 유지", fn.contains("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, verdictCode)"))
        assertTrue(c.contains("import com.chunbong.phoneagent.core.V027WindowPolicy"))
    }

    // ── v0.2.7 — 시각효과 복구: AGSL 게이트 ────────────────────────────────

    @Test
    fun shaderRenderPolicyDefaultsToSpriteSoTouchEffectAlwaysDraws() {
        // 기본(false) = 스프라이트(Canvas) 렌더 — AdrenoVK RuntimeShader 파이프라인 실패(투명 프레임) 회피
        assertFalse(ShaderRenderPolicy.useAgsl(agslEnabled = false, sdkInt = 37))
        assertEquals(ShaderRenderPolicy.RENDER_SPRITE, ShaderRenderPolicy.rendererName(false, 37))
        // 명시로 켠 경우에만 API 33+ 에서 AGSL
        assertTrue(ShaderRenderPolicy.useAgsl(agslEnabled = true, sdkInt = 33))
        assertEquals(ShaderRenderPolicy.RENDER_AGSL, ShaderRenderPolicy.rendererName(true, 34))
        assertFalse(ShaderRenderPolicy.useAgsl(agslEnabled = true, sdkInt = 32))
    }

    @Test
    fun touchAndSweepViewsDefaultToSpriteRenderer() {
        val touch = File("src/main/java/com/chunbong/phoneagent/overlay/AuroraPearlTouchOverlay.kt").readText()
        assertTrue(touch.contains("private val agslEnabled: Boolean = false"))
        assertTrue(touch.contains("ShaderRenderPolicy.useAgsl(agslEnabled, Build.VERSION.SDK_INT)"))
        assertTrue("스프라이트 렌더러는 항상 만든다", touch.contains("private val sprites: PearlSpriteRenderer = PearlSpriteRenderer(context)"))
        assertTrue(touch.contains("sprites.draw(canvas, f, centerX, centerY, k, width, height)"))
        val sweep = File("src/main/java/com/chunbong/phoneagent/overlay/ScreenSweepOverlay.kt").readText()
        assertTrue(sweep.contains("private val agslEnabled: Boolean = false"))
        assertTrue(sweep.contains("private val fallback: SweepCanvasRenderer = SweepCanvasRenderer(context)"))
        assertTrue(sweep.contains("fallback.draw(canvas, progress, oldScreen, w, h)"))
    }

    // ── v0.2.7 — 미니멀 캡슐 아일랜드 ──────────────────────────────────────

    @Test
    fun islandCapsuleStyleMapsStatusAndColors() {
        assertEquals(IslandStatus.SUCCESS, IslandCapsuleStyle.statusOf(ResultGlyph.SUCCESS, working = true))
        assertEquals(IslandStatus.STOPPED, IslandCapsuleStyle.statusOf(ResultGlyph.STOPPED, working = false))
        assertEquals(IslandStatus.ERROR, IslandCapsuleStyle.statusOf(ResultGlyph.FAILED, working = false))
        assertEquals(IslandStatus.WORKING, IslandCapsuleStyle.statusOf(null, working = true))
        assertEquals(IslandStatus.IDLE, IslandCapsuleStyle.statusOf(null, working = false))
        assertNotNull(IslandCapsuleStyle.colorOf(IslandStatus.WORKING))
        assertTrue(IslandCapsuleStyle.FILL_ALPHA in 0.5f..1f)
        assertEquals(13.5f, IslandCapsuleStyle.TEXT_SP, 0.001f)
        // 캡슐 페인터: 발광 2겹 제거 · 상태 점/배지 사용
        val painter = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandPillPainter.kt").readText()
        assertFalse("발광 2겹 제거", painter.contains("AURORA_PURPLE, glow * 0.16f"))
        assertTrue(painter.contains("drawStatusMark("))
        assertTrue(painter.contains("IslandCapsuleStyle.FILL_ALPHA"))
        val view = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandView.kt").readText()
        assertFalse("분리 버블·메타볼 목 그리지 않는다", view.contains("pillPainter.drawNeck("))
        assertTrue(view.contains("IslandCapsuleStyle.statusOf(scene.bubbleGlyph, working = director.isShowingSessionCommand())"))
    }
}
