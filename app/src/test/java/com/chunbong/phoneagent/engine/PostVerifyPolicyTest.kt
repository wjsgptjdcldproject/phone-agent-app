package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.FastModePolicy
import com.chunbong.phoneagent.core.RectX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A05 — 사후 검증 정책: 상태명이 아닌 **관측 조건**으로 판정한다.
 */
class PostVerifyPolicyTest {

    private fun node(
        text: String = "확인",
        bounds: RectX = RectX(0f, 0f, 100f, 50f),
        checked: Boolean = false,
        focused: Boolean = false,
        editable: Boolean = false,
        cls: String = "android.widget.Button",
    ) = NodeSnapshot(
        packageName = "com.example.app",
        text = text,
        contentDescription = "",
        hint = "",
        isPassword = false,
        isEditable = editable,
        clickable = true,
        bounds = bounds,
        className = cls,
        depth = 1,
        viewId = "com.example:id/ok",
        windowId = 7,
        isChecked = checked,
        isSelected = false,
        isFocused = focused,
    )

    // ------------------------------------------------------------ 기준 매핑

    @Test
    fun basisForDefinesAnObservableConditionPerActionKind() {
        assertEquals(PostVerifyPolicy.VerifyBasis.FOREGROUND_PACKAGE, PostVerifyPolicy.basisFor(ActionKind.OPEN_APP))
        assertEquals(PostVerifyPolicy.VerifyBasis.FOCUSED_TEXT, PostVerifyPolicy.basisFor(ActionKind.TYPE_TEXT))
        assertEquals(PostVerifyPolicy.VerifyBasis.HOME_PACKAGE, PostVerifyPolicy.basisFor(ActionKind.KEY_HOME))
        for (k in listOf(ActionKind.TAP, ActionKind.LONG_PRESS, ActionKind.SWIPE, ActionKind.KEY_BACK, ActionKind.KEY_RECENTS, ActionKind.CURSOR_MOVE)) {
            assertEquals(PostVerifyPolicy.VerifyBasis.UI_CHANGED, PostVerifyPolicy.basisFor(k))
        }
        // screenshot 은 별도 경로(비트맵 자체)에서 검증 — 여기서는 관측 기준 없음.
        assertEquals(PostVerifyPolicy.VerifyBasis.NONE, PostVerifyPolicy.basisFor(ActionKind.SCREENSHOT))
    }

    // ------------------------------------------------------------ open_app

    @Test
    fun openAppIsVerifiedOnlyWhenTargetPackageIsForeground() {
        val ok = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.OPEN_APP, expectedPackage = "com.kakao.talk", foregroundPackage = "com.kakao.talk",
            )
        )
        assertTrue(ok.verified)
        assertEquals("postverify:foreground_package", ok.evidence)

        // launch_intent 가 성공했어도 대상 패키지가 전경이 아니면 성공이 아니다.
        val stillOld = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.OPEN_APP, expectedPackage = "com.kakao.talk", foregroundPackage = "com.android.launcher",
            )
        )
        assertFalse(stillOld.verified)
        assertEquals("postverify:foreground_mismatch", stillOld.evidence)

        val noForeground = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.OPEN_APP, expectedPackage = "com.kakao.talk", foregroundPackage = null)
        )
        assertFalse(noForeground.verified)

        val missingExpected = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.OPEN_APP, expectedPackage = "", foregroundPackage = "com.kakao.talk")
        )
        assertFalse(missingExpected.verified)
        assertEquals("postverify:target_package_missing", missingExpected.evidence)
    }

    // ------------------------------------------------------------ type_text

    @Test
    fun typeTextIsVerifiedOnlyWhenFocusedEditableTextMatches() {
        val ok = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.TYPE_TEXT, expectedText = "안녕", focusedText = "안녕")
        )
        assertTrue(ok.verified)
        assertEquals("postverify:focused_text", ok.evidence)

        val mismatch = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.TYPE_TEXT, expectedText = "안녕", focusedText = "안")
        )
        assertFalse(mismatch.verified)
        assertEquals("postverify:focused_text_mismatch", mismatch.evidence)

        val noFocus = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.TYPE_TEXT, expectedText = "안녕", focusedText = null)
        )
        assertFalse(noFocus.verified)
        assertEquals("postverify:no_focus", noFocus.evidence)

        val emptyText = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(kind = ActionKind.TYPE_TEXT, expectedText = "", focusedText = "")
        )
        assertFalse(emptyText.verified)
    }

    // ------------------------------------------------------------ key(home)

    @Test
    fun keyHomeIsVerifiedWhenHomePackageIsForeground() {
        val ok = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.KEY_HOME, foregroundPackage = "com.android.launcher", homePackage = "com.android.launcher",
            )
        )
        assertTrue(ok.verified)
        assertEquals("postverify:home_package", ok.evidence)

        val mismatch = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.KEY_HOME, foregroundPackage = "com.kakao.talk", homePackage = "com.android.launcher",
            )
        )
        assertFalse(mismatch.verified)
        assertEquals("postverify:home_mismatch", mismatch.evidence)
    }

    @Test
    fun keyHomeFallsBackToUiChangeWhenHomePackageUnknown() {
        val before = PostVerifyPolicy.UiDigest("com.kakao.talk", listOf("com.kakao.talk"), 10L)
        val after = PostVerifyPolicy.UiDigest("com.android.launcher", listOf("com.android.launcher"), 20L)
        val changed = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.KEY_HOME, foregroundPackage = "com.android.launcher", homePackage = null, before = before, after = after,
            )
        )
        assertTrue(changed.verified)
        assertEquals("postverify:ui_changed", changed.evidence)

        val same = PostVerifyPolicy.evaluate(
            PostVerifyPolicy.PostVerifyInput(
                kind = ActionKind.KEY_HOME, foregroundPackage = "com.kakao.talk", homePackage = " ", before = before, after = before,
            )
        )
        assertFalse(same.verified)
        assertEquals("postverify:no_change", same.evidence)
    }

    // ------------------------------------------------------------ 제스처류

    @Test
    fun gesturesAreVerifiedOnlyWhenUiDigestChanged() {
        val before = PostVerifyPolicy.UiDigest("com.kakao.talk", listOf("com.kakao.talk"), 100L)
        val afterTree = before.copy(treeDigest = 101L)
        val afterWindows = before.copy(windowPackages = listOf("com.kakao.talk", "com.example.popup"))
        val afterForeground = before.copy(foregroundPackage = "com.example.popup")

        for (kind in listOf(ActionKind.TAP, ActionKind.LONG_PRESS, ActionKind.SWIPE, ActionKind.KEY_BACK, ActionKind.KEY_RECENTS)) {
            for (after in listOf(afterTree, afterWindows, afterForeground)) {
                val r = PostVerifyPolicy.evaluate(PostVerifyPolicy.PostVerifyInput(kind = kind, before = before, after = after))
                assertTrue("$kind $after", r.verified)
                assertEquals("postverify:ui_changed", r.evidence)
            }
            // 화면이 그대로면 — 제스처가 전달됐어도 성공 선언 안 함.
            val same = PostVerifyPolicy.evaluate(PostVerifyPolicy.PostVerifyInput(kind = kind, before = before, after = before))
            assertFalse("$kind same", same.verified)
            assertEquals("postverify:no_change", same.evidence)

            // 동작 전 지문이 없으면 관측 불가.
            val unknown = PostVerifyPolicy.evaluate(PostVerifyPolicy.PostVerifyInput(kind = kind, before = null, after = before))
            assertFalse(unknown.verified)
            assertEquals("postverify:no_observation", unknown.evidence)
        }
    }

    @Test
    fun screenshotHasNoPolicyLevelObservationAndIsNeverVerifiedHere() {
        val r = PostVerifyPolicy.evaluate(PostVerifyPolicy.PostVerifyInput(kind = ActionKind.SCREENSHOT))
        assertFalse(r.verified)
        assertEquals("postverify:not_observable", r.evidence)
    }

    // ------------------------------------------------------------ 화면 지문

    @Test
    fun digestIsStableForSameTreeAndChangesWithContentOrState() {
        val a = listOf(node(), node(text = "취소", bounds = RectX(0f, 60f, 100f, 110f)))
        val same = listOf(node(), node(text = "취소", bounds = RectX(0f, 60f, 100f, 110f)))
        assertEquals(PostVerifyPolicy.digestOf(a), PostVerifyPolicy.digestOf(same))

        // 텍스트 변화
        assertNotEquals(PostVerifyPolicy.digestOf(a), PostVerifyPolicy.digestOf(listOf(node(text = "확인됨"), a[1])))
        // 토글 상태 변화(isChecked) — 텍스트가 같아도 잡는다
        assertNotEquals(PostVerifyPolicy.digestOf(listOf(node())), PostVerifyPolicy.digestOf(listOf(node(checked = true))))
        // 포커스 변화
        assertNotEquals(PostVerifyPolicy.digestOf(listOf(node())), PostVerifyPolicy.digestOf(listOf(node(focused = true))))
        // 경계 변화
        assertNotEquals(PostVerifyPolicy.digestOf(listOf(node())), PostVerifyPolicy.digestOf(listOf(node(bounds = RectX(0f, 0f, 101f, 50f)))))
        // 노드 수 변화
        assertNotEquals(PostVerifyPolicy.digestOf(a), PostVerifyPolicy.digestOf(listOf(a[0])))
        // 빈 트리도 결정적
        assertEquals(PostVerifyPolicy.digestOf(emptyList()), PostVerifyPolicy.digestOf(emptyList()))
    }

    @Test
    fun evidenceNeverCarriesScreenText() {
        val secret = "1234-비밀번호-아님"
        val r = PostVerifyPolicy.evaluate(PostVerifyPolicy.PostVerifyInput(kind = ActionKind.TYPE_TEXT, expectedText = secret, focusedText = "다름"))
        assertFalse(r.evidence.contains(secret))
        assertTrue(r.evidence.startsWith("postverify:"))
    }

    // ------------------------------------------------------------ v0.2.2 (N-2 · N-4)

    @Test
    fun openAppGetsLongerForegroundConfirmWindowEvenInFastMode() {
        // v0.2.2 (N-2) — 고속 모드 관측창 350ms 는 앱 첫 전환(~500ms)에 짧다 → 전경 기준은 최소 900ms
        assertEquals(900L, PostVerifyPolicy.FOREGROUND_CONFIRM_MIN_TIMEOUT_MS)
        assertEquals(900L, PostVerifyPolicy.observeTimeoutMs(ActionKind.OPEN_APP, FastModePolicy.FAST))
        assertEquals(900L, PostVerifyPolicy.observeTimeoutMs(ActionKind.OPEN_APP, FastModePolicy.NORMAL))
        // 그 밖의 기준은 타임라인 값 그대로(고속·일반 모두)
        assertEquals(350L, PostVerifyPolicy.observeTimeoutMs(ActionKind.TAP, FastModePolicy.FAST))
        assertEquals(800L, PostVerifyPolicy.observeTimeoutMs(ActionKind.TAP, FastModePolicy.NORMAL))
        assertEquals(350L, PostVerifyPolicy.observeTimeoutMs(ActionKind.KEY_HOME, FastModePolicy.FAST))
        assertEquals(350L, PostVerifyPolicy.observeTimeoutMs(ActionKind.TYPE_TEXT, FastModePolicy.FAST))
        // 이벤트 대기 재판정 대상 — 화면 변화·홈·전경 패키지 (텍스트 일치·불가 기준은 이벤트 대기 없음)
        assertTrue(PostVerifyPolicy.waitsForUiEvent(ActionKind.TAP))
        assertTrue(PostVerifyPolicy.waitsForUiEvent(ActionKind.KEY_HOME))
        assertTrue(PostVerifyPolicy.waitsForUiEvent(ActionKind.OPEN_APP))
        assertFalse(PostVerifyPolicy.waitsForUiEvent(ActionKind.TYPE_TEXT))
        assertFalse(PostVerifyPolicy.waitsForUiEvent(ActionKind.SCREENSHOT))
    }

    @Test
    fun noChangeEvidenceIsRecognizedByFixedSuffixOnly() {
        // v0.2.2 (N-4) — `gesture_completed+postverify:no_change` 같은 합성 증거에서도 no_change 판별
        assertTrue(PostVerifyPolicy.isNoChange("postverify:no_change"))
        assertTrue(PostVerifyPolicy.isNoChange("gesture_completed+postverify:no_change"))
        assertFalse(PostVerifyPolicy.isNoChange("gesture_completed+postverify:ui_changed"))
        assertFalse(PostVerifyPolicy.isNoChange("launch_intent+postverify:foreground_mismatch"))
        assertFalse(PostVerifyPolicy.isNoChange(""))
        assertFalse("no_change 가 앞에만 있는 문자열은 아니다", PostVerifyPolicy.isNoChange("postverify:no_change+extra"))
    }
}
