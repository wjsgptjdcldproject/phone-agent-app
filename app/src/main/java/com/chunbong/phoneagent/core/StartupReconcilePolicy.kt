package com.chunbong.phoneagent.core

/**
 * v0.1.9 — 프로세스 재생성 직후 저장값 정리 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.8 결함: `AppSettings.agentOn` 은 쓰기만 하고 읽는 곳이 없었다. 프로세스가 재생성되면 상태기계는 항상 OFF 로
 * 시작하는데 저장값은 true 로 남아, 「꺼짐」인데 저장만 켜짐인 유령 값이 됐다.
 * 해석: 세션은 폰 ON 스위치(사용자 동의)로만 시작한다 — 기동 직후 저장값은 실제 상태(OFF)에 맞춘다.
 */
object StartupReconcilePolicy {

    /** 저장된 agentOn 이 실제 상태와 어긋나 정리해야 하는가(저장 true + 상태 OFF). */
    fun shouldClear(savedAgentOn: Boolean, actualState: AgentState): Boolean =
        savedAgentOn && actualState == AgentState.OFF

    /** 정리 후 저장할 agentOn 값 — 항상 기동 직후 실제 상태를 따른다. */
    fun reconciled(savedAgentOn: Boolean, actualState: AgentState): Boolean =
        if (shouldClear(savedAgentOn, actualState)) false else savedAgentOn
}
