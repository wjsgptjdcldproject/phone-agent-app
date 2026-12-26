package com.chunbong.phoneagent.core

/**
 * v0.1.12 — 재부팅 자동 복귀(`BOOT_COMPLETED`) 정책(순수 로직 · 단위 테스트 대상).
 *
 * 「사용자가 에이전트를 ON 으로 켜 둔 상태였다면 재부팅 후 자동으로 저전력 대기 복귀」 —
 *  · 저장된 `resumeAfterBoot`(= 사용자가 마지막으로 ON 스위치를 켜 둔 의도)이 true 이고
 *  · 페어링 자격이 남아 있고(지문·토큰) · 상태가 OFF 일 때만 복귀한다.
 *  · 사용자가 OFF·STOP·자동 OFF 로 끈 경우(resumeAfterBoot=false)에는 절대 복귀하지 않는다.
 *  · 잠금화면·생체인증은 절대 우회하지 않는다 — 복귀 직후 잠금화면이면 상태기계는 PAUSED_LOCKED 로 두고
 *    세션(STOP 창·WSS)은 잠금 해제 전까지 열지 않는다([mayResumeSession]).
 *  · 접근성 서비스가 아직 안 붙었으면(BOOT_COMPLETED 직후) 서비스가 연결될 때까지 복귀를 보류한다
 *    ([shouldDeferUntilService] — 컨트롤러가 `pendingBootRestore` 로 보관).
 */
object BootRestorePolicy {

    /** BOOT_COMPLETED(또는 서비스 재연결) 시 자동 복귀를 시도해야 하는가. */
    fun shouldRestore(resumeAfterBoot: Boolean, paired: Boolean, state: AgentState): Boolean =
        resumeAfterBoot && paired && state == AgentState.OFF

    /** 복귀 직후 상태기계가 ARMED 일 때만 세션(STOP 창·FGS·WSS)을 연다 — 잠금(PAUSED_LOCKED)·화면 꺼짐(ARMED_SCREEN_OFF)은 기다린다. */
    fun mayResumeSession(stateAfterTurnOn: AgentState): Boolean = stateAfterTurnOn == AgentState.ARMED

    /** 접근성 서비스가 아직 연결되지 않았으면 복귀를 연결 시점까지 미룬다. */
    fun shouldDeferUntilService(resumeAfterBoot: Boolean, paired: Boolean, state: AgentState, serviceConnected: Boolean): Boolean =
        shouldRestore(resumeAfterBoot, paired, state) && !serviceConnected

    /** 복귀 시 상태기계에 보낼 이벤트 — 다른 재무장 경로(원격 등)는 없다. */
    val RESTORE_EVENT: AgentEvent = AgentEvent.PHONE_TURN_ON
}
