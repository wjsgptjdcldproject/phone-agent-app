package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Protocol(JSON-RPC 2.0) · AuditLog · Guardrails 검증. */
class ProtocolTest {

    @Test
    fun parseValidRequestAndRejectUnknownMethodOrBadJson() {
        val text = """{"jsonrpc":"2.0","id":"c1","method":"tap","params":{"x":100,"y":200}}"""
        val req = Protocol.parseRequest(text).getOrThrow()
        assertEquals("c1", req.id)
        assertEquals("tap", req.method)
        assertEquals(100, Protocol.run { req.params.int("x") })
        assertEquals(200, Protocol.run { req.params.int("y") })
        assertTrue(Protocol.parseRequest("""{"jsonrpc":"2.0","id":"c1","method":"shell"}""").isFailure)
        assertTrue(Protocol.parseRequest("not json").isFailure)
        assertTrue(Protocol.parseRequest("""{"jsonrpc":"1.0","id":"c1","method":"tap"}""").isFailure)
        assertEquals(20, Protocol.METHODS.size)
        assertFalse("shell" in Protocol.METHODS)
        // v0.1.13 — 작업 세션 메서드 3종
        assertTrue("session_start" in Protocol.METHODS)
        assertTrue("session_end" in Protocol.METHODS)
        assertTrue("session_status" in Protocol.METHODS)
        // v0.2.0 — 화면 이벤트 스트림(변화 diff 구독) 3종
        assertTrue("stream_start" in Protocol.METHODS)
        assertTrue("stream_stop" in Protocol.METHODS)
        assertTrue("stream_state" in Protocol.METHODS)
        // v0.2.5 — 고속·정밀 3종(batch · wait_for_text · wait_idle)
        assertTrue("batch" in Protocol.METHODS)
        assertTrue("wait_for_text" in Protocol.METHODS)
        assertTrue("wait_idle" in Protocol.METHODS)
        // 아일랜드·원격 UI 필드 없음
        assertTrue(Protocol.METHODS.none { it.contains("island") || it.contains("theme") || it.contains("stop_position") })
    }

    @Test
    fun responseRoundTripAndHelpers() {
        val ok = Protocol.ok("c1", Protocol.result(true, verified = true, evidence = "gesture_completed"))
        val encoded = Protocol.encodeResponse(ok)
        val parsed = Protocol.parseResponse(encoded).getOrThrow()
        assertEquals("c1", parsed.id)
        assertNull(parsed.error)
        assertEquals(true, Protocol.run { parsed.result.bool("ok") })
        assertEquals(true, Protocol.run { parsed.result.bool("verified") })
        assertEquals("gesture_completed", Protocol.run { parsed.result.str("evidence") })

        val err = Protocol.error("c2", Protocol.Errors.CONFIRM_ACTIVE, StopReason.CONFIRM_ACTIVE.key)
        val parsedErr = Protocol.parseResponse(Protocol.encodeResponse(err)).getOrThrow()
        assertEquals(Protocol.Errors.CONFIRM_ACTIVE, parsedErr.error?.code)
        assertEquals("confirm_active", parsedErr.error?.message)
        assertTrue(Protocol.parseResponse("{}").isFailure)
    }

    @Test
    fun errorMappingCoversAllStopReasons() {
        for (reason in StopReason.entries) {
            val resp = Protocol.errorFor(reason, "id")
            assertNotNull(resp.error)
            assertEquals(reason.key, resp.error?.message)
        }
        assertEquals(Protocol.Errors.CONFIRM_ACTIVE, Protocol.errorFor(StopReason.CONFIRM_ACTIVE, "id").error?.code)
        assertEquals(Protocol.Errors.SCREEN_OFF, Protocol.errorFor(StopReason.SCREEN_OFF, "id").error?.code)
        assertEquals(Protocol.Errors.LOCKED, Protocol.errorFor(StopReason.LOCKED, "id").error?.code)
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, Protocol.errorFor(StopReason.KEYWORD_GUARD, "id").error?.code)
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, Protocol.errorFor(StopReason.CAPTURE_SECURE, "id").error?.code)
        assertEquals(Protocol.Errors.NOT_ALLOWED, Protocol.errorFor(StopReason.NOT_ALLOWLISTED, "id").error?.code)
        assertEquals(Protocol.Errors.STOPPED, Protocol.errorFor(StopReason.STOPPED_BY_USER, "id").error?.code)
    }

    @Test
    fun frameLimitIsFourMiB() {
        assertTrue(Protocol.fitsFrame(1024))
        assertTrue(Protocol.fitsFrame(Guardrails.MAX_FRAME_BYTES))
        assertFalse(Protocol.fitsFrame(Guardrails.MAX_FRAME_BYTES + 1))
        assertFalse(Protocol.fitsFrame(0))
    }

    @Test
    fun commandEnvelopeRoundTripCarriesReplayFields() {
        val env = CommandEnvelope("cmd-9", 42L, 9_999L, "tap", buildJsonObject { put("x", JsonPrimitive(1)) })
        val back = Protocol.parseEnvelope(Protocol.encodeEnvelope(env)).getOrThrow()
        assertEquals("cmd-9", back.commandId)
        assertEquals(42L, back.seq)
        assertEquals(9_999L, back.expiresAtMs)
        assertEquals("tap", back.method)
    }

    @Test
    fun detailedRequestParseReturnsJsonRpcErrorCodesAndId() {
        val ok = Protocol.parseRequestDetailed("""{"jsonrpc":"2.0","id":"c1","method":"tap","params":{"x":1}}""")
        assertTrue(ok is Protocol.RequestParse.Ok)
        assertEquals("tap", (ok as Protocol.RequestParse.Ok).request.method)
        // 모르는 메서드(shell) → -32601 · id 를 그대로 돌려준다
        val shell = Protocol.parseRequestDetailed("""{"jsonrpc":"2.0","id":"c2","method":"shell"}""")
        assertEquals(Protocol.RequestParse.Error("c2", Protocol.Errors.METHOD_NOT_FOUND, "method_not_found"), shell)
        // 깨진 JSON → -32700 · id 없음
        val broken = Protocol.parseRequestDetailed("not json")
        assertEquals(Protocol.RequestParse.Error(null, Protocol.Errors.PARSE_ERROR, "parse_error"), broken)
        // 버전 틀림 · id 없음 → -32600
        assertEquals(
            Protocol.RequestParse.Error("c3", Protocol.Errors.INVALID_REQUEST, "invalid_request"),
            Protocol.parseRequestDetailed("""{"jsonrpc":"1.0","id":"c3","method":"tap"}"""),
        )
        assertEquals(
            Protocol.RequestParse.Error(null, Protocol.Errors.INVALID_REQUEST, "invalid_id"),
            Protocol.parseRequestDetailed("""{"jsonrpc":"2.0","method":"tap"}"""),
        )
        // params 가 객체가 아니면 -32602
        assertEquals(
            Protocol.RequestParse.Error("c4", Protocol.Errors.INVALID_PARAMS, "invalid_params"),
            Protocol.parseRequestDetailed("""{"jsonrpc":"2.0","id":"c4","method":"tap","params":[1,2]}"""),
        )
        // params 없음은 허용(status 등)
        assertTrue(Protocol.parseRequestDetailed("""{"jsonrpc":"2.0","id":"c5","method":"status"}""") is Protocol.RequestParse.Ok)
    }

    @Test
    fun guardrailsMatchMasterPlanNumbers() {
        assertEquals(250L, Guardrails.LEAD_TIME_MS)
        assertEquals(200L, Guardrails.LEAD_TIME_MIN_MS)
        assertEquals(300L, Guardrails.LEAD_TIME_MAX_MS)
        assertEquals(60_000L, Guardrails.CONFIRM_TTL_MS)
        assertEquals(15 * 60_000L, Guardrails.AUTO_OFF_IDLE_MS)
        assertEquals(30, Guardrails.RATE_LIMIT_ACTIONS)
        assertEquals(5, Guardrails.AUTH_MAX_FAILURES)
        assertEquals(4 * 1024 * 1024, Guardrails.MAX_FRAME_BYTES)
        assertEquals(30, Guardrails.TREE_MAX_DEPTH)
        assertEquals(500, Guardrails.TREE_MAX_NODES)
        assertEquals(listOf(1, 2, 4, 8, 16, 30), (0..5).map { Guardrails.nextBackoffSeconds(it) })
        assertEquals(30, Guardrails.nextBackoffSeconds(99))
    }

    @Test
    fun auditLogWritesWhitelistedFieldsAndPrunesOldFiles() {
        val dir = Files.createTempDirectory("audit-test").toFile()
        try {
            var now = System.currentTimeMillis()
            val log = AuditLog(dir, clock = { now })
            val entry = AuditEntry(now, "cmd-1", "tap", "com.kakao.talk", "카카오톡", "ok", 650L, null)
            log.append(entry)
            val exported = log.exportAll()
            assertTrue(exported.contains("cmd-1"))
            assertTrue(exported.contains("com.kakao.talk"))
            assertTrue(exported.contains("\"action\":\"tap\""))
            assertFalse(exported.contains("인증번호"))
            assertEquals(1, log.files().size)
            // 8일 전 파일 → prune 으로 삭제(7일 보존)
            val old = now - 8L * 24 * 60 * 60 * 1000
            val oldFile = log.fileFor(old)
            oldFile.writeText("{\"ts\":1}\n")
            assertEquals(2, log.files().size)
            val deleted = log.prune(now)
            assertEquals(1, deleted)
            assertFalse(oldFile.exists())
            assertTrue(log.fileFor(now).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun auditLineContainsNoExtraFields() {
        val line = AuditLog.encodeLine(AuditEntry(1L, "c", "tap", "p", "l", "ok", 10L, "r"))
        assertTrue(line.contains("\"reason\":\"r\""))
        assertFalse(line.contains("node"))
        assertFalse(line.contains("text"))
        assertFalse(line.contains("screenshot"))
    }
}
