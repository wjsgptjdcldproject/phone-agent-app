package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** `tap_node` 대상 선택 — 번호(index) 우선 · 텍스트(정확→부분) · 보이지 않는 노드 제외. */
class NodeTargetTest {

    private fun node(
        text: String = "",
        desc: String = "",
        bounds: RectX = RectX(100f, 200f, 300f, 260f),
        pkg: String = "com.kakao.talk",
    ) = NodeSnapshot(pkg, text, desc, "", false, false, true, bounds, "android.widget.TextView", 1)

    private val tree = TreeSnapshot(
        nodes = listOf(
            node(text = "친구", bounds = RectX(0f, 0f, 1080f, 120f)),
            node(text = "", desc = "검색", bounds = RectX(900f, 100f, 1040f, 180f)),
            node(text = "카카오톡", bounds = RectX(100f, 300f, 500f, 400f)),
            node(text = "숨김", bounds = RectX(0f, 0f, 0f, 0f)),
            node(text = "친구 목록", bounds = RectX(40f, 800f, 1040f, 900f)),
        ),
        packageChain = listOf("com.kakao.talk"),
        truncated = false,
        rootPackage = "com.kakao.talk",
    )

    @Test
    fun resolvesByIndexMatchingTreeOrder() {
        val n = NodeTarget.resolve(tree, index = 2)
        assertEquals("카카오톡", n?.text)
        assertEquals(300 to 350, NodeTarget.center(n!!))
        assertEquals("친구", NodeTarget.resolve(tree, index = 0)?.text)
    }

    @Test
    fun indexWinsOverTextWhenBothGiven() {
        assertEquals("친구", NodeTarget.resolve(tree, index = 0, text = "카카오톡")?.text)
    }

    @Test
    fun outOfRangeOrInvisibleIndexIsNull() {
        assertNull(NodeTarget.resolve(tree, index = 99))
        assertNull(NodeTarget.resolve(tree, index = -1))
        // index 3 은 bounds 0×0 (보이지 않음)
        assertNull(NodeTarget.resolve(tree, index = 3))
    }

    @Test
    fun resolvesByTextExactThenContentDescriptionThenContains() {
        assertEquals("카카오톡", NodeTarget.resolve(tree, text = "카카오톡")?.text)
        assertEquals("검색", NodeTarget.resolve(tree, text = "검색")?.contentDescription)
        // 부분 일치: "친구 목록" 이 "친구" 포함 후보 중 첫 번째 — 정확 일치가 먼저다
        val partial = NodeTarget.resolve(tree, text = "목록")
        assertEquals("친구 목록", partial?.text)
        assertNull(NodeTarget.resolve(tree, text = "없는 텍스트"))
        assertNull(NodeTarget.resolve(tree, text = "   "))
        assertNull(NodeTarget.resolve(tree))
    }

    @Test
    fun centerRejectsZeroBounds() {
        assertNull(NodeTarget.center(node(bounds = RectX(10f, 10f, 10f, 50f))))
        assertEquals(200 to 230, NodeTarget.center(node())!!)
    }
}
