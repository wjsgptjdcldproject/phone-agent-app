package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.TreeSnapshot

/**
 * v0.2.5 — **정밀 node 타깃팅** 정책 (순수 Kotlin · Android 의존 0 · JVM 단위 테스트 대상).
 *
 * 고정 좌표 의존을 줄이기 위해 `tap_node` · `type_text` 가 **역할(role) · 리소스 id(resourceId) · 본문(text) ·
 * 설명(contentDesc)** 으로 후보를 좁힌다.
 *  · `candidateFilter` — role AND resourceId AND contentDesc 를 모두 만족하는 노드만 통과(V024 점수식·exact·동점 규칙 위에 얹는다).
 *  · `resolveEditableTarget` — `type_text` 에 `index`·`field_role` 이 없을 때 resourceId/contentDesc 로 편집 칸을 찾는다(유일해야 함).
 *  · `sameInputTarget` — 입력 직전 트리 재확인용 — 안정화 때 고른 노드와 다시 읽은 노드가 같은지(클래스·id·경계·포커스).
 *
 * EditText 오인 방지: 기본 `prefer=actionable` 은 editable 을 후보에서 빼고, `role=editable` 이면 반대로 입력 칸만 고른다.
 */
object V025NodePolicy {

    const val ROLE_BUTTON = "button"
    const val ROLE_EDITABLE = "editable"
    const val ROLE_TEXT = "text"
    const val ROLE_IMAGE = "image"
    const val ROLE_CHECKBOX = "checkbox"
    const val ROLE_SWITCH = "switch"
    const val ROLE_TAB = "tab"
    const val ROLE_CHIP = "chip"
    const val ROLE_ANY = "any"

    val ROLES: List<String> = listOf(
        ROLE_BUTTON, ROLE_EDITABLE, ROLE_TEXT, ROLE_IMAGE, ROLE_CHECKBOX, ROLE_SWITCH, ROLE_TAB, ROLE_CHIP, ROLE_ANY,
    )

    fun normalizeRole(role: String?): String? = role?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    fun isValidRole(role: String?): Boolean {
        val r = normalizeRole(role) ?: return true
        return r in ROLES
    }

    /** 노드의 대표 역할 — 클래스 이름과 플래그로 정한다(입력 칸 → 체크·스위치 → 탭 → 버튼 → 이미지 → 텍스트). */
    fun roleOf(n: NodeSnapshot): String = when {
        n.isEditable -> ROLE_EDITABLE
        n.className.endsWith("CheckBox") -> ROLE_CHECKBOX
        n.className.endsWith("Switch") || n.className.endsWith("SwitchCompat") || n.className.endsWith("ToggleButton") -> ROLE_SWITCH
        n.className.contains("Tab", ignoreCase = true) -> ROLE_TAB
        n.className.endsWith("Button") -> ROLE_BUTTON
        n.className.endsWith("ImageView") -> ROLE_IMAGE
        n.className.endsWith("Chip") || n.className.endsWith("ChipView") -> ROLE_CHIP
        n.clickable -> ROLE_BUTTON
        else -> ROLE_TEXT
    }

    fun matchesRole(n: NodeSnapshot, role: String?): Boolean {
        val r = normalizeRole(role) ?: return true
        if (r == ROLE_ANY) return true
        return when (r) {
            ROLE_CHIP -> n.className.endsWith("Chip") || n.className.endsWith("ChipView") || n.className.contains("Chip", ignoreCase = true)
            ROLE_BUTTON -> {
                val cls = roleOf(n)
                cls == ROLE_BUTTON || (n.clickable && !n.isEditable && cls != ROLE_CHECKBOX && cls != ROLE_SWITCH)
            }
            ROLE_TAB -> n.className.contains("Tab", ignoreCase = true) || n.isSelected
            else -> roleOf(n) == r
        }
    }

    fun normalizeResourceId(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()

    /**
     * 리소스 id 매칭 — 전체 id(`com.foo:id/search_input`) 또는 꼬리 조각(`search_input`) 어느 쪽으로 줘도 맞는다.
     * 빈 값이면 조건 없음(true).
     */
    fun matchesResourceId(n: NodeSnapshot, raw: String?): Boolean {
        val q = normalizeResourceId(raw) ?: return true
        if (n.viewId.isBlank()) return false
        val full = n.viewId.lowercase()
        if (full == q) return true
        val tail = full.substringAfterLast('/')
        if (tail == q) return true
        if (q.contains('/') || q.contains(':')) return full == q || full.endsWith(q)
        return false
    }

    fun matchesContentDesc(n: NodeSnapshot, raw: String?, exact: Boolean = false): Boolean {
        val q = raw?.trim().orEmpty()
        if (q.isEmpty()) return true
        return if (exact) n.contentDescription == q else n.contentDescription.contains(q)
    }

    /**
     * `tap_node` 후보 필터 — role · resourceId · contentDesc 중 하나라도 주어졌을 때만 만든다(없으면 null → 기존 동작 그대로).
     */
    fun candidateFilter(role: String?, resourceId: String?, contentDesc: String?, exact: Boolean = false): ((NodeSnapshot) -> Boolean)? {
        val r = normalizeRole(role)
        val id = resourceId?.trim()?.takeIf { it.isNotEmpty() }
        val d = contentDesc?.trim()?.takeIf { it.isNotEmpty() }
        if (r == null && id == null && d == null) return null
        return { n -> matchesRole(n, r) && matchesResourceId(n, id) && matchesContentDesc(n, d, exact) }
    }

    /** `tap_node` 응답에 남길 필터 요약(적용한 조건만 · 원문 텍스트 없음). */
    fun filterJson(role: String?, resourceId: String?, contentDesc: String?): kotlinx.serialization.json.JsonObject? {
        val r = normalizeRole(role)
        val id = resourceId?.trim()?.takeIf { it.isNotEmpty() }
        val d = contentDesc?.trim()?.takeIf { it.isNotEmpty() }
        if (r == null && id == null && d == null) return null
        return kotlinx.serialization.json.buildJsonObject {
            r?.let { put("role", kotlinx.serialization.json.JsonPrimitive(it)) }
            id?.let { put("resourceId", kotlinx.serialization.json.JsonPrimitive(it.take(80))) }
            d?.let { put("contentDesc", kotlinx.serialization.json.JsonPrimitive(it.take(80))) }
        }
    }

    // ────────────────────────────────────────────────────────────────
    // type_text — resourceId / contentDesc 로 편집 칸 찾기
    // ────────────────────────────────────────────────────────────────

    sealed interface EditablePick {
        data class Found(val index: Int, val node: NodeSnapshot) : EditablePick
        data object NotFound : EditablePick
        data class Ambiguous(val candidates: Int) : EditablePick
    }

    /**
     * 편집 가능한 보이는 칸 중 `resourceId` · `contentDesc` 를 모두 만족하는 노드 하나를 고른다.
     * 0개 → [EditablePick.NotFound] · 2개 이상 → [EditablePick.Ambiguous].
     */
    fun resolveEditableTarget(
        tree: TreeSnapshot,
        resourceId: String?,
        contentDesc: String?,
        viewportW: Int = V024TargetPolicy.DEFAULT_VIEWPORT_W,
        viewportH: Int = V024TargetPolicy.DEFAULT_VIEWPORT_H,
    ): EditablePick {
        val cands = tree.nodes.withIndex().filter { (_, n) ->
            if (!n.isEditable || n.isPassword || n.offscreen) return@filter false
            val b = V024TargetPolicy.iBounds(n)
            if (b.width <= 0 || b.height <= 0 || !V024TargetPolicy.intersectsViewport(b, viewportW, viewportH)) return@filter false
            matchesResourceId(n, resourceId) && matchesContentDesc(n, contentDesc, exact = false)
        }
        return when {
            cands.isEmpty() -> EditablePick.NotFound
            cands.size > 1 -> EditablePick.Ambiguous(cands.size)
            else -> EditablePick.Found(cands[0].index, cands[0].value)
        }
    }

    /**
     * 입력 직전 재확인 — 안정화 때 고른 노드([stable])와 직전에 다시 읽은 포커스 노드([fresh])가 같은 칸인가.
     * 클래스·리소스 id·경계(정확)·포커스·텍스트가 모두 같아야 true.
     */
    fun sameInputTarget(stable: NodeSnapshot, fresh: NodeSnapshot): Boolean =
        stable.className == fresh.className &&
            stable.viewId == fresh.viewId &&
            stable.packageName == fresh.packageName &&
            V024TargetPolicy.iBounds(stable) == V024TargetPolicy.iBounds(fresh) &&
            stable.isEditable == fresh.isEditable &&
            stable.isPassword == fresh.isPassword &&
            fresh.isFocused &&
            stable.text == fresh.text
}
