package com.chunbong.phoneagent.core

/**
 * v0.2.0 — L1 데이터 모양 마스킹(순수 로직 · 단위 테스트 대상).
 *
 * v0.2.0 부터 `tree` 응답에 화면 텍스트(`t`)를 싣는다("text 누락 보완").
 * 그러면 계좌번호·카드번호·주민번호·휴대폰·이메일·긴 숫자열이 그대로 나갈 수 있다 →
 * **데이터 모양**은 정규식으로 `[redacted:<kind>]` 로 치환한다(민감 단어 「이체」 같은 산문은 비밀이 아니므로 그대로 둔다 — L1 라벨).
 *
 * 순서 중요: 카드(4-4-4-4) → 주민번호(6-7) → 휴대폰(01x) → 계좌(하이픈 숫자 묶음) → 긴 숫자열(6자리↑) → 이메일.
 * 치환 문자열에는 숫자가 없으므로 한 번 치환된 자리를 다음 정규식이 다시 잡지 않는다.
 */
object DataMaskPolicy {
    /** 치환 자리표시자 — `[redacted:card]` 등. */
    fun placeholder(kind: String): String = "[redacted:$kind]"

    private val CARD = Regex("""(?<!\d)\d{4}[- ]\d{4}[- ]\d{4}[- ]\d{4}(?!\d)""")
    private val RRN = Regex("""(?<!\d)\d{6}[- ]\d{7}(?!\d)""")
    private val PHONE = Regex("""(?<!\d)01[016789][- .]?\d{3,4}[- .]?\d{4}(?!\d)""")
    private val ACCOUNT = Regex("""(?<!\d)\d{2,6}(?:-\d{2,6}){1,3}(?!\d)""")
    private val LONG_DIGITS = Regex("""(?<!\d)\d{6,}(?!\d)""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    /** 텍스트에서 데이터 모양을 `[redacted:<kind>]` 로 바꾼다. 바뀐 게 없으면 원문 그대로 돌려준다. */
    fun mask(text: String): String {
        if (text.isEmpty()) return text
        // v0.2.7 — 빠른 선별: 숫자도 '@' 도 없으면 6개 패턴 어느 것도 일치할 수 없다(tree 직렬화 400여 회 호출 절감).
        var maybe = false
        for (ch in text) {
            if (ch == '@' || ch.isDigit()) {
                maybe = true
                break
            }
        }
        if (!maybe) return text
        var out = text
        out = CARD.replace(out, placeholder("card"))
        out = RRN.replace(out, placeholder("rrn"))
        out = PHONE.replace(out, placeholder("phone"))
        out = ACCOUNT.replace(out, placeholder("account"))
        out = LONG_DIGITS.replace(out, placeholder("number"))
        out = EMAIL.replace(out, placeholder("email"))
        return out
    }

    /** 마스킹이 하나라도 일어났는가(진단용). */
    fun hasSensitiveShape(text: String): Boolean = mask(text) != text

    /** 마스킹된 종류 목록(오름차순 · 진단용 · 원문 없음). */
    fun kinds(text: String): List<String> {
        val masked = mask(text)
        if (masked == text) return emptyList()
        return Regex("""\[redacted:([a-z]+)]""").findAll(masked).map { it.groupValues[1] }.distinct().sorted().toList()
    }
}
