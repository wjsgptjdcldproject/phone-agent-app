package com.chunbong.phoneagent.core

/**
 * v0.1.7 A02 — ON 세션 시작 조건 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 까지의 결함: `StopWindowController.show()` 가 addView 실패·좌표 계획 없음에서 조용히 반환(Unit)했고
 *  `resumeSession()` 은 그 결과와 무관하게 WSS 를 연결했다 → 화면의 즉시 중단 수단(STOP)과 화면 유지 창이
 *  없는 상태로 원격 조작이 가능했다.
 *
 * v0.1.7 해석: STOP 창이 **실제로 부착됐을 때만** ON 세션을 유지한다. 부착 실패·예기치 않은 detach 는
 *  세션을 OFF 로 롤백하고 사용자에게 오류를 보여 준다.
 */
object SessionStartPolicy {
    /** 사용자에게 보여 주는 ON 실패 문구(STOP 창 부착 실패). */
    const val STOP_WINDOW_FAILED_MESSAGE = "STOP 버튼을 화면에 띄우지 못해 켜지 않았어요. 다시 시도해 주세요."

    /** STOP 창이 붙고 서비스가 아직 살아 있을 때만 ON 세션을 유지한다. */
    fun mayKeepSessionOn(stopWindowAttached: Boolean, serviceUsable: Boolean): Boolean =
        stopWindowAttached && serviceUsable

    /** 부착 실패 시 상태를 되돌려야 하는가 — ON 이던 세션은 OFF 로 롤백한다. */
    fun shouldRollbackOnAttachFailure(state: AgentState): Boolean = state != AgentState.OFF
}
