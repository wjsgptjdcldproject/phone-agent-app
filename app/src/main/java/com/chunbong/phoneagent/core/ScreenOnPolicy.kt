package com.chunbong.phoneagent.core

/**
 * v0.1.6 PA-3 — 화면 켜짐(ACTION_SCREEN_ON) 직후 분기 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.5 결함: `if (state == ARMED) resumeSession() else if (isKeyguardLocked()) stateMachine.onEvent(LOCKED)`
 *  순서 때문에 「화면 꺼짐 → 다시 켜짐(잠금화면)」에서 상태가 PAUSED_LOCKED 가 아니라 ARMED 로 남았다.
 *  · `resumeSession()` 이 먼저 실행돼 잠금화면에서 STOP 오버레이(FLAG_KEEP_SCREEN_ON) · WSS 가 유지되고
 *    LOCKED 이벤트는 영원히 전달되지 않았다(PAUSED_LOCKED 도달 불가 · 화면 꺼짐 방지 정책 위배).
 *
 * v0.1.6 해석: 잠금 여부를 `state == ARMED` 보다 먼저 본다.
 *  · 잠금이면 상태와 무관하게 LOCKED 이벤트를 보내 PAUSED_LOCKED 로 내린다(→ keep-screen-on 즉시 해제).
 *  · 잠금이 아니고 ARMED 면 세션 재개, 그 밖에는 아무것도 하지 않는다.
 */
object ScreenOnPolicy {
    enum class Action { LOCK, RESUME, NONE }

    fun afterScreenOn(state: AgentState, keyguardLocked: Boolean): Action = when {
        keyguardLocked -> Action.LOCK
        state == AgentState.ARMED -> Action.RESUME
        else -> Action.NONE
    }
}
