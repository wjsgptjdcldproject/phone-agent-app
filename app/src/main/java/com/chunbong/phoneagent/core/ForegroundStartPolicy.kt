package com.chunbong.phoneagent.core

/**
 * v0.1.8 A16 — 전경 서비스(FGS) 승격 결과 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: `AgentForegroundService.start()` 가 `startForegroundService()` 예외를 `runCatching {}`
 *  으로 버렸고, 서비스 내부의 `startForeground()` 는 다른 콜백에서 실행돼 그 예외 처리에 포함되지 않았다.
 *  시작 성공도 확인하지 않고 곧바로 WSS 를 연결해, 세션 알림(즉시 중단 수단) 없이 ON 으로 표시될 수 있었다.
 *
 * v0.1.8 해석:
 *  · `startForegroundService()` 접수 실패는 즉시 ON 롤백 사유다.
 *  · 접수됐더라도 서비스의 `startForeground()` 승격 성공 이벤트가 [START_TIMEOUT_MS] 안에 와야
 *    세션을 개시(연결)한다. 승격 실패·시간 초과도 ON 롤백 + 오류 문구다.
 */
object ForegroundStartPolicy {
    /** 승격 성공 이벤트를 기다리는 최대 시간(ms). */
    const val START_TIMEOUT_MS = 3_000L

    /** 사용자에게 보여 주는 ON 실패 문구(FGS 승격 실패·시간 초과). */
    const val FGS_FAILED_MESSAGE = "세션 알림을 시작하지 못해 에이전트를 켜지 않았어요. 다시 시도해 주세요."

    enum class Result { ACCEPTED, REJECTED, PROMOTED, PROMOTE_FAILED, TIMEOUT }

    /** 이 결과면 ON 을 되돌려야 하는가. */
    fun shouldRollback(result: Result): Boolean = when (result) {
        Result.REJECTED, Result.PROMOTE_FAILED, Result.TIMEOUT -> true
        Result.ACCEPTED, Result.PROMOTED -> false
    }

    /** 승격 성공 이벤트 뒤에 연결을 열어도 되는가 — 세션이 살아 있는 계열(ARMED 계열)일 때만. */
    fun shouldConnectAfterPromotion(state: AgentState): Boolean = state.isArmedFamily

    /** 시간 초과 시 롤백해야 하는가 — 아직 승격을 확인하지 못했고 세션이 살아 있으면 롤백. */
    fun shouldRollbackOnTimeout(promoted: Boolean, state: AgentState): Boolean =
        !promoted && state != AgentState.OFF && state != AgentState.STOPPED
}
