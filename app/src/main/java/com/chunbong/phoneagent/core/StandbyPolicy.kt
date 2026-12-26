package com.chunbong.phoneagent.core

/**
 * v0.1.12 — 저전력 상시 대기(Idle Standby ↔ Active Execution) 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.11 까지: ON(ARMED) 이면 「대기」 내내 `FLAG_KEEP_SCREEN_ON` 이 켜져 있었다 →
 *  명령이 없어도 화면이 꺼지지 않아 배터리를 계속 먹고, 화면이 꺼지면 세션(WSS)이 끊겨
 *  「명령하면 언제든 접속」이 불가능했다.
 *
 * v0.1.12 해석:
 *  · 실제 명령이 들어온 순간부터 [ACTIVE_WINDOW_MS] 동안만 「Active」(화면 유지 · 오버레이 활성).
 *    명령이 완료돼도 [ACTIVE_WINDOW_MS] 동안 무조작이면 다시 「저전력 대기(Standby)」로 돌아간다.
 *  · 대기 중에는 화면 유지 0 · 폴링 0 — 오직 WSS 연결/하트비트만 유지한다.
 *  · `status`(상태 조회) · `hello`(인증) · `stop`(하드 킬)은 깨우지 않는다 — 조회 폴링으로 화면이 켜지지 않게.
 *  · 화면이 꺼진 ARMED(대기) 세션은 유지한다(명령은 화면 꺼짐 사유로 거부 · 잠금·생체인증은 절대 우회 안 함).
 */
object StandbyPolicy {
    /** 마지막 명령 뒤 Active 로 유지하는 시간(ms). 요구 범위 15~30초의 제안값 — 20초. */
    const val ACTIVE_WINDOW_MS = 20_000L

    /** 깨우지 않는 메서드(하트비트성 조회 · 인증 · STOP). */
    val NON_WAKING_METHODS: Set<String> = setOf("hello", "status", "stop")

    fun shouldWake(method: String): Boolean = method !in NON_WAKING_METHODS

    /** 명령 시각 [nowMs] 로 active window 만료 시각을 정한다. */
    fun activeUntil(nowMs: Long, windowMs: Long = ACTIVE_WINDOW_MS): Long = nowMs + windowMs

    /** 지금 active window 안인가. */
    fun isActiveWindow(nowMs: Long, activeUntilMs: Long): Boolean = nowMs < activeUntilMs

    /** 지금 상태가 「Active」(실행 중 또는 active window) 인가. */
    fun isActive(state: AgentState, nowMs: Long, activeUntilMs: Long): Boolean = when (state) {
        AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING, AgentState.CONFIRM -> true
        AgentState.ARMED -> isActiveWindow(nowMs, activeUntilMs)
        else -> false
    }

    /** 저전력 대기 상태(ARMED 이면서 active window 밖)인가 — 화면 유지 0. */
    fun isStandby(state: AgentState, nowMs: Long, activeUntilMs: Long): Boolean =
        state == AgentState.ARMED && !isActiveWindow(nowMs, activeUntilMs)

    /** 남은 active window(ms) — 타이머 예약용. 0 이면 대기. */
    fun remainingMs(nowMs: Long, activeUntilMs: Long): Long = (activeUntilMs - nowMs).coerceAtLeast(0L)

    /**
     * v0.1.12 — 화면이 꺼졌을 때 세션(STOP 창 · FGS · WSS)을 유지할 상태인가.
     * ARMED(대기)에서만 유지한다 — 실제 동작·승인 중(PREVIEW·ACTING·VERIFYING·CONFIRM)이면 기존대로 중단(ARMED_SCREEN_OFF).
     */
    fun keepsSessionOnScreenOff(state: AgentState): Boolean = state == AgentState.ARMED
}
