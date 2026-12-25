package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * v0.1.8 A12 — 승인(CONFIRM) 중간 응답과 최종 결과 응답의 분리 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: 민감 동작은 원래 요청 id 그대로 `confirm_needed` 오류를 한 번 보냈고
 *  (브리지의 대기자는 그 오류를 받는 순간 제거됨), 승인 뒤 최종 응답도 **같은 id** 로 보내
 *  받을 대기자가 없어 사라졌다. PC 는 승인 뒤 실제 수행 여부·결과를 판별할 수 없었고,
 *  취소·만료는 아예 기록되지 않았다.
 *
 * v0.1.8 해석:
 *  · 원래 요청 id 로는 **한 번만** `pending_confirm` 결과를 돌려준다(operation_id·만료·메서드 포함).
 *  · 최종 결과는 **operation_id 를 id 로 쓰는 별도 응답**으로 보낸다 — 상태(executed·rejected·cancelled·expired·
 *    stopped·failed)마다 구분된 `state` 를 싣는다.
 *  · 취소·거부·만료·STOP 도 최종 상태로 기록한다.
 */
object ConfirmOperationPolicy {
    const val STATE_PENDING = "pending_confirm"
    const val EVIDENCE_CONFIRM_REQUIRED = "confirm_required"
    const val OPERATION_ID_PREFIX = "op-"

    enum class FinalState(val key: String, val evidence: String) {
        EXECUTED("executed", "executed"),
        REJECTED("rejected", "confirm_rejected"),
        CANCELLED("cancelled", "confirm_cancelled"),
        EXPIRED("expired", "confirm_expired"),
        STOPPED("stopped", "stopped"),
        FAILED("failed", "confirm_failed"),
    }

    /** 명령 id 와 섞이지 않도록 접두사를 붙인 새 작업 id. */
    fun newOperationId(randomHex: String): String = OPERATION_ID_PREFIX + randomHex

    /** 승인 대기 중간 응답(원래 요청 id 로 한 번). */
    fun pendingResult(operationId: String, commandId: String, method: String, expiresAtMs: Long): JsonObject =
        buildJsonObject {
            put("ok", JsonPrimitive(false))
            put("verified", JsonPrimitive(false))
            put("evidence", JsonPrimitive(EVIDENCE_CONFIRM_REQUIRED))
            put("error", JsonPrimitive(StopReason.CONFIRM_NEEDED.key))
            put("pending", JsonPrimitive(true))
            put("state", JsonPrimitive(STATE_PENDING))
            put("operation_id", JsonPrimitive(operationId))
            put("command_id", JsonPrimitive(commandId))
            put("method", JsonPrimitive(method))
            put("expires_at_ms", JsonPrimitive(expiresAtMs))
        }

    /** 최종 결과(operation_id 를 id 로 쓰는 별도 응답). EXECUTED 일 때만 ok·verified 가 설 수 있다. */
    fun finalResult(
        operationId: String,
        commandId: String,
        state: FinalState,
        ok: Boolean = false,
        verified: Boolean = false,
        evidence: String = "",
        error: String = "",
    ): JsonObject = buildJsonObject {
        val executed = state == FinalState.EXECUTED
        put("ok", JsonPrimitive(executed && ok))
        put("verified", JsonPrimitive(executed && ok && verified))
        put("evidence", JsonPrimitive(evidence.ifBlank { state.evidence }))
        put("error", JsonPrimitive(if (executed) error else error.ifBlank { state.evidence }))
        put("state", JsonPrimitive(state.key))
        put("operation_id", JsonPrimitive(operationId))
        put("command_id", JsonPrimitive(commandId))
    }

    fun isFinalState(state: String): Boolean = FinalState.entries.any { it.key == state }
}
