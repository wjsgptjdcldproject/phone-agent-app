package com.chunbong.phoneagent.security

import java.util.concurrent.atomic.AtomicLong

/**
 * STOP 하드 킬(단일 경로)의 논리 핵심.
 * · `stop()` 은 실행 세대를 무효화하고 STOPPED 를 세운다 → 이후 `beginAction()` 은 새 동작을 하나도 내주지 않는다.
 * · 재무장은 폰 스위치(`rearm()`)로만 한다.
 * 기준: "STOP 후 새 동작 0건".
 */
class KillSwitch {
    private val generation = AtomicLong(0L)

    @Volatile
    var stopped: Boolean = false
        private set

    fun generation(): Long = generation.get()

    /** 새 동작의 세대를 발급한다. STOP 상태면 null(새 동작 0건). */
    fun beginAction(): Long? = if (stopped) null else generation.get()

    /** 이 세대가 아직 유효한가(그 사이 STOP 이 났다면 false). */
    fun isCurrent(gen: Long): Boolean = !stopped && generation.get() == gen

    /** STOP — 어떤 경로든 이 함수 하나로 모인다. 새 세대 번호를 반환. */
    fun stop(): Long {
        stopped = true
        return generation.incrementAndGet()
    }

    /**
     * 진행 중인 동작만 무효화한다(v0.1.4 후속) — STOP 은 아니다(`stopped` 는 그대로 두고 세대만 올린다).
     * 요청 처리 중 내부 오류로 상태를 ARMED 로 되돌릴 때, 이미 시작된 리드타임 파이프라인이
     * 이어서 제스처를 실행하지 않게 한다. `stopped=false` 이므로 새 동작은 계속 받을 수 있다.
     */
    fun cancelRunning(): Long = generation.incrementAndGet()

    /** 폰 스위치의 ON 에서만 호출. */
    fun rearm(onPhoneSwitch: Boolean) {
        if (!onPhoneSwitch) return
        stopped = false
    }
}
