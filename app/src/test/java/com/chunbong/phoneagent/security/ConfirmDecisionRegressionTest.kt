package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.TargetIdentityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.10 V19-F1 — CONFIRM 보안 회귀 방지.
 *
 * v0.1.9 회귀: `(tapTargetText ?: nodeTextForKeywordCheck)` 때문에 탭 지점 노드에 라벨이 **있으면**
 * 화면 텍스트를 아예 보지 않아, 「삭제하시겠습니까? [취소][확인]」의 [확인]·[예] 탭이 CONFIRM 없이 실행됐다
 * (`KeywordGuard` 는 결제·송금·이체·인증번호 등만 보고 삭제·전송·보내기·주문·구독·허용·권한은 없다 →
 *  `ScreenGuard` 가 유일한 관문).
 * v0.1.10: [ScreenGuard.requiresConfirmForTap] 이 **탭 대상 라벨과 화면 텍스트 둘 다** 검사한다(OR).
 */
class ConfirmDecisionRegressionTest {

    private fun n(
        text: String = "",
        desc: String = "",
        hint: String = "",
        l: Float = 0f,
        t: Float = 0f,
        r: Float = 0f,
        b: Float = 0f,
        depth: Int = 0,
        clickable: Boolean = false,
    ) = NodeSnapshot(
        packageName = "com.kakao.talk", text = text, contentDescription = desc, hint = hint,
        isPassword = false, isEditable = false, clickable = clickable,
        bounds = RectX(l, t, r, b), className = "android.view.View", depth = depth,
    )

    private fun screenText(nodes: List<NodeSnapshot>): String =
        nodes.joinToString(" ") { "${it.text} ${it.contentDescription} ${it.hint}" }

    /**
     * AgentController.executePrepared 의 CONFIRM 판정 체인(v0.1.10) 모델.
     *  · collectContext: tapTargetText = TargetIdentityPolicy.labelAt(tree.nodes, tapX, tapY)?.takeIf { it.isNotBlank() }
     *  · sensitive = ScreenGuard.requiresConfirmForTap(kind, tapTargetText, nodeTextForKeywordCheck)
     */
    private fun controllerRequiresConfirm(
        nodes: List<NodeSnapshot>,
        x: Int,
        y: Int,
        kind: ActionKind = ActionKind.TAP,
    ): Boolean {
        val tapTargetText = TargetIdentityPolicy.labelAt(nodes, x, y)?.takeIf { it.isNotBlank() }
        return ScreenGuard.requiresConfirmForTap(kind, tapTargetText, screenText(nodes))
    }

    @Test
    fun regression_confirmButtonInDeleteOrSendDialog_requiresConfirm() {
        // 삭제 확인 대화상자 — 탭 지점 라벨은 「확인」 이지만 화면에 「삭제하시겠습니까?」 가 보인다
        val deleteDialog = listOf(
            n(text = "이 대화를 삭제하시겠습니까?", l = 100f, t = 1200f, r = 1300f, b = 1300f, depth = 8),
            n(text = "취소", l = 100f, t = 2000f, r = 600f, b = 2100f, depth = 9, clickable = true),
            n(text = "확인", l = 700f, t = 2000f, r = 1300f, b = 2100f, depth = 9, clickable = true),
        )
        assertEquals("확인", TargetIdentityPolicy.labelAt(deleteDialog, 1000, 2050))
        assertTrue(
            "삭제 확인 대화상자의 [확인] 탭은 CONFIRM 이어야 한다 (v0.1.9 회귀)",
            controllerRequiresConfirm(deleteDialog, 1000, 2050),
        )

        // 전송 확인 대화상자 — 라벨 「예」 · 화면에 「메시지를 전송할까요?」
        val sendDialog = listOf(
            n(text = "메시지를 전송할까요?", l = 100f, t = 1200f, r = 1300f, b = 1300f, depth = 8),
            n(text = "예", l = 700f, t = 2000f, r = 1300f, b = 2100f, depth = 9, clickable = true),
        )
        assertEquals("예", TargetIdentityPolicy.labelAt(sendDialog, 1000, 2050))
        assertTrue(
            "전송 확인 대화상자의 [예] 탭도 CONFIRM 이어야 한다",
            controllerRequiresConfirm(sendDialog, 1000, 2050),
        )

        // [삭제] 버튼을 직접 눌러도(라벨 자체가 민감어) CONFIRM
        val deleteButton = listOf(
            n(text = "이 대화를 삭제하시겠습니까?", l = 100f, t = 1200f, r = 1300f, b = 1300f, depth = 8),
            n(text = "삭제", l = 700f, t = 2000f, r = 1300f, b = 2100f, depth = 9, clickable = true),
        )
        assertTrue(controllerRequiresConfirm(deleteButton, 1000, 2050))

        // v0.2.0 — 스마트 가드 L2: 실제 위험 타깃만 CONFIRM. 같은 대화상자의 [취소] 는 확인 버튼이 아니므로 확인 없음
        //  (v0.1.10 OR 규칙은 [취소] 까지 CONFIRM 이었다 — 대상 기준으로 정교하게 바꿨다).
        assertFalse(
            "v0.2.0: [취소] 는 확인 버튼이 아니다",
            controllerRequiresConfirm(deleteDialog, 300, 2050),
        )

        // 민감어가 전혀 없는 화면은 CONFIRM 아님
        val plain = listOf(
            n(text = "친구 목록", l = 100f, t = 1200f, r = 1300f, b = 1300f, depth = 8),
            n(text = "프로필 보기", l = 700f, t = 2000f, r = 1300f, b = 2100f, depth = 9, clickable = true),
        )
        assertFalse(controllerRequiresConfirm(plain, 1000, 2050))
        // TYPE_TEXT 는 CONFIRM 대상이 아니다
        assertFalse(controllerRequiresConfirm(deleteDialog, 1000, 2050, ActionKind.TYPE_TEXT))
    }

    @Test
    fun regression_eitherTapLabelOrScreenTextSensitiveTriggersConfirm() {
        // 탭 라벨만 민감(화면 텍스트에는 민감어 없음)
        assertTrue(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, "전송", "메시지 입력"))
        // 화면 텍스트만 민감(라벨은 일반 「확인」)
        assertTrue(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, "확인", "삭제하시겠습니까? 취소 확인"))
        // 둘 다 아님
        assertFalse(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, "확인", "설정 취소 확인"))
        // 한쪽이 null 이어도 다른 쪽을 본다
        assertTrue(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, null, "메시지를 전송할까요?"))
        assertTrue(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, "보내기", null))
        assertFalse(ScreenGuard.requiresConfirmForTap(ActionKind.TAP, null, null))
        // LONG_PRESS 도 같은 규칙
        assertTrue(ScreenGuard.requiresConfirmForTap(ActionKind.LONG_PRESS, "확인", "이 메시지를 삭제할까요?"))
        // TYPE_TEXT 는 항상 false
        assertFalse(ScreenGuard.requiresConfirmForTap(ActionKind.TYPE_TEXT, "삭제", "삭제"))
    }

    @Test
    fun sourceControllerChecksTapLabelAndScreenTextTogether() {
        val src = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
        val branch = src.substringAfter("val sensitive = when (prepared.kind) {")
            .substringBefore("if (sensitive && !confirmed)")
        assertTrue(
            "v0.1.10 은 탭 라벨과 화면 텍스트를 OR 로 함께 검사해야 한다",
            branch.contains("ScreenGuard.requiresConfirmForTap("),
        )
        assertFalse(
            "v0.1.9 회귀 패턴(tapTargetText ?: nodeTextForKeywordCheck)이 남아 있으면 안 된다",
            branch.contains("tapTargetText ?: guardCtx.nodeTextForKeywordCheck"),
        )
    }
}
