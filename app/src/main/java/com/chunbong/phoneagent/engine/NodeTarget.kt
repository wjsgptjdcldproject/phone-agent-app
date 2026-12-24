package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX

/**
 * `tap_node` 대상 선택 — **번호(index)** 우선, 없으면 텍스트 일치(정확 → 부분).
 * index 는 `tree` 응답의 `i`(읽기 순서 0-based)와 같다. 경계가 0인 보이지 않는 노드는 선택하지 않는다.
 * 순수 Kotlin — 화면 내용을 로그·아일랜드에 넘기지 않는다(여기서는 좌표만 뽑는다).
 */
object NodeTarget {
    fun resolve(tree: TreeSnapshot, index: Int? = null, text: String? = null): NodeSnapshot? {
        if (index != null) {
            val node = tree.nodes.getOrNull(index) ?: return null
            return node.takeIf { it.hasBounds() }
        }
        val q = text?.trim().orEmpty()
        if (q.isEmpty()) return null
        val visible = tree.nodes.filter { it.hasBounds() }
        return visible.firstOrNull { it.text == q }
            ?: visible.firstOrNull { it.contentDescription == q }
            ?: visible.firstOrNull { it.text.contains(q, ignoreCase = false) }
            ?: visible.firstOrNull { it.contentDescription.contains(q, ignoreCase = false) }
    }

    fun center(node: NodeSnapshot): Pair<Int, Int>? {
        val b: RectX = node.bounds
        if (!node.hasBounds()) return null
        return b.centerX.toInt() to b.centerY.toInt()
    }

    private fun NodeSnapshot.hasBounds(): Boolean = bounds.width > 0f && bounds.height > 0f
}
