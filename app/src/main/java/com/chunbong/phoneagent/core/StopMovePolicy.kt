package com.chunbong.phoneagent.core

/**
 * v0.1.7 A07 — STOP 스냅 이동 대기 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 까지의 결함:
 *  · 앞 동작이 끝나며 예약한 「기본 위치 복귀」(1.5초 뒤 `returnRunnable`)가 다음 동작의 스냅 이동과 겹치면,
 *    복귀 이동이 `moveGeneration` 을 올려 이전 이동의 `onAnimationEnd` 가 영영 불리지 않았다.
 *    → `suspendUntilMoved` 가 끝나지 않아 파이프라인이 PREVIEW 에서 멈춘 채 busy 로 고착됐다.
 *  · `show`·`hide`·다른 `moveTo` 로 대기가 교체·소멸돼도 대기자가 풀리지 않았고 제한 시간도 없었다.
 *
 * v0.1.7 해석:
 *  · 새 스냅 이동은 예약된 복귀를 먼저 취소하고, 대기 중이던 이전 이동 완료 콜백을 **정확히 한 번** 「미도착(false)」으로
 *    깨운다([PendingMoveAwaiter]). `hide()` 에서도 같은 방식으로 깨운다.
 *  · 이동 대기에는 제한 시간(애니메이션 길이 + 여유)을 두고, 시간 초과·미도착이면 동작을 거절한다(탭 0).
 */
object StopMovePolicy {
    /** 이동 애니메이션 길이에 더하는 대기 여유(ms). */
    const val TIMEOUT_GRACE_MS = 400L

    /** 이 이동이 도착하기까지 기다리는 최대 시간(ms). */
    fun waitTimeoutMs(animateMs: Int): Long = animateMs.coerceAtLeast(0).toLong() + TIMEOUT_GRACE_MS

    /** 이동이 끝난 뒤 실제 동작으로 진행해도 되는가 — 도착했을 때만. */
    fun mayDispatchAfterMove(arrived: Boolean): Boolean = arrived
}

/**
 * 대기 중인 완료 콜백을 **정확히 한 번만** 깨우는 홀더(순수 로직).
 * · [await] 로 새 대기를 등록하면 기존 대기는 「미도착(false)」으로 한 번 깨운다.
 * · [complete] 는 대기가 있을 때만 한 번 부르고 지운다(중복 호출 무시).
 */
class PendingMoveAwaiter {
    private var pending: ((Boolean) -> Unit)? = null

    fun await(callback: (Boolean) -> Unit) {
        supersede()
        pending = callback
    }

    fun complete(arrived: Boolean) {
        val cb = pending ?: return
        pending = null
        cb(arrived)
    }

    /** 대기 중인 콜백이 있으면 미도착(false)으로 깨운다. */
    fun supersede() = complete(false)

    fun isWaiting(): Boolean = pending != null
}
