package com.chunbong.phoneagent.core

/**
 * v0.2.0 — 「고속 모드」 타이밍 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.13 실측(SM_S928N): `tap_node` 872~1499ms — 약 650~700ms 가 우리 코드가 스스로 만든 대기
 * (`POST_VERIFY_AT_MS = 650` 고정 대기 + 100ms 폴링 + 같은 트리 5~6회 재읽기)였다.
 *
 * v0.2.0 해석:
 *  · 고속 모드 = **폰 로컬 설정**(`AppSettings.fastMode`, 설정 탭 토글) **또는** 세션 토글(`session_start` 의 `fast_mode`).
 *    · 원격 `status`/`tree` 등으로 설정 값을 바꿀 수는 없다(설정은 폰 화면에서만).
 *    · 세션 토글은 그 작업 세션이 끝나면 사라진다(세션 동안만).
 *  · 일반 모드(기본): 기존 v0.1.13 타임라인 그대로 — 리드 250ms · 재확인 270ms · 후검증 650ms + 폴링 100ms/최대 800ms.
 *  · 고속 모드: 리드 80ms · 재확인 40ms · **고정 650ms 대기 제거**(이벤트 기반 settle, 최대 350ms) · 폴링 40ms ·
 *    같은 스냅샷 재사용 허용(≤120ms). STOP·재검증·가드·시각화 불변식은 그대로다(리드타임만 폰 로컬 토글로 짧아진다).
 *  · 목표: `tap_node` 180~330ms (실기기 재측정 전 모델 산정치).
 */
data class ActionTiming(
    /** 첫 프레임 커밋 뒤 실제 동작까지 최소 선행 노출(ms). */
    val leadMs: Long,
    /** 리드타임 중 재확인 시점(커밋 기준 ms). */
    val reconfirmAtMs: Long,
    /** 후검증 고정 대기(커밋 기준 ms) · 0 = 고정 대기 없음(이벤트 기반 즉시 판정). */
    val postVerifyAtMs: Long,
    /** 후검증 관측 최대 시간(ms). */
    val observeTimeoutMs: Long,
    /** 후검증 관측 재시도 간격(ms). */
    val observeIntervalMs: Long,
    /** 화면 이벤트 뒤 안정(quiet) 판정까지 기다리는 시간(ms). */
    val quietMs: Long,
    /** 이 나이(ms) 이하의 화면 스냅샷은 다시 읽지 않고 재사용한다(중복 재읽기 5~6회 → 1회). */
    val reuseSnapshotMs: Long,
    /** 고속 모드 여부(진단·상태 응답용). */
    val fast: Boolean,
)

object FastModePolicy {
    /** 고속 모드 리드타임(ms) — 폰 로컬 토글에서만 적용된다(원격 변경 불가). */
    const val FAST_LEAD_TIME_MS = 80L
    /** 고속 모드 재확인 시점(커밋 기준 ms) — 리드 80ms 안에 재확인이 끝난다. */
    const val FAST_RECONFIRM_AT_MS = 40L
    /** 고속 모드 후검증 관측 최대 시간(ms) — 이벤트 기반 settle(quiet 60ms)이 먼저 끝낸다. */
    const val FAST_OBSERVE_TIMEOUT_MS = 350L
    const val FAST_OBSERVE_INTERVAL_MS = 40L
    const val FAST_QUIET_MS = 60L
    const val FAST_REUSE_SNAPSHOT_MS = 120L

    /** 일반 모드 — v0.1.13 과 동일한 값(Guardrails 정본). */
    val NORMAL = ActionTiming(
        leadMs = Guardrails.LEAD_TIME_MS,
        reconfirmAtMs = Guardrails.RECONFIRM_AT_MS,
        postVerifyAtMs = Guardrails.POST_VERIFY_AT_MS,
        observeTimeoutMs = 800L,
        observeIntervalMs = 100L,
        quietMs = 100L,
        reuseSnapshotMs = 0L,
        fast = false,
    )

    /** 고속 모드 — 고정 650ms 대기 제거 · 중복 재읽기 축소. */
    val FAST = ActionTiming(
        leadMs = FAST_LEAD_TIME_MS,
        reconfirmAtMs = FAST_RECONFIRM_AT_MS,
        postVerifyAtMs = 0L,
        observeTimeoutMs = FAST_OBSERVE_TIMEOUT_MS,
        observeIntervalMs = FAST_OBSERVE_INTERVAL_MS,
        quietMs = FAST_QUIET_MS,
        reuseSnapshotMs = FAST_REUSE_SNAPSHOT_MS,
        fast = true,
    )

    /**
     * 지금 이 명령이 고속 모드로 실행되는가.
     *  · 세션 토글(`sessionFastMode`)이 설정되어 있으면 그것이 우선(그 세션 동안만).
     *  · 없으면 폰 로컬 설정(`settingsFastMode`).
     */
    fun resolve(settingsFastMode: Boolean, sessionFastMode: Boolean?): Boolean =
        sessionFastMode ?: settingsFastMode

    fun timingOf(fast: Boolean): ActionTiming = if (fast) FAST else NORMAL

    fun timingFor(settingsFastMode: Boolean, sessionFastMode: Boolean?): ActionTiming =
        timingOf(resolve(settingsFastMode, sessionFastMode))

    /** 이 타임라인이 기본 안전 불변식(리드 ≥ 200ms)을 유지하는가 — 일반 모드만 true. */
    fun keepsFullLead(timing: ActionTiming): Boolean = timing.leadMs >= Guardrails.LEAD_TIME_MIN_MS
}
