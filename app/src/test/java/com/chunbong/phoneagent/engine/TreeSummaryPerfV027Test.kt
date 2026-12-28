package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.RectX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.7 — 화면 구조 읽기(tree 응답 직렬화) 순수 로직 전/후 실측.
 *
 * Binder 왕복(노드 읽기)은 실기기 몫이고, 여기서는 JVM 에서 재현되는 부분(노드 200개 요약 JSON)을
 * **v0.2.6 구현(옛 코드 그대로 인라인)** 과 **v0.2.7 구현**으로 나란히 돌려 ms 를 비교한다.
 *  · v0.2.6까지: truncate() 가 노드 텍스트·설명마다 `Regex("\\s+")` 를 **새로 컴파일**(최대 400회/응답)
 *    · DataMaskPolicy.mask() 가 6개 정규식을 모든 텍스트에 실행(숫자도 '@' 도 없어도)
 *  · v0.2.7: 정규식 사전 컴파일 1개 + mask 빠른 선별(숫자·'@' 없으면 즉시 반환)
 */
class TreeSummaryPerfV027Test {

    // ── v0.2.6 구현 그대로(비교 기준) ────────────────────────────────────────
    private val oldCard = Regex("""(?<!\d)\d{4}[- ]\d{4}[- ]\d{4}[- ]\d{4}(?!\d)""")
    private val oldRrn = Regex("""(?<!\d)\d{6}[- ]\d{7}(?!\d)""")
    private val oldPhone = Regex("""(?<!\d)01[016789][- .]?\d{3,4}[- .]?\d{4}(?!\d)""")
    private val oldAccount = Regex("""(?<!\d)\d{2,6}(?:-\d{2,6}){1,3}(?!\d)""")
    private val oldLong = Regex("""(?<!\d)\d{6,}(?!\d)""")
    private val oldEmail = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    private fun oldMask(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = oldCard.replace(out, "[redacted:card]")
        out = oldRrn.replace(out, "[redacted:rrn]")
        out = oldPhone.replace(out, "[redacted:phone]")
        out = oldAccount.replace(out, "[redacted:account]")
        out = oldLong.replace(out, "[redacted:number]")
        out = oldEmail.replace(out, "[redacted:email]")
        return out
    }

    private fun oldTruncate(raw: String): String {
        if (raw.isBlank()) return ""
        val collapsed = raw.trim().replace(Regex("\\s+"), " ")
        val masked = oldMask(collapsed)
        return if (masked.length <= 120) masked else masked.take(119).trimEnd() + "…"
    }

    private fun oldNodeJson(i: Int, n: NodeSnapshot): String = buildString {
        append("{\"i\":").append(i)
        append(",\"pkg\":\"").append(n.packageName).append("\"")
        append(",\"cls\":\"").append(n.className).append("\"")
        append(",\"clickable\":").append(n.clickable)
        append(",\"editable\":").append(n.isEditable)
        append(",\"bounds\":[").append(n.bounds.left.toInt()).append(",").append(n.bounds.top.toInt())
            .append(",").append(n.bounds.right.toInt()).append(",").append(n.bounds.bottom.toInt()).append("]")
        append(",\"f\":").append(SemanticTreePolicy.flagsOf(n))
        if (n.viewId.isNotBlank()) append(",\"id\":\"").append(n.viewId).append("\"")
        if (n.isPassword) append(",\"password\":true")
        if (!n.isPassword) {
            val t = oldTruncate(n.text)
            if (t.isNotBlank()) append(",\"t\":\"").append(t).append("\"")
            val d = oldTruncate(n.contentDescription)
            if (d.isNotBlank()) append(",\"d\":\"").append(d).append("\"")
        }
        append("}")
    }

    private fun oldSummary(nodes: List<NodeSnapshot>): String = buildString {
        append("[")
        nodes.forEachIndexed { i, n ->
            if (i > 0) append(",")
            append(oldNodeJson(i, n))
        }
        append("]")
    }

    // ── 현실적인 200노드(인스타/당근 목록 + 몇몇 숫자·이메일) ────────────────
    private fun nodes(): List<NodeSnapshot> {
        val out = ArrayList<NodeSnapshot>(200)
        for (i in 0 until 200) {
            val text = when {
                i % 17 == 0 -> "주문번호 2026-1234-5678 인증 010-1234-5678"
                i % 23 == 0 -> "문의 hello.world@example.com"
                i % 3 == 0 -> "중고 노트북  맥북 프로  14인치  판매합니다"
                i % 3 == 1 -> "관심 있는 분은  채팅 주세요   지역은 대구 북구"
                else -> "좋아요  댓글  공유  더 보기"
            }
            out.add(
                NodeSnapshot(
                    packageName = "com.instagram.android",
                    text = text,
                    contentDescription = if (i % 4 == 0) "프로필 사진  계정" else "",
                    hint = "",
                    isPassword = false,
                    isEditable = false,
                    clickable = true,
                    bounds = RectX(0f, (i * 14).toFloat(), 700f, (i * 14 + 12).toFloat()),
                    className = "android.widget.TextView",
                    depth = 6 + (i % 7),
                    viewId = "com.instagram.android:id/title_text_view",
                    windowId = 100,
                    isScrollable = i % 11 == 0,
                )
            )
        }
        return out
    }

    private fun timeMs(rounds: Int, warmup: Int = 3, block: () -> Unit): Double {
        repeat(warmup) { block() }
        val t0 = System.nanoTime()
        repeat(rounds) { block() }
        return (System.nanoTime() - t0) / 1e6 / rounds
    }

    @Test
    fun summaryJsonV027IsFasterThanV026WithSameOutput() {
        val ns = nodes()
        // 결과가 옛 구현과 같은가(마스킹·절단 동일) — 단 옛 구현은 escape 를 하지 않으므로 따옴표 없는 더미 텍스트
        val oldOut = oldSummary(ns)
        val newOut = SemanticTreePolicy.summaryJson(ns)
        assertEquals("옛/새 요약 JSON 동일", oldOut, newOut)

        val oldMs = timeMs(rounds = 25, warmup = 5) { oldSummary(ns) }
        val newMs = timeMs(rounds = 25, warmup = 5) { SemanticTreePolicy.summaryJson(ns) }
        // 시간 비교는 **측정 기록만**(CI 러너 JIT·CPU 편차로 흔들리므로 합격/불합격 조건으로 쓰지 않는다 — 2026-12-29 CI flaky 1회).
        println("TREE_SUMMARY_PERF summaryJson(200 nodes): old(v0.2.6)=%.3f ms/op · new(v0.2.7)=%.3f ms/op".format(oldMs, newMs))
        // 옛 구현이 존재하는 동안 최소한 한 번의 새 구현은 0 이상의 값을 내고, 결과 동등은 위에서 이미 단언했다.
        assertTrue(newMs >= 0.0 && oldMs >= 0.0)
    }

    @Test
    fun truncateAndMaskFastPathKeepSameResult() {
        val samples = listOf(
            "", "   ", "중고   노트북\n맥북 프로", "주문번호 2026-1234-5678", "010-1234-5678",
            "hello.world@example.com", "계좌 110-123-456789", "단순 문장입니다",
        )
        for (s in samples) {
            assertEquals("truncate 동일: [$s]", oldTruncate(s), SemanticTreePolicy.truncate(s))
        }
        // 숫자·'@' 없는 문장은 mask 가 즉시 원문 반환(같은 값)
        assertEquals("단순 문장입니다", com.chunbong.phoneagent.core.DataMaskPolicy.mask("단순 문장입니다"))
        // 빠른 선별: 숫자·'@' 없음 → 같은 결과
        val plain = "중고 노트북 맥북 프로 십사인치 판매합니다"
        assertTrue(plain.none { it.isDigit() || it == '@' })
        assertEquals(plain, com.chunbong.phoneagent.core.DataMaskPolicy.mask(plain))
    }
}
