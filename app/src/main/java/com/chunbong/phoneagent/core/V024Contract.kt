package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * v0.2.4 PR-1 — **계약 고정**(프로토콜 확장 · 기능 협상 · 오류 2층 · 취소·원장·호출 주체 계약).
 *
 * 정본 문서: `docs/V024_CONTRACTS.md` (기준선 `work/phone-agent-v024-prep-2026-12-27/CONTRACTS.md`).
 * 순수 로직(Android 의존 0) · JVM 단위 테스트 대상.
 *
 * PR-1 은 **계약만** 고정한다 — 새 가드(전경 이탈·대상 재탐색·기능 협상 방어)는 PR-2~PR-5 에서
 * 구현하며, PR-1 시점의 [sessionCapabilities] 는 모든 키를 `false` 로 보고한다
 * (CGP 감사 §6.1 "새 기능은 기본 비활성" · 설계 §8-3 "새로운 기능 기본 비활성 상태 검토").
 * 이 상태의 폰은 신규 호스트에서 `capability_missing` 으로 안전 거절된다 — 기존 v0.2.3 흐름은 그대로다.
 */
object V024Contract {

    /** 미션 스펙 `schema_version` 정본(§6). */
    const val SCHEMA_VERSION = "0.2.4"

    // ────────────────────────────────────────────────────────────────
    // 1. 기능 협상 capabilities (CONTRACTS §2.3 · §3.1)
    // ────────────────────────────────────────────────────────────────

    /** 기존 설계 4키 + [CGP 감사 반영] P0 방어 5키 = **필수 9키**. 모두 `true` 여야 신규 미션을 연다. */
    val REQUIRED_CAPABILITIES: List<String> = listOf(
        // 기존 설계 필수 4키
        "foreground_abort",            // 전경 이탈 즉시 중단 (PR-2)
        "targeted_type_text",          // 대상 지정 입력 (PR-3)
        "fresh_target_resolution",     // 강제 최신 관찰·대상 재탐색 (PR-3)
        "actionable_node_ranking",     // 실행 가능 노드 순위 (PR-3)
        // [CGP 감사 반영 · P0 5선]
        "compound_field_guard",        // X14 검색=발송 복합 필드 차단
        "sheet_context_verification",  // X16 할인·쿠폰 폼 오적용 차단
        "webview_doc_binding",         // X17 웹뷰 문서 세대 확인
        "multi_window_binding",        // X21 동일 앱 복수 창 차단
        "progress_lock_recheck",       // X30 롱폴 반환 직전 잠금·소유권 재확인
    )

    /** 선택 2키 — 없거나 `false` 여도 미션을 막지 않는다(해당 연산만 비활성). */
    val OPTIONAL_CAPABILITIES: List<String> = listOf(
        "ime_enter",               // IME Enter — 검색 전용 폴백에서만 사용
        "typed_target_evidence",   // 입력 대상 증거 응답
    )

    /** `capabilities` 응답의 전체 키(9 필수 + 2 선택 = 11). 순서 고정. */
    val ALL_CAPABILITIES: List<String> = REQUIRED_CAPABILITIES + OPTIONAL_CAPABILITIES

    /**
     * 구현 완료 키 집합 — PR-1 시점엔 비어 있었다(새 기능 전부 기본 비활성).
     * PR-2 가 **실제로 구현·테스트 통과한 가드**만 이 집합에 올린다(구현 안 된 키는 넣지 않는다):
     *  · `foreground_abort` — `onWindowChanged` 이탈 즉시 ABORT · `tree`/`screenshot` 직렬화 전 재검사 · 4012 · 복귀 유예 0
     *  · `multi_window_binding` — payload `windows[]`/`window_id`/`display_id` · 동일 앱 복수 창 `ambiguous_window` 차단
     *  · `webview_doc_binding` — payload `doc_generation` 세션 승인·고정 · 다른 문서 쓰기 `webview_document_unverified` 차단
     *  · `progress_lock_recheck` — 브리지 `/events` 롱폴 + 컨트롤러 응답 반환 직전 잠금·소유권·세션 재확인(X30 · 내용 0바이트)
     * PR-3 이 **실제 구현·테스트 통과한 나머지 필수 5키**를 올렸다(선택 2키 `ime_enter`·`typed_target_evidence` 는 브리프 지시대로 `false` 유지):
     *  · `targeted_type_text` — `type_text` index·clear·field_role·expected_rev 대상 지정 입력 · 포커스 유일성 · 값·다른 칸 보존 후검증
     *  · `fresh_target_resolution` — `expected_rev` 불일치 `stale_snapshot` · `fresh` 최신 관찰 · 입력 직전 재탐색
     *  · `actionable_node_ranking` — `tap_node prefer=actionable` · exact 그룹 · 점수식 · 가격 라벨 예외
     *  · `compound_field_guard` — X14 복합 편집기 `composite_field_blocked` · `key enter` 검색 전용
     *  · `sheet_context_verification` — X16 가격 시트 진입 문맥 `sheet_context_unverified`
     */
    val IMPLEMENTED_CAPABILITIES: Set<String> = linkedSetOf(
        "foreground_abort",
        "multi_window_binding",
        "webview_doc_binding",
        "progress_lock_recheck",
        // v0.2.4 PR-3 — 나머지 필수 5키(실제 구현·테스트 통과분만)
        "targeted_type_text",
        "fresh_target_resolution",
        "actionable_node_ranking",
        "compound_field_guard",
        "sheet_context_verification",
    )

    /** `session_start`·`session_status` 응답의 `capabilities` 객체 — 11키 전부, 구현된 키만 `true`. */
    fun sessionCapabilities(implemented: Set<String> = IMPLEMENTED_CAPABILITIES): Map<String, Boolean> =
        ALL_CAPABILITIES.associateWith { it in implemented }

    /**
     * 호스트 판정과 같은 규칙 — 필수 9키 중 `true` 가 아닌 키 목록.
     * 비어 있지 않으면 실행기는 `capability_missing`(누락 키 목록)으로 미션을 열지 않고 `open_app` 도 보내지 않는다.
     */
    fun missingRequiredCapabilities(capabilities: Map<String, Boolean?>): List<String> =
        REQUIRED_CAPABILITIES.filter { capabilities[it] != true }

    // ────────────────────────────────────────────────────────────────
    // 2. session_start 확장 파라미터 (CONTRACTS §3.1)
    // ────────────────────────────────────────────────────────────────

    /** `on_foreground_escape` 허용값은 `"abort"` 하나뿐이다(그 외 `-32602 invalid_params`). */
    const val ON_FOREGROUND_ESCAPE_ABORT = "abort"

    sealed interface SessionStartParse {
        /** [legacy] = true 이면 `expected_package` 없는 구형(v0.2.3) 요청 — 하위 호환으로 전경 제한 없이 허용. */
        data class Valid(
            val expectedPackage: List<String>,
            val onForegroundEscape: String?,
            val legacy: Boolean,
        ) : SessionStartParse

        data class Invalid(val message: String = "invalid_params") : SessionStartParse
    }

    /**
     * `session_start {expected_package?, on_foreground_escape?}` 계약.
     *  · `expected_package` 없음(또는 null) → 구형(v0.2.3) 요청. 하위 호환으로 허용하되 **신규 호스트는 절대 보내지 않는다**.
     *  · `expected_package` 있음 → 비어 있지 않은 문자열 배열 **그리고** `on_foreground_escape == "abort"` 여야 한다.
     *    아니면 `invalid_params`(-32602) 로 거절하고 세션을 시작하지 않는다.
     */
    fun parseSessionStart(params: JsonObject?): SessionStartParse {
        val el = params?.get("expected_package")
        if (el == null || el is JsonNull) {
            return SessionStartParse.Valid(expectedPackage = emptyList(), onForegroundEscape = null, legacy = true)
        }
        val arr = el as? JsonArray ?: return SessionStartParse.Invalid()
        val pkgs = arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        if (arr.isEmpty() || pkgs.size != arr.size || pkgs.any { it.isBlank() }) {
            return SessionStartParse.Invalid()
        }
        val escape = (params["on_foreground_escape"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (escape != ON_FOREGROUND_ESCAPE_ABORT) return SessionStartParse.Invalid()
        return SessionStartParse.Valid(expectedPackage = pkgs, onForegroundEscape = escape, legacy = false)
    }

    // ────────────────────────────────────────────────────────────────
    // 3. 오류 2층 체계 (CONTRACTS §2)
    // ────────────────────────────────────────────────────────────────

    /** `foreground_escaped` — RPC 숫자 코드는 `Protocol.Errors.FOREGROUND_ESCAPED`(4012) · `error.message` 는 이 문자열. */
    const val FOREGROUND_ESCAPED = "foreground_escaped"

    /** 의미(문자열) 오류 코드 정본 — 미션 계층 · 응답 `error.message` · 루프 `error.code`. */
    val SEMANTIC_ERRORS: Set<String> = linkedSetOf(
        // 미션/호환
        "invalid_mission", "unsupported_schema", "invalid_price_range", "duplicate_mission",
        "capability_missing", "mission_budget_exceeded", "mission_cancelled", "caller_denied",
        "duplicate_command", "device_busy",
        // 전경/부트스트랩
        "foreground_escaped", "foreground_unknown", "bootstrap_violation", "session_changed",
        // 대상/선택
        "target_changed", "ambiguous_target", "stale_snapshot", "node_not_found", "target_not_actionable",
        // 입력
        "no_focused_editable", "editable_ambiguous", "focus_mismatch", "bounds_unstable",
        "target_obscured", "field_not_editable", "sensitive_field", "typed_mismatch",
        "other_field_changed", "submit_not_allowed", "verify_failed",
        // 제출/IME
        "ime_action_unsupported", "submit_unverified",
        // 필터/결과
        "filter_mismatch", "results_unverifiable", "restore_failed", "filter_not_opened",
        "tab_not_selected", "search_entry_not_found", "search_field_not_found",
        "search_not_submitted", "unexpected_screen", "no_progress", "no_plan", "chip_unparseable",
        // 통신
        "result_unknown", "send_failed", "internal_error", "method_not_allowed", "invalid_params",
        // [CGP 감사 P0 반영 신규]
        "composite_field_blocked",      // X14
        "sheet_context_unverified",     // X16
        "webview_document_unverified",  // X17
        "ambiguous_window",             // X21
    )

    // ────────────────────────────────────────────────────────────────
    // 4. 취소 · 원장 · 호출 주체 계약 (CONTRACTS §5.3 · §5.2 · CGP X29·X30·T06·T14)
    // ────────────────────────────────────────────────────────────────

    /** 전경 이탈 뒤 추가 UI 명령 허용 수 — **0**(복귀 유예 없음 · §3.2 ABORTED). */
    const val FOREGROUND_RETURN_GRACE_COMMANDS = 0

    /** X30 진행 롱폴 철회 종료 코드 — 철회 시 내용 버퍼 폐기 · 본문 0바이트 · 이 코드만 반환. */
    val TERMINATION_CODES: List<String> = listOf("locked", "owner_revoked", "session_changed")

    /** 원장 상태(정상 흐름) — `CREATED → SENT → ACKNOWLEDGED → VERIFIED`. */
    val LEDGER_STATES: List<String> = listOf("CREATED", "SENT", "ACKNOWLEDGED", "VERIFIED")

    /** 원장 예외 상태. */
    val LEDGER_EXCEPTION_STATES: List<String> = listOf("REJECTED", "UNKNOWN", "CANCELLED", "EXPIRED")

    /**
     * 감사 로그 허용 키(§5.4) — 원문 입력값·검색어·트리 텍스트·다른 앱 내용·스크린샷·토큰·쿠키는 기록 금지.
     */
    val AUDIT_ALLOWED_KEYS: Set<String> = linkedSetOf(
        "mission_id", "command_id", "seq", "epoch", "op", "method", "screen_kind",
        "expected_package", "actual_package", "elapsed_ms", "node_count", "candidate_count",
        "error_code", "verified", "text_len", "query_len", "http_status",
    )

    /** 통신 결과 → 원장 상태(§5.3). 202 는 접수(성공 아님) · 502/504 는 UNKNOWN(변이 자동 재전송 금지). */
    fun ledgerOutcomeForHttp(httpStatus: Int, ok: Boolean, verified: Boolean): String = when (httpStatus) {
        200 -> when {
            !ok -> "REJECTED"
            verified -> "VERIFIED"
            else -> "ACKNOWLEDGED"   // 200 이라도 변이 verified=false → verify_failed 로 중단(자동 재전송 금지)
        }
        202 -> "ACKNOWLEDGED"
        502, 504 -> "UNKNOWN"
        else -> "UNKNOWN"
    }

    /** UNKNOWN 으로 격리된 변이는 자동 재전송 금지 — 읽기만 재시도 가능. */
    fun mayAutoResend(state: String): Boolean = state != "UNKNOWN" && state !in LEDGER_EXCEPTION_STATES

    /** 호출 주체 불일치(요청자 ≠ 미션 소유자) — 롱폴 입구 검사 포함 모든 조회의 오류 코드. */
    const val CALLER_DENIED = "caller_denied"

    /** 호출 주체 검사 — 요청자가 미션 소유자와 같을 때만 허용(불일치·공백·null → `caller_denied`). 롱폴 입구 포함 모든 조회. */
    fun isCallerAllowed(requester: String?, owner: String?): Boolean =
        !requester.isNullOrBlank() && owner != null && requester == owner

    // ────────────────────────────────────────────────────────────────
    // 5. T14 임차 기한 · T06 응답 귀속 — 확정 문구 + 순수 판정
    // ────────────────────────────────────────────────────────────────

    /**
     * **T14 임차 기한 확정 문구** (CONTRACTS §5.2·§11.2 · 감사 X27·X28).
     */
    const val LEASE_DEADLINE_CONTRACT: String =
        "T14 임차 기한 — 미션 기한은 접수 시점의 단조 시계로 1회 확정하며, 장치 임차 대기·세션 시작·종료에도 같은 상한을 적용한다. " +
            "임차 대기 중 기한이 지나면 세션을 시작하지 않는다. 종료 응답이 불명이면 장치를 격리하고, 이전 세션의 정합이 확인될 때까지 재임차하지 않는다."

    /**
     * **T06 응답 귀속 확정 문구** (CONTRACTS §5.3·§5.4 · 감사 X11·X12).
     */
    const val RESPONSE_ATTRIBUTION_CONTRACT: String =
        "T06 응답 귀속 — 응답은 command_id 로만 귀속한다. 표시명·화면 텍스트·도착 순서로 귀속하거나 기능·목표를 바꾸지 않으며, " +
            "command_id 가 없는 응답은 미귀속으로 남긴다."

    /** 미션 기한 상한(§6 `budget.max_duration_ms` 1..600000). */
    const val MAX_DURATION_MS = 600_000L

    /** T14 — 접수 시점에 1회 확정한 미션(임차) 기한. */
    data class LeaseDeadline(val admittedAtMs: Long, val maxDurationMs: Long) {
        val expiresAtMs: Long get() = admittedAtMs + maxDurationMs
        fun expired(nowMs: Long): Boolean = nowMs >= expiresAtMs
        fun remainingMs(nowMs: Long): Long = (expiresAtMs - nowMs).coerceAtLeast(0L)
    }

    /** T14 — 접수 시 단조 기한 1회 확정(1..600000ms 로 클램프). 임차 대기·인수 직후에도 **같은 기한**으로 재검사한다. */
    fun leaseDeadline(admittedAtMs: Long, maxDurationMs: Long): LeaseDeadline =
        LeaseDeadline(admittedAtMs, maxDurationMs.coerceIn(1L, MAX_DURATION_MS))

    /** T14 — 임차 대기에서 깨어난 뒤 이 미션을 시작해도 되는가(기한·취소·소유자 재검사). 만료면 세션 시작 0회. */
    fun mayStartAfterLeaseWait(
        deadline: LeaseDeadline,
        nowMs: Long,
        cancelled: Boolean,
        ownershipValid: Boolean,
    ): Boolean = !deadline.expired(nowMs) && !cancelled && ownershipValid

    /** T14 — 종료 불명 장치는 격리: 이전 세션 정합이 확인되고 종료 불명이 해소되기 전에는 재임차 금지. */
    fun mayReacquire(previousSessionResolved: Boolean, terminationUnknown: Boolean): Boolean =
        previousSessionResolved && !terminationUnknown

    /** T06 — 응답 귀속 결과. `attributed=false`(command_id 없음·공백)면 미귀속으로 남긴다. */
    data class ResponseAttribution(val commandId: String?, val attributed: Boolean)

    /** T06 — 응답을 `command_id` 로만 귀속한다. 표시명·텍스트·도착 순서는 귀속 근거로 쓰지 않는다. */
    fun attributeResponse(commandId: String?): ResponseAttribution {
        val id = commandId?.trim()?.takeIf { it.isNotEmpty() }
        return ResponseAttribution(commandId = id, attributed = id != null)
    }

    // ────────────────────────────────────────────────────────────────
    // 6. 취소와 성공의 순서 (X29 · X30)
    // ────────────────────────────────────────────────────────────────

    /** X29 — 마지막 관찰 복귀 뒤 DONE 확정 직전: 취소 또는 기한이 하나라도 확정이면 DONE 0회. */
    fun mayFinalizeDone(cancelled: Boolean, deadlineExpired: Boolean): Boolean = !cancelled && !deadlineExpired

    /**
     * X30 — 진행 롱폴 반환 직전 재확인: 잠금·소유권 회수·세션 종료 중 철회가 있으면 종료 코드만 돌려주고
     * 내용 버퍼는 폐기한다(본문 0바이트). 철회가 없으면 null(정상 반환).
     */
    fun pollTerminationCode(locked: Boolean, ownershipValid: Boolean, sessionActive: Boolean): String? = when {
        locked -> "locked"
        !ownershipValid -> "owner_revoked"
        !sessionActive -> "session_changed"
        else -> null
    }
}
