package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — 키워드 가드 차단 응답의 `error.data` 진단 메타데이터 검증(원문 텍스트 없음).
 */
class ProtocolKeywordDataTest {

    @Test
    fun keywordGuardErrorCarriesSafeDiagnosticDataInErrorData() {
        val resp = Protocol.errorForKeyword(
            StopReason.KEYWORD_GUARD, "c1", category = "payment", scope = "prose",
            condition = "keyword_in_prose", action = "tap",
        )
        val err = resp.error!!
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, err.code) // 4005 그대로
        assertEquals("keyword_guard", err.message)
        val data: JsonObject = err.data!!
        assertEquals("keyword_guard", (data["reason"] as JsonPrimitive).content)
        assertEquals("payment", (data["keyword_category"] as JsonPrimitive).content)
        assertEquals("prose", (data["keyword_scope"] as JsonPrimitive).content)
        assertEquals("keyword_in_prose", (data["matched_condition"] as JsonPrimitive).content)
        assertEquals("tap", (data["action"] as JsonPrimitive).content)

        // 직렬화 왕복 — error.data 가 그대로 전달된다
        val encoded = Protocol.encodeResponse(resp)
        assertTrue(encoded.contains("\"data\""))
        assertTrue(encoded.contains("\"keyword_category\":\"payment\""))
        val back = Protocol.parseResponse(encoded).getOrThrow()
        assertEquals("payment", (back.error!!.data!!["keyword_category"] as JsonPrimitive).content)
        assertEquals("keyword_in_prose", (back.error!!.data!!["matched_condition"] as JsonPrimitive).content)
    }

    @Test
    fun errorDataIsOmittedForOrdinaryErrorsAndPlainErrorForStillHasNoData() {
        // 기존 호출(데이터 없음)은 종전과 완전히 같다 — data 키 없음
        val plain = Protocol.errorFor(StopReason.KEYWORD_GUARD, "id")
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, plain.error?.code)
        assertEquals("keyword_guard", plain.error?.message)
        assertNull(plain.error?.data)
        assertFalse(Protocol.encodeResponse(plain).contains("\"data\""))

        // 비 KEYWORD_GUARD 사유를 errorForKeyword 로 보내면 데이터 없이 기존 매핑
        val notKeyword = Protocol.errorForKeyword(StopReason.CAPTURE_SECURE, "id", "payment", "prose", "x", "screenshot")
        assertNull(notKeyword.error?.data)
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, notKeyword.error?.code)
        assertEquals("capture_secure", notKeyword.error?.message)
    }

    @Test
    fun errorDataBuilderOnlyIncludesProvidedFields() {
        val d = Protocol.errorData(StopReason.KEYWORD_GUARD, category = "auth", action = "tree")
        assertEquals("keyword_guard", (d["reason"] as JsonPrimitive).content)
        assertEquals("auth", (d["keyword_category"] as JsonPrimitive).content)
        assertEquals("tree", (d["action"] as JsonPrimitive).content)
        assertNull(d["keyword_scope"])
        assertNull(d["matched_condition"])
        assertNotNull(d.jsonObject)
        assertEquals("auth", d.jsonObject["keyword_category"]!!.jsonPrimitive.content)
    }
}
