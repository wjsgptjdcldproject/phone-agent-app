package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A12 — 승인 대기 중간 응답(command id)과 최종 결과 응답(operation_id)을 구분한다.
 */
class ConfirmOperationPolicyTest {

    private fun field(obj: kotlinx.serialization.json.JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.content

    private fun bool(obj: kotlinx.serialization.json.JsonObject, key: String): Boolean? =
        (obj[key] as? JsonPrimitive)?.booleanOrNull

    @Test
    fun operationIdIsDistinctFromCommandId() {
        val opId = ConfirmOperationPolicy.newOperationId("abc123")
        assertEquals("op-abc123", opId)
        assertTrue(opId.startsWith(ConfirmOperationPolicy.OPERATION_ID_PREFIX))
        assertNotEquals("cmd-1", opId)
    }

    @Test
    fun pendingResultCarriesOperationIdExpiryAndMethodWithoutClaimingSuccess() {
        val r = ConfirmOperationPolicy.pendingResult(
            operationId = "op-1", commandId = "cmd-1", method = "tap", expiresAtMs = 1_766_000_000_000L,
        )
        assertEquals("false", field(r, "ok"))
        assertEquals("false", field(r, "verified"))
        assertEquals("true", field(r, "pending"))
        assertEquals("pending_confirm", field(r, "state"))
        assertEquals("op-1", field(r, "operation_id"))
        assertEquals("cmd-1", field(r, "command_id"))
        assertEquals("tap", field(r, "method"))
        assertEquals(1_766_000_000_000L, (r["expires_at_ms"] as? JsonPrimitive)?.longOrNull)
        assertEquals("confirm_needed", field(r, "error"))
        assertEquals("confirm_required", field(r, "evidence"))
        assertFalse(ConfirmOperationPolicy.isFinalState(field(r, "state")!!))
    }

    @Test
    fun finalExecutedResultCarriesOutcome() {
        val r = ConfirmOperationPolicy.finalResult(
            operationId = "op-1", commandId = "cmd-1", state = ConfirmOperationPolicy.FinalState.EXECUTED,
            ok = true, verified = true, evidence = "gesture_completed+postverify:ui_changed", error = "",
        )
        assertEquals("executed", field(r, "state"))
        assertEquals(true, bool(r, "ok"))
        assertEquals(true, bool(r, "verified"))
        assertEquals("gesture_completed+postverify:ui_changed", field(r, "evidence"))
        assertEquals("", field(r, "error"))
        assertEquals("op-1", field(r, "operation_id"))
        assertEquals("cmd-1", field(r, "command_id"))
        assertTrue(ConfirmOperationPolicy.isFinalState(field(r, "state")!!))
    }

    @Test
    fun finalExecutedButUnverifiedKeepsVerifiedFalse() {
        val r = ConfirmOperationPolicy.finalResult(
            operationId = "op-1", commandId = "cmd-1", state = ConfirmOperationPolicy.FinalState.EXECUTED,
            ok = true, verified = false, evidence = "gesture_completed+postverify:no_change", error = "",
        )
        assertEquals(true, bool(r, "ok"))
        assertEquals(false, bool(r, "verified"))
    }

    @Test
    fun nonExecutedFinalStatesNeverClaimSuccess() {
        for (state in ConfirmOperationPolicy.FinalState.entries.filter { it != ConfirmOperationPolicy.FinalState.EXECUTED }) {
            // ok/verified 를 참으로 넘겨도 실행 상태가 아니면 강제로 false.
            val r = ConfirmOperationPolicy.finalResult(
                operationId = "op-2", commandId = "cmd-2", state = state,
                ok = true, verified = true, evidence = "", error = "",
            )
            assertEquals(state.key, field(r, "state"))
            assertEquals(false, bool(r, "ok"))
            assertEquals(false, bool(r, "verified"))
            assertEquals(state.evidence, field(r, "evidence"))
            assertEquals(state.evidence, field(r, "error"))
            assertEquals("op-2", field(r, "operation_id"))
            assertTrue(ConfirmOperationPolicy.isFinalState(field(r, "state")!!))
        }
    }

    @Test
    fun terminalStatesCoverCancelExpireStopAndFailure() {
        val keys = ConfirmOperationPolicy.FinalState.entries.map { it.key }.toSet()
        assertTrue(keys.containsAll(setOf("executed", "rejected", "cancelled", "expired", "stopped", "failed")))
        assertFalse(ConfirmOperationPolicy.isFinalState("pending_confirm"))
        assertFalse(ConfirmOperationPolicy.isFinalState(""))
    }
}
