package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.RectX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A06 — 재검사 대상 동일성: 준비 때 겨냥한 창·노드·경계·회전이 그대로일 때만 일치.
 */
class TargetIdentityPolicyTest {

    private fun node(
        text: String = "확인",
        bounds: RectX = RectX(100f, 200f, 300f, 260f),
        viewId: String = "com.kakao.talk:id/confirm",
        className: String = "android.widget.Button",
        editable: Boolean = false,
        windowId: Int = 11,
    ) = NodeSnapshot(
        packageName = "com.kakao.talk",
        text = text,
        contentDescription = "",
        hint = "",
        isPassword = false,
        isEditable = editable,
        clickable = true,
        bounds = bounds,
        className = className,
        depth = 2,
        viewId = viewId,
        windowId = windowId,
    )

    private val other = node(
        text = "취소", bounds = RectX(400f, 200f, 600f, 260f), viewId = "com.kakao.talk:id/cancel",
    )

    private fun tree(nodes: List<NodeSnapshot>) = TreeSnapshot(nodes, listOf("com.kakao.talk"), false, "com.kakao.talk")

    private fun captureTap(
        nodes: List<NodeSnapshot> = listOf(node(), other),
        foreground: String? = "com.kakao.talk",
        windowId: Int = 11,
        rotation: Int = 0,
        screenW: Int = 1080,
        screenH: Int = 2400,
        x: Int = 150,
        y: Int = 230,
    ) = TargetIdentityPolicy.capture(
        kind = ActionKind.TAP,
        tree = tree(nodes),
        foregroundPackage = foreground,
        windowId = windowId,
        rotation = rotation,
        screenW = screenW,
        screenH = screenH,
        focused = null,
        x = x, y = y,
    )

    // ------------------------------------------------------------ 탭(좌표)

    @Test
    fun sameTargetMatches() {
        val prepared = captureTap()
        val current = captureTap()
        assertEquals("confirm", prepared.node?.viewId?.substringAfter('/'))
        assertEquals("confirm", current.node?.viewId?.substringAfter('/'))
        assertTrue(TargetIdentityPolicy.matches(prepared, current))
    }

    @Test
    fun smallestNodeContainingThePointIsTheTarget() {
        // 바깥 카드(큰 사각형)와 버튼(작은 사각형)이 겹치면 가장 작은 노드가 대상.
        val card = node(text = "카드", bounds = RectX(0f, 150f, 1000f, 400f), viewId = "com.kakao.talk:id/card")
        val n = TargetIdentityPolicy.nodeAt(listOf(card, node()), x = 150, y = 230)
        assertEquals("확인", n?.text)
        assertEquals("카드", TargetIdentityPolicy.nodeAt(listOf(card, node()), x = 900, y = 380)?.text)
    }

    @Test
    fun boundsChangeBreaksIdentity() {
        val prepared = captureTap()
        // 목록이 정렬돼 같은 자리에 다른 항목이 왔다.
        val moved = captureTap(nodes = listOf(node(text = "다른 항목"), other))
        assertFalse(TargetIdentityPolicy.matches(prepared, moved))
    }

    @Test
    fun textChangeBreaksIdentityEvenWithSameBounds() {
        val prepared = captureTap()
        val relabeled = captureTap(nodes = listOf(node(text = "확인됨"), other))
        assertFalse(TargetIdentityPolicy.matches(prepared, relabeled))
    }

    @Test
    fun viewIdOrClassChangeBreaksIdentity() {
        val prepared = captureTap()
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(nodes = listOf(node(viewId = "com.kakao.talk:id/other"), other))))
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(nodes = listOf(node(className = "android.widget.TextView"), other))))
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(nodes = listOf(node(editable = true), other))))
    }

    @Test
    fun rotationWindowScreenOrForegroundChangeBreaksIdentity() {
        val prepared = captureTap()
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(rotation = 1)))
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(screenW = 2400, screenH = 1080)))
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(windowId = 12)))
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(foreground = "com.other.app")))
    }

    @Test
    fun unknownForegroundIsNeverAMatch() {
        // 활성 루트 미확정(전경 null) — 옛 foregroundPackage 를 재사용하지 않고 불일치로 본다.
        val prepared = captureTap()
        assertFalse(TargetIdentityPolicy.matches(prepared, captureTap(foreground = null)))
        val unknownPrepared = captureTap(foreground = null)
        assertFalse(TargetIdentityPolicy.matches(unknownPrepared, captureTap(foreground = null)))
    }

    @Test
    fun missingNodeOnEitherSideIsMismatch() {
        val prepared = captureTap()
        // 탭 지점을 덮던 노드가 사라짐(트리 비었음).
        val gone = captureTap(nodes = emptyList())
        assertFalse(TargetIdentityPolicy.matches(prepared, gone))
        assertFalse(TargetIdentityPolicy.matches(gone, prepared))
        assertFalse(TargetIdentityPolicy.matches(null, prepared))
        assertFalse(TargetIdentityPolicy.matches(prepared, null))
    }

    // ------------------------------------------------------------ tap_node (번호·텍스트)

    @Test
    fun tapNodeByIndexMatchesOnlyIfSameNodeIsStillAtIndex() {
        val nodes = listOf(node(), other)
        val prepared = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(nodes), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceIndex = 0,
        )
        // 그대로
        val same = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(nodes), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceIndex = 0,
        )
        assertTrue(TargetIdentityPolicy.matches(prepared, same))
        // 정렬이 바뀌어 index 0 이 다른 노드가 됨
        val reordered = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(listOf(other, node())), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceIndex = 0,
        )
        assertFalse(TargetIdentityPolicy.matches(prepared, reordered))
    }

    @Test
    fun tapNodeByTextMatchesOnlyIfTextResolvesToSameNode() {
        val nodes = listOf(node(text = "확인"), other)
        val prepared = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(nodes), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceText = "확인",
        )
        val same = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(nodes), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceText = "확인",
        )
        assertTrue(TargetIdentityPolicy.matches(prepared, same))
        // 확인 버튼이 사라짐 → 다시 찾을 수 없음
        val gone = TargetIdentityPolicy.capture(
            kind = ActionKind.TAP, tree = tree(listOf(other)), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 150, y = 230, sourceText = "확인",
        )
        assertFalse(TargetIdentityPolicy.matches(prepared, gone))
    }

    // ------------------------------------------------------------ type_text (포커스 노드)

    @Test
    fun typeTextTargetsTheFocusedEditableNode() {
        val inputA = node(text = "", bounds = RectX(40f, 300f, 1040f, 380f), viewId = "com.kakao.talk:id/input", editable = true)
        val inputB = node(text = "", bounds = RectX(40f, 500f, 1040f, 580f), viewId = "com.kakao.talk:id/search", editable = true)
        fun capture(focused: NodeSnapshot?) = TargetIdentityPolicy.capture(
            kind = ActionKind.TYPE_TEXT, tree = tree(listOf(inputA, inputB)), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = focused, x = 0, y = 0,
        )
        val prepared = capture(inputA)
        assertTrue(TargetIdentityPolicy.matches(prepared, capture(inputA)))
        // 포커스가 다른 입력란으로 옮겨감 → 취소
        assertFalse(TargetIdentityPolicy.matches(prepared, capture(inputB)))
        // 포커스가 사라짐 → 취소
        assertFalse(TargetIdentityPolicy.matches(prepared, capture(null)))
        // 준비 때 포커스가 없었음 → 절대 일치로 보지 않는다
        assertFalse(TargetIdentityPolicy.matches(capture(null), capture(null)))
    }

    // ------------------------------------------------------------ swipe

    @Test
    fun swipeComparesBothStartAndEndNodes() {
        val start = node(text = "맨 위", bounds = RectX(0f, 100f, 1080f, 300f), viewId = "id/a")
        val end = node(text = "아래", bounds = RectX(0f, 900f, 1080f, 1100f), viewId = "id/b")
        val endChanged = node(text = "다른 아래", bounds = RectX(0f, 900f, 1080f, 1100f), viewId = "id/c")
        fun capture(nodes: List<NodeSnapshot>) = TargetIdentityPolicy.capture(
            kind = ActionKind.SWIPE, tree = tree(nodes), foregroundPackage = "com.kakao.talk",
            windowId = 11, rotation = 0, screenW = 1080, screenH = 2400, focused = null,
            x = 500, y = 200, x2 = 500, y2 = 1000,
        )
        val prepared = capture(listOf(start, end))
        assertTrue(TargetIdentityPolicy.matches(prepared, capture(listOf(start, end))))
        assertFalse(TargetIdentityPolicy.matches(prepared, capture(listOf(start, endChanged))))
    }

    // ------------------------------------------------------------ key / open_app (노드 대상 없음)

    @Test
    fun keyAndOpenAppMatchOnWindowRotationAndForegroundOnly() {
        fun capture(kind: ActionKind, rotation: Int = 0, foreground: String? = "com.android.launcher") =
            TargetIdentityPolicy.capture(
                kind = kind, tree = tree(listOf(node())), foregroundPackage = foreground,
                windowId = 3, rotation = rotation, screenW = 1080, screenH = 2400, focused = null, x = 0, y = 0,
            )
        for (kind in listOf(ActionKind.KEY_HOME, ActionKind.KEY_BACK, ActionKind.KEY_RECENTS, ActionKind.OPEN_APP)) {
            assertTrue(TargetIdentityPolicy.matches(capture(kind), capture(kind)))
            assertFalse(TargetIdentityPolicy.matches(capture(kind), capture(kind, rotation = 1)))
            assertFalse(TargetIdentityPolicy.matches(capture(kind), capture(kind, foreground = "com.kakao.talk")))
        }
    }

    // ------------------------------------------------------------ labelAt (v0.1.9 CONFIRM 대상 라벨)

    @Test
    fun labelAtPicksSmallestLabeledNodeContainingPoint() {
        val wrapper = node(text = "", bounds = RectX(0f, 1000f, 1080f, 1400f), viewId = "id/wrapper")
        val send = node(text = "전송", bounds = RectX(960f, 1280f, 1060f, 1380f), viewId = "id/send")
        val icon = node(text = "", bounds = RectX(970f, 1290f, 1050f, 1370f), viewId = "id/icon")
        val nodes = listOf(wrapper, send, icon)
        assertEquals("전송", TargetIdentityPolicy.labelAt(nodes, 1000, 1330))
        assertEquals("", TargetIdentityPolicy.labelOf(wrapper))
        // 좌표 밖이면 null
        assertEquals(null, TargetIdentityPolicy.labelAt(nodes, 100, 100))
        // 설명(desc)만 있는 버튼도 라벨로 잡는다
        val descIcon = NodeSnapshot(
            packageName = "com.kakao.talk", text = "", contentDescription = "전송", hint = "",
            isPassword = false, isEditable = false, clickable = true,
            bounds = RectX(970f, 1290f, 1050f, 1370f), className = "android.widget.ImageView", depth = 12,
        )
        assertEquals("전송", TargetIdentityPolicy.labelAt(listOf(wrapper, descIcon), 1000, 1330))
    }
}
