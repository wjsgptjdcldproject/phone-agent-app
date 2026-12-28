package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.DataMaskPolicy
import com.chunbong.phoneagent.core.DiffNode
import com.chunbong.phoneagent.core.HybridReadPolicy
import com.chunbong.phoneagent.core.UiDiffPolicy
import com.chunbong.phoneagent.security.FieldSignal
import com.chunbong.phoneagent.security.KeywordGuard

/**
 * v0.2.0 — **초경량 의미 트리**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.13 `toSummaryJson` 은 `i,pkg,cls,clickable,editable,bounds` 만 냈다 — **`text` 가 없다**(B7).
 * 그래서 에이전트는 화면 글자를 읽을 수 없어 매번 `screenshot`+비전에 의존했고, `nodes.take(120)` 앞쪽
 * 래퍼(FrameLayout 등)가 120을 채워 정작 리스트 항목은 잘려 나갔다.
 *
 * v0.2.0 해석(축 A-5 · S5):
 *  · 래퍼 축소 — 텍스트·설명·힌트·클릭/편집/체크/버튼/스크롤 가능 중 **의미 있는 노드만** 남긴다(의미 없는 껍데기 제거).
 *  · 중복 제거 — 같은 자리·같은 클래스·같은 id 의 반복 노드는 1개만.
 *  · 보이는 노드 우선 — 뷰포트와 교차하지 않는(0크기·화면 밖) 노드는 `f` 의 OFFSCREEN 비트를 켜고 뒤로 정렬한다(캡 200).
 *  · `t`(텍스트) · `d`(설명) 를 포함하되 — 데이터 모양은 `DataMaskPolicy` 로 `[redacted:<kind>]` · **비밀번호 필드 텍스트는 절대 싣지 않는다** ·
 *    키워드 가드 L1 일치 노드는 `redacted:[redacted]` 마커(텍스트 생략) · 최대 120자.
 *  · `f` 플래그 비트(clickable/editable/checked/selected/focused/scrollable/longClickable/password/offscreen).
 */
data class SemanticTree(
    val nodes: List<NodeSnapshot>,
    /** 원본 노드 수(의미 필터 전). */
    val originalCount: Int,
    val truncated: Boolean,
    /** 텍스트·설명이 있는 의미 노드 수(hybrid read: `needs_screenshot` 판단). */
    val textNodeCount: Int,
    val visibleCount: Int,
)

object SemanticTreePolicy {
    const val F_CLICKABLE = 1
    const val F_EDITABLE = 2
    const val F_CHECKED = 4
    const val F_SELECTED = 8
    const val F_FOCUSED = 16
    const val F_SCROLLABLE = 32
    const val F_LONG_CLICKABLE = 64
    const val F_PASSWORD = 128
    const val F_OFFSCREEN = 256

    /** 요약 텍스트 1노드 최대 길이(프레임 크기 보호). */
    const val MAX_TEXT_CHARS = 120

    fun flagsOf(n: NodeSnapshot): Int {
        var f = 0
        if (n.clickable) f = f or F_CLICKABLE
        if (n.isEditable) f = f or F_EDITABLE
        if (n.isChecked) f = f or F_CHECKED
        if (n.isSelected) f = f or F_SELECTED
        if (n.isFocused) f = f or F_FOCUSED
        if (n.isScrollable) f = f or F_SCROLLABLE
        if (n.isLongClickable) f = f or F_LONG_CLICKABLE
        if (n.isPassword) f = f or F_PASSWORD
        return f
    }

    /** 뷰포트(0..w × 0..h)와 교차 면적 > 0 인가 — 0크기·화면 밖은 false. */
    fun intersectsViewport(n: NodeSnapshot, viewportW: Int, viewportH: Int): Boolean {
        if (viewportW <= 0 || viewportH <= 0) return n.bounds.width > 0f && n.bounds.height > 0f
        val b = n.bounds
        if (b.width <= 0f || b.height <= 0f) return false
        val ix1 = maxOf(b.left, 0f)
        val iy1 = maxOf(b.top, 0f)
        val ix2 = minOf(b.right, viewportW.toFloat())
        val iy2 = minOf(b.bottom, viewportH.toFloat())
        return ix2 - ix1 > 0f && iy2 - iy1 > 0f
    }

    /** 의미 있는 노드인가 — 래퍼(텍스트·기능 없음)는 버린다. */
    fun isMeaningful(n: NodeSnapshot): Boolean =
        n.text.isNotBlank() || n.contentDescription.isNotBlank() || n.hint.isNotBlank() ||
            n.clickable || n.isEditable || n.isPassword || n.isChecked || n.isSelected ||
            n.isScrollable || n.isLongClickable || n.isFocused

    /** 텍스트를 읽을 수 있는 노드인가(hybrid read 판단). */
    fun hasReadableText(n: NodeSnapshot): Boolean = n.text.isNotBlank() || n.contentDescription.isNotBlank()

    fun keyOf(n: NodeSnapshot): String =
        "${n.viewId}|${n.className}|${n.bounds.left.toInt()},${n.bounds.top.toInt()},${n.bounds.right.toInt()},${n.bounds.bottom.toInt()}|${n.depth}"

    /**
     * 원본 노드 목록 → 의미 트리(래퍼 축소 · 중복 제거 · 보이는 노드 우선 · 캡 200).
     * indices 는 결과 목록 기준 0..n-1 — `tree` 응답의 `i` 와 `tap_node.index` 가 이 목록을 가리킨다.
     *
     * v0.2.2 — **가벼운 트리 연산**: 정렬(Comparator·sortedBy)·중간 map 할당·O(n²) `in limited` 검사를 없애고
     * 한 번의 순회로 보이는 노드/화면 밖 노드를 나눠 담는다(같은 결과를 유지 — stable 정렬과 같은 순서: 보임 우선,
     * 각각 원래 순서). 화면 밖·0크기 노드는 `offscreen=true` 로 표시되고 캡 뒤에 놓인다.
     */
    fun toSemantic(
        nodes: List<NodeSnapshot>,
        viewportW: Int = 0,
        viewportH: Int = 0,
        cap: Int = HybridReadPolicy.MAX_SUMMARY_NODES,
    ): SemanticTree {
        val seen = HashSet<String>(nodes.size * 2)
        val visible = ArrayList<NodeSnapshot>(minOf(nodes.size, cap) + 8)
        val offscreen = ArrayList<NodeSnapshot>()
        var keptCount = 0
        for (n in nodes) {
            if (!isMeaningful(n)) continue
            if (!seen.add(keyOf(n))) continue
            keptCount++
            if (intersectsViewport(n, viewportW, viewportH)) {
                visible.add(n)
            } else {
                offscreen.add(n.copy(offscreen = true))
            }
        }
        // 보이는 노드 우선(원래 순서 유지) → 캡
        val limited = ArrayList<NodeSnapshot>(minOf(keptCount, cap))
        for (n in visible) {
            if (limited.size >= cap) break
            limited.add(n)
        }
        for (n in offscreen) {
            if (limited.size >= cap) break
            limited.add(n)
        }
        val truncated = keptCount > limited.size
        // 수용된 노드 기준으로 센다(수용 노드를 한 번 더 훑는다 — 노드 수 ≤ cap=200).
        var textCount = 0
        var visibleCount = 0
        for (n in limited) {
            if (hasReadableText(n) && !n.isPassword) textCount++
            if (!n.offscreen) visibleCount++
        }
        return SemanticTree(
            nodes = limited,
            originalCount = nodes.size,
            truncated = truncated,
            textNodeCount = textCount,
            visibleCount = visibleCount,
        )
    }

    /** 노드 1개 → `tree` 요약 JSON 조각. */
    fun nodeJson(
        i: Int,
        n: NodeSnapshot,
        redacted: Set<Int> = emptySet(),
        includeText: Boolean = true,
        labels: Map<Int, String> = emptyMap(),
    ): String = buildString {
        append("{\"i\":").append(i)
        append(",\"pkg\":\"").append(escape(n.packageName)).append("\"")
        append(",\"cls\":\"").append(escape(n.className)).append("\"")
        append(",\"clickable\":").append(n.clickable)
        append(",\"editable\":").append(n.isEditable)
        append(",\"bounds\":[").append(n.bounds.left.toInt()).append(",").append(n.bounds.top.toInt())
            .append(",").append(n.bounds.right.toInt()).append(",").append(n.bounds.bottom.toInt()).append("]")
        append(",\"f\":").append(flagsOf(n))
        if (n.viewId.isNotBlank()) append(",\"id\":\"").append(escape(n.viewId)).append("\"")
        if (n.isPassword) append(",\"password\":true")
        // v0.2.0 — L1 키워드 라벨(카테고리 키만 · 원문 키워드 문자열 없음) — 차단이 아니라 표식이다.
        labels[i]?.let { append(",\"kw\":\"").append(escape(it)).append("\"") }
        if (i in redacted) {
            // L1 마스킹 노드 — 텍스트는 싣지 않고 마커만.
            append(",\"redacted\":\"").append(KeywordGuard.REDACTED).append("\"")
        } else if (includeText && !n.isPassword) {
            // v0.2.0 — 비밀번호 필드 텍스트는 절대 싣지 않는다.
            val t = truncate(n.text)
            if (t.isNotBlank()) append(",\"t\":\"").append(escape(t)).append("\"")
            val d = truncate(n.contentDescription)
            if (d.isNotBlank()) append(",\"d\":\"").append(escape(d)).append("\"")
        }
        append("}")
    }

    /** 트리 전체 요약 JSON — `t`(텍스트) 포함 · 데이터 모양 마스킹 · 최대 [cap] 노드. */
    fun summaryJson(
        nodes: List<NodeSnapshot>,
        redacted: Set<Int> = emptySet(),
        includeText: Boolean = true,
        cap: Int = HybridReadPolicy.MAX_SUMMARY_NODES,
        labels: Map<Int, String> = emptyMap(),
    ): String = buildString {
        append("[")
        nodes.take(cap).forEachIndexed { i, n ->
            if (i > 0) append(",")
            append(nodeJson(i, n, redacted, includeText, labels))
        }
        append("]")
    }

    /** 텍스트 1개 — 공백 접기 · 데이터 모양 마스킹 · 120자 절단. 비밀번호 필드는 빈 문자열. */
    fun truncate(raw: String): String {
        if (raw.isBlank()) return ""
        // v0.2.7 — 노드마다 Regex 를 새로 만들지 않는다(사전 컴파일 — tree 응답 직렬화 시간 단축).
        val collapsed = raw.trim().replace(WHITESPACE, " ")
        val masked = DataMaskPolicy.mask(collapsed)
        return if (masked.length <= MAX_TEXT_CHARS) masked else masked.take(MAX_TEXT_CHARS - 1).trimEnd() + "…"
    }

    /** v0.2.7 — 공백 접기용 사전 컴파일 정규식(예전에는 truncate 마다 `Regex("\\s+")` 생성). */
    private val WHITESPACE = Regex("\\s+")

    /** 노드 → 필드 신호(L2 판정용 · 컨트롤러가 GuardContext 에 넣는다). */
    fun signalOf(n: NodeSnapshot): FieldSignal = FieldSignal(
        isPassword = n.isPassword,
        isEditable = n.isEditable,
        isClickable = n.clickable,
        hint = n.hint,
        viewId = n.viewId,
        contentDescription = n.contentDescription,
        className = n.className,
        inputType = n.inputType,
        maxTextLength = n.maxTextLength,
        label = n.text.ifBlank { n.contentDescription }.ifBlank { n.hint },
    )

    /** 의미 트리 → 이벤트 diff 노드 목록(텍스트는 60자 마스킹 — L1). */
    fun toDiffNodes(nodes: List<NodeSnapshot>): List<DiffNode> = nodes.mapIndexed { i, n ->
        val b = listOf(n.bounds.left.toInt(), n.bounds.top.toInt(), n.bounds.right.toInt(), n.bounds.bottom.toInt())
        val text = if (n.isPassword) "" else UiDiffPolicy.sanitizeText(n.text)
        val desc = if (n.isPassword) "" else UiDiffPolicy.sanitizeText(n.contentDescription)
        DiffNode(
            i = i,
            t = text,
            d = desc,
            b = b,
            f = flagsOf(n),
            cls = shortClass(n.className),
            id = shortId(n.viewId),
            depth = n.depth,
            key = UiDiffPolicy.keyOf(shortId(n.viewId), n.className, b, n.depth),
        )
    }

    private fun shortClass(cls: String): String = cls.substringAfterLast('.').take(40)

    private fun shortId(id: String): String = id.substringAfterLast('/').take(48)

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ")
}
