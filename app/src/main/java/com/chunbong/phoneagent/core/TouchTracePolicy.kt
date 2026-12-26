package com.chunbong.phoneagent.core

/**
 * v0.2.1 — **터치 흔적(글래스/글로우 포인터 + 2중 리플) 시각 타임라인**(순수 로직 · 단위 테스트 대상).
 *
 * 혜성 님 확정 UX(2026-12-26): `"네가 어딜 터치하는지 커서나 애니메이션이 나왔으면 좋겠다니까. 지금 아일랜드 깔끔하게
 * 잘 꾸몄잖아. 그처럼 말이야."` · `"그것도 제작에 넣어 줘."`
 *
 * 설계 원칙 — **실행 속도와 시각 잔상을 완전히 분리한다**:
 *  · 동작 실행 타임라인(고속 모드 리드 80ms · 재확인 40ms · 고정 650ms 대기 0)은 **그대로**다 — 이 정책은 실행 지연을
 *    1ms도 늘리지 않는다. 탭은 예전처럼 리드타임이 끝나는 순간(`tapAtMs = leadMs`) 실행된다.
 *  · 유리판(글래스 오버레이)은 탭 뒤에도 **눈으로 따라갈 수 있는 0.85~1.1초** [TOTAL_VISIBLE_MS] 동안 남는다:
 *    ① 빠른 등장(0 → [APPEAR_MS] 스케일 인) ② 탭 순간([tapAtMs])에 글래스 점 플래시 + 리플 시작
 *    ③ 2중 링이 바깥으로 퍼짐(글로우) ④ [fadeStartMs] → [fadeEndMs] 부드러운 페이드아웃.
 *  · 다음 터치가 오면 컨트롤러가 새 표시 세대(`showSeq`)로 이전 잔상을 깔끔히 갈아 끼운다(이전 유리판을 끄지 않는다 — F1).
 *
 * 타임라인(예, 고속 모드 lead 80ms · 기본 리플 400ms):
 *  0     80           152          480                    650              950ms
 *  |등장|플래시·리플①→|리플②→…………………………| 페이드아웃(300ms) | 종료 → 60ms 뒤 창 제거
 */
object TouchTracePolicy {

    /** 유리판 전체 가시 시간(ms) — 0.85~1.1초 범위의 정본값. */
    const val TOTAL_VISIBLE_MS = 950L
    const val MIN_VISIBLE_MS = 850L
    const val MAX_VISIBLE_MS = 1100L

    /** 포인터가 빠르게 나타나는 시간(스케일 인). */
    const val APPEAR_MS = 90L

    /** 부드러운 페이드아웃 길이(ms) — [TOTAL_VISIBLE_MS] 의 끝에서 이만큼 전부터 시작. */
    const val FADE_OUT_MS = 300L

    /** 리플 한 주기 최대 길이(ms). */
    const val RING_CYCLE_MAX_MS = 520L

    /** 둘째 링이 늦게 출발하는 비율(첫 링 길이 대비). */
    const val RING_SECOND_DELAY_RATIO = 0.18f

    /** 탭 순간 글래스 점 플래시가 사그라드는 시간(ms). */
    const val FLASH_MS = 240L

    /** 리드타임이 아무리 길어도 남겨 둬야 하는 최소 꼬리(ms). */
    private const val MIN_TAIL_MS = 500L

    /** 표시 1회의 타임라인. */
    data class Plan(
        val totalMs: Long,
        val tapAtMs: Long,
        val appearMs: Long,
        val fadeStartMs: Long,
        val fadeEndMs: Long,
        val ring1StartMs: Long,
        val ring1DurationMs: Long,
        val ring2StartMs: Long,
        val ring2DurationMs: Long,
    )

    /** 링 1개 — 시작 시각·길이·반지름(dp)·불투명도. */
    data class Ring(
        val startMs: Long,
        val durationMs: Long,
        val fromDp: Float,
        val toDp: Float,
        val alpha: Float,
    )

    /**
     * 타임라인을 만든다.
     * @param leadMs 실행 리드타임(일반 250 · 고속 80) — 이 시점에 탭이 실행된다(실행 타임라인은 바뀌지 않는다).
     * @param preferredRippleMs 테마의 리플 속도(기본 400) — 360..[RING_CYCLE_MAX_MS] 로 다듬어 쓴다.
     */
    fun plan(leadMs: Long, preferredRippleMs: Long = 400L): Plan {
        val lead = leadMs.coerceIn(0L, TOTAL_VISIBLE_MS - MIN_TAIL_MS)
        val fadeStart = TOTAL_VISIBLE_MS - FADE_OUT_MS
        val rippleBudget = (fadeStart - lead).coerceAtLeast(180L)
        val pref = preferredRippleMs.coerceIn(360L, RING_CYCLE_MAX_MS)
        val r1 = minOf(pref, rippleBudget)
        val delay = (r1 * RING_SECOND_DELAY_RATIO).toLong().coerceAtLeast(40L)
        val r2 = minOf(r1 + r1 * 15L / 100L, rippleBudget - delay).coerceAtLeast(160L)
        return Plan(
            totalMs = TOTAL_VISIBLE_MS,
            tapAtMs = lead,
            appearMs = APPEAR_MS,
            fadeStartMs = fadeStart,
            fadeEndMs = TOTAL_VISIBLE_MS,
            ring1StartMs = lead,
            ring1DurationMs = r1,
            ring2StartMs = lead + delay,
            ring2DurationMs = r2,
        )
    }

    /**
     * 리플 링 목록 — `count` 는 테마의 `rippleRings`(1~3). 기본 2개가 「2중 퍼지는 링」.
     * 첫 링은 액센트, 둘째 링은 더 넓고 옅게(입체감), 셋째 링은 있으면 가장 옅게.
     */
    fun rings(plan: Plan, count: Int = 2): List<Ring> {
        val n = count.coerceIn(1, 3)
        val delay = (plan.ring2StartMs - plan.tapAtMs).coerceAtLeast(0L)
        val out = ArrayList<Ring>(n)
        out.add(Ring(plan.ring1StartMs, plan.ring1DurationMs, 12f, 56f, 0.95f))
        if (n >= 2) out.add(Ring(plan.ring2StartMs, plan.ring2DurationMs, 10f, 82f, 0.72f))
        if (n >= 3) {
            out.add(
                Ring(
                    startMs = plan.ring2StartMs + delay,
                    durationMs = (plan.ring2DurationMs * 85L / 100L).coerceAtLeast(120L),
                    fromDp = 8f,
                    toDp = 102f,
                    alpha = 0.5f,
                )
            )
        }
        return out
    }

    /** 등장 스케일 — 0.55 → 1.0 (easeOutBack 미세 오버슈트 뒤 안착). */
    fun appearScale(elapsedMs: Long, appearMs: Long = APPEAR_MS): Float {
        val t = (elapsedMs.toFloat() / appearMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val p = t - 1f
        val eased = 1f + c3 * p * p * p + c1 * p * p
        return 0.55f + 0.45f * eased
    }

    /** 링 진행 0..1 — 시작 전이면 0, 끝나면 1. */
    fun ringProgress(elapsedMs: Long, startMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 1f
        return ((elapsedMs - startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** 링이 아직 그려지는 중인가(시작 전·종료 뒤면 false). */
    fun ringActive(elapsedMs: Long, startMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && elapsedMs >= startMs && elapsedMs < startMs + durationMs

    /** 페이드아웃 진행 0..1 (fadeStart 이전 0, fadeEnd 이후 1). */
    fun fadeProgress(elapsedMs: Long, plan: Plan): Float {
        val span = (plan.fadeEndMs - plan.fadeStartMs).coerceAtLeast(1L)
        return ((elapsedMs - plan.fadeStartMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    /** 전체 불투명도 — 페이드아웃 구간에서 smoothstep 으로 부드럽게 0 이 된다. */
    fun globalAlpha(elapsedMs: Long, plan: Plan): Float {
        val f = fadeProgress(elapsedMs, plan)
        val smooth = f * f * (3f - 2f * f)
        return 1f - smooth
    }

    /** 탭 순간 글래스 점 플래시 — 탭 직전 0, 탭 순간 1, [FLASH_MS] 뒤 0. */
    fun tapFlash(elapsedMs: Long, plan: Plan): Float {
        val dt = elapsedMs - plan.tapAtMs
        if (dt < 0L) return 0f
        return (1f - dt.toFloat() / FLASH_MS.toFloat()).coerceIn(0f, 1f)
    }

    /** 아직 애니메이션이 끝나지 않았는가(끝나면 컨트롤러가 잠시 뒤 창을 내린다). */
    fun isActive(elapsedMs: Long, plan: Plan): Boolean = elapsedMs < plan.totalMs

    /** 실행 타임라인 불변 — 고속 모드 리드(80ms)는 이 정책이 줄이지 않는다(실행과 시각 잔상 분리). */
    fun executionLeadUnchanged(leadMs: Long, plan: Plan): Boolean = plan.tapAtMs == leadMs.coerceIn(0L, TOTAL_VISIBLE_MS - MIN_TAIL_MS)
}
