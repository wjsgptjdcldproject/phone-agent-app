package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.7 A02 — ON 세션 시작 조건 회귀 테스트.
 * STOP 창이 실제로 붙지 않았으면(부착 실패·예기치 않은 detach) ON 을 유지하지 않는다.
 */
class SessionStartPolicyTest {

    @Test
    fun sessionStaysOnOnlyWhenStopWindowIsAttachedAndServiceUsable() {
        assertTrue(SessionStartPolicy.mayKeepSessionOn(stopWindowAttached = true, serviceUsable = true))
        assertFalse(SessionStartPolicy.mayKeepSessionOn(stopWindowAttached = false, serviceUsable = true))
        assertFalse(SessionStartPolicy.mayKeepSessionOn(stopWindowAttached = true, serviceUsable = false))
        assertFalse(SessionStartPolicy.mayKeepSessionOn(stopWindowAttached = false, serviceUsable = false))
    }

    @Test
    fun attachFailureRollsBackOnlyNonOffSessions() {
        assertTrue(SessionStartPolicy.shouldRollbackOnAttachFailure(AgentState.ARMED))
        assertTrue(SessionStartPolicy.shouldRollbackOnAttachFailure(AgentState.PAUSED_LOCKED))
        assertFalse(SessionStartPolicy.shouldRollbackOnAttachFailure(AgentState.OFF))
    }

    @Test
    fun failureMessageIsUserFacingAndMentionsStop() {
        assertTrue(SessionStartPolicy.STOP_WINDOW_FAILED_MESSAGE.contains("STOP"))
        assertTrue(SessionStartPolicy.STOP_WINDOW_FAILED_MESSAGE.contains("켜지 않았"))
    }
}
