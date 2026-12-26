package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — 선행 시각화(유리판) 커서·리플 정책 검증(실기기 B-4 · B-5 · 사용자 제보 2건).
 *
 *  · B-4 좌상단 (0,0) 번쩍임: 좌표 없는 동작(open_app · key · type_text · screenshot · tree)은 유리판을 **완전히 생략**한다.
 *  · B-5 클릭 잔상: 실제 tap/swipe 좌표는 **350ms 페이드아웃 잔상 유지** 후 자동 정리 · hide() 는 STOP·취소·화면 꺼짐·오류만.
 */
class PreviewOverlayPolicyTest {

    @Test
    fun coordinateActionsUseGlassOverlayAndCoordinateLessDoNot() {
        // 좌표 기반 — 커서·리플·빛 테두리
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.TAP))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.LONG_PRESS))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.SWIPE))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.CURSOR_MOVE))
        // 좌표 없는 동작 — (0,0) 커서·리플·화면 전체 테두리 금지(B-4)
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.OPEN_APP))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.KEY_BACK))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.KEY_HOME))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.KEY_RECENTS))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.TYPE_TEXT))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.SCREENSHOT))
        // 메서드 이름 기준(RPC 경로)
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("tap"))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("tap_node"))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("swipe"))
        assertTrue(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("long_press"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("open_app"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("key"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("type_text"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("tree"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod("screenshot"))
        assertFalse(PreviewOverlayPolicy.usesCoordinateOverlayForMethod(null))
        // needsGlassOverlay 동치
        assertEquals(
            PreviewOverlayPolicy.usesCoordinateOverlay(ActionKind.TAP),
            PreviewOverlayPolicy.needsGlassOverlay(ActionKind.TAP),
        )
        assertFalse(PreviewOverlayPolicy.needsGlassOverlay(ActionKind.OPEN_APP))
    }

    @Test
    fun ghostFadeIs300MsAndHoldIsShort() {
        // v0.2.1 — 잔상 전체 가시는 0.85~1.1초(TouchTracePolicy) · 끝 페어드아웃 300ms · 유지 60ms.
        assertEquals(300L, PreviewOverlayPolicy.GHOST_FADE_MS)
        assertEquals(60L, PreviewOverlayPolicy.GHOST_HOLD_MS)
        assertEquals(TouchTracePolicy.TOTAL_VISIBLE_MS, PreviewOverlayPolicy.TOUCH_TRACE_TOTAL_MS)
        assertEquals(950L, PreviewOverlayPolicy.TOUCH_TRACE_TOTAL_MS)
        assertTrue(PreviewOverlayPolicy.TOUCH_TRACE_TOTAL_MS in TouchTracePolicy.MIN_VISIBLE_MS..TouchTracePolicy.MAX_VISIBLE_MS)
        // 일반 모드 총 가시(리드 250 + 꼬리) ≥ 850ms — 눈으로 따라갈 수 있는 시간
        assertTrue(PreviewOverlayPolicy.TOUCH_TRACE_TOTAL_MS >= 850L)
    }

    @Test
    fun ghostIsKeptOnlyForSuccessfulCoordinateActionsAndNeverOnStopCancelOff() {
        assertTrue(PreviewOverlayPolicy.keepsGhostAfterAction(coordinateAction = true, outcomeOk = true, reason = null))
        // 좌표 없는 동작 → 유리판 자체가 없으므로 잔상 없음
        assertFalse(PreviewOverlayPolicy.keepsGhostAfterAction(coordinateAction = false, outcomeOk = true, reason = null))
        // 실패(거부·중단) → 즉시 hide
        assertFalse(PreviewOverlayPolicy.keepsGhostAfterAction(coordinateAction = true, outcomeOk = false, reason = "keyword_guard"))
        // 즉시 제거 사유 정본
        for (r in listOf("stop", "stopped", "stopped_by_user", "cancel", "cancelled", "screen_off", "locked", "error", "internal_error", "service_lost")) {
            assertTrue("$r", PreviewOverlayPolicy.hidesImmediately(r))
            assertFalse("$r", PreviewOverlayPolicy.keepsGhostAfterAction(coordinateAction = true, outcomeOk = true, reason = r))
        }
        assertFalse(PreviewOverlayPolicy.hidesImmediately(null))
        assertFalse(PreviewOverlayPolicy.hidesImmediately(""))
    }
}
