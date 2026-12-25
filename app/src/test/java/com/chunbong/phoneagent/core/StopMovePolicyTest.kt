package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.7 A07 — STOP 스냅 이동 대기 정책 회귀 테스트.
 * 이전 동작의 「기본 위치 복귀」 예약·다른 이동·hide 가 다음 이동 대기를 끊어 PREVIEW 고착이 나던 결함.
 */
class StopMovePolicyTest {

    @Test
    fun waitingHasBoundedTimeoutWithGrace() {
        assertEquals(120L + StopMovePolicy.TIMEOUT_GRACE_MS, StopMovePolicy.waitTimeoutMs(120))
        assertEquals(StopMovePolicy.TIMEOUT_GRACE_MS, StopMovePolicy.waitTimeoutMs(0))
        assertEquals(StopMovePolicy.TIMEOUT_GRACE_MS, StopMovePolicy.waitTimeoutMs(-10))
        assertTrue(StopMovePolicy.waitTimeoutMs(120) > 120L)
    }

    @Test
    fun dispatchOnlyAfterArrival() {
        assertTrue(StopMovePolicy.mayDispatchAfterMove(true))
        assertFalse(StopMovePolicy.mayDispatchAfterMove(false))
    }

    @Test
    fun awaiterCompletesExactlyOnce() {
        val seen = ArrayList<Boolean>()
        val a = PendingMoveAwaiter()
        a.await { seen.add(it) }
        assertTrue(a.isWaiting())
        a.complete(true)
        a.complete(false)   // 중복·늦은 콜백은 무시
        assertEquals(listOf(true), seen)
        assertFalse(a.isWaiting())
    }

    @Test
    fun supersededMoveCompletesPreviousAsNotArrivedOnce() {
        val first = ArrayList<Boolean>()
        val second = ArrayList<Boolean>()
        val a = PendingMoveAwaiter()
        a.await { first.add(it) }
        // 새 이동(또는 hide)이 이전 대기를 대체 — 이전 대기는 '미도착(false)'으로 정확히 한 번 깨운다
        a.await { second.add(it) }
        assertEquals(listOf(false), first)
        a.complete(true)
        assertEquals(listOf(true), second)
        assertEquals(1, first.size)
    }

    @Test
    fun supersedeAloneWakesPendingWaiterAsNotArrived() {
        // hide() 는 moveTo 를 거치지 않고 대기를 푼다 — 영원히 안 끝나는 suspend 0
        val seen = ArrayList<Boolean>()
        val a = PendingMoveAwaiter()
        a.await { seen.add(it) }
        a.supersede()
        a.supersede()
        assertEquals(listOf(false), seen)
        assertFalse(a.isWaiting())
    }

    @Test
    fun completeWithoutWaiterIsNoOp() {
        val a = PendingMoveAwaiter()
        a.complete(true)
        a.supersede()
        assertFalse(a.isWaiting())
    }
}
