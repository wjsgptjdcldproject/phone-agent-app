package com.chunbong.phoneagent.core

/**
 * v0.1.11 — STOP 오버레이와 앱 하단 탭바의 겹침 방지(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.10 V19-F2: STOP 이 우하단(내비 인셋 위 16dp · 56dp)에 떠 있어서 ON 세션(ARMED·PREVIEW·ACTING·VERIFYING·CONFIRM)에는
 *  탭바 아래 여유를 72dp 더 둬(총 84dp) 탭바 전체를 STOP 위로 올렸다.
 * v0.1.11: STOP 이 **우측 상단 엣지 숨김형 핸들**(StopRevealPolicy)로 이동해 하단 탭바와 절대 겹치지 않는다.
 *  → 하단 STOP 예약 72dp 는 0dp 로 되돌리고, 탭바는 모든 상태에서 기본 아래 여백 12dp 만 둔다(탭바 복원).
 *  기하상 겹침 0 은 StopOverlapPolicyTest 가 S24U 실측 기하 · 흔한 해상도 조합으로 고정한다.
 */
object StopOverlapPolicy {
    /** 기본 탭바 아래 여백(dp) — 모든 상태 공통. */
    const val TAB_BAR_BOTTOM_DP = 12
    /** v0.1.11 — STOP 이 하단에 없으므로 STOP 을 위해 더 비우는 여유는 0dp. */
    const val TAB_BAR_STOP_RESERVE_DP = 0

    /**
     * STOP 창이 실제로 떠 있는 상태인가 — 우측 상단 엣지 핸들(접힘/펼침 무관).
     *  · ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM → 표시
     *  · OFF · STOPPED → 없음 · ARMED_SCREEN_OFF · PAUSED_LOCKED → 화면 꺼짐·잠금으로 숨김(앱 UI 도 안 보임)
     */
    fun stopVisible(state: AgentState): Boolean =
        state == AgentState.ARMED || state.isRunning || state == AgentState.CONFIRM

    /** STOP 을 위해 하단에 더 비워 두는 여유(dp) — v0.1.11 0dp. */
    @Suppress("UNUSED_PARAMETER")
    fun tabBarStopReserveDp(state: AgentState): Int = TAB_BAR_STOP_RESERVE_DP

    /** 탭바 Row 의 `padding(bottom = …)` 값(dp) — v0.1.11 모든 상태에서 기본 12dp. */
    @Suppress("UNUSED_PARAMETER")
    fun tabBarBottomPaddingDp(state: AgentState): Int = TAB_BAR_STOP_RESERVE_DP + TAB_BAR_BOTTOM_DP
}
