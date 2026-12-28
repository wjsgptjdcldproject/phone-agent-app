package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.SemanticTreePolicy
import com.chunbong.phoneagent.engine.TreeSnapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * v0.2.5 — **고속·정밀** 정책 (순수 Kotlin · Android 의존 0 · JVM 단위 테스트 대상).
 *
 *  · **batch** — 여러 액션을 1회 요청으로 폰 안에서 순차 실행(`parseBatch` · `normalizeStep`).
 *    단계 별칭: `type_into` → `type_text`, `ime_enter` → `key{key:"enter"}`, `wait` → `wait_for_text|wait_idle`.
 *    중첩 `batch` · 세션/스트림/중지 명령은 단계로 넣을 수 없다(`nested_batch` · `invalid_step`).
 *  · **wait_for_text / wait_idle** — 폰 내부 이벤트 기반 대기(외부 폴링 왕복 0) —
 *    `findTextMatch`(정확 → 부분, 비밀번호 필드 제외) · 기본/상한 시간 상수.
 *  · **screenshot maxWidth · quality** — `shotOptions`(기존 `max_w` · `q` 와 호환 · 기본값 불변).
 *  · **직후 트리 델타** — `treeDelta`(색인 기준 added/removed/changed · 데이터 모양 마스킹 · 비밀번호 텍스트 0 · 상한).
 *
 * 오류 의미 코드는 v0.2.5 전용 상수다 — v0.2.4 계약의 의미 오류 목록(53개)은 손대지 않는다.
 */
object V025FastPolicy {

    const val FAST_VERSION = "0.2.5"

    // ── batch ────────────────────────────────────────────────────────
    const val MAX_BATCH_STEPS = 20
    const val DEFAULT_BATCH_TIMEOUT_MS = 20_000L
    const val MAX_BATCH_TIMEOUT_MS = 28_000L
    const val MIN_BATCH_TIMEOUT_MS = 100L
    const val MAX_STEP_ID_CHARS = 64

    /** batch 단계로 허용하는 메서드(정규화 뒤). 관찰(tree·screenshot)과 대기 포함. */
    val BATCH_METHODS: Set<String> = setOf(
        "tap", "tap_node", "long_press", "swipe", "type_text", "key", "open_app",
        "wait_for_text", "wait_idle", "tree", "screenshot",
    )

    /** batch 단계로 넣으면 명시적으로 거절하는 메서드(중첩 batch 는 별도 코드). */
    val BATCH_FORBIDDEN: Set<String> = setOf(
        "session_start", "session_end", "session_status", "status", "stop", "hello",
        "stream_start", "stream_stop", "stream_state",
    )

    // ── wait_for_text / wait_idle ────────────────────────────────────
    const val DEFAULT_WAIT_FOR_TEXT_TIMEOUT_MS = 3_000L
    const val DEFAULT_WAIT_IDLE_QUIET_MS = 400L
    const val DEFAULT_WAIT_IDLE_TIMEOUT_MS = 5_000L
    const val MIN_WAIT_TIMEOUT_MS = 50L
    const val MAX_WAIT_TIMEOUT_MS = 30_000L
    const val MAX_QUIET_MS = 5_000L
    /** 이벤트가 없을 때도 이 간격마다 화면을 다시 확인한다(이벤트 누락 대비). */
    const val WAIT_SLICE_MS = 250L

    const val WAIT_FOR_TEXT_DEFAULT_EVIDENCE = "wait_for_text"
    const val WAIT_IDLE_DEFAULT_EVIDENCE = "wait_idle"

    // ── v0.2.5 의미 오류 코드 (RPC 코드 매핑은 errorCode) ────────────
    const val WAIT_TIMEOUT = "wait_timeout"
    const val BATCH_TIMEOUT = "batch_timeout"
    const val NESTED_BATCH = "nested_batch"
    const val TOO_MANY_STEPS = "too_many_steps"
    const val INVALID_STEP = "invalid_step"
    const val BATCH_EMPTY = "batch_empty"
    const val CONFIRM_REQUIRED = "confirm_required"

    fun errorCode(code: String): Int = when (code) {
        INVALID_STEP, BATCH_EMPTY, TOO_MANY_STEPS, NESTED_BATCH -> Protocol.Errors.INVALID_PARAMS
        else -> Protocol.Errors.NOT_ALLOWED
    }

    // ────────────────────────────────────────────────────────────────
    // 1. batch — 파싱 · 단계 정규화
    // ────────────────────────────────────────────────────────────────

    data class BatchStep(
        val index: Int,
        val method: String,
        val params: JsonObject,
        val id: String? = null,
        val onError: String = ON_ERROR_STOP,
        val originalMethod: String = method,
    ) {
        val continuesOnError: Boolean get() = onError == ON_ERROR_CONTINUE
    }

    sealed interface BatchParse {
        data class Valid(
            val steps: List<BatchStep>,
            val stopOnError: Boolean = true,
            val delta: Boolean = true,
            val timeoutMs: Long = DEFAULT_BATCH_TIMEOUT_MS,
        ) : BatchParse

        data class Invalid(val message: String) : BatchParse
    }

    const val ON_ERROR_STOP = "stop"
    const val ON_ERROR_CONTINUE = "continue"

    private fun jsonStr(o: JsonObject?, key: String): String? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun jsonBool(o: JsonObject?, key: String): Boolean? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

    private fun jsonLong(o: JsonObject?, key: String): Long? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toLong()

    /**
     * 단계 메서드 정규화 — 별칭(`type_into` · `ime_enter` · `wait`)을 실제 RPC 메서드로 바꾼다.
     * 허용 밖이면 오류 코드 문자열을 돌려준다.
     */
    fun normalizeStep(rawMethod: String, params: JsonObject): Pair<String, JsonObject>? {
        val m = rawMethod.trim().lowercase()
        return when (m) {
            "type_into" -> "type_text" to params
            "ime_enter", "key_enter" -> "key" to JsonObject(params + ("key" to JsonPrimitive("enter")))
            "wait" -> {
                val hasText = jsonStr(params, "text")?.isNotBlank() == true || jsonStr(params, "for_text")?.isNotBlank() == true
                if (hasText) {
                    val p = if (params.containsKey("text")) params else JsonObject(params + ("text" to JsonPrimitive(jsonStr(params, "for_text") ?: "")))
                    "wait_for_text" to p
                } else {
                    "wait_idle" to params
                }
            }
            in BATCH_METHODS -> m to params
            else -> null
        }
    }

    /** 단계 하나의 원시 메서드 → 거절 코드(또는 null = 허용). */
    fun stepMethodVerdict(rawMethod: String): String? {
        val m = rawMethod.trim().lowercase()
        if (m == "batch") return NESTED_BATCH
        if (m in BATCH_FORBIDDEN) return INVALID_STEP
        if (m in ALIASES || m in BATCH_METHODS) return null
        return INVALID_STEP
    }

    private val ALIASES: Set<String> = setOf("type_into", "ime_enter", "key_enter", "wait")

    /**
     * `batch` params 파싱.
     *  · `steps[]` — 1..[MAX_BATCH_STEPS] 개, 각 `{method|op, params?, id?, on_error?}` (1..[MAX_STEP_ID_CHARS] 자)
     *  · `on_error` — batch 기본값 `"stop"` | `"continue"`(단계 `on_error` 가 우선)
     *  · `delta` — 기본 true(직후 트리 델타 반환)
     *  · `timeout_ms` — 기본 20000 · 100..28000 으로 클램프
     */
    fun parseBatch(params: JsonObject?): BatchParse {
        val arr = params?.get("steps") as? JsonArray ?: return BatchParse.Invalid(INVALID_STEP)
        if (arr.isEmpty()) return BatchParse.Invalid(BATCH_EMPTY)
        if (arr.size > MAX_BATCH_STEPS) return BatchParse.Invalid(TOO_MANY_STEPS)
        val defaultOnError = if (jsonStr(params, "on_error")?.lowercase() == ON_ERROR_CONTINUE) ON_ERROR_CONTINUE else ON_ERROR_STOP
        val stopOnError = defaultOnError != ON_ERROR_CONTINUE
        val delta = jsonBool(params, "delta") ?: true
        val timeoutMs = (jsonLong(params, "timeout_ms") ?: DEFAULT_BATCH_TIMEOUT_MS).coerceIn(MIN_BATCH_TIMEOUT_MS, MAX_BATCH_TIMEOUT_MS)
        val steps = ArrayList<BatchStep>(arr.size)
        for ((i, el) in arr.withIndex()) {
            val o = el as? JsonObject ?: return BatchParse.Invalid(INVALID_STEP)
            val rawMethod = (jsonStr(o, "method") ?: jsonStr(o, "op"))?.trim()?.takeIf { it.isNotEmpty() }
                ?: return BatchParse.Invalid(INVALID_STEP)
            stepMethodVerdict(rawMethod)?.let { code -> return BatchParse.Invalid(code) }
            val p = when (val pe = o["params"]) {
                null, is JsonNull -> JsonObject(emptyMap())
                is JsonObject -> pe
                else -> return BatchParse.Invalid(INVALID_STEP)
            }
            val norm = normalizeStep(rawMethod, p) ?: return BatchParse.Invalid(INVALID_STEP)
            val stepId = jsonStr(o, "id")?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_STEP_ID_CHARS)
            val stepOnError = when (jsonStr(o, "on_error")?.lowercase()) {
                ON_ERROR_CONTINUE -> ON_ERROR_CONTINUE
                ON_ERROR_STOP -> ON_ERROR_STOP
                else -> defaultOnError
            }
            steps.add(
                BatchStep(
                    index = i,
                    method = norm.first,
                    params = norm.second,
                    id = stepId,
                    onError = stepOnError,
                    originalMethod = rawMethod.trim().lowercase(),
                ),
            )
        }
        return BatchParse.Valid(steps = steps, stopOnError = stopOnError, delta = delta, timeoutMs = timeoutMs)
    }

    // ────────────────────────────────────────────────────────────────
    // 2. screenshot — maxWidth · quality (기존 max_w · q 와 호환)
    // ────────────────────────────────────────────────────────────────

    data class ShotOptions(val maxWidth: Int, val quality: Int)

    const val MIN_SHOT_WIDTH = 240
    const val MAX_SHOT_WIDTH = 1440
    const val MIN_SHOT_QUALITY = 30
    const val MAX_SHOT_QUALITY = 90
    const val DEFAULT_SHOT_QUALITY = 70

    /**
     * 캡처 옵션 파싱 — `max_w`(기존) 또는 `maxWidth`(v0.2.5) · `q`(기존) 또는 `quality`(v0.2.5).
     * 둘 다 있으면 기존 키(`max_w` · `q`)가 우선한다. 기본값은 v0.2.3 과 동일(720px · 품질 70).
     */
    fun shotOptions(params: JsonObject?): ShotOptions {
        val wRaw = jsonLong(params, "max_w") ?: jsonLong(params, "maxWidth")
        val qRaw = jsonLong(params, "q") ?: jsonLong(params, "quality")
        val w = (wRaw?.toInt() ?: Guardrails.SCREENSHOT_MAX_WIDTH_PX).coerceIn(MIN_SHOT_WIDTH, MAX_SHOT_WIDTH)
        val q = (qRaw?.toInt() ?: DEFAULT_SHOT_QUALITY).coerceIn(MIN_SHOT_QUALITY, MAX_SHOT_QUALITY)
        return ShotOptions(w, q)
    }

    // ────────────────────────────────────────────────────────────────
    // 3. wait_for_text — 화면 글자 매칭 (정확 → 부분 · 비밀번호 필드 제외)
    // ────────────────────────────────────────────────────────────────

    data class TextMatch(val index: Int, val node: NodeSnapshot, val matchedBy: String)

    fun clampWaitTimeout(raw: Long?): Long = (raw ?: DEFAULT_WAIT_FOR_TEXT_TIMEOUT_MS).coerceIn(MIN_WAIT_TIMEOUT_MS, MAX_WAIT_TIMEOUT_MS)

    fun clampQuietMs(raw: Long?): Long = (raw ?: DEFAULT_WAIT_IDLE_QUIET_MS).coerceIn(MIN_WAIT_TIMEOUT_MS, MAX_QUIET_MS)

    /**
     * 트리에서 글자 찾기 — 비밀번호 필드·0크기·화면 밖 노드는 제외한다.
     * 정확 일치(`text == q` 또는 `contentDescription == q`)가 부분 일치보다 먼저다.
     */
    fun findTextMatch(
        tree: TreeSnapshot,
        query: String,
        exact: Boolean = false,
        viewportW: Int = V024TargetPolicy.DEFAULT_VIEWPORT_W,
        viewportH: Int = V024TargetPolicy.DEFAULT_VIEWPORT_H,
    ): TextMatch? {
        val q = query.trim()
        if (q.isEmpty()) return null
        var partial: TextMatch? = null
        for ((i, n) in tree.nodes.withIndex()) {
            if (n.isPassword) continue
            val b = V024TargetPolicy.iBounds(n)
            if (b.width <= 0 || b.height <= 0 || n.offscreen) continue
            if (!V024TargetPolicy.intersectsViewport(b, viewportW, viewportH)) continue
            if (n.text == q) return TextMatch(i, n, "text_exact")
            if (n.contentDescription == q) return TextMatch(i, n, "content_description_exact")
            if (!exact && partial == null) {
                if (n.text.contains(q)) partial = TextMatch(i, n, "text_partial")
                else if (n.contentDescription.contains(q)) partial = TextMatch(i, n, "content_description_partial")
            }
        }
        return partial
    }

    /** wait_for_text 매칭 노드 → 응답 `node` 객체(마스킹 · 비밀번호 텍스트 0). */
    fun nodeSummaryJson(index: Int, n: NodeSnapshot): JsonObject = buildJsonObject {
        put("i", JsonPrimitive(index))
        put("cls", JsonPrimitive(shortClass(n.className)))
        if (n.viewId.isNotBlank()) put("id", JsonPrimitive(shortId(n.viewId)))
        put("b", buildJsonArray { V024TargetPolicy.iBounds(n).toList().forEach { add(JsonPrimitive(it)) } })
        put("f", JsonPrimitive(SemanticTreePolicy.flagsOf(n)))
        if (n.isPassword) {
            put("password", JsonPrimitive(true))
        } else {
            val t = deltaText(n.text)
            if (t.isNotBlank()) put("t", JsonPrimitive(t))
            val d = deltaText(n.contentDescription)
            if (d.isNotBlank()) put("d", JsonPrimitive(d))
        }
    }

    // ────────────────────────────────────────────────────────────────
    // 4. batch 직후 트리 델타 (색인 기준 · 마스킹 · 상한)
    // ────────────────────────────────────────────────────────────────

    const val DELTA_MAX_ITEMS = 40
    const val DELTA_TEXT_MAX = 60

    private fun shortClass(cls: String): String = cls.substringAfterLast('.').take(40)
    private fun shortId(id: String): String = id.substringAfterLast('/').take(48)

    private fun deltaText(raw: String): String {
        if (raw.isBlank()) return ""
        val t = SemanticTreePolicy.truncate(raw)
        return if (t.length <= DELTA_TEXT_MAX) t else t.take(DELTA_TEXT_MAX - 1).trimEnd() + "…"
    }

    private fun boundsOf(n: NodeSnapshot): List<Int> =
        listOf(n.bounds.left.toInt(), n.bounds.top.toInt(), n.bounds.right.toInt(), n.bounds.bottom.toInt())

    /** 노드 동일성 지문 — 클래스·id·경계·텍스트·설명·플래그·포커스. */
    fun fingerprint(n: NodeSnapshot): String = listOf(
        n.className, n.viewId, boundsOf(n).joinToString(","), n.text, n.contentDescription,
        SemanticTreePolicy.flagsOf(n).toString(), n.isFocused.toString(), n.isEditable.toString(), n.isPassword.toString(),
    ).joinToString("|")

    private fun deltaNodeJson(i: Int, n: NodeSnapshot): JsonObject = buildJsonObject {
        put("i", JsonPrimitive(i))
        put("cls", JsonPrimitive(shortClass(n.className)))
        if (n.viewId.isNotBlank()) put("id", JsonPrimitive(shortId(n.viewId)))
        put("b", buildJsonArray { boundsOf(n).forEach { add(JsonPrimitive(it)) } })
        put("f", JsonPrimitive(SemanticTreePolicy.flagsOf(n)))
        if (n.isPassword) {
            put("password", JsonPrimitive(true))
        } else {
            val t = deltaText(n.text)
            if (t.isNotBlank()) put("t", JsonPrimitive(t))
            val d = deltaText(n.contentDescription)
            if (d.isNotBlank()) put("d", JsonPrimitive(d))
        }
    }

    private fun changedFieldsJson(i: Int, b: NodeSnapshot, a: NodeSnapshot): JsonObject = buildJsonObject {
        put("i", JsonPrimitive(i))
        val fields = ArrayList<String>(5)
        if (b.text != a.text) fields.add("t")
        if (b.contentDescription != a.contentDescription) fields.add("d")
        if (boundsOf(b) != boundsOf(a)) fields.add("b")
        if (SemanticTreePolicy.flagsOf(b) != SemanticTreePolicy.flagsOf(a) || b.isFocused != a.isFocused) fields.add("f")
        if (b.className != a.className) fields.add("cls")
        if (b.viewId != a.viewId) fields.add("id")
        put("fields", buildJsonArray { fields.forEach { add(JsonPrimitive(it)) } })
        put("cls", JsonPrimitive(shortClass(a.className)))
        if (a.viewId.isNotBlank()) put("id", JsonPrimitive(shortId(a.viewId)))
        put("b", buildJsonArray { boundsOf(a).forEach { add(JsonPrimitive(it)) } })
        if (!a.isPassword) {
            val t = deltaText(a.text)
            if (t.isNotBlank()) put("t", JsonPrimitive(t))
            val d = deltaText(a.contentDescription)
            if (d.isNotBlank()) put("d", JsonPrimitive(d))
        } else {
            put("password", JsonPrimitive(true))
        }
    }

    /**
     * 직전(배치 전) 트리와 직후(배치 후) 트리의 델타 — 색인(i) 기준.
     *  · added: after 에만 있는 색인 · removed: before 에만 있는 색인 · changed_nodes: 같은 색인에서 달라진 노드(변경 필드 목록).
     *  · 각 목록 [maxItems] 까지 싣고, 전체 개수는 별도 필드로 정확히 센다(`truncated`). `changed` 는 변경 존재 여부(불리언).
     */
    fun treeDelta(before: TreeSnapshot, after: TreeSnapshot, maxItems: Int = DELTA_MAX_ITEMS): JsonObject {
        val bn = before.nodes
        val an = after.nodes
        val added = ArrayList<JsonObject>()
        val removed = ArrayList<JsonObject>()
        val changed = ArrayList<JsonObject>()
        var addedCount = 0
        var removedCount = 0
        var changedCount = 0

        val common = minOf(bn.size, an.size)
        for (i in 0 until common) {
            val b = bn[i]
            val a = an[i]
            if (fingerprint(b) == fingerprint(a)) continue
            changedCount++
            if (changed.size < maxItems) changed.add(changedFieldsJson(i, b, a))
        }
        for (i in common until an.size) {
            addedCount++
            if (added.size < maxItems) added.add(deltaNodeJson(i, an[i]))
        }
        for (i in common until bn.size) {
            removedCount++
            if (removed.size < maxItems) removed.add(
                buildJsonObject {
                    put("i", JsonPrimitive(i))
                    put("cls", JsonPrimitive(shortClass(bn[i].className)))
                },
            )
        }
        val truncated = addedCount > added.size || removedCount > removed.size || changedCount > changed.size
        return buildJsonObject {
            put("changed", JsonPrimitive(addedCount + removedCount + changedCount > 0))
            put("before_count", JsonPrimitive(bn.size))
            put("after_count", JsonPrimitive(an.size))
            put("added_count", JsonPrimitive(addedCount))
            put("removed_count", JsonPrimitive(removedCount))
            put("changed_count", JsonPrimitive(changedCount))
            put("added", JsonArray(added))
            put("removed", JsonArray(removed))
            put("changed_nodes", JsonArray(changed))
            put("truncated", JsonPrimitive(truncated))
        }
    }
}
