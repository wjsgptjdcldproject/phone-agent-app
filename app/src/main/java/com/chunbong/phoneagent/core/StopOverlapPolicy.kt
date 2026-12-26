package com.chunbong.phoneagent.core

/**
 * v0.1.10 V19-F2 — 우하단 STOP 플로팅 버튼과 앱 하단 탭바의 겹침 방지(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.9 실측(diag_03 · 1440×3120 · density 3.75):
 *  · STOP 창  210×210 @(1170, 2670) = 화면 오른쪽 16dp · 내비 인셋 위 16dp, 한 변 56dp
 *  · 탭바     y 2670..2895 · 4번째 「테마/설정」 셀 x 1053.8..1365 (중심 1209 가 STOP 창 안)
 *  → 탭하려다 STOP(세션 종료)이 발동하는 62.7% 가림.
 *
 * v0.1.10: STOP 이 떠 있는 세션 상태에서는 탭바 아래 여유를 STOP 한 변+여백(72dp)만큼 더 둔다.
 *  → 탭바가 STOP 위로 올라가고, 탭 4개는 폭·글자를 그대로 유지한다(우측 여백 축소안은 글자가 잘림).
 *  · STOP 창을 앱 바깥(다른 앱 화면)에서 위로 올리는 안은 쓰지 않는다 — STOP 은 다른 앱의 우하단
 *    조작 대상과 겹침 판정(StopSnapPlanner)을 하므로 기본 위치를 바꾸면 전 앱에 영향이 간다.
 */
object StopOverlapPolicy {
    /** STOP 창 오른쪽·아래 여백(dp) — StopSnapPlanner margin = 16dp. */
    const val STOP_MARGIN_DP = 16
    /** STOP 창 한 변(dp) — AgentAccessibilityService.STOP_SIZE_DP = 56dp. */
    const val STOP_SIZE_DP = 56
    /** 겹침 없이 탭바를 STOP 위로 올리는 데 필요한 추가 여유(16 + 56 = 72dp). */
    const val STOP_RESERVE_DP = STOP_MARGIN_DP + STOP_SIZE_DP
    /** 기본 탭바 아래 여백(dp) — OFF·STOPPED. */
    const val TAB_BAR_BOTTOM_DP = 12
    /** STOP 위에 탭바를 올렸을 때 STOP 과의 간격(dp) — 기본 12dp 와 동일하게 둔다. */
    const val TAB_BAR_GAP_DP = 12

    /**
     * STOP 창이 실제로 떠 있는 상태인가 — 컨트롤러가 stopWindow.show()/hide() 하는 세션 상태.
     *  · ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM → 표시
     *  · OFF · STOPPED → 없음 · ARMED_SCREEN_OFF · PAUSED_LOCKED → 화면 꺼짐·잠금으로 숨김(앱 UI 도 안 보임)
     */
    fun stopVisible(state: AgentState): Boolean =
        state == AgentState.ARMED || state.isRunning || state == AgentState.CONFIRM

    /**
     * 탭바 Row 의 `padding(bottom = …)` 값(dp).
     * STOP 이 떠 있을 때: STOP 위쪽 끝(내비 인셋 + 16 + 56 = 72dp)보다 12dp 위에 탭바 아래 끝을 둔다 → 84dp.
     */
    fun tabBarBottomPaddingDp(state: AgentState): Int =
        if (stopVisible(state)) STOP_RESERVE_DP + TAB_BAR_GAP_DP else TAB_BAR_BOTTOM_DP
}
