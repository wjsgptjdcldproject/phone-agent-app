package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A16 — 전경 서비스(FGS) 시작 접수·승격 결과 정책.
 */
class ForegroundStartPolicyTest {

    @Test
    fun rejectedOrFailedOrTimedOutMustRollBack() {
        assertTrue(ForegroundStartPolicy.shouldRollback(ForegroundStartPolicy.Result.REJECTED))
        assertTrue(ForegroundStartPolicy.shouldRollback(ForegroundStartPolicy.Result.PROMOTE_FAILED))
        assertTrue(ForegroundStartPolicy.shouldRollback(ForegroundStartPolicy.Result.TIMEOUT))
        assertFalse(ForegroundStartPolicy.shouldRollback(ForegroundStartPolicy.Result.ACCEPTED))
        assertFalse(ForegroundStartPolicy.shouldRollback(ForegroundStartPolicy.Result.PROMOTED))
    }

    @Test
    fun connectOnlyAfterPromotionWhileSessionIsArmedFamily() {
        assertTrue(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.ARMED))
        assertTrue(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.PREVIEW))
        assertFalse(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.OFF))
        assertFalse(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.STOPPED))
        assertFalse(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.ARMED_SCREEN_OFF))
        assertFalse(ForegroundStartPolicy.shouldConnectAfterPromotion(AgentState.PAUSED_LOCKED))
    }

    @Test
    fun timeoutRollsBackOnlyWhenNotYetPromotedAndSessionAlive() {
        assertTrue(ForegroundStartPolicy.shouldRollbackOnTimeout(promoted = false, state = AgentState.ARMED))
        assertTrue(ForegroundStartPolicy.shouldRollbackOnTimeout(promoted = false, state = AgentState.ARMED_SCREEN_OFF))
        // 이미 승격 이벤트를 받았으면 시간 초과로 롤백하지 않는다.
        assertFalse(ForegroundStartPolicy.shouldRollbackOnTimeout(promoted = true, state = AgentState.ARMED))
        // 이미 OFF·STOPPED 면 할 일 없다.
        assertFalse(ForegroundStartPolicy.shouldRollbackOnTimeout(promoted = false, state = AgentState.OFF))
        assertFalse(ForegroundStartPolicy.shouldRollbackOnTimeout(promoted = false, state = AgentState.STOPPED))
    }

    @Test
    fun timeoutIsBoundedAndMessageIsUserFacing() {
        assertEquals(3_000L, ForegroundStartPolicy.START_TIMEOUT_MS)
        assertTrue(ForegroundStartPolicy.FGS_FAILED_MESSAGE.contains("세션 알림"))
    }
}
