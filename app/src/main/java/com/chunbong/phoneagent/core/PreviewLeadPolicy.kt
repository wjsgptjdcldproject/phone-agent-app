package com.chunbong.phoneagent.core

/**
 * v0.1.7 A03 — 선행 시각화(유리판)의 **첫 프레임 커밋 시각** 기준 리드타임 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 까지의 결함:
 *  · `GlassOverlayView` 가 `start()` 호출 시각을 리드타임 시작으로 삼아, 첫 프레임이 늦게 그려지면
 *    그만큼 선행 노출이 250ms 보다 짧아졌다(첫 프레임 지연을 성공으로 처리).
 *  · `ActionExecutor` 도 `preview()` 가 반환된 직후 시각을 `leadStart` 로 삼아 같은 결함을 공유했다.
 *
 * v0.1.7 해석:
 *  · 리드타임의 기준은 **실제 첫 프레임이 커밋된 단조 시계 시각(`SystemClock.uptimeMillis`)** 이다.
 *  · 커밋은 요청 시각 이후 · [COMMIT_TIMEOUT_MS] 안에 와야 한다 — 늦거나 없으면 미리보기 실패로 거절(탭 0).
 *  · 커밋 뒤 최소 [Guardrails.LEAD_TIME_MS](250ms) 가 지나기 전에는 실제 동작을 실행하지 않는다.
 */
object PreviewLeadPolicy {
    /** 첫 프레임 커밋을 기다리는 최대 시간(ms). 초과하면 미리보기 실패로 거절한다. */
    const val COMMIT_TIMEOUT_MS = 500L

    /** 페이드아웃이 끝난 뒤에도 유리판 창을 붙여 두는 여유(ms) — 재확인(270ms) 뒤 「표시 유지」 확인을 위한 여유. */
    const val WINDOW_HOLD_MS = 1_000L

    /**
     * 커밋 시각이 유효한가.
     *  · null(미표시·타임아웃) 거절 · 0 이하(미커밋) 거절
     *  · 요청 시각보다 이른 커밋(시계 역행·다른 프레임) 거절
     *  · 요청 뒤 [COMMIT_TIMEOUT_MS] 를 넘긴 커밋 거절
     */
    fun isAcceptableCommit(commitAtUptimeMs: Long?, requestedAtUptimeMs: Long): Boolean {
        if (commitAtUptimeMs == null || commitAtUptimeMs <= 0L) return false
        if (commitAtUptimeMs < requestedAtUptimeMs) return false
        return commitAtUptimeMs - requestedAtUptimeMs <= COMMIT_TIMEOUT_MS
    }

    /** 커밋 기준 재확인 시각(커밋 + 270ms). */
    fun recheckAt(commitAtUptimeMs: Long): Long = commitAtUptimeMs + Guardrails.RECONFIRM_AT_MS

    /** 커밋 기준 최소 실행 시각(커밋 + 250ms). */
    fun dispatchAt(commitAtUptimeMs: Long): Long = commitAtUptimeMs + Guardrails.LEAD_TIME_MS

    /** 커밋 뒤 경과(ms). */
    fun leadElapsedMs(commitAtUptimeMs: Long, nowUptimeMs: Long): Long = nowUptimeMs - commitAtUptimeMs

    /** 커밋 뒤 최소 선행 리드타임(250ms)을 만족했는가. */
    fun leadSatisfied(commitAtUptimeMs: Long, nowUptimeMs: Long): Boolean =
        leadElapsedMs(commitAtUptimeMs, nowUptimeMs) >= Guardrails.LEAD_TIME_MS
}
