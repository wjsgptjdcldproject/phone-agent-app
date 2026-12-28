package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.4 **PR-1 — 계약 고정** 회귀 테스트 (기존 515 테스트와 분리 집계 · `ControllerV024RegressionTest`).
 *
 * 검증 범위(CONTRACTS.md §PR-1 · 감사 §6.1):
 *  · 오류 2층 — `Protocol.Errors.FOREGROUND_ESCAPED = 4012` 확정(충돌 0) · `foregroundEscaped()` 응답 형태 · 의미 오류 어휘
 *  · 기능 협상 `capabilities` 9 필수 + 2 선택 = 11키 · PR-1 기본 비활성(전부 false) · 호스트 `capability_missing` 판정
 *  · `session_start {expected_package, on_foreground_escape}` 계약 · 구형(v0.2.3) legacy 하위 호환 · `session_epoch`
 *  · 취소·원장·호출 주체 계약 — X29/X30 · 원장 상태·HTTP 결과 · 감사 허용 키 17 · T14 임차 기한 · T06 응답 귀속 문구
 *  · 컨트롤러 배선(소스 대조) · 계약 문서(`docs/V024_CONTRACTS.md`)와 코드 문구 일치 · 기존 v1 메서드 17개 불변
 */
class ControllerV024RegressionTest {

    private fun src(rel: String) = File("src/main/java/com/chunbong/phoneagent/$rel").readText()
    private fun controllerSrc() = src("service/AgentController.kt")
    private fun doc(rel: String) = File("../docs/$rel").readText()

    // ── 1. 오류 2층 ───────────────────────────────────────────────────

    @Test
    fun foregroundEscapedCodeIs4012AndAppErrorBandIsContiguousWithoutCollision() {
        assertEquals(4012, Protocol.Errors.FOREGROUND_ESCAPED)
        // Protocol.Errors 의 const val(양수 앱 오류 대역)을 전부 모아 중복 0 · 4001..4012 연속 확인
        val codes = Protocol.Errors::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType }
            .map { f ->
                f.isAccessible = true
                f.name to (f.get(null) as Int)
            }
            .filter { it.second > 0 }
        val values = codes.map { it.second }
        assertEquals("앱 오류 코드 중복 금지: $codes", values.size, values.toSet().size)
        assertEquals((4001..4012).toList(), values.sorted())
        assertEquals(1, codes.count { it.second == 4012 })
    }

    @Test
    fun foregroundEscapedResponseHasFixedCodeMessageAndDataKeys() {
        val resp = Protocol.foregroundEscaped(
            id = "cmd-9",
            expected = listOf("com.towneers.www"),
            actual = "com.pickle.client",
            atStep = "tree#9",
        )
        val err = resp.error!!
        assertEquals(Protocol.Errors.FOREGROUND_ESCAPED, err.code)
        assertEquals("foreground_escaped", err.message)
        val data = err.data!!
        assertEquals("foreground_escaped", data["reason"]!!.jsonPrimitive.content)
        assertEquals(listOf("com.towneers.www"), data["expected"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("com.pickle.client", data["actual"]!!.jsonPrimitive.content)
        assertEquals("tree#9", data["at_step"]!!.jsonPrimitive.content)
        // 직렬화→파싱 왕복에도 코드·메시지·data 가 유지된다
        val round = Protocol.parseResponse(Protocol.encodeResponse(resp)).getOrThrow()
        assertEquals(4012, round.error?.code)
        assertEquals("foreground_escaped", round.error?.message)
        assertEquals("tree#9", round.error?.data?.get("at_step")?.jsonPrimitive?.content)
        // null 필드는 JsonNull 로 실린다(키 누락 아님)
        val bare = Protocol.foregroundEscaped("cmd-10", listOf("com.towneers.www")).error!!.data!!
        assertTrue(bare.containsKey("actual") && bare["actual"] is JsonNull)
        assertTrue(bare.containsKey("at_step") && bare["at_step"] is JsonNull)
    }

    @Test
    fun semanticErrorVocabularyCoversContractAndHasNoDuplicates() {
        val e = V024Contract.SEMANTIC_ERRORS
        // CONTRACTS §2.2 전 범주 대표 + CGP P0 4종
        val must = listOf(
            "invalid_mission", "unsupported_schema", "invalid_price_range", "duplicate_mission",
            "capability_missing", "mission_budget_exceeded", "mission_cancelled", "caller_denied", "duplicate_command",
            "foreground_escaped", "foreground_unknown", "bootstrap_violation", "session_changed",
            "target_changed", "ambiguous_target", "stale_snapshot", "node_not_found", "target_not_actionable",
            "no_focused_editable", "editable_ambiguous", "focus_mismatch", "bounds_unstable", "target_obscured",
            "field_not_editable", "sensitive_field", "typed_mismatch", "other_field_changed", "submit_not_allowed", "verify_failed",
            "ime_action_unsupported", "submit_unverified",
            "filter_mismatch", "results_unverifiable", "restore_failed", "filter_not_opened", "tab_not_selected",
            "search_entry_not_found", "search_field_not_found", "search_not_submitted", "unexpected_screen", "no_progress", "no_plan",
            "result_unknown", "send_failed", "internal_error", "method_not_allowed", "invalid_params",
            "composite_field_blocked", "sheet_context_unverified", "webview_document_unverified", "ambiguous_window",
        )
        for (code in must) assertTrue("의미 오류 코드 누락: $code", code in e)
        assertTrue(e.none { it.isBlank() || it != it.trim() })
        assertEquals(53, e.size)
        assertEquals("foreground_escaped", V024Contract.FOREGROUND_ESCAPED)
    }

    // ── 2. 기능 협상 capabilities ─────────────────────────────────────

    @Test
    fun capabilitiesAreNineRequiredPlusTwoOptional() {
        assertEquals(
            listOf(
                "foreground_abort", "targeted_type_text", "fresh_target_resolution", "actionable_node_ranking",
                "compound_field_guard", "sheet_context_verification", "webview_doc_binding", "multi_window_binding",
                "progress_lock_recheck",
            ),
            V024Contract.REQUIRED_CAPABILITIES,
        )
        assertEquals(listOf("ime_enter", "typed_target_evidence"), V024Contract.OPTIONAL_CAPABILITIES)
        assertEquals(9, V024Contract.REQUIRED_CAPABILITIES.size)
        assertEquals(2, V024Contract.OPTIONAL_CAPABILITIES.size)
        assertEquals(11, V024Contract.ALL_CAPABILITIES.size)
        assertEquals(11, V024Contract.ALL_CAPABILITIES.toSet().size)
        assertEquals(V024Contract.REQUIRED_CAPABILITIES + V024Contract.OPTIONAL_CAPABILITIES, V024Contract.ALL_CAPABILITIES)
        // 필수·선택 교집합 0
        assertTrue((V024Contract.REQUIRED_CAPABILITIES intersect V024Contract.OPTIONAL_CAPABILITIES.toSet()).isEmpty())
    }

    @Test
    fun pr1CapabilitiesReportAllElevenKeysFalseSoHostRefusesNewMissions() {
        // v0.2.4 PR-2 가 실제 구현·검증한 가드 키만 IMPLEMENTED_CAPABILITIES 에 올렸다 — PR-1 기준선(구현 키 0 → 전부 false)은
        // '빈 구현 집합'으로 재현해 검증한다(규칙 자체는 그대로: 구현 안 된 키는 false · 호스트는 capability_missing 으로 거절).
        val pr1Baseline = V024Contract.sessionCapabilities(emptySet())
        assertEquals(V024Contract.ALL_CAPABILITIES, pr1Baseline.keys.toList())
        assertEquals(11, pr1Baseline.size)
        assertTrue("PR-1 기준선(구현 키 0)은 전부 false", pr1Baseline.values.all { !it })
        // 호스트 판정: 필수 9키 전부 누락 → capability_missing (open_app 조차 보내지 않는다)
        assertEquals(V024Contract.REQUIRED_CAPABILITIES, V024Contract.missingRequiredCapabilities(pr1Baseline))
        // 구형(v0.2.3) 폰 — capabilities 자체가 없음
        assertEquals(V024Contract.REQUIRED_CAPABILITIES, V024Contract.missingRequiredCapabilities(emptyMap()))
    }

    @Test
    fun missingRequiredCapabilitiesOnlyCountsRequiredKeysAndIgnoresOptional() {
        val all = V024Contract.ALL_CAPABILITIES.associateWith { true }
        assertTrue(V024Contract.missingRequiredCapabilities(all).isEmpty())
        // 선택 키 2개가 false 여도 미션 허용
        val optionalOff = all + mapOf("ime_enter" to false, "typed_target_evidence" to false)
        assertTrue(V024Contract.missingRequiredCapabilities(optionalOff).isEmpty())
        // 필수 1개 false → 그 키만 누락
        val oneOff = all + mapOf("webview_doc_binding" to false)
        assertEquals(listOf("webview_doc_binding"), V024Contract.missingRequiredCapabilities(oneOff))
        // null 은 미지원(true 아님)으로 센다
        val withNull = all + mapOf("progress_lock_recheck" to null)
        assertEquals(listOf("progress_lock_recheck"), V024Contract.missingRequiredCapabilities(withNull))
    }

    @Test
    fun sessionCapabilitiesMarksOnlyImplementedKeysTrue() {
        val caps = V024Contract.sessionCapabilities(setOf("foreground_abort", "ime_enter"))
        assertEquals(11, caps.size)
        assertEquals(true, caps["foreground_abort"])
        assertEquals(true, caps["ime_enter"])
        assertEquals(false, caps["compound_field_guard"])
        assertEquals(false, caps["typed_target_evidence"])
        assertEquals(8, V024Contract.missingRequiredCapabilities(caps).size)
        // 모든 필수 키 구현 완료 시 빈 누락 목록
        val full = V024Contract.sessionCapabilities(V024Contract.REQUIRED_CAPABILITIES.toSet())
        assertTrue(V024Contract.missingRequiredCapabilities(full).isEmpty())
    }

    // ── 3. session_start 확장 계약 ────────────────────────────────────

    private fun sessionStartParams(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
        for ((k, v) in pairs) {
            when (v) {
                null -> put(k, JsonNull)
                is String -> put(k, v)
                is List<*> -> put(k, JsonArray(v.map { JsonPrimitive(it as String) }))
                else -> put(k, v.toString())
            }
        }
    }

    @Test
    fun parseSessionStartAcceptsNewContractAndLegacyRequests() {
        val ok = V024Contract.parseSessionStart(
            sessionStartParams("expected_package" to listOf("com.towneers.www"), "on_foreground_escape" to "abort"),
        ) as V024Contract.SessionStartParse.Valid
        assertFalse(ok.legacy)
        assertEquals(listOf("com.towneers.www"), ok.expectedPackage)
        assertEquals("abort", ok.onForegroundEscape)

        // 구형(v0.2.3) — expected_package 없음 → 하위 호환(전경 제한 없음)
        val legacy = V024Contract.parseSessionStart(buildJsonObject { put("label", "old"); put("fast_mode", true) })
                as V024Contract.SessionStartParse.Valid
        assertTrue(legacy.legacy)
        assertTrue(legacy.expectedPackage.isEmpty())
        assertNull(legacy.onForegroundEscape)

        // 명시적 null 도 없는 것과 같다
        val nullPkg = V024Contract.parseSessionStart(sessionStartParams("expected_package" to null))
                as V024Contract.SessionStartParse.Valid
        assertTrue(nullPkg.legacy)
        // params 자체가 null 인 요청도 구형으로 허용
        assertTrue((V024Contract.parseSessionStart(null) as V024Contract.SessionStartParse.Valid).legacy)
    }

    @Test
    fun parseSessionStartRejectsMalformedExpectedPackage() {
        val bad = listOf(
            buildJsonObject { put("expected_package", JsonArray(emptyList())); put("on_foreground_escape", "abort") },
            buildJsonObject { put("expected_package", "com.towneers.www"); put("on_foreground_escape", "abort") },
            buildJsonObject { put("expected_package", JsonArray(listOf(JsonPrimitive(1)))); put("on_foreground_escape", "abort") },
            buildJsonObject { put("expected_package", JsonArray(listOf(JsonPrimitive("com.towneers.www"), JsonPrimitive(" ")))); put("on_foreground_escape", "abort") },
            buildJsonObject { put("expected_package", JsonArray(listOf(JsonPrimitive("com.towneers.www"), JsonNull))); put("on_foreground_escape", "abort") },
        )
        for (p in bad) {
            val r = V024Contract.parseSessionStart(p)
            assertTrue("위반은 invalid_params: $p → $r", r is V024Contract.SessionStartParse.Invalid)
            assertEquals("invalid_params", (r as V024Contract.SessionStartParse.Invalid).message)
        }
    }

    @Test
    fun parseSessionStartRequiresAbortOnForegroundEscape() {
        val pkg = JsonArray(listOf(JsonPrimitive("com.towneers.www")))
        val missingEscape = buildJsonObject { put("expected_package", pkg) }
        val wrongEscape = buildJsonObject { put("expected_package", pkg); put("on_foreground_escape", "continue") }
        val upperEscape = buildJsonObject { put("expected_package", pkg); put("on_foreground_escape", "ABORT") }
        val nullEscape = buildJsonObject { put("expected_package", pkg); put("on_foreground_escape", JsonNull) }
        for (p in listOf(missingEscape, wrongEscape, upperEscape, nullEscape)) {
            assertTrue("$p 는 invalid_params", V024Contract.parseSessionStart(p) is V024Contract.SessionStartParse.Invalid)
        }
        // expected_package 가 여러 개여도 허용
        val multi = V024Contract.parseSessionStart(
            buildJsonObject {
                put("expected_package", JsonArray(listOf(JsonPrimitive("com.towneers.www"), JsonPrimitive("com.kakao.talk"))))
                put("on_foreground_escape", "abort")
            },
        ) as V024Contract.SessionStartParse.Valid
        assertEquals(listOf("com.towneers.www", "com.kakao.talk"), multi.expectedPackage)
    }

    @Test
    fun sessionEpochIncrementsOnEverySessionStartAndAutoStart() {
        val s = ActivitySession()
        assertEquals(0L, s.epoch)
        assertEquals(0L, s.snapshot().epoch)
        // 명시 session_start (새 세션) → 1
        assertTrue(s.start(now = 1_000L, label = "research:노트북"))
        assertEquals(1L, s.epoch)
        // 명령 연장(touch)은 epoch 를 올리지 않는다
        s.touch(2_000L)
        assertEquals(1L, s.epoch)
        // 활성 중 다시 session_start → 새 계약(epoch +1)
        assertFalse(s.start(now = 3_000L, label = "research:노트북:150000-300000"))
        assertEquals(2L, s.epoch)
        // 종료 뒤 첫 실제 명령의 자동 시작(touch) → 새 epoch
        assertTrue(s.end())
        assertTrue(s.touch(4_000L))
        assertEquals(3L, s.epoch)
        assertEquals(3L, s.snapshot().epoch)
        // 종료는 epoch 를 되돌리지 않는다(단조 증가 · 이전 epoch 무효화 근거)
        s.end()
        assertEquals(3L, s.epoch)
    }

    @Test
    fun sessionStoresExpectedPackageContractAndLegacyClearsIt() {
        val s = ActivitySession()
        s.start(
            now = 1_000L,
            label = "research:노트북:150000-300000",
            expectedPackage = listOf("com.towneers.www"),
            onForegroundEscape = "abort",
        )
        var snap = s.snapshot()
        assertEquals(listOf("com.towneers.www"), snap.expectedPackage)
        assertEquals("abort", snap.onForegroundEscape)
        // 활성 중 명령 연장은 계약을 유지한다
        s.touch(2_000L)
        assertEquals(listOf("com.towneers.www"), s.snapshot().expectedPackage)
        // 구형(v0.2.3) session_start → 예상 패키지 해제(전경 제한 없음)
        s.start(now = 3_000L, label = "legacy", expectedPackage = emptyList(), onForegroundEscape = null)
        snap = s.snapshot()
        assertTrue(snap.expectedPackage.isEmpty())
        assertNull(snap.onForegroundEscape)
        // 새 세션 자동 시작(touch)도 빈 계약으로 시작한다
        s.start(now = 4_000L, expectedPackage = listOf("com.towneers.www"), onForegroundEscape = "abort")
        s.end()
        assertTrue(s.touch(5_000L))
        assertTrue(s.snapshot().expectedPackage.isEmpty())
        assertNull(s.snapshot().onForegroundEscape)
    }

    // ── 4. 취소 · 원장 · 호출 주체 계약 ───────────────────────────────

    @Test
    fun cancelBeforeDoneAndLongPollTerminationCodesFollowX29X30() {
        // X29 — 취소·기한이 하나라도 확정이면 DONE 0회
        assertTrue(V024Contract.mayFinalizeDone(cancelled = false, deadlineExpired = false))
        assertFalse(V024Contract.mayFinalizeDone(cancelled = true, deadlineExpired = false))
        assertFalse(V024Contract.mayFinalizeDone(cancelled = false, deadlineExpired = true))
        assertFalse(V024Contract.mayFinalizeDone(cancelled = true, deadlineExpired = true))

        // X30 — 반환 직전 재확인: 철회가 없으면 null, 있으면 종료 코드만(우선순위 locked → owner_revoked → session_changed)
        assertNull(V024Contract.pollTerminationCode(locked = false, ownershipValid = true, sessionActive = true))
        assertEquals("locked", V024Contract.pollTerminationCode(locked = true, ownershipValid = true, sessionActive = true))
        assertEquals("owner_revoked", V024Contract.pollTerminationCode(locked = false, ownershipValid = false, sessionActive = true))
        assertEquals("session_changed", V024Contract.pollTerminationCode(locked = false, ownershipValid = true, sessionActive = false))
        assertEquals("locked", V024Contract.pollTerminationCode(locked = true, ownershipValid = false, sessionActive = false))
        assertEquals(listOf("locked", "owner_revoked", "session_changed"), V024Contract.TERMINATION_CODES)
        // 전경 이탈 뒤 복귀 유예 0
        assertEquals(0, V024Contract.FOREGROUND_RETURN_GRACE_COMMANDS)
        assertEquals("caller_denied", V024Contract.CALLER_DENIED)
    }

    @Test
    fun callerMustBeTheMissionOwnerForEveryQuery() {
        // 요청자 == 미션 소유자만 허용 — 롱폴 입구를 포함한 모든 조회에 같은 규칙(X30 · caller_denied)
        assertTrue(V024Contract.isCallerAllowed("mission-owner-1", "mission-owner-1"))
        assertFalse(V024Contract.isCallerAllowed("someone-else", "mission-owner-1"))
        assertFalse(V024Contract.isCallerAllowed("", ""))
        assertFalse(V024Contract.isCallerAllowed("   ", "   "))
        assertFalse(V024Contract.isCallerAllowed(null, "mission-owner-1"))
        assertFalse(V024Contract.isCallerAllowed("mission-owner-1", null))
        assertFalse(V024Contract.isCallerAllowed(null, null))
        assertEquals("caller_denied", V024Contract.CALLER_DENIED)
    }

    @Test
    fun ledgerStatesAndHttpOutcomeContract() {
        assertEquals(listOf("CREATED", "SENT", "ACKNOWLEDGED", "VERIFIED"), V024Contract.LEDGER_STATES)
        assertEquals(listOf("REJECTED", "UNKNOWN", "CANCELLED", "EXPIRED"), V024Contract.LEDGER_EXCEPTION_STATES)
        // 200 + ok + verified → VERIFIED · verified:false → 성공 아님(ACKNOWLEDGED → verify_failed 로 중단)
        assertEquals("VERIFIED", V024Contract.ledgerOutcomeForHttp(200, ok = true, verified = true))
        assertEquals("ACKNOWLEDGED", V024Contract.ledgerOutcomeForHttp(200, ok = true, verified = false))
        assertEquals("REJECTED", V024Contract.ledgerOutcomeForHttp(200, ok = false, verified = false))
        // 202 는 접수(성공 아님) · 502/504 는 UNKNOWN(자동 재전송 금지)
        assertEquals("ACKNOWLEDGED", V024Contract.ledgerOutcomeForHttp(202, ok = true, verified = false))
        assertEquals("UNKNOWN", V024Contract.ledgerOutcomeForHttp(504, ok = false, verified = false))
        assertEquals("UNKNOWN", V024Contract.ledgerOutcomeForHttp(502, ok = false, verified = false))
        assertEquals("UNKNOWN", V024Contract.ledgerOutcomeForHttp(500, ok = false, verified = false))
        // UNKNOWN·예외 상태는 자동 재전송 금지 — 진행 중 상태만 재시도 가능
        for (s in listOf("UNKNOWN", "REJECTED", "CANCELLED", "EXPIRED")) assertFalse(s, V024Contract.mayAutoResend(s))
        for (s in listOf("CREATED", "SENT", "ACKNOWLEDGED")) assertTrue(s, V024Contract.mayAutoResend(s))
    }

    @Test
    fun auditAllowedKeysAreClosedVocabularyWithoutRawContent() {
        val keys = V024Contract.AUDIT_ALLOWED_KEYS
        assertEquals(17, keys.size)
        assertEquals(
            setOf(
                "mission_id", "command_id", "seq", "epoch", "op", "method", "screen_kind",
                "expected_package", "actual_package", "elapsed_ms", "node_count", "candidate_count",
                "error_code", "verified", "text_len", "query_len", "http_status",
            ),
            keys,
        )
        // 원문 입력값·검색어·트리 텍스트·다른 앱 내용·스크린샷·토큰·쿠키는 기록 금지
        for (forbidden in listOf("text", "query", "nodes", "tree", "screenshot", "token", "cookie", "input", "raw", "content", "path")) {
            assertFalse("감사 허용 키에 원문류 키 금지: $forbidden", forbidden in keys)
        }
    }

    @Test
    fun t14LeaseDeadlineIsFixedOnceAndClamped() {
        val d = V024Contract.leaseDeadline(admittedAtMs = 1_000L, maxDurationMs = 120_000L)
        assertEquals(121_000L, d.expiresAtMs)
        assertFalse(d.expired(120_999L))
        assertTrue("기한 도래(>=)는 만료", d.expired(121_000L))
        assertTrue(d.expired(130_000L))
        assertEquals(500L, d.remainingMs(120_500L))
        assertEquals(0L, d.remainingMs(999_999L))
        // 상한·하한 클램프 — max_duration_ms 1..600000
        assertEquals(1L, V024Contract.leaseDeadline(0L, 0L).maxDurationMs)
        assertEquals(1L, V024Contract.leaseDeadline(0L, -5L).maxDurationMs)
        assertEquals(600_000L, V024Contract.leaseDeadline(0L, 9_999_999L).maxDurationMs)
        assertEquals(600_000L, V024Contract.leaseDeadline(0L, 600_000L).maxDurationMs)
    }

    @Test
    fun t14LeaseWaitRechecksDeadlineCancelAndOwnership() {
        val d = V024Contract.leaseDeadline(1_000L, 10_000L)   // 만료 11_000
        // 임차 대기에서 깨어난 시점이 기한 전 && 취소 없음 && 소유권 유효 → 시작 허용
        assertTrue(V024Contract.mayStartAfterLeaseWait(d, nowMs = 10_999L, cancelled = false, ownershipValid = true))
        // 임차 대기 중 기한 경과 → 세션 시작 0회 (X28)
        assertFalse(V024Contract.mayStartAfterLeaseWait(d, nowMs = 11_000L, cancelled = false, ownershipValid = true))
        // 인수 직후 취소·소유권 철회 → 시작 0회
        assertFalse(V024Contract.mayStartAfterLeaseWait(d, nowMs = 2_000L, cancelled = true, ownershipValid = true))
        assertFalse(V024Contract.mayStartAfterLeaseWait(d, nowMs = 2_000L, cancelled = false, ownershipValid = false))
        // X27 — 종료 불명 장치는 이전 세션 정합 확인 전 재임차 0회
        assertFalse(V024Contract.mayReacquire(previousSessionResolved = false, terminationUnknown = false))
        assertFalse(V024Contract.mayReacquire(previousSessionResolved = true, terminationUnknown = true))
        assertTrue(V024Contract.mayReacquire(previousSessionResolved = true, terminationUnknown = false))
    }

    @Test
    fun t06ResponseAttributionUsesCommandIdOnly() {
        val ok = V024Contract.attributeResponse("cmd-17")
        assertTrue(ok.attributed)
        assertEquals("cmd-17", ok.commandId)
        // 공백·빈 문자열·null 은 미귀속
        val blank = V024Contract.attributeResponse("   ")
        assertFalse(blank.attributed)
        assertNull(blank.commandId)
        val missing = V024Contract.attributeResponse(null)
        assertFalse(missing.attributed)
        assertNull(missing.commandId)
        // 앞뒤 공백은 정리하되 내용은 그대로
        assertEquals("cmd-18", V024Contract.attributeResponse(" cmd-18 ").commandId)
    }

    @Test
    fun leaseDeadlineAndResponseAttributionContractWordingIsPinnedInCodeAndDocs() {
        // 확정 문구(코드 상수)
        assertTrue(V024Contract.LEASE_DEADLINE_CONTRACT.startsWith("T14 임차 기한 — "))
        assertTrue(V024Contract.LEASE_DEADLINE_CONTRACT.contains("접수 시점의 단조 시계로 1회 확정"))
        assertTrue(V024Contract.LEASE_DEADLINE_CONTRACT.contains("임차 대기 중 기한이 지나면 세션을 시작하지 않는다"))
        assertTrue(V024Contract.LEASE_DEADLINE_CONTRACT.contains("이전 세션의 정합이 확인될 때까지 재임차하지 않는다"))
        assertTrue(V024Contract.RESPONSE_ATTRIBUTION_CONTRACT.startsWith("T06 응답 귀속 — "))
        assertTrue(V024Contract.RESPONSE_ATTRIBUTION_CONTRACT.contains("command_id 로만 귀속"))
        assertTrue(V024Contract.RESPONSE_ATTRIBUTION_CONTRACT.contains("command_id 가 없는 응답은 미귀속으로 남긴다"))
        // 같은 문구가 계약 문서에도 그대로 박혀 있다(문구 확정 · 드리프트 방지)
        val contracts = doc("V024_CONTRACTS.md")
        assertTrue("계약 문서에 T14 확정 문구", contracts.contains(V024Contract.LEASE_DEADLINE_CONTRACT))
        assertTrue("계약 문서에 T06 확정 문구", contracts.contains(V024Contract.RESPONSE_ATTRIBUTION_CONTRACT))
        assertTrue(contracts.contains("4012"))
        assertTrue(contracts.contains("FOREGROUND_ESCAPED"))
        for (key in V024Contract.ALL_CAPABILITIES) assertTrue("계약 문서에 capability 키 $key", contracts.contains(key))
        // PROTOCOL.md 도 같은 값을 가리킨다
        val protocol = doc("PROTOCOL.md")
        assertTrue(protocol.contains("4012"))
        assertTrue(protocol.contains("V024Contract"))
        assertTrue(protocol.contains("capabilities"))
    }

    // ── 5. 기존 프로토콜 불변 + 컨트롤러 배선 ─────────────────────────

    @Test
    fun protocolMethodsStayWithoutShellOrMissionMethodsAndCount20SinceV025() {
        // v0.2.4 PR-1 시점 17개 → v0.2.5 가 batch · wait_for_text · wait_idle 3종을 더해 20개(셸·미션 메서드 없음).
        assertEquals(20, Protocol.METHODS.size)
        for (m in listOf("session_start", "session_status", "session_end", "tree", "tap_node", "type_text", "key", "open_app")) {
            assertTrue(m, m in Protocol.METHODS)
        }
        assertFalse("shell" in Protocol.METHODS)
        assertFalse(Protocol.METHODS.any { it.startsWith("mission_") })
    }

    @Test
    fun controllerWiresV024SessionContractIntoSessionJsonAndSessionStart() {
        val c = controllerSrc()
        // sessionJson — session_epoch · capabilities 11키 · termination_reason · 예상 패키지 계약
        assertTrue(c.contains("put(\"session_epoch\", JsonPrimitive(snap.epoch))"))
        assertTrue(c.contains("put(\"capabilities\", buildJsonObject {"))
        assertTrue(c.contains("for ((key, value) in V024Contract.sessionCapabilities()) put(key, JsonPrimitive(value))"))
        assertTrue(c.contains("put(\"termination_reason\","))
        assertTrue(c.contains("put(\"session_expected_package\","))
        assertTrue(c.contains("put(\"on_foreground_escape\","))
        // 기존 세션 응답 키 유지(하위 호환 — 제거·개명 0)
        for (old in listOf("session_active", "session_label", "session_idle_timeout_ms", "session_command_count", "session_fast_mode", "last_session_end_reason")) {
            assertTrue("기존 키 유지: $old", c.contains("put(\"$old\""))
        }
        // session_start 파라미터 검증 → -32602 invalid_params · 세션 미시작
        assertTrue(c.contains("V024Contract.parseSessionStart(req.params) is V024Contract.SessionStartParse.Invalid"))
        assertTrue(c.contains("Protocol.error(id, Protocol.Errors.INVALID_PARAMS, \"invalid_params\")"))
        // beginCommandSession — 계약 파싱값을 ActivitySession.start 로 전달
        assertTrue(c.contains("expectedPackage = valid?.expectedPackage ?: emptyList()"))
        assertTrue(c.contains("onForegroundEscape = valid?.onForegroundEscape"))
        assertTrue(c.contains("epoch=\${activitySession.epoch}"))
        // 다른 곳에서 4012 숫자를 직접 하드코딩하지 않는다(상수 단일 출처)
        val rawUses = Regex("(?<![0-9])4012(?![0-9])").findAll(c).count()
        assertEquals("AgentController 에 4012 리터럴 0", 0, rawUses)
    }
}
