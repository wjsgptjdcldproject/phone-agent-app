package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.13 — 명령 하나하나의 아일랜드 한 줄 라벨 + 마스킹 검증.
 *  · open_app → `앱 열기 · 당근` (앱 이름 우선 · 없으면 패키지 축약) · 이미 열림 → `이미 열림 · 당근`
 *  · tap_node → `누르기 · {label}` 16자 절단 · 민감 키워드·개인정보 패턴은 `[가림]`
 *  · 오류 키 → 쉬운 한국어 한 줄(원문 데이터·패키지명 없음)
 */
class CommandLabelPolicyTest {

    @Test
    fun fixedAndKeyLabelsMatchSpec() {
        assertEquals("화면 구조 읽는 중", CommandLabelPolicy.commandLabel("tree"))
        assertEquals("화면 캡처 중", CommandLabelPolicy.commandLabel("screenshot"))
        assertEquals("화면 터치 중", CommandLabelPolicy.commandLabel("tap"))
        assertEquals("스크롤 중", CommandLabelPolicy.commandLabel("swipe"))
        assertEquals("검색창에 입력 중", CommandLabelPolicy.commandLabel("type_text"))
        assertEquals("길게 누르기", CommandLabelPolicy.commandLabel("long_press"))
        assertEquals("뒤로 가기", CommandLabelPolicy.commandLabel("key", key = "back"))
        assertEquals("홈으로 가기", CommandLabelPolicy.commandLabel("key", key = "HOME"))
        assertEquals("최근 앱 보기", CommandLabelPolicy.commandLabel("key", key = "recents"))
        assertEquals("키 입력", CommandLabelPolicy.keyLabel("weird"))
        assertEquals("키 입력", CommandLabelPolicy.keyLabel(null))
        assertEquals("작업 시작 · 당근 UI 탐색", CommandLabelPolicy.commandLabel("session_start", sessionLabel = "당근 UI 탐색"))
        assertEquals("작업 시작", CommandLabelPolicy.commandLabel("session_start"))
        assertEquals("작업 끝", CommandLabelPolicy.commandLabel("session_end"))
        // type_text 는 입력 내용을 절대 싣지 않는다 — 고정 문구 하나뿐
        assertEquals("검색창에 입력 중", CommandLabelPolicy.commandLabel("type_text", targetText = "내 비밀번호 1234"))
    }

    @Test
    fun openAppLabelUsesAppNameThenPackageFallback() {
        assertEquals("앱 열기 · 당근", CommandLabelPolicy.openAppLabel("당근", "com.towneers.www"))
        assertEquals("앱 열기 · towneers", CommandLabelPolicy.openAppLabel("", "com.towneers.www"))
        assertEquals("앱 열기 · talk", CommandLabelPolicy.openAppLabel(null, "com.kakao.talk"))
        assertEquals("앱 열기", CommandLabelPolicy.openAppLabel(null, null))
        assertEquals("앱 열기 · 카카오톡", CommandLabelPolicy.openAppLabel(" 카카오톡\n", "com.kakao.talk"))
        // 긴 앱 이름은 16자로 절단
        assertTrue(CommandLabelPolicy.openAppLabel("가".repeat(40), null).removePrefix("앱 열기 · ").length <= CommandLabelPolicy.MAX_APP_LABEL)

        // v0.1.13 — open_app 멱등: 이미 열려 있으면 `이미 열림 · {앱}`
        assertEquals("이미 열림 · 당근", CommandLabelPolicy.alreadyOpenLabel("당근", "com.towneers.www"))
        assertEquals("이미 열림 · towneers", CommandLabelPolicy.alreadyOpenLabel(null, "com.towneers.www"))
        assertEquals("이미 열림", CommandLabelPolicy.alreadyOpenLabel(null, null))
    }

    @Test
    fun tapNodeLabelIsTruncatedToSixteenChars() {
        val short = CommandLabelPolicy.tapNodeLabel("채팅", emptyList())
        assertEquals("누르기 · 채팅", short)

        val long = CommandLabelPolicy.tapNodeLabel("중고거래 인기매물 더보기 버튼입니다", emptyList())
        val body = long.removePrefix("누르기 · ")
        assertTrue("16자 이하: $body", body.length <= CommandLabelPolicy.MAX_TARGET_LABEL)
        assertTrue("잘린 라벨은 말줄임: $body", body.endsWith("…"))

        assertEquals("누르기", CommandLabelPolicy.tapNodeLabel(null))
        assertEquals("누르기", CommandLabelPolicy.tapNodeLabel("   "))
        assertEquals("누르기 · 검색", CommandLabelPolicy.tapNodeLabel("검색\t\n", emptyList()))
        assertEquals("길게 누르기 · 삭제", CommandLabelPolicy.longPressLabel("삭제", emptyList()))
        assertEquals("길게 누르기", CommandLabelPolicy.longPressLabel("", emptyList()))
    }

    @Test
    fun tapNodeLabelMasksSensitiveKeywordsAndPersonalData() {
        val keywords = listOf("결제", "송금", "카드번호", "비밀번호", "인증번호")
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("송금하기", keywords))
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("결제 내역 확인", keywords))
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("010-1234-5678", keywords))
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("123456-7890123", keywords))
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("user@example.com", keywords))
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("https://daangn.com/x", keywords))
        // 설정 키워드 목록이 비어도 내장 최소 목록은 본다
        assertEquals("누르기 · [가림]", CommandLabelPolicy.tapNodeLabel("OTP 입력", emptyList()))
        // 평범한 라벨은 그대로
        assertEquals("누르기 · 채팅", CommandLabelPolicy.tapNodeLabel("채팅", keywords))
        assertEquals("누르기 · 중고거래", CommandLabelPolicy.tapNodeLabel("중고거래", keywords))
        // 원문 키워드·숫자가 결과에 절대 없다
        val masked = CommandLabelPolicy.tapNodeLabel("카드번호 1234-5678-9012-3456", keywords)
        assertFalse(masked.contains("1234"))
        assertFalse(masked.contains("카드번호"))
        assertEquals("길게 누르기 · [가림]", CommandLabelPolicy.longPressLabel("비밀번호 변경", keywords))
    }

    @Test
    fun errorReasonMappingIsKoreanAndSafe() {
        assertEquals("오류 · 민감 화면", CommandLabelPolicy.errorTextFor("keyword_guard"))
        assertEquals("오류 · 화면 꺼짐", CommandLabelPolicy.errorTextFor("screen_off"))
        assertEquals("오류 · 잠김", CommandLabelPolicy.errorTextFor("locked"))
        assertEquals("오류 · 허용 안 된 앱", CommandLabelPolicy.errorTextFor("not_allowlisted"))
        assertEquals("오류 · 허용 안 된 앱", CommandLabelPolicy.errorTextFor("target_not_allowed"))
        assertEquals("오류 · 차단된 앱", CommandLabelPolicy.errorTextFor("blocked_app"))
        assertEquals("오류 · 잠시 후", CommandLabelPolicy.errorTextFor("busy"))
        assertEquals("오류 · STOP", CommandLabelPolicy.errorTextFor("stopped_by_user"))
        assertEquals("오류 · 확인 대기", CommandLabelPolicy.errorTextFor("confirm_active"))
        assertEquals("오류 · 대상 없음", CommandLabelPolicy.errorTextFor("node_not_found"))
        assertEquals("오류 · 다시 시도", CommandLabelPolicy.errorTextFor("something_new"))
        assertEquals("오류 · 다시 시도", CommandLabelPolicy.errorTextFor(null))
        // 사유에는 패키지명·경로가 새지 않는다
        val text = CommandLabelPolicy.errorTextFor("not_allowlisted")
        assertFalse(text.contains("com."))
        assertTrue(text.startsWith("오류 · "))
    }
}
