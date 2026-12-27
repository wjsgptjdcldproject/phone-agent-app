package com.chunbong.phoneagent.engine

import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.security.KeywordGuard
import com.chunbong.phoneagent.security.KeywordNode

/**
 * 노드 요약 — 화면 내용은 기본 비저장. 키워드 검사에만 쓰고 로그·아일랜드에 절대 넣지 않는다.
 * v0.1.8 A05·A06 — 화면 변화 관찰(지문)과 재검사 대상 동일성 비교를 위해 창 id·리소스 id·상태 플래그를 함께 담는다.
 * v0.2.0 — 필드 신호(inputType·maxTextLength·isScrollable·isLongClickable·offscreen)를 추가한다(L2 스마트 가드·의미 트리용).
 */
data class NodeSnapshot(
    val packageName: String,
    val text: String,
    val contentDescription: String,
    val hint: String,
    val isPassword: Boolean,
    val isEditable: Boolean,
    val clickable: Boolean,
    val bounds: RectX,
    val className: String,
    val depth: Int,
    val viewId: String = "",
    val windowId: Int = -1,
    val isChecked: Boolean = false,
    val isSelected: Boolean = false,
    val isFocused: Boolean = false,
    // ---- v0.2.0 ----
    val inputType: Int = 0,
    val maxTextLength: Int = -1,
    val isScrollable: Boolean = false,
    val isLongClickable: Boolean = false,
    /** 뷰포트 밖(0크기 또는 화면 밖) — 의미 트리 정렬용(원본 필드 아님). */
    val offscreen: Boolean = false,
    // ---- v0.2.4 PR-3 ----
    /** `key enter` 용 — 노드가 ACTION_IME_ENTER(API 30+) 를 제공하는가. */
    val hasImeEnterAction: Boolean = false,
)

data class TreeSnapshot(
    val nodes: List<NodeSnapshot>,
    val packageChain: List<String>,
    val truncated: Boolean,
    val rootPackage: String?,
) {
    val isEmpty: Boolean get() = nodes.isEmpty()

    /** 민감 키워드 검사용 텍스트(휘발성 — 저장 금지). */
    fun textForKeywordCheck(): String =
        nodes.joinToString(" ") { "${it.text} ${it.contentDescription} ${it.hint}" }

    /** v0.1.12 — 노드별 문맥 스캔용 입력(인덱스 = `tree` 응답의 `i`). */
    fun keywordNodes(): List<KeywordNode> = nodes.mapIndexed { i, n ->
        KeywordNode(
            index = i,
            text = n.text,
            contentDescription = n.contentDescription,
            hint = n.hint,
            editable = n.isEditable,
            password = n.isPassword,
            clickable = n.clickable,
        )
    }

    fun hasPasswordField(): Boolean = nodes.any { it.isPassword }

    /** v0.2.0 — 의미 트리 투영(래퍼 축소 · 중복 제거 · 보이는 노드 우선 · 캡 200). */
    fun semantic(viewportW: Int = 0, viewportH: Int = 0): SemanticTree =
        SemanticTreePolicy.toSemantic(nodes, viewportW, viewportH)

    /**
     * tree 응답용 요약(JSON 배열 문자열).
     * v0.2.0 — `t`(텍스트) · `d`(설명) · `f`(플래그 비트) · `id`(리소스 id) 포함 · 데이터 모양 마스킹 ·
     * 비밀번호 필드 텍스트 제외 · 최대 [SemanticTreePolicy] 캡(200 노드).
     * v0.1.12 — 키워드 가드 L1 일치 노드는 텍스트 대신 `"redacted":"[redacted]"` 마커.
     */
    fun toSummaryJson(redacted: Set<Int> = emptySet(), includeText: Boolean = true): String =
        SemanticTreePolicy.summaryJson(nodes, redacted, includeText)
}

/**
 * 노드 트리 읽기 — 깊이 30 · 500노드 상한. 패키지 체인(대상 노드 소속 패키지)을 함께 모아 AllowlistGuard 에 넘긴다.
 *
 * v0.2.0 — **API 33+ prefetch**: `getChild(i, FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST or FLAG_PREFETCH_UNINTERRUPTIBLE)` 로
 * 자식 탐색 Binder 호출을 묶는다(1회 호출로 최대 50노드 선반입 · 실측 29~37ms → 4~6ms 사례).
 * 그 밖의 API 는 종전 `getChild(i)`. 트리 순회 자체는 같은 DFS(읽기 순서).
 */
class NodeTreeReader {

    fun read(
        root: AccessibilityNodeInfo?,
        maxDepth: Int = Guardrails.TREE_MAX_DEPTH,
        maxNodes: Int = Guardrails.TREE_MAX_NODES,
    ): TreeSnapshot {
        if (root == null) return TreeSnapshot(emptyList(), emptyList(), truncated = false, rootPackage = null)
        val nodes = ArrayList<NodeSnapshot>()
        val packages = LinkedHashSet<String>()
        var truncated = false
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        val usePrefetch = Build.VERSION.SDK_INT >= 33
        while (stack.isNotEmpty()) {
            val (node, depth) = stack.removeLast()
            if (nodes.size >= maxNodes) {
                truncated = true
                break
            }
            val pkg = node.packageName?.toString().orEmpty()
            if (pkg.isNotBlank()) packages.add(pkg)
            nodes.add(snapshotOf(node, depth))
            if (depth >= maxDepth) {
                if (node.childCount > 0) truncated = true
                continue
            }
            // 자식은 역순으로 넣어 원래 순서대로 꺼내지게
            for (i in node.childCount - 1 downTo 0) {
                val child = childOf(node, i, usePrefetch) ?: continue
                stack.addLast(child to depth + 1)
            }
        }
        return TreeSnapshot(nodes, packages.toList(), truncated, root.packageName?.toString())
    }

    /** API 33+ prefetch 자식 조회 실패 시 일반 조회로 한 번 더 시도한다. */
    private fun childOf(node: AccessibilityNodeInfo, index: Int, usePrefetch: Boolean): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 33) {
            if (usePrefetch) {
                val cached = runCatching {
                    node.getChild(index, AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST or AccessibilityNodeInfo.FLAG_PREFETCH_UNINTERRUPTIBLE)
                }.getOrNull()
                if (cached != null) return cached
            }
        }
        return runCatching { node.getChild(index) }.getOrNull()
    }

    /** 노드 하나 → 스냅샷(트리 순회와 포커스 노드 관찰에서 함께 쓴다). */
    fun snapshotOf(node: AccessibilityNodeInfo, depth: Int = 0): NodeSnapshot {
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        return NodeSnapshot(
            packageName = node.packageName?.toString().orEmpty(),
            text = node.text?.toString().orEmpty(),
            contentDescription = node.contentDescription?.toString().orEmpty(),
            hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else "",
            isPassword = node.isPassword,
            isEditable = node.isEditable,
            clickable = node.isClickable,
            bounds = RectX(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat()),
            className = node.className?.toString().orEmpty(),
            depth = depth,
            viewId = node.viewIdResourceName?.toString().orEmpty(),
            windowId = node.windowId,
            isChecked = node.isChecked,
            isSelected = node.isSelected,
            isFocused = node.isFocused,
            inputType = runCatching { node.inputType }.getOrDefault(0),
            maxTextLength = runCatching { node.maxTextLength }.getOrDefault(-1),
            isScrollable = runCatching { node.isScrollable }.getOrDefault(false),
            isLongClickable = runCatching { node.isLongClickable }.getOrDefault(false),
            hasImeEnterAction = runCatching { node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id } }.getOrDefault(false),
        )
    }
}
