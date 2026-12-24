package com.chunbong.phoneagent.engine

import android.view.accessibility.AccessibilityNodeInfo
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.RectX

/** 노드 요약 — 화면 내용은 기본 비저장. 키워드 검사에만 쓰고 로그·아일랜드에 절대 넣지 않는다. */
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

    fun hasPasswordField(): Boolean = nodes.any { it.isPassword }

    /** tree 응답용 요약 — 텍스트 대신 번호·클래스·경계만(화면 내용 최소화). */
    fun toSummaryJson(): String = buildString {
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
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            nodes.add(
                NodeSnapshot(
                    packageName = pkg,
                    text = node.text?.toString().orEmpty(),
                    contentDescription = node.contentDescription?.toString().orEmpty(),
                    hint = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else "",
                    isPassword = node.isPassword,
                    isEditable = node.isEditable,
                    clickable = node.isClickable,
                    bounds = RectX(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat()),
                    className = node.className?.toString().orEmpty(),
                    depth = depth,
                )
            )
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
}
