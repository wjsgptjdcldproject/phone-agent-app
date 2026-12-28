package com.chunbong.phoneagent.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.encodeToString

/** JSON-RPC 2.0 요청 프레임. `params` 는 메서드별 객체. */
@Serializable
data class RpcRequest(
    val jsonrpc: String = "2.0",
    val id: String,
    val method: String,
    val params: JsonObject? = null,
)

@Serializable
data class RpcError(
    val code: Int,
    val message: String,
    /**
     * v0.1.12 — JSON-RPC 2.0 `error.data`(선택). 키워드 가드 차단 진단 메타데이터만 담는다.
     * 민감 원문 텍스트는 절대 넣지 않는다 — `keyword_category`·`keyword_scope`·`matched_condition`·`action`.
     */
    val data: JsonObject? = null,
)

@Serializable
data class RpcResponse(
    val jsonrpc: String = "2.0",
    val id: String,
    val result: JsonObject? = null,
    val error: RpcError? = null,
)

/** 메인 PC(전용 실행기)가 브리지 127.0.0.1 API 로 보내는 명령 봉투 — seq·id·만료로 리플레이를 막는다. */
@Serializable
data class CommandEnvelope(
    val commandId: String,
    val seq: Long,
    val expiresAtMs: Long,
    val method: String,
    val params: JsonObject = JsonObject(emptyMap()),
)

object Protocol {
    const val VERSION = 1
    const val JSONRPC = "2.0"

    /** v1 메서드 최소 집합 — `shell` 없음(Shizuku·셸 v1 제외). 아일랜드 필드·원격 UI 조작 필드 없음.
     *  v0.1.13 — 작업 세션(상시 아일랜드 수명) 3종 추가: `session_start` · `session_end` · `session_status`.
     *  v0.2.0 — 화면 이벤트 스트림(변화 diff 구독) 3종 추가: `stream_start` · `stream_stop` · `stream_state`.
     *  v0.2.5 — 고속·정밀 3종 추가(17→20): `batch`(연속 실행 · 직후 트리 델타) · `wait_for_text` · `wait_idle`(폰 내부 이벤트 기반 대기). */
    val METHODS: Set<String> = setOf(
        "hello", "status", "tree", "screenshot",
        "tap", "tap_node", "type_text", "swipe", "key", "open_app", "stop",
        "session_start", "session_end", "session_status",
        "stream_start", "stream_stop", "stream_state",
        "batch", "wait_for_text", "wait_idle",
    )

    object Errors {
        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val INTERNAL_ERROR = -32603

        // 앱 고유(애플리케이션 오류 대역)
        const val UNAUTHENTICATED = 4001
        const val REPLAY_REJECTED = 4002
        const val CONFIRM_ACTIVE = 4003
        const val NOT_ALLOWED = 4004
        const val BLOCKED_SECURITY = 4005
        const val SCREEN_OFF = 4006
        const val LOCKED = 4007
        const val RATE_LIMITED = 4008
        const val RESULT_UNKNOWN = 4009
        const val STOPPED = 4010
        const val FRAME_TOO_LARGE = 4011

        /**
         * v0.2.4 PR-1 — **전경 이탈 즉시 중단**. 기존 대역 4001~4011 다음 빈 번호로 확정(저장소 전체 4012 미사용 확인).
         * 응답 `error.message = "foreground_escaped"` · `error.data{reason, expected[], actual, at_step}`.
         */
        const val FOREGROUND_ESCAPED = 4012
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
        isLenient = false
    }

    fun fitsFrame(utf8ByteCount: Int): Boolean = utf8ByteCount in 1..Guardrails.MAX_FRAME_BYTES

    fun parseRequest(text: String): Result<RpcRequest> = runCatching {
        val req = json.decodeFromString<RpcRequest>(text)
        require(req.jsonrpc == JSONRPC) { "invalid jsonrpc" }
        require(req.id.isNotBlank() && req.id.length <= 128) { "invalid id" }
        require(req.method in METHODS) { "unknown method: ${req.method}" }
        req
    }

    /** 상세 파싱 결과 — 수신 핸들러가 상황에 맞는 JSON-RPC 오류 응답을 돌려주기 위해 쓴다(v0.1.4). */
    sealed interface RequestParse {
        data class Ok(val request: RpcRequest) : RequestParse
        data class Error(val id: String?, val code: Int, val message: String) : RequestParse
    }

    /**
     * `parseRequest` 와 같은 규칙(JSON-RPC 2.0 · id 1~128자 · v1 메서드)이지만, 실패 원인과 id 를 알려 준다.
     * · JSON 이 깨졌으면 -32700(parse_error, id 없음)
     * · jsonrpc 버전·id·method 형식이 틀렸으면 -32600(invalid_request)
     * · 모르는 메서드(`shell` 포함)는 -32601(method_not_found)
     * · params 가 객체가 아니면 -32602(invalid_params)
     */
    fun parseRequestDetailed(text: String): RequestParse {
        val el = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return RequestParse.Error(null, Errors.PARSE_ERROR, "parse_error")
        val id = (el["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() && it.length <= 128 }
        val version = (el["jsonrpc"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (version != JSONRPC) return RequestParse.Error(id, Errors.INVALID_REQUEST, "invalid_request")
        if (id == null) return RequestParse.Error(null, Errors.INVALID_REQUEST, "invalid_id")
        val method = (el["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return RequestParse.Error(id, Errors.INVALID_REQUEST, "invalid_method")
        if (method !in METHODS) return RequestParse.Error(id, Errors.METHOD_NOT_FOUND, "method_not_found")
        val paramsEl = el["params"]
        val params = when (paramsEl) {
            null -> null
            is JsonObject -> paramsEl
            else -> return RequestParse.Error(id, Errors.INVALID_PARAMS, "invalid_params")
        }
        return RequestParse.Ok(RpcRequest(id = id, method = method, params = params))
    }

    fun encodeRequest(req: RpcRequest): String = json.encodeToString(req)

    fun parseResponse(text: String): Result<RpcResponse> = runCatching {
        val resp = json.decodeFromString<RpcResponse>(text)
        require(resp.jsonrpc == JSONRPC) { "invalid jsonrpc" }
        require(resp.result != null || resp.error != null) { "empty response" }
        resp
    }

    fun encodeResponse(resp: RpcResponse): String = json.encodeToString(resp)

    fun ok(id: String, result: JsonObject = JsonObject(emptyMap())): RpcResponse =
        RpcResponse(id = id, result = result)

    fun error(id: String, code: Int, message: String, data: JsonObject? = null): RpcResponse =
        RpcResponse(id = id, error = RpcError(code, message, data))

    /**
     * v0.2.4 PR-1 → PR-2 — 전경 이탈 고정 오류 응답(CONTRACTS §3.2): `code=4012`, `message="foreground_escaped"`,
     * `data={reason, expected[], actual, at_step, epoch_invalidated}`. 원문 화면 텍스트·노드 내용은 넣지 않는다(패키지 이름만).
     * PR-2 부터 세션 epoch 무효화(`epoch_invalidated=true`)와 함께 이 응답을 실제 응답 경로에 연결한다.
     */
    fun foregroundEscaped(
        id: String,
        expected: List<String>,
        actual: String? = null,
        atStep: String? = null,
        reason: String = V024Contract.FOREGROUND_ESCAPED,
        epochInvalidated: Boolean = false,
    ): RpcResponse = error(
        id = id,
        code = Errors.FOREGROUND_ESCAPED,
        message = V024Contract.FOREGROUND_ESCAPED,
        data = buildJsonObject {
            put("reason", JsonPrimitive(reason))
            put("expected", buildJsonArray { expected.forEach { add(JsonPrimitive(it)) } })
            if (actual != null) put("actual", JsonPrimitive(actual)) else put("actual", JsonNull)
            if (atStep != null) put("at_step", JsonPrimitive(atStep)) else put("at_step", JsonNull)
            put("epoch_invalidated", JsonPrimitive(epochInvalidated))
        },
    )

    /**
     * v0.1.12 — 차단 진단 메타데이터를 `error.data` JSON 으로 만든다(원문 텍스트 없음).
     * 예: `{"reason":"keyword_guard","action":"tree","keyword_category":"payment","keyword_scope":"prose","matched_condition":"keyword_in_prose"}`
     */
    fun errorData(
        reason: StopReason,
        category: String? = null,
        scope: String? = null,
        condition: String? = null,
        action: String? = null,
        tier: String? = null,
        rule: String? = null,
    ): JsonObject =
        buildJsonObject {
            put("reason", JsonPrimitive(reason.key))
            action?.let { put("action", JsonPrimitive(it)) }
            category?.let { put("keyword_category", JsonPrimitive(it)) }
            scope?.let { put("keyword_scope", JsonPrimitive(it)) }
            condition?.let { put("matched_condition", JsonPrimitive(it)) }
            // v0.2.0 — 가드 등급·규칙("L2" · "L2.action_button") — 원문 텍스트 없음
            tier?.let { put("guard_tier", JsonPrimitive(it)) }
            rule?.let { put("guard_rule", JsonPrimitive(it)) }
        }

    /** v0.1.12 — 키워드 가드 차단 응답: `error.message` 는 그대로 `keyword_guard`, `error.data` 에 사유 메타데이터. */
    fun errorForKeyword(
        reason: StopReason,
        id: String,
        category: String?,
        scope: String?,
        condition: String?,
        action: String?,
        tier: String? = null,
        rule: String? = null,
    ): RpcResponse = when (reason) {
        StopReason.KEYWORD_GUARD -> error(id, Errors.BLOCKED_SECURITY, reason.key, errorData(reason, category, scope, condition, action, tier, rule))
        else -> error(id, Errors.BLOCKED_SECURITY, reason.key)
    }

    /** StopReason → JSON-RPC 오류 코드(응답 표준). */
    fun errorFor(reason: StopReason, id: String): RpcResponse = when (reason) {
        StopReason.CONFIRM_ACTIVE -> error(id, Errors.CONFIRM_ACTIVE, reason.key)
        StopReason.SCREEN_OFF -> error(id, Errors.SCREEN_OFF, reason.key)
        StopReason.LOCKED -> error(id, Errors.LOCKED, reason.key)
        StopReason.RATE_LIMITED -> error(id, Errors.RATE_LIMITED, reason.key)
        StopReason.BLOCKED_APP, StopReason.HARD_BLOCKED, StopReason.KEYWORD_GUARD,
        StopReason.PASSWORD_FIELD, StopReason.CAPTURE_SECURE -> error(id, Errors.BLOCKED_SECURITY, reason.key)

        StopReason.STOPPED_BY_USER -> error(id, Errors.STOPPED, reason.key)
        StopReason.NOT_ALLOWLISTED, StopReason.TARGET_NOT_ALLOWED, StopReason.UNKNOWN_PACKAGE,
        StopReason.EMPTY_WINDOWS, StopReason.CONFIG_LOAD_ERROR, StopReason.TARGET_CHANGED ->
            error(id, Errors.NOT_ALLOWED, reason.key)

        StopReason.FAILED_UNVERIFIED -> error(id, Errors.RESULT_UNKNOWN, reason.key)
        StopReason.CONFIRM_NEEDED -> error(id, Errors.CONFIRM_ACTIVE, reason.key)
        // v0.2.1 (F3) — DispatchGate 거절을 원인별로 구분(이전 UNKNOWN 하나로 뭉쳐 있었다).
        StopReason.PREVIEW_LOST, StopReason.SERVICE_CHANGED -> error(id, Errors.INTERNAL_ERROR, reason.key)
        // v0.2.2 (N-1) — 스크린샷 333ms 스로틀 소진은 보안 화면(4005)이 아니다 — 재시도 가능한 4008.
        StopReason.CAPTURE_THROTTLED -> error(id, Errors.RATE_LIMITED, reason.key)
        StopReason.UNKNOWN -> error(id, Errors.INTERNAL_ERROR, reason.key)
    }

    // ---- params 안전 접근자 (타입 불일치·누락이면 null) ----
    fun JsonObject?.str(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun JsonObject?.num(key: String): Double? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()

    fun JsonObject?.int(key: String): Int? = num(key)?.toInt()

    fun JsonObject?.long(key: String): Long? = num(key)?.toLong()

    fun JsonObject?.bool(key: String): Boolean? =
        (this?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

    /** 결과 객체 생성 도우미: `{ok, verified, evidence, error}` 규격. */
    fun result(ok: Boolean, verified: Boolean = false, evidence: String = "", error: String? = null): JsonObject =
        buildJsonObject {
            put("ok", JsonPrimitive(ok))
            put("verified", JsonPrimitive(verified))
            put("evidence", JsonPrimitive(evidence))
            if (error != null) put("error", JsonPrimitive(error)) else put("error", JsonPrimitive(""))
        }

    fun encodeEnvelope(envelope: CommandEnvelope): String = json.encodeToString(envelope)

    fun parseEnvelope(text: String): Result<CommandEnvelope> = runCatching {
        json.decodeFromString<CommandEnvelope>(text)
    }

    fun encodeJsonObject(obj: JsonObject): String = json.encodeToString<JsonObject>(obj)
}
