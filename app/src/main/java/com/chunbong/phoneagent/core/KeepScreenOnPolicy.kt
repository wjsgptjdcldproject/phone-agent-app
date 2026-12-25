package com.chunbong.phoneagent.core

import android.view.WindowManager

/**
 * v0.1.5 — 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」 정책(순수 로직 · 단위 테스트 대상).
 *
 * 원칙:
 *  · **활성 작동 중에만** 화면 켜짐 유지 — ON(ARMED · 「대기 (켜짐)」) · PREVIEW · ACTING · VERIFYING · CONFIRM.
 *  · OFF · STOPPED · 화면 꺼짐 대기(ARMED_SCREEN_OFF) · 잠금 대기(PAUSED_LOCKED) ·
 *    접근성 서비스 해제(onUnbind/onDestroy — `serviceUsable=false`)에서는 **즉시 해제**해 대기 중 배터리 소모가 없게 한다.
 *  · 구현은 STOP 오버레이 창(`TYPE_ACCESSIBILITY_OVERLAY`)의 `LayoutParams.flags` 에
 *    `FLAG_KEEP_SCREEN_ON` 을 토글한다 — 별도 권한 없음 · 창이 `removeViewImmediate` 되면 자동 해제.
 *    (다른 앱이 전경이어도 오버레이 창은 화면 위에 남아 있어 WindowManager 의 hold-screen 창이 된다)
 */
object KeepScreenOnPolicy {

    /** `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` (0x00000080) — 컴파일 타임 상수라 단위 테스트에서도 그대로 쓴다. */
    const val FLAG_KEEP_SCREEN_ON: Int = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

    /** 이 상태에서 화면을 붙잡아야 하는가. [serviceUsable] 이 false(해제 중·미연결)면 무조건 false. */
    fun shouldHold(state: AgentState, serviceUsable: Boolean = true): Boolean {
        if (!serviceUsable) return false
        return when (state) {
            AgentState.ARMED,
            AgentState.PREVIEW,
            AgentState.ACTING,
            AgentState.VERIFYING,
            AgentState.CONFIRM -> true

            AgentState.OFF,
            AgentState.STOPPED,
            AgentState.ARMED_SCREEN_OFF,
            AgentState.PAUSED_LOCKED -> false
        }
    }

    /** 현재 적용된 유지 여부와 원하는 값이 다를 때만 실제로 플래그를 바꾼다(불필요한 updateViewLayout 0). */
    fun shouldChange(currentlyHeld: Boolean, state: AgentState, serviceUsable: Boolean = true): Boolean =
        currentlyHeld != shouldHold(state, serviceUsable)

    /** `LayoutParams.flags` 에 `FLAG_KEEP_SCREEN_ON` 을 켜거나 끈 새 flags 값. */
    fun withFlag(flags: Int, hold: Boolean): Int =
        if (hold) flags or FLAG_KEEP_SCREEN_ON else flags and FLAG_KEEP_SCREEN_ON.inv()
}
