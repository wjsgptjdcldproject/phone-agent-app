package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — 초경량 의미 트리 정책 검증(B7 해소: `text` 누락 보완 · 래퍼 축소 · 캡 200 · 데이터 마스킹 · 비밀번호 제외).
 */
class SemanticTreePolicyTest {

    private fun n(
        text: String = "",
        desc: String = "",
        hint: String = "",
        cls: String = "android.widget.TextView",
        viewId: String = "",
        l: Float = 0f, t: Float = 0f, r: Float = 500f, b: Float = 100f,
        depth: Int = 3,
        clickable: Boolean = false,
        editable: Boolean = false,
        password: Boolean = false,
        checked: Boolean = false,
        selected: Boolean = false,
        focused: Boolean = false,
        scrollable: Boolean = false,
        longClickable: Boolean = false,
        inputType: Int = 0,
        maxLen: Int = -1,
    ) = NodeSnapshot(
        packageName = "com.towneers.www", text = text, contentDescription = desc, hint = hint,
        isPassword = password, isEditable = editable, clickable = clickable,
        bounds = RectX(l, t, r, b), className = cls, depth = depth, viewId = viewId,
        isChecked = checked, isSelected = selected, isFocused = focused,
        inputType = inputType, maxTextLength = maxLen, isScrollable = scrollable, isLongClickable = longClickable,
    )

    @Test
    fun filtersMeaninglessWrappersAndDuplicates() {
        val nodes = listOf(
            n(text = "", cls = "android.widget.FrameLayout", l = 0f, t = 0f, r = 1440f, b = 3120f, depth = 0), // 껍데기
            n(text = "채팅", clickable = true),
            n(text = "채팅", clickable = true), // 완전 동일 중복 → 1개만
            n(desc = "뒤로 가기", clickable = true, l = 0f, t = 0f, r = 100f, b = 100f),
            n(hint = "검색어를 입력하세요", editable = true, l = 100f, t = 0f, r = 900f, b = 100f),
            n(text = "", cls = "android.view.View", l = 0f, t = 200f, r = 1440f, b = 300f, depth = 4), // 껍데기
        )
        val sem = SemanticTreePolicy.toSemantic(nodes, 1440, 3120)
        assertEquals(3, sem.nodes.size)
        assertEquals(6, sem.originalCount)
        assertFalse(sem.truncated)
        assertEquals(3, sem.visibleCount)
        // 텍스트 노드 수 — password 제외 · text/desc 있는 노드(힌트만 있는 편집칸은 제외)
        assertEquals(2, sem.textNodeCount)
    }

    @Test
    fun offscreenNodesAreFlaggedAndSortedAfterVisibleOnesAndCappedAt200() {
        val nodes = ArrayList<NodeSnapshot>()
        // 205 개 의미 노드: 앞 5개는 화면 밖(아래), 나머지 200개는 화면 안
        for (i in 0 until 5) nodes.add(n(text = "아래 $i", l = 0f, t = 4000f + i, r = 100f, b = 4100f + i, depth = 20))
        for (i in 0 until 200) nodes.add(n(text = "보임 $i", l = 0f, t = 100f + i, r = 100f, b = 150f + i, depth = 2))
        val sem = SemanticTreePolicy.toSemantic(nodes, 1440, 3120, cap = 200)
        assertEquals(200, sem.nodes.size)
        assertTrue(sem.truncated)
        assertTrue("보이는 노드가 앞에", sem.nodes.all { !it.offscreen })
        assertEquals("보임 0", sem.nodes.first().text)
        // OFFSCREEN 비트
        val off = n(text = "밖", l = 0f, t = 5000f, r = 100f, b = 5100f)
        val sem2 = SemanticTreePolicy.toSemantic(listOf(off), 1440, 3120)
        assertTrue(sem2.nodes[0].offscreen)
        assertFalse(SemanticTreePolicy.intersectsViewport(off, 1440, 3120))
        // 0크기 → 화면 밖
        assertFalse(SemanticTreePolicy.intersectsViewport(n(text = "0", l = 10f, t = 10f, r = 10f, b = 10f), 1440, 3120))
    }

    @Test
    fun flagBitsCoverAllStates() {
        val full = n(clickable = true, editable = true, checked = true, selected = true, focused = true, scrollable = true, longClickable = true, password = true)
        val f = SemanticTreePolicy.flagsOf(full)
        assertEquals(1 or 2 or 4 or 8 or 16 or 32 or 64 or 128, f)
        assertEquals(0, SemanticTreePolicy.flagsOf(n(text = "x")))
    }

    @Test
    fun summaryIncludesMaskedTextFlagsIdAndKeywordLabelsButNeverPasswordText() {
        val nodes = listOf(
            n(text = "검색", clickable = true, viewId = "com.towneers.www:id/search", l = 900f, t = 200f, r = 1100f, b = 260f),
            n(text = "계좌 110-123-456789 로 이체", l = 0f, t = 300f, r = 1400f, b = 400f),
            n(text = "hunter2", password = true, viewId = "pw", l = 0f, t = 500f, r = 1000f, b = 600f, editable = true),
            n(desc = "메시지 입력", hint = "메시지", editable = true, l = 0f, t = 2800f, r = 1400f, b = 2900f),
        )
        val json = SemanticTreePolicy.summaryJson(nodes, labels = mapOf(1 to "transfer"))
        // 텍스트 포함(누락 보완)
        assertTrue(json.contains("\"t\":\"검색\""))
        assertTrue(json.contains("\"id\":\"com.towneers.www:id/search\""))
        assertTrue(json.contains("\"clickable\":true"))
        // 데이터 모양은 마스킹 — 원문 숫자 없음
        assertTrue(json.contains("[redacted:account]"))
        assertFalse(json.contains("110-123"))
        // L1 키워드 라벨(카테고리 키만 — 원문 키워드 문자열 없음)
        assertTrue(json.contains("\"kw\":\"transfer\""))
        // 비밀번호 필드 텍스트는 절대 싣지 않는다
        assertFalse(json.contains("hunter2"))
        assertTrue(json.contains("\"password\":true"))
        // 설명(d) 포함
        assertTrue(json.contains("\"d\":\"메시지 입력\""))
    }

    @Test
    fun signalOfCarriesFieldSignalsForL2Guard() {
        val pw = n(text = "비밀번호", password = true, editable = true, viewId = "com.app:id/password", hint = "비밀번호 입력", inputType = 0x81, maxLen = 20)
        val s = SemanticTreePolicy.signalOf(pw)
        assertTrue(s.isPassword)
        assertTrue(s.isEditable)
        assertEquals("비밀번호 입력", s.hint)
        assertEquals("com.app:id/password", s.viewId)
        assertEquals("비밀번호", s.label)
        assertEquals(0x81, s.inputType)
        assertEquals(20, s.maxTextLength)
    }

    @Test
    fun diffNodesMaskTextAndUseStableKey() {
        val nodes = listOf(
            n(text = "카드 1234-5678-9012-3456", viewId = "com.x:id/card", l = 0f, t = 0f, r = 100f, b = 50f),
            n(text = "secret", password = true, viewId = "pw"),
        )
        val diff = SemanticTreePolicy.toDiffNodes(nodes)
        assertEquals(2, diff.size)
        assertEquals("카드 [redacted:card]", diff[0].t)
        assertEquals("card", diff[0].id)
        assertEquals("", diff[1].t) // 비밀번호 필드 텍스트는 diff 에도 싣지 않는다
        assertEquals(diff[0].key, SemanticTreePolicy.toDiffNodes(nodes)[0].key)
    }

    // ------------------------------------------------------------ v0.2.2 — 가벼운 트리 연산

    @Test
    fun v022_singlePassPartitionKeepsStableVisibleFirstOrderAndCounts() {
        // v0.2.2 — 정렬(sortBy)을 없앤 한 번의 추이가 기존 stable 정렬과 같은 순서를 낸다:
        //  보이는 노드(원래 순서) → 화면 밖 노드(원래 순서), 각각 원래 순서 유지.
        val nodes = listOf(
            n(text = "밖A", l = 0f, t = 4000f, r = 100f, b = 4100f, depth = 1),
            n(text = "보임1", l = 0f, t = 100f, r = 100f, b = 150f, depth = 2),
            n(text = "밖B", l = 0f, t = 5000f, r = 100f, b = 5100f, depth = 3),
            n(text = "보임2", l = 0f, t = 200f, r = 100f, b = 250f, depth = 4),
            n(text = "0크기", l = 10f, t = 10f, r = 10f, b = 10f, depth = 5),
            n(text = "보임3", l = 0f, t = 300f, r = 100f, b = 350f, depth = 6, password = true),
            n(text = "", cls = "android.widget.FrameLayout", l = 0f, t = 0f, r = 1440f, b = 3120f, depth = 0), // 래퍼
        )
        val sem = SemanticTreePolicy.toSemantic(nodes, 1440, 3120, cap = 200)
        assertEquals(listOf("보임1", "보임2", "보임3", "밖A", "밖B", "0크기"), sem.nodes.map { it.text })
        assertTrue(sem.nodes.take(3).none { it.offscreen })
        assertTrue(sem.nodes.drop(3).all { it.offscreen })
        assertEquals(7, sem.originalCount) // 래퍼 포함 원본 노드 수
        assertFalse(sem.truncated)
        assertEquals(3, sem.visibleCount)
        // textNodeCount — 비밀번호 필드(text 있음·password=true) 제외 → 보임1·보임2·밖A·밖B·0크기 = 5
        assertEquals(5, sem.textNodeCount)

        // 캡 — 보이는 노드가 먼저 채우고, 남은 자리에 화면 밖 노드(원래 순서)가 들어간다
        val capped = SemanticTreePolicy.toSemantic(nodes, 1440, 3120, cap = 4)
        assertEquals(listOf("보임1", "보임2", "보임3", "밖A"), capped.nodes.map { it.text })
        assertTrue(capped.truncated)
        assertEquals(4, capped.nodes.size)
    }
}
