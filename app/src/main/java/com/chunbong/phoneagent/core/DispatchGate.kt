package com.chunbong.phoneagent.core

/**
 * v0.1.7 A01 — 실제 동작(제스처·입력)을 실행하기 **직전 마지막 관문**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 까지의 결함: 재검사(`recheck` — 스크린샷 확인 캡처, suspend) 가 돌아온 뒤에는 `killSwitch.isCurrent`
 * 만 봤고, 그 사이 화면 꺼짐·잠금·세션 종료·서비스 교체가 일어나도 그대로 `perform()` 으로 들어갔다.
 * (특히 화면 꺼짐·잠금은 세대를 무효화하지 않아 재검사 도중이면 그대로 통과했다.)
 *
 * v0.1.7 해석: 마지막 suspend 뒤 메인 스레드에서 아래 여섯 조건을 **한 번에** 다시 보고,
 * 하나라도 어긋나면 실행하지 않고 거절 사유를 돌려준다.
 *  · 세대가 아직 현재인가 · 상태가 PREVIEW 인가 · 같은 접근성 서비스인가
 *  · 화면이 켜져 있는가 · 잠금이 아닌가 · 선행 시각화(유리판)가 아직 붙어 있는가
 *
 * v0.2.1 (F3) — 진단 강화: v0.2.0 은 서비스 교체와 유리판 소실을 둘 다 `UNKNOWN("unknown")` 으로 뭉쳐 원인을
 * 구분할 수 없었다. 이제 `SERVICE_CHANGED("service_changed")` / `PREVIEW_LOST("preview_lost")` 로 나눈다.
 */
object DispatchGate {
    /** 실행해도 되는가 — null 이면 허용, 아니면 거절 사유. */
    fun decide(
        generationCurrent: Boolean,
        state: AgentState,
        serviceSame: Boolean,
        screenInteractive: Boolean,
        keyguardLocked: Boolean,
        previewVisible: Boolean,
    ): StopReason? = when {
        !generationCurrent -> StopReason.STOPPED_BY_USER
        state != AgentState.PREVIEW -> StopReason.STOPPED_BY_USER
        !serviceSame -> StopReason.SERVICE_CHANGED
        !screenInteractive -> StopReason.SCREEN_OFF
        keyguardLocked -> StopReason.LOCKED
        !previewVisible -> StopReason.PREVIEW_LOST
        else -> null
    }
}
