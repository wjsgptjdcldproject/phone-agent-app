package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.security.KillSwitch

/**
 * v0.1.6 PA-5 → v0.1.7 A01 — 세션 종료·중단 경로의 진행 세대 무효화 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.5 결함: `setAgentOn(false)` 와 `unpair()` 가 상태기계·세션만 정리하고 `killSwitch` 세대를 건드리지 않아,
 *  리드타임(250ms) 도중 사용자가 「에이전트 끄기」·「페어링 해제」를 누르면 진행 중 파이프라인이
 *  `killSwitch.isCurrent(generation)` 를 통과해 계속 진행할 수 있었다.
 * v0.1.6: STOP(`stopAll`)과 같은 무효화 규칙(`KillSwitch.stop()` — stopped 세움 + 세대 증가)을 적용한다.
 *  재무장은 여전히 폰 ON 스위치(`rearm(onPhoneSwitch = true)`)로만 한다.
 *
 * v0.1.7 A01: **화면 꺼짐·잠금**처럼 세션을 STOPPED 로 만들지 않는 일시 중단 전이에서도 진행 중 동작을 끊어야 한다.
 *  이 경우엔 [abortInFlight] — 세대만 올리고(`cancelRunning`, stopped 는 세우지 않음) 화면이 돌아왔을 때
 *  재무장 없이 계속 받는다.
 */
object SessionEndPolicy {
    /** OFF·페어링 해제·STOP — STOP 규칙(stopped 세움 + 세대 증가). 폰 ON 스위치로만 재무장. */
    fun invalidateInFlight(killSwitch: KillSwitch): Long = killSwitch.stop()

    /** 화면 꺼짐·잠금 등 일시 중단 — 진행 중 동작만 무효화(세대 증가). stopped 는 세우지 않는다. */
    fun abortInFlight(killSwitch: KillSwitch): Long = killSwitch.cancelRunning()
}
