package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.RectX

/**
 * v0.1.8 A06 — 재검사 대상 동일성 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: 선행 표시(250ms) 뒤 재확인은 일반 가드(허용 앱·키워드·비번 필드·보안 캡처)만 다시 봤고
 *  **준비할 때 겨냥한 창·노드가 그대로인지**는 비교하지 않았다. 목록이 정렬되거나 화면이 회전해도 같은 허용 앱이면
 *  그대로 실행되어 다른 항목·다른 입력란에 작용할 수 있었다. 또 활성 루트가 비었을 때 이전 전경 패키지가 남아
 *  오래된 값으로 비교됐다(`AgentAccessibilityService.refreshWindows`).
 *
 * v0.1.8 해석:
 *  · 준비 시점에 **전경 패키지 · 창 id · 회전 · 화면 크기 · 대상 노드 식별 정보(패키지·클래스·리소스 id·경계·텍스트 해시) ·
 *    `type_text` 는 포커스된 편집 노드**를 보관한다([TargetIdentity]).
 *  · 캡처 대기 뒤 재검사 시점에 **다시 해석**해 같은 대상이 아니면 취소한다(`TARGET_CHANGED`).
 *  · 활성 루트 미확정(전경 패키지 null)은 **불일치**로 본다(fail-closed).
 */
data class NodeIdentity(
    val packageName: String,
    val className: String,
    val viewId: String,
    val bounds: RectX,
    val textDigest: Long,
    val editable: Boolean,
)

data class TargetIdentity(
    val kind: ActionKind,
    val foregroundPackage: String?,
    val windowId: Int,
    val rotation: Int,
    val screenW: Int,
    val screenH: Int,
    /** 탭·롱프레스·스와이프 시작점이 가리킨 노드(또는 `tap_node` 로 고른 노드). */
    val node: NodeIdentity? = null,
    /** 스와이프 끝점이 가리킨 노드. */
    val endNode: NodeIdentity? = null,
    /** `type_text` — 준비 시점에 포커스된 편집 노드. */
    val focusedNode: NodeIdentity? = null,
    /** `tap_node` — 다시 해석할 때 쓰는 원래 번호/텍스트. */
    val sourceIndex: Int? = null,
    val sourceText: String? = null,
)

object TargetIdentityPolicy {
    /** 탭 지점이 노드 경계에 살짝 걸칠 때를 위한 여유(px) — targetRect 계산과 같은 값. */
    const val TOUCH_SLOP_PX = 4f

    /** (x, y) 를 포함하는 가장 작은 보이는 노드(텍스트 사각형 하이라이트와 같은 규칙). */
    fun nodeAt(nodes: List<NodeSnapshot>, x: Int, y: Int, slopPx: Float = TOUCH_SLOP_PX): NodeSnapshot? =
        nodes.filter { n ->
            n.bounds.width > 0f && n.bounds.height > 0f &&
                n.bounds.left - slopPx <= x && x <= n.bounds.right + slopPx &&
                n.bounds.top - slopPx <= y && y <= n.bounds.bottom + slopPx
        }.minByOrNull { it.bounds.width * it.bounds.height }

    /** 지점 (x,y) 를 포함하는 "라벨 있는" 가장 작은 노드의 텍스트·설명·힌트 합 — CONFIRM(민감 동작) 판정 전용(v0.1.9). */
    fun labelAt(nodes: List<NodeSnapshot>, x: Int, y: Int, slopPx: Float = TOUCH_SLOP_PX): String? =
        nodes.filter { n ->
            n.bounds.width > 0f && n.bounds.height > 0f &&
                n.bounds.left - slopPx <= x && x <= n.bounds.right + slopPx &&
                n.bounds.top - slopPx <= y && y <= n.bounds.bottom + slopPx &&
                labelOf(n).isNotBlank()
        }.minByOrNull { it.bounds.width * it.bounds.height }?.let { labelOf(it) }

    fun labelOf(node: NodeSnapshot): String =
        listOf(node.text, node.contentDescription, node.hint).filter { it.isNotBlank() }.joinToString(" ").trim()

    fun nodeIdentity(node: NodeSnapshot): NodeIdentity = NodeIdentity(
        packageName = node.packageName,
        className = node.className,
        viewId = node.viewId,
        bounds = node.bounds,
        textDigest = textDigest(node),
        editable = node.isEditable,
    )

    /** 텍스트·설명·힌트를 64bit 로 접는다(원문은 보관하지 않는다). */
    fun textDigest(node: NodeSnapshot): Long {
        var h = 1_125_899_906_842_597L
        h = 31L * h + node.text.hashCode()
        h = 31L * h + node.contentDescription.hashCode()
        h = 31L * h + node.hint.hashCode()
        return h
    }

    /** 준비 시점·재검사 시점에 같은 규칙으로 대상을 해석해 식별 정보를 만든다. */
    fun capture(
        kind: ActionKind,
        tree: TreeSnapshot?,
        foregroundPackage: String?,
        windowId: Int,
        rotation: Int,
        screenW: Int,
        screenH: Int,
        focused: NodeSnapshot?,
        x: Int,
        y: Int,
        x2: Int = 0,
        y2: Int = 0,
        sourceIndex: Int? = null,
        sourceText: String? = null,
    ): TargetIdentity {
        val node: NodeSnapshot? = if (kind == ActionKind.TYPE_TEXT) {
            null
        } else when {
            sourceIndex != null || !sourceText.isNullOrBlank() -> tree?.let { NodeTarget.resolve(it, sourceIndex, sourceText) }
            kind == ActionKind.TAP || kind == ActionKind.LONG_PRESS || kind == ActionKind.CURSOR_MOVE || kind == ActionKind.SWIPE ->
                tree?.let { nodeAt(it.nodes, x, y) }
            else -> null
        }
        val endNode: NodeSnapshot? = if (kind == ActionKind.SWIPE) tree?.let { nodeAt(it.nodes, x2, y2) } else null
        return TargetIdentity(
            kind = kind,
            foregroundPackage = foregroundPackage,
            windowId = windowId,
            rotation = rotation,
            screenW = screenW,
            screenH = screenH,
            node = node?.let { nodeIdentity(it) },
            endNode = endNode?.let { nodeIdentity(it) },
            focusedNode = if (kind == ActionKind.TYPE_TEXT) focused?.let { nodeIdentity(it) } else null,
            sourceIndex = sourceIndex,
            sourceText = sourceText,
        )
    }

    /** 준비한 대상과 지금 대상이 같은가 — 하나라도 어긋나면 false(취소). */
    fun matches(prepared: TargetIdentity?, current: TargetIdentity?): Boolean {
        if (prepared == null || current == null) return false
        if (prepared.kind != current.kind) return false
        if (prepared.foregroundPackage.isNullOrBlank()) return false   // 활성 루트 미확정 = 불일치
        if (prepared.foregroundPackage != current.foregroundPackage) return false
        if (prepared.windowId < 0 || prepared.windowId != current.windowId) return false
        if (prepared.rotation != current.rotation) return false
        if (prepared.screenW != current.screenW || prepared.screenH != current.screenH) return false
        if (prepared.kind == ActionKind.TYPE_TEXT) {
            // 입력 대상(포커스된 편집 노드)을 확인한 경우에만 일치로 본다.
            if (prepared.focusedNode == null || prepared.focusedNode != current.focusedNode) return false
        }
        if (prepared.node != current.node) return false
        if (prepared.endNode != current.endNode) return false
        if (prepared.focusedNode != current.focusedNode) return false
        return true
    }
}
