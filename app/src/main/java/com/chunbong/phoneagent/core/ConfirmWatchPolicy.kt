package com.chunbong.phoneagent.core

/**
 * v0.1.6 PA-1 — CONFIRM(폰 생체 확인) 대기 만료 감시 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.5 결함: CONFIRM 진입 뒤 60초 TTL 이 지나도 상태기계에 아무 이벤트가 가지 않아
 *  상태가 CONFIRM 에 무기한 고착되고(원격 명령 전부 4003 CONFIRM_ACTIVE · 자동 OFF 미작동 ·
 *  STOP 오버레이의 FLAG_KEEP_SCREEN_ON 계속 켜짐) 승인 UI 가 사라진 뒤에도 풀리지 않았다.
 *
 * v0.1.6 해석:
 *  · CONFIRM 진입 시 [watchDelayMs] 뒤 깨어나, 승인 항목이 더 이상 유효하지 않으면(만료·소진)
 *    `CONFIRM_RESOLVED` 로 ARMED 복귀 + `notifyState()`(applyKeepScreenOn 포함).
 *  · 승인 실패(`approveConfirm` 의 `!ok` — 인증 거부·만료·지문 불일치·잠금)도 같은 복구를 탄다.
 *  · 자동 OFF 유휴 판정(`AgentStateMachine.isIdleTimeoutDue`)에도 CONFIRM 을 포함해
 *    감시가 유실돼도 최소 유휴 시간 뒤에는 OFF 된다.
 */
object ConfirmWatchPolicy {
    /** TTL 직후 한 번 더 확인하기 위한 여유(ms). */
    const val GRACE_MS = 250L

    /** 만료 감시 코루틴이 기다리는 시간 — CONFIRM TTL(60초) + 여유. */
    fun watchDelayMs(ttlMs: Long = Guardrails.CONFIRM_TTL_MS): Long = ttlMs + GRACE_MS

    /**
     * 만료 감시가 상태를 풀어야 하는가 — 상태가 CONFIRM 이고 승인 대기 항목이 더 이상 유효하지 않을 때.
     * (아직 유효하면 아무것도 하지 않는다 — 성급한 해제 금지)
     */
    fun shouldResolveOnTimeout(state: AgentState, approvalStillPending: Boolean): Boolean =
        state == AgentState.CONFIRM && !approvalStillPending
}
