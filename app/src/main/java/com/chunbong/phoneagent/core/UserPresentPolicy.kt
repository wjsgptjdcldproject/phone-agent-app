package com.chunbong.phoneagent.core

/**
 * v0.1.7 A08 — 해제(USER_PRESENT) 직후 세션 재개 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 PA-3 로 「화면 켜짐 → 잠금」 순서는 고쳤지만, `onUserPresent()` 는 잠금 해제 뒤 상태가 ARMED 이기만 하면
 * 매번 `resumeSession()` 을 다시 불렀다. 잠금이 없어 SCREEN_ON 에서 이미 재개된 세션도 해제 브로드캐스트 때
 * WSS 소켓을 끊고 새로 여는 중복 재연결이 일어났다.
 *
 * v0.1.7: **잠금 대기(PAUSED_LOCKED)에서 ARMED 로 올라온 그 한 번**에만 세션을 재개한다.
 */
object UserPresentPolicy {
    fun shouldResume(stateBeforeUnlock: AgentState, stateAfterUnlock: AgentState): Boolean =
        stateBeforeUnlock == AgentState.PAUSED_LOCKED && stateAfterUnlock == AgentState.ARMED
}
