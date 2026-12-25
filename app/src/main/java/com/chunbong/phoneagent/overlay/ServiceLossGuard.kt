package com.chunbong.phoneagent.overlay

/**
 * v0.1.5 F-B — 접근성 서비스가 시스템에 의해 해제(unbind/destroy)되는 순간의 오버레이 안전 정책(순수 로직 · 단위 테스트 대상).
 *
 * 사고 경로(v0.1.4 실기기 QA 23:45·23:46·23:47 3회 재현):
 *   `AgentAccessibilityService.onUnbind` → `AgentController.onAccessibilityDisconnected` → `stopAll()`
 *   → `island.onActionEvent(STOPPED)` → `WindowManager.addView(TYPE_ACCESSIBILITY_OVERLAY)`
 *   → `BadTokenException: token … is not valid` → `RuntimeException: Unable to unbind to service …` → 앱 사망.
 *
 * 원칙:
 *  ① 서비스가 해제 중(isUnbinding)이거나 컨트롤러가 창 금지 상태면 **새 오버레이 창을 절대 addView 하지 않는다**.
 *  ② 해제를 유발한 경로(fromServiceLost)에서는 STOP 알약 표시조차 생략하고 기존 창만 안전하게 제거한다.
 *  ③ 창 추가가 실패해도(시스템 토큰 무효화 등) 예외를 밖으로 던지지 않고 그 오버레이만 닫는다.
 */
object ServiceLossGuard {

    /** 새 오버레이 창을 addView 해도 되는가. */
    fun mayAddOverlay(serviceUsable: Boolean, windowAddAllowed: Boolean): Boolean =
        serviceUsable && windowAddAllowed

    /** STOP 결과 알약(창 addView 동반)을 표시해야 하는가 — 서비스 해제 경로·서비스 무효화 시 금지. */
    fun shouldShowStoppedIsland(fromServiceLost: Boolean, serviceUsable: Boolean): Boolean =
        !fromServiceLost && serviceUsable

    /** 접근성 서비스 인스턴스가 아직 살아 있는가(해제 중이면 false). */
    fun isServiceUsable(instancePresent: Boolean, isUnbinding: Boolean): Boolean =
        instancePresent && !isUnbinding
}
