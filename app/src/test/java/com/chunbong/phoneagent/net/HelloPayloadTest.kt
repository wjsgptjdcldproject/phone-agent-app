package com.chunbong.phoneagent.net

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** hello 첫 프레임 params — 1회용 페어 코드 포함/미포함 규칙. */
class HelloPayloadTest {

    @Test
    fun helloCarriesVersionTokenDeviceCaps() {
        val p = HelloPayload.params(token = "ab".repeat(32), device = "samsung SM-S918N", caps = "tap,tree")
        assertEquals(PcBridgeSpec.PROTOCOL_VERSION.toDouble(), (p["version"] as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals("ab".repeat(32), p["token"]!!.jsonPrimitive.content)
        assertEquals("samsung SM-S918N", p["device"]!!.jsonPrimitive.content)
        assertEquals("tap,tree", p["caps"]!!.jsonPrimitive.content)
        assertNull(p[HelloPayload.KEY_CODE])
    }

    @Test
    fun pairCodeIsSentOnceAndUppercased() {
        val p = HelloPayload.params(token = "t", device = "d", caps = "c", pairCode = " ab12cd ")
        assertEquals("AB12CD", p["code"]!!.jsonPrimitive.content)
        // 빈 코드·공백만 있으면 code 키 자체를 넣지 않는다
        assertFalse(HelloPayload.params("t", "d", "c", "").containsKey(HelloPayload.KEY_CODE))
        assertFalse(HelloPayload.params("t", "d", "c", "   ").containsKey(HelloPayload.KEY_CODE))
        assertFalse(HelloPayload.params("t", "d", "c", null).containsKey(HelloPayload.KEY_CODE))
    }

    @Test
    fun bridgeConsumesSameFieldName() {
        // bridge/phone_agent_bridge.py: params.get("code") — 키 이름 고정
        val p = HelloPayload.params("t", "d", "c", "XYZ789")
        assertTrue(p.containsKey("code"))
        assertEquals("XYZ789", p["code"]!!.jsonPrimitive.content)
    }
}
