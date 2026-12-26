package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.security.KeywordNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 `keyword_guard` PROSE 마스킹 → v0.2.0 초경량 의미 트리 요약 검증.
 *
 * v0.2.0 부터 `tree` 요약은 **화면 텍스트(`t`)를 포함**한다(누락 보완) — 데이터 모양은 `[redacted:<kind>]` 로 마스킹하고,
 * 비밀번호 필드 텍스트는 절대 싣지 않으며, `redacted` 집합에 든 노드(명시적 가림)는 `[redacted]` 마커만 남기고 텍스트를 싣지 않는다.
 * 상한은 120 → 200 노드.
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
    fun v02SummaryIncludesTextAndRedactedNodeKeepsMarkerWithoutText() {
        val summary = tree.toSummaryJson(redacted = setOf(1))
        assertTrue(summary.contains("\"i\":1"))
        val entries = summary.trim('[', ']').split("},{").map { it.trim('{', '}') }
        assertEquals(3, entries.size)
        // v0.2.0 — 텍스트(`t`)가 포함된다(누락 보완). 가려진 노드(1)만 텍스트 대신 [redacted] 마커.
        assertTrue(entries[0].contains("\"t\":\"채팅\""))
        assertTrue(entries[1].contains("\"redacted\":\"[redacted]\""))
        assertFalse("가려진 노드의 텍스트는 싣지 않는다", entries[1].contains("결제"))
        assertFalse(entries[1].contains("\"t\":"))
        assertTrue(entries[2].contains("\"t\":\"동네 이웃\""))
        // 기존 필드(번호·클래스·경계) 유지 + v0.2 플래그 비트 f
        assertTrue(summary.contains("\"cls\":\"android.widget.TextView\""))
        assertTrue(summary.contains("\"bounds\":[0,0,500,120]"))
        assertTrue(summary.contains("\"f\":"))
        // 노드 0 은 clickable → f 의 CLICKABLE 비트
        assertTrue(entries[0].contains("\"f\":1"))
    }

    @Test
    fun defaultSummaryHasTextAndNoRedactionMarker() {
        val summary = tree.toSummaryJson()
        assertFalse(summary.contains("redacted"))
        assertTrue("v0.2.0 — 기본 요약은 화면 텍스트를 포함한다", summary.contains("어제 결제한 거 환불 됐어요?"))
        assertTrue(summary.contains("\"t\":\"채팅\""))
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
    fun summaryCapIsTwoHundredNodesInV02() {
        // v0.1.13 은 120 노드 상한 · v0.2.0 은 200.
        val many = TreeSnapshot(
            nodes = (0 until 210).map { i -> node("항목 $i") },
            packageChain = listOf("com.towneers.www"),
            truncated = true,
            rootPackage = "com.towneers.www",
        )
        val summary = many.toSummaryJson(redacted = setOf(150))
        assertEquals(200, summary.trim('[', ']').split("},{").size)
        val entries = summary.trim('[', ']').split("},{").map { it.trim('{', '}') }
        assertTrue(entries[150].contains("\"redacted\":\"[redacted]\""))
        assertFalse(entries[150].contains("항목 150"))
        assertTrue(entries[199].contains("항목 199"))
        assertFalse("200 밖(210 노드 중 209)은 싣지 않는다", summary.contains("항목 205"))
    }
}
