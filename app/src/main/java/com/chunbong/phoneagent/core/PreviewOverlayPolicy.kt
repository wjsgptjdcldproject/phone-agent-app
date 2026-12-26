package com.chunbong.phoneagent.core

/**
 * v0.2.0 — 선행 시각화(유리판) 커서·리플 정책(순수 로직 · 단위 테스트 대상).
 *
 * 실기기 제보 2건(2026-12-26 · 코드 확인):
 *  ① **좌측 상단 (0,0) 번쩍임** — `open_app`·`key back`·`key home`·`tree`·`screenshot` 처럼 좌표가 없는 동작도
 *     `PreparedAction(x=0, y=0)` 로 `GlassOverlay` 커서·리플을 (0,0) 에 그렸다(좌표 없는 동작은 시각화 좌표가 없다).
 *     → 좌표 없는 동작은 유리판(커서·리플·빛 테두리·배너)을 **아예 띄우지 않는다**(상시 아일랜드 한 줄에만 표시).
 *  ② **클릭 잔상이 사라짐** — 동작 완료 즉시 `glass?.hide()` 로 창을 제거해 탭 지점의 잔상이 남지 않았다.
 *     → 실제 `tap`/`tap_node`/`long_press`/`swipe` 좌표는 [GHOST_FADE_MS](350ms) 페이드아웃 잔상 유지 후 자동 정리.
 *     → `hide()`(즉시 제거)는 STOP · 취소 · 화면 꺼짐 · 내부 오류 때만.
 */
object PreviewOverlayPolicy {
    /** 좌표 기반 동작이 끝난 뒤 남기는 클릭 잔상(페이드아웃) 시간(ms). */
    const val GHOST_FADE_MS = 350L

    /** 잔상 페이드아웃이 끝난 뒤 창을 실제로 제거하기까지의 여유(ms). */
    const val GHOST_HOLD_MS = 60L

    /** 이 동작이 좌표(커서·리플·빛 테두리)를 그리는가 — TAP · LONG_PRESS · SWIPE · CURSOR_MOVE 만. */
    fun usesCoordinateOverlay(kind: ActionKind?): Boolean = when (kind) {
        ActionKind.TAP, ActionKind.LONG_PRESS, ActionKind.SWIPE, ActionKind.CURSOR_MOVE -> true
        else -> false
    }

    /** RPC 메서드 이름 기준(컨트롤러가 kind 를 만들기 전 경로에서 쓰는 판정). */
    fun usesCoordinateOverlayForMethod(method: String?): Boolean = when (method?.trim()?.lowercase()) {
        "tap", "tap_node", "long_press", "swipe" -> true
        else -> false
    }

    /**
     * 이 동작의 선행 시각화가 유리판 창을 띄우는가.
     *  · 좌표 기반 동작 → 유리판(커서·리플) + 첫 프레임 커밋 시각이 리드타임 시작.
     *  · 좌표 없는 동작(open_app · key · type_text · tree · screenshot) → 유리판 없음(0,0 커서·리플 금지) ·
     *    리드타임은 요청 시각부터 잰다(시각화한 대상이 없으므로 "시각화 못 하면 탭 안 함" 불변식의 대상도 아니다).
     */
    fun needsGlassOverlay(kind: ActionKind?): Boolean = usesCoordinateOverlay(kind)

    /** 유리판을 즉시 제거해야 하는 사유인가(STOP·취소·화면 꺼짐·오류). 그 밖(정상 완료)은 잔상 유지. */
    fun hidesImmediately(reason: String?): Boolean = when (reason?.trim()?.lowercase()) {
        "stop", "stopped", "stopped_by_user", "cancel", "cancelled", "screen_off", "locked", "error", "internal_error", "service_lost" -> true
        else -> false
    }

    /**
     * 동작 완료 후 유리판을 즉시 hide() 하지 않고 잔상으로 남겨야 하는가.
     * @param outcomeOk 동작·검증이 정상 완료됐는가 · reason 즉시 제거 사유(있으면 잔상 없음)
     * @param coordinateAction 좌표 기반 동작인가
     */
    fun keepsGhostAfterAction(coordinateAction: Boolean, outcomeOk: Boolean, reason: String? = null): Boolean =
        coordinateAction && outcomeOk && !hidesImmediately(reason)
}
