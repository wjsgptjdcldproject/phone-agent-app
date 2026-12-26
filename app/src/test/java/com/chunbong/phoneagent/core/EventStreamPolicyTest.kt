package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — AccessibilityEvent 스트림(변화 diff) 정책 검증.
 *  · 코얼레싱: 최소 간격 120ms · 초당 8회 상한 · trailing quiet 80ms 디바운스.
 *  · diff: added / changed / removed · 텍스트 마스킹·60자 절단 · `ui_diff` 알림 프레임(id 없음).
 */
class EventStreamPolicyTest {

    private fun params(vararg pairs: Pair<String, kotlinx.serialization.json.JsonElement>) =
        buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    @Test
    fun configDefaultsAndClamping() {
        val d = StreamConfig.fromParams(null)
        assertEquals(StreamConfig.DEFAULT_TYPES, d.types)
        assertEquals(120, d.minIntervalMs)
        assertEquals(80, d.quietMs)
        assertEquals(8, d.maxPerSec)
        assertEquals("L1", d.mask)

        // 하한/상한 클램프 — 원격이 간격을 0으로 줄이거나 초당 100회를 요구할 수 없다.
        val p = params(
            "min_interval_ms" to JsonPrimitive(1),
            "quiet_ms" to JsonPrimitive(9999),
            "max_per_sec" to JsonPrimitive(100),
            "types" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("window_state"), JsonPrimitive("content"))),
            "mask" to JsonPrimitive("none"),
            "diff" to JsonPrimitive(false),
        )
        val c = StreamConfig.fromParams(p)
        assertEquals(StreamConfig.MIN_INTERVAL_FLOOR_MS, c.minIntervalMs)
        assertEquals(StreamConfig.MAX_QUIET_CEILING_MS, c.quietMs)
        assertEquals(StreamConfig.MAX_PER_SEC_CEILING, c.maxPerSec)
        assertEquals(setOf("window_state", "content"), c.types)
        assertEquals("none", c.mask)
        assertFalse(c.diff)
        assertTrue(c.includes("WINDOW_STATE"))
        assertFalse(c.includes("scroll"))
        assertFalse(c.includes(null))
    }

    @Test
    fun coalescerCapsBurstToPerSecondBudgetAndHonoursMinInterval() {
        val cfg = StreamConfig(maxPerSec = 8, minIntervalMs = 120, quietMs = 80)
        val c = EventCoalescer(cfg)
        val emitted = ArrayList<Long>()
        // 1초 동안 10ms 간격 100개 이벤트 폭주
        for (t in 0L until 1000L step 10L) {
            if (c.offer(t, "content")) {
                c.markEmitted(t)
                emitted.add(t)
            }
        }
        assertTrue("초당 8회 상한: ${emitted}", emitted.size <= 8)
        assertTrue(emitted.isNotEmpty())
        for (i in 1 until emitted.size) {
            assertTrue("최소 간격 120ms", emitted[i] - emitted[i - 1] >= 120L)
        }
        assertEquals(emitted.size, c.emittedCount)
    }

    @Test
    fun trailingPollWaitsQuietDebounceAndSkipsWhenNotPending() {
        val cfg = StreamConfig(maxPerSec = 8, minIntervalMs = 120, quietMs = 80)
        val c = EventCoalescer(cfg)
        assertTrue(c.offer(0, "window_state"))
        c.markEmitted(0)
        // 직후 폭주 — 예산(간격) 때문에 즉시 emit 못 함 · pending 유지
        assertFalse(c.offer(10, "content"))
        assertFalse(c.offer(50, "scroll"))
        assertTrue(c.pending)
        assertEquals("scroll", c.pendingReason)
        assertFalse("quiet 80ms 전", c.poll(120))
        assertFalse("마지막 이벤트 50 + quiet 80 = 130 전", c.poll(129))
        assertTrue("130ms 에 trailing 방출", c.poll(130))
        c.markEmitted(130)
        assertFalse(c.pending)
        assertFalse(c.poll(500))
        // reset
        c.offer(600, "content")
        c.reset()
        assertFalse(c.pending)
        assertEquals(0, c.emittedCount)
    }

    @Test
    fun diffReportsAddedChangedRemovedWithStableKey() {
        fun n(i: Int, t: String, f: Int = 0, key: String) = DiffNode(i = i, t = t, d = "", b = listOf(0, 0, 10, 10), f = f, cls = "TextView", id = "", depth = 1, key = key)
        val prev = listOf(n(0, "홈", key = "k0"), n(1, "검색", key = "k1"))
        val cur = listOf(n(0, "홈", key = "k0"), n(1, "검색 결과", key = "k1"), n(2, "노트북", f = 1, key = "k2"))
        val d = UiDiffPolicy.diff(prev, cur, rev = 5L)
        assertEquals(5L, d.rev)
        assertEquals(listOf("노트북"), d.added.map { it.t })
        assertEquals(listOf("검색 결과"), d.changed.map { it.t })
        assertTrue(d.removed.isEmpty())
        assertEquals(2, d.changedCount)
        assertTrue(d.hasChange)

        // removed — 이전 인덱스
        val d2 = UiDiffPolicy.diff(cur, listOf(n(0, "홈", key = "k0")), rev = 6L)
        assertEquals(listOf(1, 2), d2.removed)
        // 변화 없음
        assertFalse(UiDiffPolicy.diff(cur, cur, rev = 7L).hasChange)
    }

    @Test
    fun diffJsonCarriesNoIdNoRawPiiAndIsNotificationFrame() {
        val long = "가".repeat(100)
        assertEquals(60, UiDiffPolicy.sanitizeText(long).length)
        assertTrue(UiDiffPolicy.sanitizeText(long).endsWith("…"))
        assertEquals("카드 [redacted:card] 결제", UiDiffPolicy.sanitizeText("카드  1234-5678-9012-3456\n결제"))

        val node = DiffNode(i = 2, t = "노트북", d = "", b = listOf(0, 1, 10, 20), f = 1, cls = "TextView", id = "title", depth = 2, key = "k")
        val result = UiDiffResult(rev = 9L, added = listOf(node), changed = emptyList(), removed = listOf(4), total = 3)
        val json = UiDiffPolicy.eventJson(result, nowMs = 123L, pkg = "com.towneers.www", reason = "content", settled = true)
        assertEquals(9L, json["rev"]!!.jsonPrimitive.content.toLong())
        assertEquals(2, json["changed_count"]!!.jsonPrimitive.content.toInt())
        assertEquals(0, json["changed"]!!.let { (it as kotlinx.serialization.json.JsonArray).size })
        assertEquals(3, json["total"]!!.jsonPrimitive.content.toInt())
        assertEquals(1, json["added"]!!.let { (it as kotlinx.serialization.json.JsonArray).size })
        val frame = UiDiffPolicy.notificationFrame(json)
        assertTrue(frame.contains("\"method\":\"ui_diff\""))
        val parsed = kotlinx.serialization.json.Json.parseToJsonElement(frame).jsonObject
        assertEquals("ui_diff", parsed["method"]!!.jsonPrimitive.content)
        // notification — 프레임 최상위에 id 없음(노드 필드의 id 와 다르다)
        assertNull(parsed["id"])
        assertNotNull(parsed["params"])
        assertEquals(9L, UiDiffPolicy.revOf(json))
        assertEquals(null, UiDiffPolicy.revOf(null))
        val summary = UiDiffPolicy.summaryOf(json)
        assertEquals(1, summary["added"])
        assertEquals(1, summary["removed"])
    }
}
