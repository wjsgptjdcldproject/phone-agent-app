package com.chunbong.phoneagent.net

import com.chunbong.phoneagent.core.Protocol
import com.chunbong.phoneagent.core.RpcResponse

/** `hello` 응답 판별 결과. */
sealed interface HelloAckResult {
    /** 인증 성공 — `result` 가 있다. */
    data class Ack(val response: RpcResponse) : HelloAckResult

    /** 인증 거부 — `error` 가 있다(4001 등). */
    data class AuthError(val code: Int, val message: String) : HelloAckResult

    /** hello 응답이 아니다 — 인증 뒤 일반 명령 응답으로 넘긴다. */
    data object NotHello : HelloAckResult
}

/**
 * `hello` 응답 판별(v0.1.4) — **JSON 파싱**으로 본다.
 *
 * v0.1.3 은 `text.contains("\"id\":\"hello-1\"")` · `text.contains("\"error\"")` 라는 문자열 검사만 썼다.
 *  · 브리지(Python `json.dumps`)는 `"id": "hello-1"` 처럼 콜론 뒤에 공백을 넣어 성공 응답을 알아보지 못했고,
 *  · 성공 `result` 에도 `"error": ""` 키가 들어 있어(브리지 `result_object`) 성공을 인증 실패로 오인했다.
 * 그 결과 폰은 `AUTHENTICATED` 로 넘어가지 못해 `send()` 가 항상 false 였다.
 */
object HelloAck {
    fun classify(text: String, helloId: String): HelloAckResult {
        val resp = Protocol.parseResponse(text).getOrNull() ?: return HelloAckResult.NotHello
        if (resp.id != helloId) return HelloAckResult.NotHello
        val err = resp.error
        return if (err != null) HelloAckResult.AuthError(err.code, err.message) else HelloAckResult.Ack(resp)
    }
}
