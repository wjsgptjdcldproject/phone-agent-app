package com.chunbong.phoneagent.core

/**
 * v0.1.6 PA-6 — 관찰 조회 활동 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.5 결함: `tree` · `screenshot` · `status` 처럼 화면을 바꾸지 않는 조회만 반복하는 원격 세션은
 *  `markActivity()` 를 한 번도 부르지 않아 「무동작」으로 오판돼 자동 OFF(기본 15분)에 끊겼다.
 * v0.1.6: 관찰 조회 메서드도 활동으로 집계해 관찰 중에는 자동 OFF 되지 않게 한다.
 *
 * (참고: `long_press` 는 v1 METHOD(`Protocol.METHODS`)가 아니라 이 컨트롤러의 분기에 도달하지 않는다 — docs/PROTOCOL.md §4)
 */
object ObservationActivity {
    /** 활동으로 집계하는 관찰 조회 메서드. v0.2.5 — 폰 내부 대기(wait_for_text · wait_idle)도 관찰 활동. */
    val METHODS: Set<String> = setOf("tree", "screenshot", "status", "wait_for_text", "wait_idle")

    fun countsAsActivity(method: String): Boolean = method in METHODS
}
