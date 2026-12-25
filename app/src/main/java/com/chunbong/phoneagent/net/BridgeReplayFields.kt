package com.chunbong.phoneagent.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 브리지가 명령 `params` 에 붙여 보내는 리플레이 가드 필드 3종(§5-1 · docs/PROTOCOL.md §3). */
data class BridgeReplayFields(
    val seq: Long,
    val commandId: String,
    val expiresAtMs: Long,
)

/**
 * 브리지 봉투 필드 해석 — `BridgeCore.submit_command` 가 `params` 에 넣는 `_seq` · `_command_id` · `_expires_at_ms`.
 *
 * v0.1.4: 폰의 `ReplayGuard` 는 만들어져 있으면서도 수신 경로에서 **한 번도 쓰이지 않았다**.
 * 그 결과 Doze·소켓 버퍼에 남아 있던 만료 명령·중복 명령도 그대로 실행됐다.
 * 이제 `AgentController.handleFrame` 이 수신한 모든 명령에 이 필드를 요구하고 `ReplayGuard.accept` 로 검사한다.
 */
object BridgeReplayFieldsParser {
    const val KEY_SEQ = "_seq"
    const val KEY_COMMAND_ID = "_command_id"
    const val KEY_EXPIRES_AT_MS = "_expires_at_ms"
    const val MAX_COMMAND_ID_LENGTH = 128

    private fun JsonObject?.number(key: String): Long? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

    private fun JsonObject?.string(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** 리플레이 필드가 하나라도 붙어 있는가(부분 누락 거부에 쓴다). */
    fun hasAny(params: JsonObject?): Boolean =
        params != null && (KEY_SEQ in params || KEY_COMMAND_ID in params || KEY_EXPIRES_AT_MS in params)

    /** 세 필드가 모두 있고 형식이 맞을 때만 값을 돌려준다. 하나라도 빠지거나 틀리면 null(거부). */
    fun parse(params: JsonObject?): BridgeReplayFields? {
        if (params == null) return null
        val seq = params.number(KEY_SEQ) ?: return null
        val commandId = params.string(KEY_COMMAND_ID)
            ?.takeIf { it.isNotBlank() && it.length <= MAX_COMMAND_ID_LENGTH } ?: return null
        val expiresAtMs = params.number(KEY_EXPIRES_AT_MS) ?: return null
        return BridgeReplayFields(seq, commandId, expiresAtMs)
    }
}
