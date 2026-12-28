package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.TreeSnapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * v0.2.4 **PR-3 — 대상·입력** 정책 (순수 Kotlin · Android 의존 0 · JVM 단위 테스트 대상).
 *
 * 정본: `docs/V024_CONTRACTS.md` §8 · `work/phone-agent-v024-prep-2026-12-27/CONTRACTS.md` §3.4·§3.5·§3.6·§3.9
 * 프로토타입 정본: `phone_agent_loop_proto.py` — `resolve_tap_node` · `find_linked_control` · `focused_editables` ·
 * `price_sheet_fields` · `resolve_field_role` · `node_role` · `field_values` · `require_safe_editable` ·
 * `search_field_role_verdict`(X14) · `verify_price_sheet_context`(X16).
 *
 *  · **actionable_node_ranking** — `tap_node` `prefer=actionable`(Button·결과행·칩 우선 · editable 기본 제외) ·
 *    exact 그룹 분리 · 점수식 · 동점 `ambiguous_target` · 가격 TextView 라벨 예외(연결 CheckBox · 48px 미만이면 라벨 중심 터치).
 *  · **fresh_target_resolution** — `expected_rev` 불일치 `stale_snapshot` · 최신 관찰의 색인만 사용(일회성).
 *  · **targeted_type_text** — 입력 직전 재탐색(`field_role`·`index`) · 포커스 유일성 · 화면 안정화(연속 2회 동일 경계·포커스) ·
 *    다른 칸 값 보존 확인.
 *  · **compound_field_guard (X14)** — 검색·발송 겸용 복합 편집기는 입력·Enter 모두 `composite_field_blocked`.
 *  · **sheet_context_verification (X16)** — 가격 시트 진입 문맥(직전 가격 필터 진입 증거 + 할인·쿠폰 표지 없음)이 없으면
 *    `sheet_context_unverified`.
 *  · **key enter** — 검색 전용 IME 제출. IME 제출 액션 우선순위 `IME_ACTION_SEARCH → DONE → GO`.
 *
 * 좌표계·플래그 비트는 `SemanticTreePolicy`(`F_*`) 와 같은 의미를 쓴다(offscreen 은 NodeSnapshot.offscreen).
 */
object V024TargetPolicy {

    /** SM_S928N 실측 트리 좌표계(지오메트리를 못 읽었을 때의 기본 뷰포트). */
    const val DEFAULT_VIEWPORT_W = 1440
    const val DEFAULT_VIEWPORT_H = 3120

    /** 화면 안정화 재관찰 상한 — 연속 2회 동일이 아니면 `bounds_unstable`(프로토타입 `observe_stable_geometry(max_reads=4)`). */
    const val MAX_STABLE_READS = 4

    // ── tap_node prefer ──────────────────────────────────────────────
    const val PREFER_ACTIONABLE = "actionable"
    const val PREFER_EDITABLE = "editable"
    const val PREFER_EXACT_ONLY = "exact_only"
    val PREFERENCES: Set<String> = setOf(PREFER_ACTIONABLE, PREFER_EDITABLE, PREFER_EXACT_ONLY)

    // ── type_text field_role (호스트 min/max 와 프로토콜 min_price/max_price 명칭 통일) ──
    const val ROLE_SEARCH_QUERY = "search_query"
    const val ROLE_MIN_PRICE = "min_price"
    const val ROLE_MAX_PRICE = "max_price"
    val FIELD_ROLES: List<String> = listOf(ROLE_SEARCH_QUERY, ROLE_MIN_PRICE, ROLE_MAX_PRICE)

    // ── 의미 오류 코드 (V024Contract.SEMANTIC_ERRORS 등록분) ──────────
    const val STALE_SNAPSHOT = "stale_snapshot"
    const val TARGET_CHANGED = "target_changed"
    const val NODE_NOT_FOUND = "node_not_found"
    const val AMBIGUOUS_TARGET = "ambiguous_target"
    const val TARGET_NOT_ACTIONABLE = "target_not_actionable"
    const val NO_FOCUSED_EDITABLE = "no_focused_editable"
    const val EDITABLE_AMBIGUOUS = "editable_ambiguous"
    const val FOCUS_MISMATCH = "focus_mismatch"
    const val BOUNDS_UNSTABLE = "bounds_unstable"
    const val TARGET_OBSCURED = "target_obscured"
    const val FIELD_NOT_EDITABLE = "field_not_editable"
    const val SENSITIVE_FIELD = "sensitive_field"
    const val TYPED_MISMATCH = "typed_mismatch"
    const val OTHER_FIELD_CHANGED = "other_field_changed"
    const val SUBMIT_NOT_ALLOWED = "submit_not_allowed"
    const val COMPOSITE_FIELD_BLOCKED = "composite_field_blocked"
    const val SHEET_CONTEXT_UNVERIFIED = "sheet_context_unverified"
    const val IME_ACTION_UNSUPPORTED = "ime_action_unsupported"
    const val SUBMIT_UNVERIFIED = "submit_unverified"
    const val SEARCH_FIELD_NOT_FOUND = "search_field_not_found"

    // ── X14 · X16 마커 (CONTRACTS §3.9 · 프로토타입 정본과 같은 값) ─────
    val COMPOSITE_FIELD_MARKERS: List<String> =
        listOf("메시지 입력", "메시지를 입력", "메시지 보내기", "채팅 입력", "답장", "보내기", "전송")
    val FORBIDDEN_SHEET_MARKERS: List<String> =
        listOf("쿠폰", "포인트", "할인", "주문", "결제", "적립", "배송비", "캐시")
    val SEARCH_FIELD_ID_MARKERS: List<String> = listOf("search")
    const val PRICE_FILTER_LABEL = "가격"
    const val APPLY_LABEL = "적용하기"
    const val SEARCH_FIELD_ID = "search-focusable-input"
    const val SEARCH_TOP_LIMIT_PX = 400

    // ── IME 제출 액션 우선순위 — EditorInfo.IME_ACTION_SEARCH(3) → DONE(6) → GO(2) ──
    const val IME_ACTION_GO = 2
    const val IME_ACTION_SEARCH = 3
    const val IME_ACTION_DONE = 6
    val IME_SUBMIT_ACTION_PRIORITY: List<Int> = listOf(IME_ACTION_SEARCH, IME_ACTION_DONE, IME_ACTION_GO)

    // ────────────────────────────────────────────────────────────────
    // 1. 기하 · 후보 유효성
    // ────────────────────────────────────────────────────────────────

    data class IBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val area: Int get() = maxOf(0, width) * maxOf(0, height)
        fun center(): Pair<Int, Int> = ((left + right) / 2) to ((top + bottom) / 2)
        fun toList(): List<Int> = listOf(left, top, right, bottom)
    }

    fun iBounds(n: NodeSnapshot): IBounds =
        IBounds(n.bounds.left.toInt(), n.bounds.top.toInt(), n.bounds.right.toInt(), n.bounds.bottom.toInt())

    fun intersectsViewport(b: IBounds, viewportW: Int, viewportH: Int): Boolean {
        if (b.width <= 0 || b.height <= 0) return false
        val ix1 = maxOf(b.left, 0)
        val iy1 = maxOf(b.top, 0)
        val ix2 = minOf(b.right, viewportW)
        val iy2 = minOf(b.bottom, viewportH)
        return ix2 - ix1 > 0 && iy2 - iy1 > 0
    }

    private fun boundsIntersect(a: IBounds, b: IBounds, pad: Int = 0): Boolean =
        !(a.right + pad <= b.left || b.right + pad <= a.left || a.bottom + pad <= b.top || b.bottom + pad <= a.top)

    private fun contains(outer: IBounds, inner: IBounds, pad: Int = 0): Boolean =
        inner.left >= outer.left - pad && inner.top >= outer.top - pad &&
            inner.right <= outer.right + pad && inner.bottom <= outer.bottom + pad

    private fun isButtonClass(cls: String): Boolean = cls.endsWith("Button") || cls.endsWith("ImageButton")

    /** 유효 후보 — 너비>0 · 높이>0 · OFFSCREEN/PASSWORD 제외 · 뷰포트 교차. */
    fun candidateValid(n: NodeSnapshot, viewportW: Int = DEFAULT_VIEWPORT_W, viewportH: Int = DEFAULT_VIEWPORT_H): Boolean {
        val b = iBounds(n)
        if (b.width <= 0 || b.height <= 0) return false
        if (n.offscreen || n.isPassword) return false
        return intersectsViewport(b, viewportW, viewportH)
    }

    /** 비클릭 라벨(예: '가격' TextView)에 붙은 클릭 가능한 컨트롤(체크박스·스위치·버튼) — §3-5-5 라벨 예외. */
    fun findLinkedControl(
        tree: TreeSnapshot,
        labelIndex: Int,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): Pair<Int, NodeSnapshot>? {
        val label = tree.nodes.getOrNull(labelIndex) ?: return null
        val lb = iBounds(label)
        var bestScore = Int.MIN_VALUE
        var best: Pair<Int, NodeSnapshot>? = null
        tree.nodes.forEachIndexed { i, n ->
            if (i == labelIndex || !n.clickable || n.isEditable || n.isPassword || n.offscreen) return@forEachIndexed
            val nb = iBounds(n)
            if (nb.width <= 0 || nb.height <= 0 || !intersectsViewport(nb, viewportW, viewportH)) return@forEachIndexed
            if (!boundsIntersect(lb, nb, pad = 2)) return@forEachIndexed
            // 라벨보다 훨씬 큰 컨테이너는 제외
            if (nb.width > lb.width + 24 || nb.height > lb.height + 24) return@forEachIndexed
            var score = 0
            if (contains(lb, nb, pad = 2)) score += 50
            if (n.className.endsWith("CheckBox") || n.className.endsWith("Switch") || n.className.endsWith("CompoundButton")) score += 30
            if (nb.area <= lb.area) score += 10
            if (best == null || score > bestScore) {
                bestScore = score
                best = i to n
            }
        }
        return best
    }

    /** 설계 §3-5-3 점수식. */
    fun scoreCandidate(n: NodeSnapshot, exact: Boolean, matchedDesc: Boolean, prefer: String, rootPackage: String?): Int {
        var s = if (exact) 100 else 0
        if (n.clickable) s += 60
        if (isButtonClass(n.className)) s += 40
        if (matchedDesc && n.clickable && !n.isEditable) s += 30
        if (rootPackage != null && n.packageName == rootPackage) s += 20
        if (prefer == PREFER_ACTIONABLE && n.isEditable) s -= 200
        return s
    }

    // ────────────────────────────────────────────────────────────────
    // 2. tap_node — actionable 우선 후보 해석 (§3.4 · §3.5)
    // ────────────────────────────────────────────────────────────────

    data class ResolveResult(
        val ok: Boolean,
        val index: Int = -1,
        val labelIndex: Int? = null,
        val labelText: String? = null,
        val matchedBy: String = "",
        val score: Int = 0,
        val tapX: Int = 0,
        val tapY: Int = 0,
        val reason: String = "",
        val candidates: Int = 0,
    )

    private data class LinkedCandidate(
        val ctlIndex: Int,
        val ctl: NodeSnapshot,
        val labelIndex: Int,
        val label: NodeSnapshot,
        val matchedBy: String,
        val score: Int,
    )

    private data class ScoredCandidate(val index: Int, val node: NodeSnapshot, val score: Int, val matchedBy: String)

    /**
     * `tap_node` 후보 해석(설계 §3-5-2~3 · 프로토타입 `resolve_tap_node` 포팅).
     *  · `prefer=actionable` — 실행 가능(clickable Button·결과행·칩) 우선, editable 기본 제외.
     *  · `prefer=editable` — 입력 칸 선택 의도(기본 editable 제외를 **대체**).
     *  · `prefer=exact_only` — 정확 일치 후보만.
     *  · `exact=true` — 부분 매칭 금지. 정확 후보가 없으면 `node_not_found`.
     *  · `index` — 명시 대상 번호(최신 관찰의 색인만 · 일회성).
     *  · `expected_rev != currentRev` → `stale_snapshot`.
     *  · v0.2.5 — `role`(editable 이면 editable 후보만 · V025NodePolicy) · `candidateFilter`(role·resourceId·contentDesc 필터).
     */
    fun resolveTapNode(
        tree: TreeSnapshot,
        index: Int? = null,
        text: String? = null,
        desc: String? = null,
        exact: Boolean = false,
        prefer: String = PREFER_ACTIONABLE,
        exclude: List<String>? = null,
        expectedRev: Long? = null,
        currentRev: Long = 0L,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
        role: String? = null,
        candidateFilter: ((NodeSnapshot) -> Boolean)? = null,
    ): ResolveResult {
        // v0.2.5 — role=editable 이면 기본 prefer(actionable)가 editable 을 빼지 않도록 editable 선호로 바꾼다.
        val effPrefer = if (V025NodePolicy.normalizeRole(role) == V025NodePolicy.ROLE_EDITABLE && prefer != PREFER_EXACT_ONLY) PREFER_EDITABLE else prefer
        if (expectedRev != null && expectedRev != currentRev) return ResolveResult(false, reason = STALE_SNAPSHOT)
        if (index != null) {
            if (index < 0 || index >= tree.nodes.size) return ResolveResult(false, reason = TARGET_CHANGED)
            val n = tree.nodes[index]
            if (!candidateValid(n, viewportW, viewportH)) return ResolveResult(false, reason = TARGET_CHANGED)
            // v0.2.5 — 명시 색인도 후보 필터(role·resourceId·contentDesc)를 통과해야 한다.
            if (candidateFilter != null && !candidateFilter(n)) return ResolveResult(false, reason = TARGET_CHANGED)
            // 명시 제외 조건 — 인덱스 경로는 exclude 를 **명시한 경우에만** 적용한다(프로토타입과 같은 규칙).
            if (exclude != null && "editable" in exclude && n.isEditable) return ResolveResult(false, reason = TARGET_CHANGED)
            val point = iBounds(n).center()
            return ResolveResult(
                ok = true,
                index = index,
                matchedBy = "index",
                score = scoreCandidate(n, exact = true, matchedDesc = false, prefer = effPrefer, rootPackage = tree.rootPackage),
                tapX = point.first,
                tapY = point.second,
                candidates = 1,
            )
        }
        val q = (text ?: desc).orEmpty().trim()
        if (q.isEmpty()) return ResolveResult(false, reason = NODE_NOT_FOUND)
        val excl: Set<String> = exclude?.toSet()
            ?: if (effPrefer == PREFER_ACTIONABLE || effPrefer == PREFER_EXACT_ONLY) setOf("editable") else emptySet()
        val valid = tree.nodes.withIndex().filter { (_, n) ->
            candidateValid(n, viewportW, viewportH) && !("editable" in excl && n.isEditable)
        }
        val exactCandidates = valid.filter { (_, n) -> n.text == q || n.contentDescription == q }
        val partialCandidates = valid.filter { (_, n) -> n.text.contains(q) || n.contentDescription.contains(q) }
        val forbidPartial = exact || effPrefer == PREFER_EXACT_ONLY
        val pool: List<IndexedValue<NodeSnapshot>>
        val isExact: Boolean
        if (exactCandidates.isNotEmpty()) {
            pool = exactCandidates
            isExact = true
        } else if (forbidPartial) {
            return ResolveResult(false, reason = NODE_NOT_FOUND)
        } else {
            pool = partialCandidates
            isExact = false
        }
        val filtered0 = if (effPrefer == PREFER_EDITABLE) pool.filter { (_, n) -> n.isEditable } else pool
        // v0.2.5 — role · resourceId · contentDesc 필터(필터가 없으면 V024 동작 그대로).
        val filtered = if (candidateFilter == null) filtered0 else filtered0.filter { (_, n) -> candidateFilter(n) }
        // 가격 TextView 라벨 예외 — 정확 일치 후보가 모두 비틀릭이면 연결된 클릭 컨트롤을 대상으로.
        //  v0.2.5 필터가 있으면 라벨이 필터를 통과하지 못해도 연결 컨트롤이 필터를 만족하면 고른다.
        val labelPool = if (filtered.isNotEmpty()) filtered else if (candidateFilter != null && effPrefer == PREFER_ACTIONABLE) filtered0 else emptyList()
        if (labelPool.isEmpty()) return ResolveResult(false, reason = NODE_NOT_FOUND)
        if (effPrefer == PREFER_ACTIONABLE && labelPool.all { (_, n) -> !n.clickable }) {
            val linked = ArrayList<LinkedCandidate>()
            for ((li, lab) in labelPool) {
                val ctl = findLinkedControl(tree, li, viewportW, viewportH) ?: continue
                if (candidateFilter != null && !candidateFilter(ctl.second)) continue
                val matchedDesc = isExact && lab.contentDescription == q
                val score = scoreCandidate(ctl.second, isExact, matchedDesc, effPrefer, tree.rootPackage) + 30 // 라벨 문맥
                linked.add(
                    LinkedCandidate(
                        ctlIndex = ctl.first,
                        ctl = ctl.second,
                        labelIndex = li,
                        label = lab,
                        matchedBy = if (isExact) "label_text_exact" else "label_text_partial",
                        score = score,
                    ),
                )
            }
            if (linked.isNotEmpty()) {
                linked.sortByDescending { it.score }
                if (linked.size > 1 && linked[0].score == linked[1].score && linked[0].ctlIndex != linked[1].ctlIndex) {
                    return ResolveResult(false, reason = AMBIGUOUS_TARGET, candidates = linked.size)
                }
                val top = linked[0]
                val cb = iBounds(top.ctl)
                val tiny = cb.width < 48 || cb.height < 48
                val point = if (tiny) iBounds(top.label).center() else cb.center()
                return ResolveResult(
                    ok = true,
                    index = top.ctlIndex,
                    labelIndex = top.labelIndex,
                    labelText = top.label.text.trim(),
                    matchedBy = top.matchedBy,
                    score = top.score,
                    tapX = point.first,
                    tapY = point.second,
                    candidates = linked.size,
                )
            }
            // v0.2.5 — 필터로 후보가 비었으면(node_not_found) · 필터 없이 실행 불가 라벨이면 target_not_actionable.
            if (filtered.isEmpty()) return ResolveResult(false, reason = NODE_NOT_FOUND, candidates = labelPool.size)
            // prefer=actionable 인데 클릭 가능한 대상·연결 컨트롤이 없으면 선택하지 않는다(실행 불가 라벨).
            return ResolveResult(false, reason = TARGET_NOT_ACTIONABLE, candidates = labelPool.size)
        }
        if (filtered.isEmpty()) return ResolveResult(false, reason = NODE_NOT_FOUND, candidates = filtered0.size)
        val scored = filtered.map { (i, n) ->
            val matchedDesc = n.contentDescription == q && n.text != q
            val mb = if (matchedDesc) {
                if (isExact) "content_description_exact" else "content_description_partial"
            } else {
                if (isExact) "text_exact" else "text_partial"
            }
            ScoredCandidate(i, n, scoreCandidate(n, isExact, matchedDesc, effPrefer, tree.rootPackage), mb)
        }.sortedByDescending { it.score }
        if (scored.size > 1 && scored[0].score == scored[1].score && scored[0].index != scored[1].index) {
            return ResolveResult(false, reason = AMBIGUOUS_TARGET, candidates = scored.size)
        }
        val top = scored[0]
        val point = iBounds(top.node).center()
        return ResolveResult(
            ok = true,
            index = top.index,
            matchedBy = top.matchedBy,
            score = top.score,
            tapX = point.first,
            tapY = point.second,
            candidates = scored.size,
        )
    }

    // ────────────────────────────────────────────────────────────────
    // 3. 입력 대상 — 가격 시트 두 칸 · 포커스 유일성 (§3.4)
    // ────────────────────────────────────────────────────────────────

    /** 가격 바텀시트 판별 — AlertDialog + 제목 '가격' + 클릭 '적용하기'. */
    fun isPriceSheet(
        tree: TreeSnapshot,
        @Suppress("UNUSED_PARAMETER") viewportW: Int = DEFAULT_VIEWPORT_W,
        @Suppress("UNUSED_PARAMETER") viewportH: Int = DEFAULT_VIEWPORT_H,
    ): Boolean {
        val hasDialog = tree.nodes.any { it.className.endsWith("AlertDialog") }
        val hasTitle = tree.nodes.any { it.text.trim() == PRICE_FILTER_LABEL }
        val hasApply = tree.nodes.any { it.text.trim() == APPLY_LABEL && it.clickable }
        return hasDialog && hasTitle && hasApply
    }

    /** 입력 포커스 후보 = editable AND focused AND visible AND NOT password (§3-4-2). */
    fun focusedEditables(
        tree: TreeSnapshot,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): List<Pair<Int, NodeSnapshot>> = tree.nodes.withIndex().filter { (_, n) ->
        if (!n.isEditable || !n.isFocused || n.isPassword || n.offscreen) return@filter false
        val b = iBounds(n)
        b.width > 0 && b.height > 0 && intersectsViewport(b, viewportW, viewportH)
    }.map { it.index to it.value }

    /** 가격 시트 입력 칸 — 읽기 순서: 위→아래, 같으면 왼쪽→오른쪽(키보드 상승 뒤 세로 재배치도 처리). */
    fun priceSheetFields(
        tree: TreeSnapshot,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): List<Pair<Int, NodeSnapshot>> = tree.nodes.withIndex().filter { (_, n) ->
        if (!n.isEditable || n.isPassword || n.offscreen) return@filter false
        val b = iBounds(n)
        b.width > 0 && b.height > 0 && intersectsViewport(b, viewportW, viewportH)
    }.sortedWith(compareBy({ iBounds(it.value).top }, { iBounds(it.value).left }))
        .map { it.index to it.value }

    fun resolveFieldRole(
        tree: TreeSnapshot,
        role: String,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): Int? {
        if (!isPriceSheet(tree, viewportW, viewportH)) return null
        val fields = priceSheetFields(tree, viewportW, viewportH)
        if (fields.size != 2) return null
        return when (role) {
            ROLE_MIN_PRICE -> fields[0].first
            ROLE_MAX_PRICE -> fields[1].first
            else -> null
        }
    }

    fun nodeRole(
        tree: TreeSnapshot,
        index: Int,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): String? {
        if (!isPriceSheet(tree, viewportW, viewportH)) return null
        val fields = priceSheetFields(tree, viewportW, viewportH)
        if (fields.size != 2) return null
        return when (index) {
            fields[0].first -> ROLE_MIN_PRICE
            fields[1].first -> ROLE_MAX_PRICE
            else -> null
        }
    }

    /** 검색 입력 칸 — `search-focusable-input` 우선, 없으면 화면 상단(y<400) EditText. */
    fun findSearchFieldIndex(tree: TreeSnapshot): Int? {
        val nodes = tree.nodes
        for ((i, n) in nodes.withIndex()) {
            if (!n.isEditable || n.isPassword) continue
            if (n.viewId == SEARCH_FIELD_ID) return i
        }
        for ((i, n) in nodes.withIndex()) {
            if (n.isEditable && !n.isPassword && n.className.endsWith("EditText") && iBounds(n).top < SEARCH_TOP_LIMIT_PX) return i
        }
        return null
    }

    /** 노드 색인 → 역할(search_query · min_price · max_price). 모르는 칸이면 null. */
    fun roleOfNode(
        tree: TreeSnapshot,
        index: Int,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): String? {
        nodeRole(tree, index, viewportW, viewportH)?.let { return it }
        if (findSearchFieldIndex(tree) == index) return ROLE_SEARCH_QUERY
        return null
    }

    data class FieldValues(val minPrice: String, val maxPrice: String) {
        fun get(role: String): String? = when (role) {
            ROLE_MIN_PRICE -> minPrice
            ROLE_MAX_PRICE -> maxPrice
            else -> null
        }
    }

    fun fieldValues(
        tree: TreeSnapshot,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): FieldValues? {
        if (!isPriceSheet(tree, viewportW, viewportH)) return null
        val fields = priceSheetFields(tree, viewportW, viewportH)
        if (fields.size != 2) return null
        return FieldValues(fields[0].second.text.trim(), fields[1].second.text.trim())
    }

    /**
     * 안전한 입력 대상 검사 — 비밀번호 `sensitive_field` · 읽기 전용 `field_not_editable` · 화면 밖 `target_obscured`.
     * 통과면 null.
     */
    fun requireSafeEditable(
        node: NodeSnapshot?,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): String? {
        if (node == null) return TARGET_CHANGED
        if (node.isPassword) return SENSITIVE_FIELD
        if (!node.isEditable) return FIELD_NOT_EDITABLE
        val b = iBounds(node)
        if (node.offscreen || b.width <= 0 || b.height <= 0 || !intersectsViewport(b, viewportW, viewportH)) return TARGET_OBSCURED
        return null
    }

    // ────────────────────────────────────────────────────────────────
    // 4. X14 복합 편집기 · X16 가격 시트 문맥 · IME 제출 우선순위 (§3.9)
    // ────────────────────────────────────────────────────────────────

    private fun hasMarker(tree: TreeSnapshot, markers: List<String>): Boolean =
        tree.nodes.any { n ->
            val blob = "${n.text} ${n.contentDescription} ${n.viewId}"
            markers.any { blob.contains(it) }
        }

    /**
     * X14 — 같은 편집 컴포넌트가 검색·발송(작성) 모드를 겸하면 입력·Enter 모두 차단.
     * 허용 조건: 발송·작성 표지가 없고 **AND** 검색 전용 역할 증거(viewId 에 `search` 또는 설명·id 에 `검색`)가 있을 것.
     * IME 액션 지원은 검색 전용 역할의 증거가 아니다. 통과면 null.
     */
    fun searchFieldRoleVerdict(tree: TreeSnapshot, field: NodeSnapshot?): String? {
        if (field == null) return NO_FOCUSED_EDITABLE
        if (field.isPassword) return SENSITIVE_FIELD
        if (!field.isEditable) return FIELD_NOT_EDITABLE
        // 발송·작성 모드 표지(버튼 '전송'/'보내기', '메시지 입력' 등)가 하나라도 있으면 복합 필드로 본다.
        if (hasMarker(tree, COMPOSITE_FIELD_MARKERS)) return COMPOSITE_FIELD_BLOCKED
        val idLower = field.viewId.lowercase()
        val searchEvidence = SEARCH_FIELD_ID_MARKERS.any { idLower.contains(it) } ||
            field.contentDescription.contains("검색") || field.viewId.contains("검색")
        if (!searchEvidence) return COMPOSITE_FIELD_BLOCKED // 검색 전용 역할을 증명할 수 없는 편집기는 쓰지 않는다.
        return null
    }

    /**
     * X16 — 쿠팡 주문 할인·쿠폰 폼이 '가격 + EditText 2개 + 적용하기' 양성 패턴을 흉내 내도 차단.
     *  · 직전 검색 탭 → '가격' 필터 진입 증거(`enteredFromPriceFilter`)가 있어야 하고
     *  · 쿠폰·포인트·할인·주문·결제·적립·배송비·캐시 표지가 하나라도 있으면 입력 전 차단.
     * 통과면 null.
     */
    fun verifyPriceSheetContext(
        tree: TreeSnapshot,
        enteredFromPriceFilter: Boolean,
        viewportW: Int = DEFAULT_VIEWPORT_W,
        viewportH: Int = DEFAULT_VIEWPORT_H,
    ): String? {
        if (!enteredFromPriceFilter) return SHEET_CONTEXT_UNVERIFIED
        if (!isPriceSheet(tree, viewportW, viewportH)) return SHEET_CONTEXT_UNVERIFIED
        if (hasMarker(tree, FORBIDDEN_SHEET_MARKERS)) return SHEET_CONTEXT_UNVERIFIED
        return null
    }

    /** IME 제출 액션 우선순위 — 검색(SEARCH) → 완료(DONE) → 이동(GO). 없으면 null → `ime_action_unsupported`. */
    fun chooseImeSubmitAction(available: Collection<Int>): Int? =
        IME_SUBMIT_ACTION_PRIORITY.firstOrNull { it in available }

    /** 의미 오류 코드 → RPC 숫자 코드(기존 관례: 선택·파라미터 오류 INVALID_PARAMS · 민감 필드 BLOCKED_SECURITY · 그 밖 가드 NOT_ALLOWED). */
    fun errorCode(code: String): Int = when (code) {
        "invalid_params", "missing_text", "bad_key",
        STALE_SNAPSHOT, TARGET_CHANGED, NODE_NOT_FOUND, AMBIGUOUS_TARGET, TARGET_NOT_ACTIONABLE,
        SEARCH_FIELD_NOT_FOUND,
        -> Protocol.Errors.INVALID_PARAMS
        SENSITIVE_FIELD -> Protocol.Errors.BLOCKED_SECURITY
        else -> Protocol.Errors.NOT_ALLOWED
    }

    // ────────────────────────────────────────────────────────────────
    // 5. 요청 파라미터 판별 (확장 요청 vs 구형 v0.2.3 요청)
    // ────────────────────────────────────────────────────────────────

    /** 확장 `tap_node` 요청인가 — prefer·exact·exclude·fresh·expected_rev·desc 또는 v0.2.5 의 role·resourceId·contentDesc 중 하나라도 있으면 새 정책. */
    fun isExtendedTapRequest(params: JsonObject?): Boolean {
        if (params == null) return false
        return listOf("prefer", "exact", "exclude", "fresh", "expected_rev", "desc", "role", "resourceId", "resource_id", "contentDesc", "content_desc").any { params.containsKey(it) }
    }

    /** 확장 `type_text` 요청인가 — index·clear·submit·field_role·fresh·expected_rev 또는 v0.2.5 의 resourceId·contentDesc 중 하나라도 있으면 대상 지정 경로. */
    fun isTargetedTypeRequest(params: JsonObject?): Boolean {
        if (params == null) return false
        return listOf("index", "clear", "submit", "field_role", "fresh", "expected_rev", "resourceId", "resource_id", "contentDesc", "content_desc").any { params.containsKey(it) }
    }

    /** `exclude` 배열 파싱 — 없으면 null(기본값은 prefer 에 따라 정해진다). */
    fun parseExclude(params: JsonObject?): List<String>? {
        val el = params?.get("exclude") as? JsonArray ?: return null
        return el.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    }
}

/**
 * v0.2.4 PR-3 — **X16 가격 필터 진입 증거** 추적(세션 한정 · 순수 상태).
 *
 * `탭_node` 로 결과 화면의 '가격' 필터 라벨(연결 체크박스)을 누른 뒤 다음 관찰이 가격 시트면
 * `priceFilterEntryVerified=true` — 가격 칸 `type_text`(`field_role=min_price|max_price`)는 이 증거가 있어야만 통과한다.
 * 가격 시트가 아닌 화면을 관찰하면 증거를 해제한다(쿠폰·할인 폼은 이 증거가 없어 `sheet_context_unverified`).
 */
class V024TargetState {
    var priceFilterEntryArmed: Boolean = false
        private set
    var priceFilterEntryVerified: Boolean = false
        private set

    fun onSessionStart() {
        priceFilterEntryArmed = false
        priceFilterEntryVerified = false
    }

    fun onSessionEnd() = onSessionStart()

    /** '가격' 필터 라벨 탭 성공 — 다음 관찰이 가격 시트면 진입 증거로 승격한다. */
    fun noteTapOnPriceFilterLabel() {
        priceFilterEntryArmed = true
    }

    /** 관찰 1회 반영 — 가격 시트면 진입 증거 유지/승격, 다른 화면이면 진입 증거 해제. */
    fun observe(
        tree: TreeSnapshot,
        viewportW: Int = V024TargetPolicy.DEFAULT_VIEWPORT_W,
        viewportH: Int = V024TargetPolicy.DEFAULT_VIEWPORT_H,
    ) {
        if (V024TargetPolicy.isPriceSheet(tree, viewportW, viewportH)) {
            if (priceFilterEntryArmed) priceFilterEntryVerified = true
            priceFilterEntryArmed = false
        } else {
            priceFilterEntryArmed = false
            priceFilterEntryVerified = false
        }
    }
}
