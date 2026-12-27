package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 문구 정본(§13-2)과 화이트리스트(§13-9) 검증. */
class ActionPhrasesTest {

    @Test
    fun everyActionKindHasNonEmptyPhraseWithAndWithoutLabel() {
        for (kind in ActionKind.entries) {
            for (label in listOf("", "카카오톡", "  네이버  앱  ")) {
                val p = ActionPhrases.forAction(kind, label)
                assertTrue("${kind} text empty", p.text.isNotBlank())
                assertTrue("${kind} title empty", p.title.isNotBlank())
                assertTrue("${kind} subtitle empty", p.subtitle.isNotBlank())
                assertFalse("${kind} left placeholder: ${p.text}", p.text.contains(ActionPhrases.PLACEHOLDER))
                assertFalse("${kind} title placeholder", p.title.contains(ActionPhrases.PLACEHOLDER))
            }
        }
    }

    @Test
    fun canonicalExamplesMatchSpec() {
        assertEquals("커서 옮기는 중…", ActionPhrases.CURSOR_MOVING)
        assertEquals("카카오톡 누르는 중…", ActionPhrases.forAction(ActionKind.TAP, "카카오톡").text)
        assertEquals("카카오톡을(를) 누르는 중", ActionPhrases.forAction(ActionKind.TAP, "카카오톡").title)
        assertEquals("대상 · 카카오톡", ActionPhrases.forAction(ActionKind.TAP, "카카오톡").subtitle)
        assertEquals("검색창에 입력 중…", ActionPhrases.forAction(ActionKind.TYPE_TEXT, "카카오톡", mapOf("type_text" to "{앱} 입력")).text)
        assertEquals("완료! · 2.1초", ActionPhrases.done(2100).text)
        assertEquals("잠깐 멈춤 (보안 화면)", ActionPhrases.blockedSecurity().text)
        assertEquals("잠깐 멈춤 (확인 필요)", ActionPhrases.confirmNeeded().text)
        assertEquals("멈춤 — STOP", ActionPhrases.stopped().text)
        assertEquals("안 됐어요 · 다시 시도 안 함", ActionPhrases.notAllowed(StopReason.NOT_ALLOWLISTED).text)
        assertEquals("완료 확인 못 함 · 다시 시도 안 함", ActionPhrases.unverified().text)
    }

    @Test
    fun blankLabelDropsPlaceholderCleanly() {
        val p = ActionPhrases.forAction(ActionKind.TAP, "   ")
        assertEquals("누르는 중…", p.text)
        assertEquals("누르는 중", p.title)
        assertEquals("대상", p.subtitle)
        val open = ActionPhrases.forAction(ActionKind.OPEN_APP, "")
        assertEquals("여는 중…", open.text)
        assertFalse(open.text.startsWith(" "))
    }

    @Test
    fun elapsedFormattingRoundsToTenths() {
        assertEquals("0.1", ActionPhrases.formatElapsed(0))
        assertEquals("0.1", ActionPhrases.formatElapsed(10))
        assertEquals("1.0", ActionPhrases.formatElapsed(1000))
        assertEquals("1.0", ActionPhrases.formatElapsed(999))
        assertEquals("2.0", ActionPhrases.formatElapsed(2000))
        assertEquals("2.1", ActionPhrases.formatElapsed(2100))
        assertEquals("2.2", ActionPhrases.formatElapsed(2150))
        assertEquals("완료! · 2.1초", ActionPhrases.formatDoneText(2100))
        assertEquals("1.0초", ActionPhrases.formatElapsed(1000) + ActionPhrases.ELAPSED_UNIT)
        assertEquals("2.1초 · 카카오톡", ActionPhrases.done(2100, "카카오톡").subtitle)
        assertEquals("2.1초", ActionPhrases.done(2100, "").subtitle)
    }

    @Test
    fun appLabelSanitizerStripsControlCharsBracesAndOverlongText() {
        val dirty = "카카오톡{\n} 비밀번호 1234   \u0000 앱"
        val clean = ActionPhrases.sanitizeAppLabel(dirty)
        assertFalse(clean.contains("{"))
        assertFalse(clean.contains("}"))
        assertFalse(clean.any { it.isISOControl() })
        assertEquals("카카오톡 비밀번호 1234 앱", clean)
        val long = "가".repeat(100)
        assertTrue(ActionPhrases.sanitizeAppLabel(long).length <= ActionPhrases.MAX_APP_LABEL)
        assertEquals("", ActionPhrases.sanitizeAppLabel(null))
        assertEquals("", ActionPhrases.sanitizeAppLabel("   "))
    }

    @Test
    fun templateValidationAllowsOnlyAppPlaceholder() {
        assertTrue(ActionPhrases.validateTemplate("{앱} 누르는 중…"))
        assertTrue(ActionPhrases.validateTemplate("커서 옮기는 중…"))
        assertFalse(ActionPhrases.validateTemplate("{이름} 누르는 중…"))
        assertFalse(ActionPhrases.validateTemplate("{앱} {내용} 입력"))
        assertFalse(ActionPhrases.validateTemplate("{앱}\n줄바꿈"))
        assertFalse(ActionPhrases.validateTemplate(""))
        assertFalse(ActionPhrases.validateTemplate("가".repeat(ActionPhrases.MAX_TEMPLATE + 1)))
    }

    @Test
    fun invalidCustomTemplateFallsBackToDefault() {
        val p = ActionPhrases.forAction(ActionKind.TAP, "카카오톡", mapOf("tap" to "{비밀} 누르는 중"))
        assertEquals("카카오톡 누르는 중…", p.text)
        val custom = ActionPhrases.forAction(ActionKind.TAP, "카카오톡", mapOf("tap" to "{앱} 콕 누르는 중…"))
        assertEquals("카카오톡 콕 누르는 중…", custom.text)
        val blank = ActionPhrases.forAction(ActionKind.TAP, "카카오톡", mapOf("tap" to "  "))
        assertEquals("카카오톡 누르는 중…", blank.text)
    }

    @Test
    fun eventMappingFollowsTimeline() {
        val started = ActionPhrases.forEvent(ActionEvent(ActionPhase.STARTED, ActionKind.TAP, "카카오톡", "com.kakao.talk", 0, null, "c1"))
        assertEquals("커서 옮기는 중…", started?.text)
        val acting = ActionPhrases.forEvent(ActionEvent(ActionPhase.ACTING, ActionKind.TAP, "카카오톡", "com.kakao.talk", 270, null, "c1"))
        assertEquals("카카오톡 누르는 중…", acting?.text)
        val verifying = ActionPhrases.forEvent(ActionEvent(ActionPhase.VERIFYING, ActionKind.TYPE_TEXT, "카카오톡", "com.kakao.talk", 350, null, "c1"))
        assertEquals("검색창에 입력 중…", verifying?.text)
        val ok = ActionPhrases.forEvent(ActionEvent(ActionPhase.FINISHED_OK, ActionKind.TAP, "카카오톡", "com.kakao.talk", 2100, null, "c1"))
        assertEquals("완료! · 2.1초", ok?.text)
        assertEquals("완료", ok?.title)
        val blocked = ActionPhrases.forEvent(ActionEvent(ActionPhase.BLOCKED_SECURITY, reason = StopReason.KEYWORD_GUARD))
        assertEquals("잠깐 멈춤 (보안 화면)", blocked?.text)
        assertEquals("민감한 화면이라 멈췄어요", blocked?.title)
        val confirm = ActionPhrases.forEvent(ActionEvent(ActionPhase.CONFIRM_REQUIRED, reason = StopReason.CONFIRM_NEEDED))
        assertEquals("잠깐 멈춤 (확인 필요)", confirm?.text)
        val stopped = ActionPhrases.forEvent(ActionEvent(ActionPhase.STOPPED, reason = StopReason.STOPPED_BY_USER))
        assertEquals("멈춤 — STOP", stopped?.text)
        val startedOpen = ActionPhrases.forEvent(ActionEvent(ActionPhase.STARTED, ActionKind.OPEN_APP, "카카오톡"))
        assertEquals("카카오톡 여는 중…", startedOpen?.text)
        assertNotNull(ActionPhrases.forEvent(ActionEvent(ActionPhase.ACTING, ActionKind.KEY_BACK, "카카오톡")))
    }

    @Test
    fun notAllowedReasonTitlesAreFixedAndNeverLeakDetails() {
        for (reason in StopReason.entries) {
            val p = ActionPhrases.notAllowed(reason)
            assertEquals("안 됐어요 · 다시 시도 안 함", p.text)
            assertTrue(p.title.isNotBlank())
            assertFalse("package-like leak: ${p.title}", p.title.contains("."))
            assertFalse(p.title.contains("com."))
            assertFalse(p.subtitle.contains("com."))
        }
        assertEquals("허용되지 않은 앱이에요", ActionPhrases.notAllowed(StopReason.NOT_ALLOWLISTED).title)
        assertEquals("조작할 수 없는 앱이에요", ActionPhrases.notAllowed(StopReason.HARD_BLOCKED).title)
        assertEquals("차단된 앱이에요", ActionPhrases.notAllowed(StopReason.BLOCKED_APP).title)
        assertEquals("민감한 화면이에요", ActionPhrases.notAllowed(StopReason.KEYWORD_GUARD).title)
    }

    @Test
    fun inputContentNeverAppearsInAnyPhrase() {
        // TYPE_TEXT 는 입력값을 받을 파라미터 자체가 없다 — 라벨·템플릿을 바꿔도 고정 문구
        val secret = "123456-비밀번호"
        val p = ActionPhrases.forEvent(ActionEvent(ActionPhase.ACTING, ActionKind.TYPE_TEXT, secret, "com.kakao.talk", 100))
        assertEquals("검색창에 입력 중…", p?.text)
        assertFalse(p?.title?.contains(secret) ?: false)
        assertFalse(p?.subtitle?.contains(secret) ?: false)
    }

    @Test
    fun templatesCoverAllTenActions() {
        assertEquals(ActionKind.entries.size, ActionPhrases.DEFAULT_TEMPLATES.size)
        for (kind in ActionKind.entries) {
            assertTrue(ActionPhrases.DEFAULT_TEMPLATES.containsKey(kind.key))
        }
        assertEquals(ActionKind.entries.size, ActionPhrases.DEFAULT_TEMPLATES.keys.toSet().size)
    }

    // ------------------------------------------------------------ v0.2.2 (N-4)

    @Test
    fun noChangeResultShowsQuietPhraseInsteadOfFailureWarning() {
        // 일반 미확인 결과는 그대로 경고 문구
        val generic = ActionPhrases.forEvent(ActionEvent(ActionPhase.FINISHED_UNVERIFIED, ActionKind.TAP, "당근", "com.towneers.www", 600, StopReason.FAILED_UNVERIFIED, "c2"))
        assertEquals(ActionPhrases.UNVERIFIED_TEXT, generic?.text)
        assertEquals("확인하지 못했어요", generic?.title)
        // no-op(변화 없음) 결과는 조용한 한 줄
        val noChange = ActionPhrases.forEvent(
            ActionEvent(ActionPhase.FINISHED_UNVERIFIED, ActionKind.TAP, "당근", "com.towneers.www", 600, StopReason.FAILED_UNVERIFIED, "c3", "gesture_completed+postverify:no_change"),
        )
        assertEquals("변화 없음 · 그대로예요", noChange?.text)
        assertEquals("변화 없음", noChange?.title)
        assertTrue(noChange?.subtitle?.isNotBlank() == true)
        assertEquals("변화 없음 · 그대로예요", ActionPhrases.noChange().text)
        // 문구 화이트리스트 — 패키지명·화면 텍스트 없음
        assertFalse(noChange?.text?.contains("com.") ?: false)
        assertFalse(noChange?.title?.contains("com.") ?: false)
    }
}
