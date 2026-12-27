package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * v0.2.0 — **4종 하이브리드 화면 읽기 정책**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.13 은 화면을 읽는 길이 사실상 둘뿐이었다 — `tree`(텍스트 없음 · 최대 120노드) 와 `screenshot`(매번 248ms).
 * v0.2.0 은 화면 읽기를 4가지로 나눠 **가장 싼 것부터** 고른다:
 *
 *  ① **app-map 캐시 힌트** (`APP_MAP_TREE`) — 앱별 화면 앵커 캐시(`{package, screens:[{name, anchors}]}`)를
 *     `tree` 응답의 `app_map` 필드로 대조해 "지금 어느 화면인지" 를 즉시 알려 준다(에이전트의 화면 탐색 왕복 0).
 *     힌트는 ① 요청 params `hint`/`app_map_hint` ② 폰 메모리 캐시(같은 패키지의 마지막 힌트) 순으로 찾는다.
 *  ② **AccessibilityEvent 스트림** (`EVENT_DIFF`) — 구독 중이면 이벤트 푸시 `ui_diff`(rev·added/changed/removed)로
 *     "물어보지 않고" 변화를 받는다. 롱폴 엔드포인트는 브리지 `GET /events?since=rev`.
 *  ③ **초경량 의미 트리** (`LIGHT_TREE`) — 읽기 1회 · 래퍼 축소 · 텍스트(`t`) 마스킹 포함 · 최대 200노드.
 *  ④ **예외 시에만 screenshot 1장** (`SCREENSHOT_FALLBACK`) — 트리에 읽을 텍스트가 사실상 없을 때
 *     (WebView·Canvas·게임처럼 `textNodeCount == 0` 또는 텍스트 노드가 전체의 10% 미만)에만 `needs_screenshot:true`
 *     로 알려 주고, 에이전트가 필요할 때 화면 1장을 요청한다(해시 스킵 포함 · 매 동작마다 찍지 않는다).
 */
enum class ReadMode(val key: String) {
    APP_MAP_TREE("app_map_tree"),
    EVENT_DIFF("event_diff"),
    LIGHT_TREE("light_tree"),
    SCREENSHOT_FALLBACK("screenshot_fallback"),
}

/** app-map 화면 1개 — 앵커 텍스트 목록. */
data class AppMapScreen(val name: String, val anchors: List<String>)

/** app-map 캐시 힌트 1개 앱. */
data class AppMapHint(val packageName: String, val screens: List<AppMapScreen>) {
    fun toJson(): JsonObject = buildJsonObject {
        put("package", JsonPrimitive(packageName))
        put("screens", JsonArray(screens.map { s ->
            buildJsonObject {
                put("name", JsonPrimitive(s.name))
                put("anchors", JsonArray(s.anchors.map { JsonPrimitive(it) }))
            }
        }))
    }
}

/** app-map 대조 결과. */
data class AppMapMatch(
    val packageName: String,
    val screen: String,
    val matched: List<String>,
    val missing: List<String>,
) {
    val complete: Boolean get() = missing.isEmpty()

    fun toJson(): JsonObject = buildJsonObject {
        put("package", JsonPrimitive(packageName))
        put("screen", JsonPrimitive(screen))
        put("matched", JsonArray(matched.map { JsonPrimitive(it) }))
        put("missing", JsonArray(missing.map { JsonPrimitive(it) }))
        put("complete", JsonPrimitive(complete))
    }
}

object HybridReadPolicy {
    /** 의미 트리 요약 상한(노드 수) — v0.1.13 120 → 200. */
    const val MAX_SUMMARY_NODES = 200
    /** 읽을 텍스트가 이 비율 미만이면 텍스트를 못 읽는 화면으로 본다(10%). */
    const val MIN_TEXT_RATIO_PERCENT = 10
    /** 이 수 이상의 의미 노드가 있는데 텍스트 노드가 0이면 예외 화면(WebView·Canvas 등). */
    const val MIN_NODES_FOR_RATIO = 6
    const val MAX_ANCHOR_LENGTH = 40
    const val MAX_SCREENS = 40
    const val MAX_ANCHORS_PER_SCREEN = 24
    /** v0.2.2 (N-3) — 한 번에 받아들이는 `app_map_hints` 카탈로그 최대 앱 수. */
    const val MAX_CATALOG_HINTS = 16

    /**
     * 이 화면을 텍스트 트리만으로 읽을 수 있는가 — 아니면 예외 시 screenshot 1장이 필요하다.
     *  · 텍스트 노드가 하나도 없고 의미 노드가 있으면 true (텍스트 없는 화면).
     *  · 의미 노드가 충분(≥6)한데 텍스트 노드 비율이 10% 미만이면 true (아이콘·이미지 위주 화면).
     *  · 텍스트 노드가 1~2개라도 있으면 false (트리로 충분).
     */
    fun needsScreenshot(textNodeCount: Int, meaningfulNodeCount: Int): Boolean {
        if (meaningfulNodeCount <= 0) return false
        if (textNodeCount <= 0) return true
        if (meaningfulNodeCount < MIN_NODES_FOR_RATIO) return false
        return textNodeCount * 100 < meaningfulNodeCount * MIN_TEXT_RATIO_PERCENT
    }

    /** 가장 싼 읽기 수단부터 고른다(예외 화면 → 스크린샷, 스트림 구독 중 → 이벤트 diff, 힌트 일치 → app-map, 그 밖 → 의미 트리). */
    fun chooseMode(streamActive: Boolean, appMapMatched: Boolean, screenshotRequired: Boolean): ReadMode = when {
        screenshotRequired -> ReadMode.SCREENSHOT_FALLBACK
        streamActive -> ReadMode.EVENT_DIFF
        appMapMatched -> ReadMode.APP_MAP_TREE
        else -> ReadMode.LIGHT_TREE
    }

    /**
     * `params.hint` / `params.app_map_hint` JSON → [AppMapHint]. 형식이 어긋나면 null(힌트 없음과 동일).
     * 두 스키마를 모두 받는다:
     *  · 힌트 스키마(배달): `{package, screens:[{name, anchors:["검색", …]}]}`
     *  · app-map v1(`work/phone-agent-brain/app-maps/<패키지>.json`): `{schema:"phone-agent-app-map/v1", package, screens:{home:{title, anchors?, clickables_sample:[…]}}}`
     *    — 앵커가 없으면 `clickables_sample` 의 글자(문자열 또는 `{text|label|name}`)에서 뽑는다.
     */
    fun parseHint(obj: JsonObject?): AppMapHint? {
        if (obj == null) return null
        val pkg = runCatching { obj["package"]?.jsonPrimitive?.content }.getOrNull()?.trim().orEmpty()
        val screens = ArrayList<AppMapScreen>()
        when (val sEl = obj["screens"]) {
            is JsonArray -> {
                for (el in sEl.take(MAX_SCREENS)) {
                    val so = el as? JsonObject ?: continue
                    val name = runCatching { so["name"]?.jsonPrimitive?.content }.getOrNull()?.trim().orEmpty()
                    if (name.isEmpty()) continue
                    val anchors = stringList(so["anchors"])
                    screens.add(AppMapScreen(name, anchors))
                }
            }
            is JsonObject -> {
                for ((key, el) in sEl.entries.take(MAX_SCREENS)) {
                    val so = el as? JsonObject ?: continue
                    val title = runCatching { so["title"]?.jsonPrimitive?.content }.getOrNull()?.trim().orEmpty()
                    val name = title.ifEmpty { key }.trim()
                    if (name.isEmpty()) continue
                    var anchors = stringList(so["anchors"])
                    if (anchors.isEmpty()) anchors = anchorsFrom(so["clickables_sample"])
                    if (anchors.isEmpty()) anchors = anchorsFrom(so["elements"])
                    if (anchors.isEmpty()) continue
                    screens.add(AppMapScreen(name, anchors))
                }
            }
            else -> Unit
        }
        if (screens.isEmpty()) return null
        return AppMapHint(pkg, screens)
    }

    /**
     * v0.2.2 (N-3) — 브리지가 `tree` params 로 함께 보내는 **전체 힌트 카탈로그**(`app_map_hints` 배열) → 힌트 목록.
     * 앱 전환 직후 브리지 `ui_pkg` 가 스테일이어도 폰이 *실제 전경 패키지*의 힌트를 첫 `tree` 에서 바로 고를 수 있게
     * 캐시([AppMapCache])를 채운다. 형식이 틀린 항목은 건넌다.
     */
    fun parseHintCatalog(arr: JsonArray?, max: Int = MAX_CATALOG_HINTS): List<AppMapHint> {
        if (arr == null) return emptyList()
        val out = ArrayList<AppMapHint>()
        for (el in arr.take(max)) {
            val h = parseHint(el as? JsonObject ?: continue) ?: continue
            out.add(h)
        }
        return out
    }

    /** JSON 문자열 배열 → 정제된 앵커 목록으로. */
    private fun stringList(el: kotlinx.serialization.json.JsonElement?): List<String> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { a ->
            runCatching { a.jsonPrimitive.content }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_ANCHOR_LENGTH)
        }.distinct().take(MAX_ANCHORS_PER_SCREEN)
    }

    /** `clickables_sample`/`elements` 같은 문자열 또는 객체 배열 → 앵커 문구. */
    private fun anchorsFrom(el: kotlinx.serialization.json.JsonElement?): List<String> {
        val arr = el as? JsonArray ?: return emptyList()
        val out = ArrayList<String>()
        for (a in arr) {
            val text = when (a) {
                is JsonPrimitive -> a.content
                is JsonObject -> listOf("text", "label", "name", "title", "desc").firstNotNullOfOrNull { k ->
                    runCatching { a[k]?.jsonPrimitive?.content }.getOrNull()?.takeIf { it.isNotBlank() }
                }.orEmpty()
                else -> ""
            }.trim()
            if (text.isNotEmpty() && text.length <= MAX_ANCHOR_LENGTH && text !in out) out.add(text)
            if (out.size >= MAX_ANCHORS_PER_SCREEN) break
        }
        return out
    }

    /**
     * v0.2.1 (F4) — 힌트의 패키지가 **지금 전경 패키지**와 맞는가.
     *  · 힌트 패키지가 비어 있거나 `"*"`(범용 힌트)면 어느 앱에서나 허용.
     *  · 전경 패키지를 모르면(빈 값) 패키지 한정 힌트는 쓰지 않는다(fail-closed).
     *  → 다른 앱 화면(예: 픽클 앱 대화)에 당근 힌트가 붙어 `관심목록` 으로 오분류되던 v0.2.0 V3 결함 차단.
     */
    fun hintMatchesForeground(hint: AppMapHint?, foregroundPackage: String?): Boolean {
        if (hint == null) return false
        val hp = hint.packageName.trim()
        if (hp.isEmpty() || hp == "*") return true
        val fg = foregroundPackage?.trim().orEmpty()
        if (fg.isEmpty()) return false
        return hp == fg
    }

    /**
     * 이번 `tree` 에 쓸 힌트를 고른다 — ① 요청 힌트(전경 패키지와 일치할 때만) ② 전경 패키지의 캐시 힌트.
     * 둘 다 전경 패키지와 맞지 않으면 null(app_map 없음).
     */
    fun resolveHint(parsedHint: AppMapHint?, cachedHint: AppMapHint?, foregroundPackage: String?): AppMapHint? =
        when {
            hintMatchesForeground(parsedHint, foregroundPackage) -> parsedHint
            hintMatchesForeground(cachedHint, foregroundPackage) -> cachedHint
            else -> null
        }

    /**
     * 의미 트리 텍스트들로 app-map 화면을 대조한다 — 앵커가 부분 문자열(대소문자 무시)로 하나라도 맞는 화면 중
     * 매칭 수가 가장 많고 빠진 앵커가 적은 화면 하나를 돌려준다. 맞는 화면이 없으면 null.
     * v0.2.1 (F4) — [foregroundPackage] 를 주면 힌트의 패키지가 전경과 다를 때 **null**(패키지 대조 필수).
     */
    fun bestMatch(hint: AppMapHint?, texts: List<String>, foregroundPackage: String? = null): AppMapMatch? {
        if (hint == null || hint.screens.isEmpty()) return null
        if (foregroundPackage != null && !hintMatchesForeground(hint, foregroundPackage)) return null
        val haystack = texts.filter { it.isNotBlank() }.joinToString("\n").lowercase()
        if (haystack.isEmpty()) return null
        var best: AppMapMatch? = null
        for (s in hint.screens) {
            val matched = s.anchors.filter { it.isNotBlank() && haystack.contains(it.lowercase()) }
            val missing = s.anchors.filter { it.isNotBlank() && !haystack.contains(it.lowercase()) }
            if (matched.isEmpty()) continue
            val cur = best
            if (cur == null ||
                matched.size > cur.matched.size ||
                (matched.size == cur.matched.size && missing.size < cur.missing.size)
            ) {
                best = AppMapMatch(hint.packageName, s.name, matched, missing)
            }
        }
        return best
    }

    /** `tree` 응답에 붙는 `app_map` JSON — 힌트가 없으면 null. */
    fun appMapJson(match: AppMapMatch?): JsonObject? = match?.toJson()
}

/**
 * 폰 메모리 app-map 캐시(순수 · 최대 [maxApps]개 앱 · 패키지별 마지막 힌트 1개).
 * `tree`/동작 요청 params 의 `hint` 를 받으면 저장하고, 다음 요청에서 힌트가 생략되면 캐시에서 꺼내 쓴다.
 */
class AppMapCache(private val maxApps: Int = 16) {
    private val map = LinkedHashMap<String, AppMapHint>()

    fun put(hint: AppMapHint?) {
        val h = hint ?: return
        val key = h.packageName.ifBlank { "*" }
        map.remove(key)
        map[key] = h
        while (map.size > maxApps) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
    }

    /** 패키지에 맞는 힌트 — 정확한 패키지 우선, 없으면 패키지 없는 범용 힌트(`*`). */
    fun get(pkg: String?): AppMapHint? {
        val key = pkg?.trim().orEmpty()
        if (key.isNotEmpty()) map[key]?.let { return it }
        return map["*"]
    }

    fun size(): Int = map.size

    fun clear() = map.clear()
}
