package com.chunbong.phoneagent.engine

import android.view.accessibility.AccessibilityNodeInfo
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.security.KeywordGuard
import com.chunbong.phoneagent.security.KeywordNode

/**
 * 노드 요약 — 화면 내용은 기본 비저장. 키워드 검사에만 쓰고 로그·아일랜드에 절대 넣지 않는다.
 * v0.1.8 A05·A06 — 화면 변화 관찰(지문)과 재검사 대상 동일성 비교를 위해 창 id·리소스 id·상태 플래그를 함께 담는다.
 * (지문은 메모리에서만 계산하고 원문 텍스트는 저장·전송하지 않는다.)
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

    /**
     * tree 응답용 요약 — 텍스트 대신 번호·클래스·경계만(화면 내용 최소화).
     * v0.1.12 — [redacted] 노드는 `"redacted":"[redacted]"` 표식을 붙인다(키워드 가드 비산문 일치 노드 · 텍스트 자체는 여전히 싣지 않는다).
     */
    fun toSummaryJson(redacted: Set<Int> = emptySet()): String = buildString {
        append("[")
        nodes.take(120).forEachIndexed { i, n ->
            if (i > 0) append(",")
            append("{\"i\":").append(i)
            append(",\"pkg\":\"").append(escape(n.packageName)).append("\"")
            append(",\"cls\":\"").append(escape(n.className)).append("\"")
            append(",\"clickable\":").append(n.clickable)
            append(",\"editable\":").append(n.isEditable)
            append(",\"bounds\":[").append(n.bounds.left.toInt()).append(",").append(n.bounds.top.toInt())
                .append(",").append(n.bounds.right.toInt()).append(",").append(n.bounds.bottom.toInt()).append("]")
            if (i in redacted) append(",\"redacted\":\"").append(KeywordGuard.REDACTED).append("\"")
            append("}")
        }
        append("]")
    }

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
}

/**
 * 노드 트리 읽기 — 깊이 12 · 300노드 상한. 패키지 체인(대상 노드 소속 패키지)을 함께 모아 AllowlistGuard 에 넘긴다.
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
                val child = node.getChild(i) ?: continue
                stack.addLast(child to depth + 1)
            }
        }
        return TreeSnapshot(nodes, packages.toList(), truncated, root.packageName?.toString())
    }

    /** 노드 하나 → 스냅샷(트리 순회와 포커스 노드 관찰에서 함께 쓴다). */
    fun snapshotOf(node: AccessibilityNodeInfo, depth: Int = 0): NodeSnapshot {
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        return NodeSnapshot(
            packageName = node.packageName?.toString().orEmpty(),
            text = node.text?.toString().orEmpty(),
            contentDescription = node.contentDescription?.toString().orEmpty(),
            hint = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else "",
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
        )
    }
}
