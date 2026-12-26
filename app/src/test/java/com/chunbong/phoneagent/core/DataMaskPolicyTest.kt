package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.2.0 — L1 데이터 모양 마스킹(정규식) 검증 — `tree` 텍스트(`t`)에 싣기 전에 숫자·이메일 모양을 가린다. */
class DataMaskPolicyTest {

    @Test
    fun masksCardRrnPhoneAccountLongDigitsAndEmail() {
        // 카드(4-4-4-4)
        assertEquals("카드 [redacted:card] 입니다", DataMaskPolicy.mask("카드 1234-5678-9012-3456 입니다"))
        assertEquals("카드 [redacted:card]", DataMaskPolicy.mask("카드 1234 5678 9012 3456"))
        // 주민등록번호(6-7)
        assertEquals("[redacted:rrn]", DataMaskPolicy.mask("900101-1234567"))
        // 휴대폰
        assertEquals("[redacted:phone]", DataMaskPolicy.mask("010-5954-8410"))
        // 계좌번호(하이픈 묶음 — 110-123-456789)
        assertEquals("계좌 [redacted:account] 로 보내", DataMaskPolicy.mask("계좌 110-123-456789 로 보내"))
        // 긴 숫자열(6자리↑)
        assertEquals("인증 [redacted:number]", DataMaskPolicy.mask("인증 123456"))
        // 이메일
        assertEquals("[redacted:email]", DataMaskPolicy.mask("hyeseong@example.com"))
    }

    @Test
    fun leavesPlainProseAndShortNumbersAlone() {
        // 민감 단어(산문)는 비밀이 아니다 — L1 라벨로만 다룬다.
        assertEquals("어제 결제한 거 환불 됐어요?", DataMaskPolicy.mask("어제 결제한 거 환불 됐어요?"))
        assertEquals("계좌이체 가능합니다", DataMaskPolicy.mask("계좌이체 가능합니다"))
        assertEquals("노트북 2대 3만원", DataMaskPolicy.mask("노트북 2대 3만원"))
        assertFalse(DataMaskPolicy.hasSensitiveShape("어제 결제한 거 환불 됐어요?"))
        assertEquals(emptyList<String>(), DataMaskPolicy.kinds("평범한 문장"))
    }

    @Test
    fun kindsReportsOnlyMaskedCategoriesNeverRawValues() {
        val kinds = DataMaskPolicy.kinds("카드 1234-5678-9012-3456 · 계좌 110-123-456789 · 010-5954-8410")
        assertEquals(listOf("account", "card", "phone"), kinds)
        val masked = DataMaskPolicy.mask("카드 1234-5678-9012-3456 · 계좌 110-123-456789 · 010-5954-8410")
        assertFalse(masked.contains("1234"))
        assertFalse(masked.contains("5954"))
    }

    @Test
    fun emptyTextIsUnchanged() {
        assertEquals("", DataMaskPolicy.mask(""))
        assertFalse(DataMaskPolicy.hasSensitiveShape(""))
    }
}
