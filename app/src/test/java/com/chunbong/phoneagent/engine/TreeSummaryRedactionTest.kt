package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.security.KeywordNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — keyword_guard PROSE 마스킹: `tree` 요약은 일치 노드에만 `"redacted":"[redacted]"` 표식을 붙이고,
 * 화면 텍스트 자체는 여전히 싣지 않는다(요약은 번호·클래스·경계만 · 텍스트가 새지 않는다).
 */
class TreeSummaryRedactionTest {

    private fun node(text: String, clickable: Boolean = false, editable: Boolean = false) = NodeSnapshot(
        packageName = "com.towneers.www",
        text = text,
        contentDescription = "",
        hint = "",
        isPassword = false,
        isEditable = editable,
        clickable = clickable,
        bounds = RectX(0f, 0f, 500f, 120f),
        className = "android.widget.TextView",
        depth = 3,
    )

    private val tree = TreeSnapshot(
        nodes = listOf(
            node("채팅", clickable = true),
            node("어제 결제한 거 환불 됐어요?"),
            node("동네 이웃"),
        ),
        packageChain = listOf("com.towneers.www"),
        truncated = false,
        rootPackage = "com.towneers.www",
    )

    @Test
    fun redactedNodeGetsMarkerAndNoScreenTextIsEverInSummary() {
        val summary = tree.toSummaryJson(redacted = setOf(1))
        assertTrue(summary.contains("\"i\":1"))
        // 일치 노드에만 [redacted] 표식
        val entries = summary.trim('[', ']').split("},{").map { it.trim('{', '}') }
        assertEquals(3, entries.size)
        assertTrue(entries[0].contains("\"i\":0"))
        assertFalse(entries[0].contains("redacted"))
        assertTrue(entries[1].contains("\"redacted\":\"[redacted]\""))
        assertFalse(entries[2].contains("redacted"))
        // 화면 텍스트·키워드 원문은 요약 어디에도 없다
        assertFalse(summary.contains("결제"))
        assertFalse(summary.contains("환불"))
        assertFalse(summary.contains("채팅"))
        // 기존 필드(번호·클래스·경계)는 그대로
        assertTrue(summary.contains("\"cls\":\"android.widget.TextView\""))
        assertTrue(summary.contains("\"bounds\":[0,0,500,120]"))
    }

    @Test
    fun defaultSummaryHasNoRedactionMarker() {
        val summary = tree.toSummaryJson()
        assertFalse(summary.contains("redacted"))
        assertFalse(summary.contains("결제"))
    }

    @Test
    fun keywordNodesCarryIndexAndContextFlagsMatchingTreeOrder() {
        val nodes: List<KeywordNode> = tree.keywordNodes()
        assertEquals(listOf(0, 1, 2), nodes.map { it.index })
        assertEquals("채팅", nodes[0].text)
        assertTrue(nodes[0].clickable)
        assertEquals("어제 결제한 거 환불 됐어요?", nodes[1].text)
        assertFalse(nodes[1].clickable)
        assertFalse(nodes[1].editable)
        assertEquals("", nodes[1].hint)
        assertEquals("", nodes[1].contentDescription)
    }

    @Test
    fun redactedIndexBeyondSummaryLimitStillDoesNotLeak() {
        // 120개 초과 노드는 요약에 안 나오지만 표식 때문에 텍스트가 새지 않는다
        val many = TreeSnapshot(
            nodes = (0 until 130).map { i -> node("노드 $i") },
            packageChain = listOf("com.towneers.www"),
            truncated = true,
            rootPackage = "com.towneers.www",
        )
        val summary = many.toSummaryJson(redacted = setOf(125))
        assertFalse(summary.contains("노드"))
        assertEquals(120, summary.trim('[', ']').split("},{").size)
    }
}
