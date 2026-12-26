package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * v0.2.0 — **AccessibilityEvent 스트림(변화 diff) 정책**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.13: `onAccessibilityEvent` 이 이벤트마다 `refreshWindows()`(Binder 조회)만 하고 이벤트 자체를 밖으로
 * 보내지 않았다 → 에이전트는 "물어보고(RTT 170~300ms) 기다리는" 방법밖에 없었다.
 *
 * v0.2.0 해석(축 A-1):
 *  · 구독(opt-in): 새 메서드 `stream_start { types?, min_interval_ms?, quiet_ms?, max_per_sec? }` · `stream_stop` · `stream_state`.
 *    구독이 없으면 비용 0(기존과 동일).
 *  · 이벤트 핸들러에서는 **즉시 반환**(카운터·패키지·타입만 기록 · 트리 읽기 금지 — AOSP 권고).
 *  · [EventCoalescer] 로 코얼레싱: 최소 간격 `min_interval_ms`(기본 120ms · 하한 60ms) · 초당 `max_per_sec`(기본 8 · 상한 8) ·
 *    trailing `quiet_ms`(기본 80ms) 디바운스 → 애니메이션·스크롤 폭주에도 초당 8회 이내 스냅샷.
 *  · 스냅샷은 "의미 트리"(가시·의미 노드 · 텍스트 마스킹 · 최대 200) → [UiDiffPolicy.diff] 로
 *    `added / changed / removed` 만 담은 작은 JSON(`method:"ui_diff"`, JSON-RPC notification)을 만들어
 *    역방향 WSS 로 브리지에 푸시한다. 브리지는 `GET /events?since=rev&timeout_ms=…` 롱폴로 노출한다.
 */
data class StreamConfig(
    val types: Set<String> = DEFAULT_TYPES,
    val minIntervalMs: Int = DEFAULT_MIN_INTERVAL_MS,
    val quietMs: Int = DEFAULT_QUIET_MS,
    val maxPerSec: Int = DEFAULT_MAX_PER_SEC,
    val diff: Boolean = true,
    val mask: String = "L1",
) {
    val normalized: StreamConfig
        get() = copy(
            types = types.ifEmpty { DEFAULT_TYPES }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
            minIntervalMs = minIntervalMs.coerceIn(MIN_INTERVAL_FLOOR_MS, MAX_INTERVAL_CEILING_MS),
            quietMs = quietMs.coerceIn(0, MAX_QUIET_CEILING_MS),
            maxPerSec = maxPerSec.coerceIn(1, MAX_PER_SEC_CEILING),
            mask = if (mask.equals("none", ignoreCase = true)) "none" else "L1",
        )

    fun includes(type: String?): Boolean = type != null && type.trim().lowercase() in normalized.types

    companion object {
        /** 이벤트 유형 이름(폰의 AccessibilityEvent → 이 이름으로 접는다). */
        const val TYPE_WINDOW_STATE = "window_state"
        const val TYPE_WINDOWS = "windows"
        const val TYPE_CONTENT = "content"
        const val TYPE_SCROLL = "scroll"
        const val TYPE_CLICK = "click"
        const val TYPE_INPUT = "input"

        val DEFAULT_TYPES: Set<String> = setOf(TYPE_WINDOW_STATE, TYPE_WINDOWS, TYPE_CONTENT, TYPE_SCROLL, TYPE_CLICK, TYPE_INPUT)

        const val DEFAULT_MIN_INTERVAL_MS = 120
        const val DEFAULT_QUIET_MS = 80
        const val DEFAULT_MAX_PER_SEC = 8
        const val MIN_INTERVAL_FLOOR_MS = 60
        const val MAX_INTERVAL_CEILING_MS = 500
        const val MAX_QUIET_CEILING_MS = 500
        const val MAX_PER_SEC_CEILING = 8

        /** `stream_start` params → 정규화된 설정. 타입이 없으면 기본 6종. */
        fun fromParams(params: JsonObject?): StreamConfig {
            val types = (params?.get("types") as? JsonArray)?.mapNotNull { el ->
                runCatching { el.jsonPrimitive.content }.getOrNull()
            }?.toSet() ?: DEFAULT_TYPES
            val minInterval = (params?.get("min_interval_ms") as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: DEFAULT_MIN_INTERVAL_MS
            val quiet = (params?.get("quiet_ms") as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: DEFAULT_QUIET_MS
            val maxPerSec = (params?.get("max_per_sec") as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: DEFAULT_MAX_PER_SEC
            val diff = (params?.get("diff") as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: true
            val mask = (params?.get("mask") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "L1"
            return StreamConfig(types = types, minIntervalMs = minInterval, quietMs = quiet, maxPerSec = maxPerSec, diff = diff, mask = mask).normalized
        }
    }
}

/**
 * 이벤트 코얼레서 — 시각 주입(순수 로직).
 *  · `offer(now)` 는 이벤트가 왔음을 기록하고 **지금 바로** 스냅샷을 만들지(leading) 돌려준다.
 *  · 직후 폭주하는 이벤트는 `min_interval_ms`·`max_per_sec` 예산 안에서만 emit 된다.
 *  · emit 뒤 추가 이벤트가 있으면 `poll(now)` 이 `quiet_ms` 정적 뒤 true → trailing 스냅샷 1회.
 */
class EventCoalescer(
    val config: StreamConfig,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val emitTimes = ArrayDeque<Long>()
    private var lastEmitAt: Long = Long.MIN_VALUE
    private var lastEventAt: Long = Long.MIN_VALUE

    /** 아직 스냅샷으로 방출되지 않은 이벤트가 있는가. */
    var pending: Boolean = false
        private set

    /** 대기 중인 이벤트의 마지막 사유(진단·diff reason). */
    var pendingReason: String? = null
        private set

    /** 지금까지 방출한 스냅샷 수(진단). */
    var emittedCount: Int = 0
        private set

    /** 이벤트 수신 — 지금 바로 스냅샷을 만들면 true. (호출자가 true 면 [markEmitted] 후 스냅샷·diff 생성) */
    fun offer(nowMs: Long = clock(), reason: String? = null): Boolean {
        lastEventAt = nowMs
        pending = true
        if (reason != null) pendingReason = reason
        return canEmit(nowMs)
    }

    /** trailing 방출 시점인가 — pending 이고 마지막 이벤트 뒤 quiet_ms 가 지났으며 예산이 남았을 때. */
    fun poll(nowMs: Long = clock()): Boolean {
        if (!pending) return false
        if (nowMs - lastEventAt < config.quietMs) return false
        return canEmit(nowMs)
    }

    /** 스냅샷을 방출했음을 기록한다(예산 소비 · pending 해제). */
    fun markEmitted(nowMs: Long = clock()) {
        lastEmitAt = nowMs
        emitTimes.addLast(nowMs)
        pending = false
        pendingReason = null
        emittedCount += 1
        prune(nowMs)
    }

    /** 구독 해제·세션 종료 시 상태 초기화. */
    fun reset() {
        emitTimes.clear()
        lastEmitAt = Long.MIN_VALUE
        lastEventAt = Long.MIN_VALUE
        pending = false
        pendingReason = null
        emittedCount = 0
    }

    /** 다음 trailing 방출까지 남은 시간(ms) — 예약용. 방출 불가면 -1. */
    fun nextPollDelayMs(nowMs: Long = clock()): Long {
        if (!pending) return -1L
        val quietRemain = (lastEventAt + config.quietMs - nowMs).coerceAtLeast(0L)
        val intervalRemain = if (lastEmitAt == Long.MIN_VALUE) 0L else (lastEmitAt + config.minIntervalMs - nowMs).coerceAtLeast(0L)
        return maxOf(quietRemain, intervalRemain)
    }

    private fun canEmit(nowMs: Long): Boolean {
        prune(nowMs)
        if (lastEmitAt != Long.MIN_VALUE && nowMs - lastEmitAt < config.minIntervalMs) return false
        return emitTimes.size < config.maxPerSec
    }

    private fun prune(nowMs: Long) {
        while (emitTimes.isNotEmpty() && nowMs - emitTimes.first() >= 1_000L) emitTimes.removeFirst()
    }
}

/** diff 노드 1개 — 텍스트는 마스킹·60자 절단 후에만 담는다. */
data class DiffNode(
    /** 현재 스냅샷의 인덱스(= tree 응답 `i`). removed 는 이 값이 사라진 것이다. */
    val i: Int,
    val t: String,
    val d: String,
    val b: List<Int>,
    val f: Int,
    val cls: String,
    val id: String,
    val depth: Int,
    val key: String,
)

/** diff 결과 — 한 스냅샷(rev)과 그 변화. */
data class UiDiffResult(
    val rev: Long,
    val added: List<DiffNode>,
    val changed: List<DiffNode>,
    val removed: List<Int>,
    val total: Int,
) {
    val changedCount: Int get() = added.size + changed.size + removed.size
    val hasChange: Boolean get() = changedCount > 0
}

object UiDiffPolicy {
    const val TEXT_MAX = 60
    /** 한 이벤트에 담는 added/changed 상한(프레임 크기 보호). */
    const val MAX_DIFF_NODES = 60

    /** diff 용 텍스트 정제 — 공백 접기 · 마스킹 · 60자 절단. */
    fun sanitizeText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val collapsed = raw.trim().replace(Regex("\\s+"), " ")
        val masked = DataMaskPolicy.mask(collapsed)
        return if (masked.length <= TEXT_MAX) masked else masked.take(TEXT_MAX - 1).trimEnd() + "…"
    }

    fun keyOf(id: String, cls: String, bounds: List<Int>, depth: Int): String =
        "$id|$cls|${bounds.joinToString(",")}|$depth"

    /**
     * 이전 스냅샷(키→노드)과 현재 스냅샷을 비교한다.
     *  · 키 = `viewId|class|bounds|depth` — 같은 자리 같은 클래스의 노드 텍스트·플래그가 바뀌면 `changed`.
     *  · 이전에 없던 키는 `added`, 현재에 없는 키는 `removed`(이전 인덱스 `i`).
     */
    fun diff(
        previous: List<DiffNode>,
        current: List<DiffNode>,
        rev: Long,
        maxNodes: Int = MAX_DIFF_NODES,
    ): UiDiffResult {
        val prevByKey = HashMap<String, DiffNode>(previous.size * 2)
        for (n in previous) prevByKey[n.key] = n
        val curKeys = HashSet<String>(current.size * 2)
        val added = ArrayList<DiffNode>()
        val changed = ArrayList<DiffNode>()
        for (n in current) {
            curKeys.add(n.key)
            val old = prevByKey[n.key]
            when {
                old == null -> added.add(n)
                old.t != n.t || old.d != n.d || old.f != n.f || old.b != n.b -> changed.add(n)
            }
        }
        val removed = ArrayList<Int>()
        for (n in previous) if (n.key !in curKeys) removed.add(n.i)
        return UiDiffResult(
            rev = rev,
            added = added.take(maxNodes),
            changed = changed.take(maxNodes),
            removed = removed.take(maxNodes),
            total = current.size,
        )
    }

    /** diff 노드 → JSON `{i,t,b,f,cls,id}` (빈 필드는 생략 — 프레임 크기 절약). */
    fun nodeJson(n: DiffNode): JsonObject = buildJsonObject {
        put("i", JsonPrimitive(n.i))
        if (n.t.isNotEmpty()) put("t", JsonPrimitive(n.t))
        if (n.d.isNotEmpty()) put("d", JsonPrimitive(n.d))
        put("b", JsonArray(n.b.map { JsonPrimitive(it) }))
        put("f", JsonPrimitive(n.f))
        put("cls", JsonPrimitive(n.cls))
        if (n.id.isNotEmpty()) put("id", JsonPrimitive(n.id))
    }

    /** `ui_diff` 알림 params JSON — `{"rev","t","pkg","reason","settled","changed","total","added","changed","removed"}`. */
    fun eventJson(
        result: UiDiffResult,
        nowMs: Long,
        pkg: String,
        reason: String,
        settled: Boolean = true,
    ): JsonObject = buildJsonObject {
        put("rev", JsonPrimitive(result.rev))
        put("t", JsonPrimitive(nowMs))
        put("pkg", JsonPrimitive(pkg))
        put("reason", JsonPrimitive(reason))
        put("settled", JsonPrimitive(settled))
        // 주의 — v0.2 설계 예시는 changed 수와 changed 배열을 같은 키 이름으로 적었지만, JSON 중복 키를 피하려고 수는 `changed_count` 로 싣는다.
        put("changed_count", JsonPrimitive(result.changedCount))
        put("total", JsonPrimitive(result.total))
        put("added", JsonArray(result.added.map { nodeJson(it) }))
        put("changed", JsonArray(result.changed.map { nodeJson(it) }))
        put("removed", JsonArray(result.removed.map { JsonPrimitive(it) }))
    }

    /** JSON-RPC 2.0 notification 프레임(폰 → 브리지 푸시 · id 없음). */
    fun notificationFrame(params: JsonObject): String = buildJsonObject {
        put("jsonrpc", JsonPrimitive(Protocol.JSONRPC))
        put("method", JsonPrimitive("ui_diff"))
        put("params", params)
    }.toString()

    /** 브리지가 받은 params 에서 rev 를 안전하게 읽는다 — 없거나 숫자가 아니면 null. */
    fun revOf(params: JsonObject?): Long? {
        val el = params?.get("rev") ?: return null
        return runCatching { (el as JsonPrimitive).content.toLongOrNull() }.getOrNull()
    }

    /** 브리지/디버그용 요약 — params 를 다시 읽어 counts 만 뽑는다. */
    fun summaryOf(params: JsonObject?): Map<String, Any?> {
        val obj = params ?: return emptyMap()
        fun arr(k: String) = runCatching { obj[k]?.jsonArray?.size }.getOrNull() ?: 0
        val rev = revOf(obj)
        val t = runCatching { obj["t"]?.jsonPrimitive?.content?.toLongOrNull() }.getOrNull()
        val pkg = runCatching { obj["pkg"]?.jsonPrimitive?.content }.getOrNull() ?: ""
        val reason = runCatching { obj["reason"]?.jsonPrimitive?.content }.getOrNull() ?: ""
        return mapOf("rev" to rev, "t" to t, "pkg" to pkg, "reason" to reason, "added" to arr("added"), "changed" to arr("changed"), "removed" to arr("removed"))
    }
}
