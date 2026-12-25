package com.chunbong.phoneagent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.1.6 PA-6 — tree/screenshot/status 관찰 조회도 활동으로 집계해 관찰 중 자동 OFF 를 막는다. */
class ObservationActivityTest {

    @Test
    fun observationMethodsCountAsActivity() {
        assertTrue(ObservationActivity.countsAsActivity("tree"))
        assertTrue(ObservationActivity.countsAsActivity("screenshot"))
        assertTrue(ObservationActivity.countsAsActivity("status"))
        assertFalse(ObservationActivity.countsAsActivity("tap"))
        assertFalse(ObservationActivity.countsAsActivity("stop"))
        assertFalse(ObservationActivity.countsAsActivity(""))
    }

    @Test
    fun repeatedObservationKeepsSessionFromAutoOff() {
        var now = 0L
        val sm = AgentStateMachine { now }
        sm.onEvent(AgentEvent.PHONE_TURN_ON, now)
        val idle = 15 * 60_000L
        // 14분 시점: 아직 여유
        now = 14 * 60_000L
        assertFalse(sm.isIdleTimeoutDue(now, idle))
        // 14분 시점에 tree 조회 → markActivity (컨트롤러 handleRequest 의 PA-6 경로)
        if (ObservationActivity.countsAsActivity("tree")) sm.markActivity(now)
        // 원래 자동 OFF 시각(15분)이 지나도 관찰 중이므로 아직 OFF 아님
        now = 15 * 60_000L + 1
        assertFalse(sm.isIdleTimeoutDue(now, idle))
        // 마지막 관찰(14분)로부터 15분이 지나면 자동 OFF
        now = 14 * 60_000L + idle
        assertTrue(sm.isIdleTimeoutDue(now, idle))
    }
}
