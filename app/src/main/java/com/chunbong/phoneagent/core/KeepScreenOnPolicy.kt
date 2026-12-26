package com.chunbong.phoneagent.core

import android.view.WindowManager

/**
 * 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」 정책(순수 로직 · 단위 테스트 대상).
 *
 * 원칙 (v0.1.12 — 저전력 상시 대기):
 *  · **실제 실행 중에만** 화면 켜짐 유지 — PREVIEW · ACTING · VERIFYING · CONFIRM.
 *  · ARMED(대기)는 **명령 직후 active window([StandbyPolicy.ACTIVE_WINDOW_MS]) 안에서만** 유지한다.
 *    명령이 없거나 무조작 시간이 지나면 저전력 대기 — `FLAG_KEEP_SCREEN_ON` 해제(화면이 시스템 타임아웃대로 꺼진다).
 *    (v0.1.5~v0.1.11 은 ARMED 내내 유지해 「대기」 중에도 화면이 계속 켜져 있었다)
 *  · OFF · STOPPED · 화면 꺼짐 대기(ARMED_SCREEN_OFF) · 잠금 대기(PAUSED_LOCKED) ·
 *    접근성 서비스 해제(onUnbind/onDestroy — `serviceUsable=false`)에서는 **즉시 해제**해 대기 중 배터리 소모가 없게 한다.
 *  · 구현은 STOP 오버레이 창(`TYPE_ACCESSIBILITY_OVERLAY`)의 `LayoutParams.flags` 에
 *    `FLAG_KEEP_SCREEN_ON` 을 토글한다 — 별도 권한 없음 · 창이 `removeViewImmediate` 되면 자동 해제.
 *    (다른 앱이 전경이어도 오버레이 창은 화면 위에 남아 있어 WindowManager 의 hold-screen 창이 된다)
 */
object KeepScreenOnPolicy {

    /** `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` (0x00000080) — 컴파일 타임 상수라 단위 테스트에서도 그대로 쓴다. */
    const val FLAG_KEEP_SCREEN_ON: Int = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

    /**
     * 이 상태에서 화면을 붙잡아야 하는가. [serviceUsable] 이 false(해제 중·미연결)면 무조건 false.
     * @param activeWindow v0.1.12 — ARMED 대기 중 명령 직후 active window 안인가([StandbyPolicy]).
     *   ARMED 라도 active window 밖(저전력 대기)이면 false.
     */
    fun shouldHold(state: AgentState, serviceUsable: Boolean = true, activeWindow: Boolean = false): Boolean {
        if (!serviceUsable) return false
        return when (state) {
            AgentState.ARMED -> activeWindow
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
    fun shouldChange(currentlyHeld: Boolean, state: AgentState, serviceUsable: Boolean = true, activeWindow: Boolean = false): Boolean =
        currentlyHeld != shouldHold(state, serviceUsable, activeWindow)

    /** `LayoutParams.flags` 에 `FLAG_KEEP_SCREEN_ON` 을 켜거나 끈 새 flags 값. */
    fun withFlag(flags: Int, hold: Boolean): Int =
        if (hold) flags or FLAG_KEEP_SCREEN_ON else flags and FLAG_KEEP_SCREEN_ON.inv()
}

/**
 * v0.1.9 A27 — 「원하는 값(desired)」과 「창에 실제 적용된 값(applied)」을 분리해 추적한다(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.8 결함: STOP 창 컨트롤러가 한 필드(`keepScreenOn`)를 원하는 값이자 적용된 값으로 썼다.
 *  `updateViewLayout` 이 실패해도 필드는 이미 바뀐 뒤라, 같은 값으로 다시 부르면 첫 줄에서 조기 반환해
 *  재시도가 영원히 일어나지 않았다(FLAG_KEEP_SCREEN_ON 이 실제로는 안 켜진 채 유지).
 *
 * v0.1.9: [setDesired] 는 바라는 값만 바꾸고, 호출자는 [needsApply] 가 true 일 때만 `updateViewLayout` 을 시도한다.
 *  성공([onApplied] true)일 때만 applied 가 desired 를 따라간다 — 실패하면 다음 통지에서 같은 값으로 다시 시도한다.
 *  창을 제거하면([onWindowRemoved]) applied 를 되돌려, 다시 붙는 창에 같은 유지 값이 반영되게 한다.
 */
class KeepScreenOnTracker {
    var desired: Boolean = false
        private set

    var applied: Boolean = false
        private set

    fun setDesired(enabled: Boolean) {
        desired = enabled
    }

    /** 지금 적용 시도가 필요한가(원하는 값 ≠ 실제 적용 값). */
    fun needsApply(): Boolean = desired != applied

    /** `updateViewLayout` 결과를 반영한다 — 성공했을 때만 applied = desired. 반환: 새 applied. */
    fun onApplied(success: Boolean): Boolean {
        if (success) applied = desired
        return applied
    }

    /** 창이 제거됨(또는 addView 실패) — 창의 플래그는 사라졌으므로 applied 를 내린다(desired 는 유지). */
    fun onWindowRemoved() {
        applied = false
    }
}
