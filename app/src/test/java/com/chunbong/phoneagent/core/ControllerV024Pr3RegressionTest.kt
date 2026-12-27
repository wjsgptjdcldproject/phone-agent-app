package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.NodeTarget
import com.chunbong.phoneagent.engine.PostVerifyPolicy
import com.chunbong.phoneagent.engine.TreeSnapshot
import com.chunbong.phoneagent.security.SafeNavigationPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.4 **PR-3 — 대상·입력** 회귀 테스트 (기존 561 과 분리 집계 · `ControllerV024Pr3RegressionTest`).
 *
 * 범위(plan PR-3 · CONTRACTS.md §3.4·§3.5·§3.6·§3.9):
 *  · `tap_node prefer=actionable` — 실측 B-3("노트북")에서 EditText(i=1) 대신 Button(i=5) 선택 재현 · exact · exclude ·
 *    expected_rev(stale_snapshot) · 가격 TextView 라벨 예외(연결 CheckBox · 라벨 중심 터치)
 *  · `type_text` 대상 지정 — field_role(min_price/max_price/search_query) · 키보드 상승 재배치 재해석 · 포커스 유일성 ·
 *    안전한 편집 대상 · 값·다른 칸 보존 후검증 응답
 *  · `key enter` — IME 제출 액션 우선순위(SEARCH→DONE→GO) · 검색 전용
 *  · X14 `composite_field_blocked` · X16 `sheet_context_unverified`(진입 증거 추적)
 *  · BOOTSTRAP 전이(X25 전반) — 승인 open_app 1회 · bootstrap_violation · 3회 재관찰 foreground_unknown · ACTIVE 전이
 *  · capabilities — 나머지 필수 5키 활성(선택 2키 false 유지) · 컨트롤러/서비스/엔진/브리지 배선 소스 대조
 */
class ControllerV024Pr3RegressionTest {

    private fun src(rel: String) = File("src/main/java/com/chunbong/phoneagent/$rel").readText()
    private fun controllerSrc() = src("service/AgentController.kt")
    private fun serviceSrc() = src("service/AgentAccessibilityService.kt")
    private fun engineSrc(rel: String) = src("engine/$rel")
    private fun coreSrc(rel: String) = src("core/$rel")
    private fun islandSrc(rel: String) = src("overlay/island/$rel")
    private fun bridgeSrc() = File("../bridge/phone_agent_bridge.py").readText()
    private fun doc(rel: String) = File("../docs/$rel").readText()

    // ── 픽스처 로더 (실측 B-1~B-5 원문 — `app/src/test/resources/v024/`) ──────

    private fun nodeFromJson(o: JsonObject): NodeSnapshot {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val f = (o["f"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull() ?: 0
        val b = o["bounds"]!!.jsonArray.map { it.jsonPrimitive.content.toInt() }
        return NodeSnapshot(
            packageName = s("pkg"),
            text = s("t"),
            contentDescription = s("d"),
            hint = "",
            isPassword = (f and 128) != 0,
            isEditable = (f and 2) != 0,
            clickable = (f and 1) != 0,
            bounds = RectX(b[0].toFloat(), b[1].toFloat(), b[2].toFloat(), b[3].toFloat()),
            className = s("cls"),
            depth = 1,
            viewId = s("id"),
            isChecked = (f and 4) != 0,
            isSelected = (f and 8) != 0,
            isFocused = (f and 16) != 0,
            isScrollable = (f and 32) != 0,
            isLongClickable = (f and 64) != 0,
            offscreen = (f and 256) != 0,
        )
    }

    private fun loadFixture(name: String): TreeSnapshot {
        val root = Json.parseToJsonElement(File("src/test/resources/v024/$name").readText()).jsonObject
        val result = (root["result"] as? JsonObject) ?: root
        val nodesEl = result["nodes"] ?: result["nodes_head"]!!
        val arr: JsonArray = if (nodesEl is JsonPrimitive) {
            Json.parseToJsonElement(nodesEl.content).jsonArray
        } else {
            nodesEl.jsonArray
        }
        val pkg = (result["package"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        return TreeSnapshot(
            nodes = arr.map { nodeFromJson(it.jsonObject) },
            packageChain = listOf(pkg),
            truncated = false,
            rootPackage = pkg,
        )
    }

    private fun node(
        cls: String = "android.widget.TextView",
        bounds: List<Int>,
        text: String = "",
        desc: String = "",
        id: String = "",
        f: Int = 0,
        pkg: String = "com.towneers.www",
    ): NodeSnapshot = NodeSnapshot(
        packageName = pkg,
        text = text,
        contentDescription = desc,
        hint = "",
        isPassword = (f and 128) != 0,
        isEditable = (f and 2) != 0,
        clickable = (f and 1) != 0,
        bounds = RectX(bounds[0].toFloat(), bounds[1].toFloat(), bounds[2].toFloat(), bounds[3].toFloat()),
        className = cls,
        depth = 1,
        viewId = id,
        isChecked = (f and 4) != 0,
        isSelected = (f and 8) != 0,
        isFocused = (f and 16) != 0,
        isScrollable = (f and 32) != 0,
        isLongClickable = (f and 64) != 0,
        offscreen = (f and 256) != 0,
    )

    private fun tree(vararg nodes: NodeSnapshot, rootPkg: String = "com.towneers.www") =
        TreeSnapshot(nodes.toList(), listOf(rootPkg), truncated = false, rootPackage = rootPkg)

    private fun b3(): TreeSnapshot = loadFixture("dg_tree_after_type.json")
    private fun b1(): TreeSnapshot = loadFixture("dg_tree_price.json")
    private fun b2(): TreeSnapshot = loadFixture("dg_tree_search.json")
    private fun b4(): TreeSnapshot = loadFixture("dg_tree_used.json")
    private fun b5(): TreeSnapshot = loadFixture("dg_tree_filtered.json")

    // ── 1. tap_node — actionable 우선 (실측 B-3 "노트북" i=5 재현) ─────────────

    @Test
    fun tapNodePrefersAutocompleteButtonOverEditTextOnMeasuredB3() {
        val t = b3()
        // 재현: v0.2.3 NodeTarget.resolve 는 텍스트 정확 일치 첫 노드 = i=1 EditText(검색창)를 골랐다(오늘 당근 실측 결함).
        val legacy = NodeTarget.resolve(t, index = null, text = "노트북")
        assertNotNull(legacy)
        assertEquals("android.widget.EditText", legacy!!.className)
        assertEquals("노트북", legacy.text)

        // v0.2.4 PR-3 — prefer=actionable(기본) exact=true → i=5 Button(d="노트북") · EditText 는 기본 제외.
        val res = V024TargetPolicy.resolveTapNode(t, text = "노트북", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertTrue(res.ok)
        assertEquals(5, res.index)
        assertEquals("android.widget.Button", t.nodes[res.index].className)
        assertEquals("노트북", t.nodes[res.index].contentDescription)
        assertEquals(listOf(60, 322, 1263, 495), V024TargetPolicy.iBounds(t.nodes[res.index]).toList())
        assertEquals("content_description_exact", res.matchedBy)
        assertEquals(661, res.tapX)
        assertEquals(408, res.tapY)
        assertEquals(250, res.score) // exact 100 + clickable 60 + Button 40 + 의도된 설명 버튼 30 + 같은 패키지 20
        assertEquals(1, res.candidates)

        // prefer 를 생략해도 기본값은 actionable 이다.
        val resDefault = V024TargetPolicy.resolveTapNode(t, text = "노트북", exact = true)
        assertTrue(resDefault.ok)
        assertEquals(5, resDefault.index)
        assertEquals("content_description_exact", resDefault.matchedBy)
    }

    @Test
    fun tapNodeExactTrueForbidsPartialAndPartialTieIsAmbiguous() {
        val t = b3()
        // i=5 Button(d=노트북) 제거 — 정확 후보 없음
        val withoutExact = TreeSnapshot(
            t.nodes.filterIndexed { i, _ -> i != 5 }, t.packageChain, truncated = false, rootPackage = t.rootPackage,
        )
        val exactRes = V024TargetPolicy.resolveTapNode(withoutExact, text = "노트북", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertFalse(exactRes.ok)
        assertEquals("node_not_found", exactRes.reason)

        // exact=false 면 부분 일치 후보(삽입하기·게이밍노트북·검색창에 게이밍노트북 삽입하기·노트북가방 4개) — 동점 → 임의 선택 금지 ambiguous_target
        val partialRes = V024TargetPolicy.resolveTapNode(withoutExact, text = "노트북", exact = false, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertFalse(partialRes.ok)
        assertEquals("ambiguous_target", partialRes.reason)
        assertEquals(4, partialRes.candidates)

        // prefer=exact_only 도 부분 매칭 금지
        val exactOnly = V024TargetPolicy.resolveTapNode(withoutExact, text = "노트북", exact = false, prefer = V024TargetPolicy.PREFER_EXACT_ONLY)
        assertFalse(exactOnly.ok)
        assertEquals("node_not_found", exactOnly.reason)
    }

    @Test
    fun tapNodePreferEditableSelectsSearchField() {
        // prefer=editable 은 기본 editable 제외를 대체한다 — i=1 EditText(t=노트북)
        val res = V024TargetPolicy.resolveTapNode(b3(), text = "노트북", exact = true, prefer = V024TargetPolicy.PREFER_EDITABLE)
        assertTrue(res.ok)
        assertEquals(1, res.index)
        assertTrue(b3().nodes[res.index].isEditable)
        assertEquals("text_exact", res.matchedBy)
        // editable 후보가 없으면 node_not_found (B-4 '가격' 라벨은 editable 아님)
        val none = V024TargetPolicy.resolveTapNode(b4(), text = "가격", exact = true, prefer = V024TargetPolicy.PREFER_EDITABLE)
        assertFalse(none.ok)
        assertEquals("node_not_found", none.reason)
    }

    @Test
    fun tapNodeZeroWidthOffscreenCandidateRejected() {
        // 실측 B-5 i=29 bounds [1441,360,1441,502] 너비 0 → 후보 제외
        val t = b5()
        val n29 = t.nodes[29]
        assertEquals("스토리", n29.text)
        assertEquals(0, V024TargetPolicy.iBounds(n29).width)
        assertFalse(V024TargetPolicy.candidateValid(n29))
        val res = V024TargetPolicy.resolveTapNode(t, text = "스토리", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertFalse(res.ok)
        assertEquals("node_not_found", res.reason)
    }

    @Test
    fun tapNodeEqualScoreCandidatesAreAmbiguous() {
        val t = tree(
            node(cls = "android.widget.Button", bounds = listOf(0, 0, 100, 100), desc = "노트북", f = 1),
            node(cls = "android.widget.Button", bounds = listOf(200, 0, 300, 100), desc = "노트북", f = 1),
        )
        val res = V024TargetPolicy.resolveTapNode(t, text = "노트북", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertFalse(res.ok)
        assertEquals("ambiguous_target", res.reason)
        assertEquals(2, res.candidates)
    }

    @Test
    fun tapNodePriceTextviewLabelResolvesLinkedCheckbox() {
        // 실측 B-4 i=19 TextView '가격'(비클릭) → 연결된 작은 CheckBox i=20 · 터치점은 라벨 중심 (1153,656)
        val t = b4()
        val res = V024TargetPolicy.resolveTapNode(t, text = "가격", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertTrue(res.ok)
        assertEquals(20, res.index)
        assertEquals("android.widget.CheckBox", t.nodes[res.index].className)
        assertEquals(19, res.labelIndex)
        assertEquals("label_text_exact", res.matchedBy)
        assertEquals(1153, res.tapX)
        assertEquals(656, res.tapY)
        assertTrue("48×48px 미만 연결 컨트롤은 라벨 중심 터치", V024TargetPolicy.iBounds(t.nodes[res.index]).area < 48 * 48)
    }

    @Test
    fun tapNodeLabelWithoutClickableControlIsTargetNotActionable() {
        // B-4 에서 연결 컨트롤 후보(i=20,14,16,18,23) 제거 → 클릭 가능 대상 없음 → target_not_actionable
        val t = b4()
        val stripped = TreeSnapshot(
            t.nodes.filterIndexed { i, _ -> i !in setOf(20, 14, 16, 18, 23) },
            t.packageChain, truncated = false, rootPackage = t.rootPackage,
        )
        val res = V024TargetPolicy.resolveTapNode(stripped, text = "가격", exact = true, prefer = V024TargetPolicy.PREFER_ACTIONABLE)
        assertFalse(res.ok)
        assertEquals("target_not_actionable", res.reason)
    }

    @Test
    fun tapNodeStaleRevisionAndIndexExcludePolicy() {
        val t = b3()
        // expected_rev 불일치(67 vs 실측 rev 68) → stale_snapshot
        val stale = V024TargetPolicy.resolveTapNode(t, text = "노트북", exact = true, expectedRev = 67L, currentRev = 68L)
        assertFalse(stale.ok)
        assertEquals("stale_snapshot", stale.reason)
        // 일치하면 진행
        assertTrue(V024TargetPolicy.resolveTapNode(t, text = "노트북", exact = true, expectedRev = 68L, currentRev = 68L).ok)

        // index 경로 — 명시 exclude 에 editable 이 있을 때만 편집 노드 거절
        val editableExcluded = V024TargetPolicy.resolveTapNode(t, index = 1, exclude = listOf("editable"))
        assertFalse(editableExcluded.ok)
        assertEquals("target_changed", editableExcluded.reason)
        val editableAllowed = V024TargetPolicy.resolveTapNode(t, index = 1, prefer = V024TargetPolicy.PREFER_EDITABLE)
        assertTrue(editableAllowed.ok)
        assertEquals(1, editableAllowed.index)
        assertEquals("index", editableAllowed.matchedBy)
        assertEquals(661, editableAllowed.tapX) // [228,142,1095,315] 중심 (661, 228)
        assertEquals(228, editableAllowed.tapY)

        // 범위 밖 index · 빈 검색어
        assertEquals("target_changed", V024TargetPolicy.resolveTapNode(t, index = 99).reason)
        assertEquals("target_changed", V024TargetPolicy.resolveTapNode(t, index = -1).reason)
        assertEquals("node_not_found", V024TargetPolicy.resolveTapNode(t, text = "   ").reason)
        // B-5 i=29 (0크기) index 지정도 target_changed
        assertEquals("target_changed", V024TargetPolicy.resolveTapNode(b5(), index = 29).reason)

        // 오류 숫자 매핑 — stale_snapshot INVALID_PARAMS · 그 밖 가드 NOT_ALLOWED · 안전 필드 BLOCKED_SECURITY
        assertEquals(Protocol.Errors.INVALID_PARAMS, V024TargetPolicy.errorCode("stale_snapshot"))
        assertEquals(Protocol.Errors.INVALID_PARAMS, V024TargetPolicy.errorCode("node_not_found"))
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, V024TargetPolicy.errorCode("sensitive_field"))
        assertEquals(Protocol.Errors.NOT_ALLOWED, V024TargetPolicy.errorCode("composite_field_blocked"))
        assertEquals(Protocol.Errors.NOT_ALLOWED, V024TargetPolicy.errorCode("sheet_context_unverified"))
    }

    @Test
    fun extendedTapAndTypeRequestDetection() {
        // 구형(v0.2.3) 요청 — 확장 파라미터 없음 → 기존 정책 유지(하위 호환)
        assertFalse(V024TargetPolicy.isExtendedTapRequest(null))
        assertFalse(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("index" to JsonPrimitive(1), "text" to JsonPrimitive("노트북")))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("text" to JsonPrimitive("노트북"), "prefer" to JsonPrimitive("actionable")))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("exact" to JsonPrimitive(true)))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("fresh" to JsonPrimitive(true)))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("expected_rev" to JsonPrimitive(68)))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(JsonObject(mapOf("desc" to JsonPrimitive("검색")))))
        assertNull(V024TargetPolicy.parseExclude(JsonObject(mapOf("text" to JsonPrimitive("x")))))
        assertEquals(listOf("editable", "password"), V024TargetPolicy.parseExclude(JsonObject(mapOf("exclude" to JsonArray(listOf(JsonPrimitive("editable"), JsonPrimitive("password")))))))
        assertFalse(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("300000")))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("300000"), "index" to JsonPrimitive(3)))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("x"), "field_role" to JsonPrimitive("search_query")))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("x"), "clear" to JsonPrimitive(true)))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("x"), "submit" to JsonPrimitive(false)))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(JsonObject(mapOf("text" to JsonPrimitive("x"), "expected_rev" to JsonPrimitive(88)))))
    }

    // ── 2. 입력 대상 — 포커스 유일성 · 키보드 상승 재배치 · 안전 검사 ──────────

    @Test
    fun focusedEditablesExcludeDialogPasswordOffscreen() {
        // 실측 B-1: AlertDialog f=16(FOCUSED) 은 입력 포커스가 아니다(editable=false) → 후보 0
        assertTrue(V024TargetPolicy.focusedEditables(b1()).isEmpty())
        // 비밀번호 · OFFSCREEN · focused 아님 제외
        val t = tree(
            node(cls = "android.widget.EditText", bounds = listOf(0, 0, 100, 100), f = 1 or 2 or 16 or 128),
            node(cls = "android.widget.EditText", bounds = listOf(2000, 0, 2200, 100), f = 1 or 2 or 16 or 256),
            node(cls = "android.widget.EditText", bounds = listOf(200, 0, 300, 100), f = 1 or 2),
            node(cls = "android.widget.EditText", bounds = listOf(400, 0, 600, 100), f = 1 or 2 or 16),
        )
        val focused = V024TargetPolicy.focusedEditables(t)
        assertEquals(1, focused.size)
        assertEquals(3, focused[0].first)
    }

    @Test
    fun priceSheetResolvesRolesFromKeyboardShiftedLayout() {
        // 실측 B-1 — 기본 가로 배치: i=2 최소, i=3 최대
        val base = b1()
        assertTrue(V024TargetPolicy.isPriceSheet(base))
        assertEquals(2, V024TargetPolicy.resolveFieldRole(base, V024TargetPolicy.ROLE_MIN_PRICE))
        assertEquals(3, V024TargetPolicy.resolveFieldRole(base, V024TargetPolicy.ROLE_MAX_PRICE))
        assertEquals(V024TargetPolicy.ROLE_MIN_PRICE, V024TargetPolicy.nodeRole(base, 2))
        assertEquals(V024TargetPolicy.ROLE_MAX_PRICE, V024TargetPolicy.nodeRole(base, 3))
        assertNull(V024TargetPolicy.nodeRole(base, 4))
        assertEquals(V024TargetPolicy.FieldValues("", ""), V024TargetPolicy.fieldValues(base))

        // [합성 가정 · U08] 키보드 상승 뒤 세로 2행 재배치 + 색인 교체(i=2 최대 위 [75,2135,1400,2341], i=3 최소 아래 [75,1905,1368,2111])
        val shifted = tree(
            node(cls = "android.app.AlertDialog", bounds = listOf(0, 700, 1441, 2361), f = 16),
            node(bounds = listOf(0, 720, 1441, 820), text = "가격", id = "_r_d_-title"),
            node(cls = "android.widget.EditText", bounds = listOf(75, 2135, 1400, 2341), f = 3, text = "300000"),
            node(cls = "android.widget.EditText", bounds = listOf(75, 1905, 1368, 2111), f = 3 or 16),
            node(cls = "android.widget.Button", bounds = listOf(75, 860, 468, 1000), text = "초기화", f = 1),
            node(cls = "android.widget.Button", bounds = listOf(495, 860, 1368, 1000), text = "적용하기", f = 1),
        )
        assertTrue(V024TargetPolicy.isPriceSheet(shifted))
        // 위→아래 읽기: 최소 = 아래 칸 i=3(포커스) · 최대 = 위 칸 i=2 — 기본 트리 색인(2=최소, 3=최대) 재사용 금지
        assertEquals(3, V024TargetPolicy.resolveFieldRole(shifted, V024TargetPolicy.ROLE_MIN_PRICE))
        assertEquals(2, V024TargetPolicy.resolveFieldRole(shifted, V024TargetPolicy.ROLE_MAX_PRICE))
        assertEquals(V024TargetPolicy.ROLE_MIN_PRICE, V024TargetPolicy.roleOfNode(shifted, 3))
        assertEquals(V024TargetPolicy.ROLE_MAX_PRICE, V024TargetPolicy.roleOfNode(shifted, 2))
        assertEquals(V024TargetPolicy.FieldValues("", "300000"), V024TargetPolicy.fieldValues(shifted))
        val focused = V024TargetPolicy.focusedEditables(shifted)
        assertEquals(1, focused.size)
        assertEquals(3, focused[0].first)
        // 검색 칸 역할 — 실측 B-2 i=1(search-focusable-input)
        assertEquals(1, V024TargetPolicy.findSearchFieldIndex(b2()))
        assertEquals(V024TargetPolicy.ROLE_SEARCH_QUERY, V024TargetPolicy.roleOfNode(b2(), 1))
    }

    @Test
    fun requireSafeEditableCodes() {
        val pw = node(cls = "android.widget.EditText", bounds = listOf(0, 0, 100, 100), f = 1 or 2 or 16 or 128)
        val ro = node(cls = "android.widget.EditText", bounds = listOf(0, 0, 100, 100), f = 1)
        val off = node(cls = "android.widget.EditText", bounds = listOf(2000, 0, 2200, 100), f = 1 or 2 or 16)
        val good = node(cls = "android.widget.EditText", bounds = listOf(0, 0, 100, 100), f = 1 or 2)
        assertEquals("sensitive_field", V024TargetPolicy.requireSafeEditable(pw))
        assertEquals("field_not_editable", V024TargetPolicy.requireSafeEditable(ro))
        assertEquals("target_obscured", V024TargetPolicy.requireSafeEditable(off))
        assertEquals("target_changed", V024TargetPolicy.requireSafeEditable(null))
        assertNull(V024TargetPolicy.requireSafeEditable(good))
    }

    // ── 3. X14 복합 편집기 · X16 가격 시트 문맥 · IME 우선순위 ────────────────

    private fun compositeChatTree(): TreeSnapshot = tree(
        node(cls = "android.widget.Button", bounds = listOf(0, 127, 191, 330), desc = "뒤로가기", f = 1),
        node(cls = "android.widget.EditText", bounds = listOf(228, 142, 1068, 315), id = "chat-compose-input", f = 19),
        node(cls = "android.widget.Button", bounds = listOf(1100, 142, 1400, 315), text = "전송", f = 1),
        node(bounds = listOf(60, 360, 500, 420), text = "대화"),
    )

    private fun couponSheetTree(): TreeSnapshot = tree(
        node(cls = "android.app.AlertDialog", bounds = listOf(0, 1642, 1441, 3121), f = 16),
        node(bounds = listOf(0, 1732, 1441, 1848), text = "가격", id = "_r_d_-title"),
        node(cls = "android.widget.EditText", bounds = listOf(75, 1905, 686, 2111), f = 3),
        node(cls = "android.widget.EditText", bounds = listOf(753, 1905, 1368, 2111), f = 3),
        node(bounds = listOf(75, 2235, 472, 2388), text = "쿠폰 할인"),
        node(cls = "android.widget.Button", bounds = listOf(495, 2685, 1368, 2883), text = "적용하기", f = 1),
    )

    @Test
    fun searchFieldRoleVerdictBlocksCompositeFieldX14() {
        // 양성 대조 — 실측 B-2 검색창(search-focusable-input)은 허용
        val b2Field = b2().nodes[1]
        assertEquals("search-focusable-input", b2Field.viewId)
        assertNull(V024TargetPolicy.searchFieldRoleVerdict(b2(), b2Field))
        // 합성: 카톡 대화 복합 편집기(chat-compose-input + 전송 버튼) → composite_field_blocked
        val composite = compositeChatTree()
        assertEquals("composite_field_blocked", V024TargetPolicy.searchFieldRoleVerdict(composite, composite.nodes[1]))
        // 검색 표지(id search)가 있어도 '전송' 버튼이 같은 화면에 있으면 차단
        val withSearchId = tree(
            node(cls = "android.widget.EditText", bounds = listOf(228, 142, 1068, 315), id = "search-focusable-input", f = 19),
            node(cls = "android.widget.Button", bounds = listOf(1100, 142, 1400, 315), text = "전송", f = 1),
        )
        assertEquals("composite_field_blocked", V024TargetPolicy.searchFieldRoleVerdict(withSearchId, withSearchId.nodes[0]))
        // 검색 역할 증거가 없는 편집기(표지·id 모두 없음) → composite_field_blocked
        val noEvidence = tree(node(cls = "android.widget.EditText", bounds = listOf(0, 0, 200, 80), f = 19))
        assertEquals("composite_field_blocked", V024TargetPolicy.searchFieldRoleVerdict(noEvidence, noEvidence.nodes[0]))
        // 비밀번호 · 비편집 · 없음
        val pw = node(cls = "android.widget.EditText", bounds = listOf(0, 0, 200, 80), f = 19 or 128, id = "search-x")
        assertEquals("sensitive_field", V024TargetPolicy.searchFieldRoleVerdict(tree(pw), pw))
        val ro = node(cls = "android.widget.TextView", bounds = listOf(0, 0, 200, 80), id = "search-x")
        assertEquals("field_not_editable", V024TargetPolicy.searchFieldRoleVerdict(tree(ro), ro))
        assertEquals("no_focused_editable", V024TargetPolicy.searchFieldRoleVerdict(b2(), null))
        // 실측 B-3(자동완성) 검색창도 허용 — 복합 표지 없음
        assertNull(V024TargetPolicy.searchFieldRoleVerdict(b3(), b3().nodes[1]))
    }

    @Test
    fun priceSheetContextRequiresFilterEntryEvidenceX16() {
        // 실측 가격 시트(B-1)라도 '검색 탭 → 가격 필터' 진입 증거가 없으면 차단
        assertEquals("sheet_context_unverified", V024TargetPolicy.verifyPriceSheetContext(b1(), enteredFromPriceFilter = false))
        assertNull(V024TargetPolicy.verifyPriceSheetContext(b1(), enteredFromPriceFilter = true))
        // 양성 패턴은 같아도 쿠폰·할인 표지가 있으면 차단
        val coupon = couponSheetTree()
        assertTrue("구조만 보면 가격 시트로 통과한다 — 그래서 문맥 검사가 필요", V024TargetPolicy.isPriceSheet(coupon))
        assertEquals("sheet_context_unverified", V024TargetPolicy.verifyPriceSheetContext(coupon, enteredFromPriceFilter = true))
        // 가격 시트가 아니면 진입 증거가 있어도 차단
        assertEquals("sheet_context_unverified", V024TargetPolicy.verifyPriceSheetContext(b4(), enteredFromPriceFilter = true))
    }

    @Test
    fun targetStateTracksPriceFilterEntryEvidence() {
        val st = V024TargetState()
        st.onSessionStart()
        // 결과 화면 관찰 — 아직 증거 없음
        st.observe(b4())
        assertFalse(st.priceFilterEntryVerified)
        // '가격' 필터 라벨 탭 성공 → 다음 관찰이 가격 시트면 승격
        st.noteTapOnPriceFilterLabel()
        assertTrue(st.priceFilterEntryArmed)
        st.observe(b1())
        assertTrue(st.priceFilterEntryVerified)
        assertFalse(st.priceFilterEntryArmed)
        // 가격 시트가 유지되는 동안 증거 유지(키보드 상승 뒤 fresh 관찰들)
        st.observe(b1())
        assertTrue(st.priceFilterEntryVerified)
        // 다른 화면(쿠폰 폼·결과 화면) 관찰 → 해제
        st.observe(b4())
        assertFalse(st.priceFilterEntryVerified)
        // 가격 시트가 아닌 화면에서 라벨 탭만 하고 시트가 안 열리면 승격되지 않는다
        st.noteTapOnPriceFilterLabel()
        st.observe(b4())
        assertFalse(st.priceFilterEntryVerified)
        st.noteTapOnPriceFilterLabel()
        st.onSessionEnd()
        assertFalse(st.priceFilterEntryArmed)
        assertFalse(st.priceFilterEntryVerified)
    }

    @Test
    fun imeSubmitActionPrioritySearchDoneGo() {
        assertEquals(listOf(3, 6, 2), V024TargetPolicy.IME_SUBMIT_ACTION_PRIORITY) // SEARCH → DONE → GO
        assertEquals(V024TargetPolicy.IME_ACTION_SEARCH, V024TargetPolicy.chooseImeSubmitAction(listOf(2, 3, 6)))
        assertEquals(V024TargetPolicy.IME_ACTION_DONE, V024TargetPolicy.chooseImeSubmitAction(listOf(2, 6)))
        assertEquals(V024TargetPolicy.IME_ACTION_GO, V024TargetPolicy.chooseImeSubmitAction(listOf(2)))
        assertNull(V024TargetPolicy.chooseImeSubmitAction(emptyList()))
        assertNull(V024TargetPolicy.chooseImeSubmitAction(listOf(1, 4, 5)))
    }

    // ── 4. BOOTSTRAP 전이 (X25 전반) ─────────────────────────────────────────

    private val expected = listOf("com.towneers.www")
    private val launcher = "com.sec.android.app.launcher"

    @Test
    fun bootstrapGateAllowsOnlyApprovedOpenAppOnce() {
        val g = BootstrapGate()
        g.onSessionStart(expected, foregroundPackage = launcher)
        assertTrue(g.isBootstrapping())
        // 승인된 open_app 전 UI 조작 전부 금지 — bootstrap_violation
        for (m in listOf("tap", "tap_node", "long_press", "type_text", "swipe", "key")) {
            assertEquals("$m → bootstrap_violation", BootstrapGate.CODE_BOOTSTRAP_VIOLATION, g.commandViolation(m))
        }
        // 관찰·조회·세션 제어는 허용
        for (m in listOf("tree", "screenshot", "status", "session_status", "session_end", "stream_start", "stream_stop")) {
            assertNull("$m 허용", g.commandViolation(m))
        }
        // open_app — 승인 패키지만 1회
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, g.commandViolation("open_app", "com.kakao.talk"))
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, g.commandViolation("open_app", null))
        assertNull(g.commandViolation("open_app", "com.towneers.www"))
        assertTrue(g.noteOpenApp("com.towneers.www"))
        assertTrue(g.opened)
        // 2회째 open_app → bootstrap_violation · noteOpenApp 도 거절
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, g.commandViolation("open_app", "com.towneers.www"))
        assertFalse(g.noteOpenApp("com.towneers.www"))
        // ACTIVE 세션에서는 이 가드가 개입하지 않는다
        val active = BootstrapGate()
        active.onSessionStart(expected, foregroundPackage = "com.towneers.www")
        assertFalse(active.isBootstrapping())
        assertNull(active.commandViolation("tap_node"))
        assertNull(active.commandViolation("open_app", "com.kakao.talk"))
    }

    @Test
    fun bootstrapGateTransitionsToActiveWhenTargetAlreadyForegroundOrLegacy() {
        // 이미 대상 앱이 전경 — open_app 0회로 즉시 ACTIVE
        val g = BootstrapGate()
        g.onSessionStart(expected, foregroundPackage = "com.towneers.www")
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, g.phase)
        assertFalse(g.isBootstrapping())
        // 구형(v0.2.3 · expected_package 없음) — 전경 제한 없음(ACTIVE)
        val legacy = BootstrapGate()
        legacy.onSessionStart(emptyList(), foregroundPackage = launcher)
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, legacy.phase)
        assertNull(legacy.evaluateForeground(launcher).let { if (it.abort) it.code else null })
        // 전경을 모르면(불명) BOOTSTRAP 으로 시작한다
        val unknown = BootstrapGate()
        unknown.onSessionStart(expected, foregroundPackage = null)
        assertTrue(unknown.isBootstrapping())
    }

    @Test
    fun bootstrapGateForegroundUnknownAfterThreeReadsAndTransitionsOnTarget() {
        val g = BootstrapGate()
        g.onSessionStart(expected, launcher)
        // open_app 전 관찰 — 내용 없는 대기(abort 아님 · reads 증가 없음)
        val before = g.evaluateForeground(launcher)
        assertFalse(before.abort)
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_ALLOW_OPEN_ONLY, before.code)
        assertEquals(0, g.bootstrapReads)
        assertTrue(g.noteOpenApp("com.towneers.www"))
        // open_app 뒤 제한 재관찰 — 3회째에 foreground_unknown(abort)
        val r1 = g.evaluateForeground(launcher)
        assertFalse(r1.abort)
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_WAIT, r1.code)
        assertEquals(1, g.bootstrapReads)
        val r2 = g.evaluateForeground(launcher)
        assertFalse(r2.abort)
        assertEquals(2, g.bootstrapReads)
        val r3 = g.evaluateForeground(launcher)
        assertTrue(r3.abort)
        assertEquals(BootstrapGate.CODE_FOREGROUND_UNKNOWN, r3.code)
        assertTrue(g.unknown)
        assertEquals(3, g.bootstrapReads)
        assertTrue("unknown 이후에도 bootstrapping 상태(재관찰 차단)", g.isBootstrapping())

        // 대상 앱이 전경이 되면 ACTIVE 전이(open_app 뒤)
        val g2 = BootstrapGate()
        g2.onSessionStart(expected, launcher)
        g2.noteOpenApp("com.towneers.www")
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_WAIT, g2.evaluateForeground(launcher).code)
        val ok = g2.evaluateForeground("com.towneers.www")
        assertFalse(ok.abort)
        assertEquals(V024GuardPolicy.CODE_OK, ok.code)
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, g2.phase)

        // 대상 앱 위 IME 창 — allow_ime_window 도 ACTIVE 전이
        val g3 = BootstrapGate()
        g3.onSessionStart(expected, launcher)
        g3.noteOpenApp("com.towneers.www")
        val ime = g3.evaluateForeground(
            actual = "com.samsung.android.honeyboard",
            windowKind = V024GuardPolicy.WINDOW_KIND_IME,
            activeAppPackage = "com.towneers.www",
        )
        assertFalse(ime.abort)
        assertEquals(V024GuardPolicy.CODE_ALLOW_IME_WINDOW, ime.code)
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, g3.phase)

        // 타 앱 위 IME — 전이하지 않고 대기(오탐 아님)
        val g4 = BootstrapGate()
        g4.onSessionStart(expected, launcher)
        g4.noteOpenApp("com.towneers.www")
        val imeForeign = g4.evaluateForeground(
            actual = "com.samsung.android.honeyboard",
            windowKind = V024GuardPolicy.WINDOW_KIND_IME,
            activeAppPackage = "com.pickle.client",
        )
        assertFalse(imeForeign.abort)
        assertTrue(g4.isBootstrapping())
        assertEquals(1, g4.bootstrapReads)

        // 창 이벤트로 대상 앱 확인 — markTargetForeground · 세션 종료 리셋
        g.markTargetForeground()
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, g.phase)
        g.onSessionEnd()
        assertEquals(V024GuardPolicy.PHASE_ACTIVE, g.phase)
        assertFalse(g.opened)
        assertFalse(g.unknown)
        assertEquals(0, g.bootstrapReads)
        assertTrue(g.expectedPackage.isEmpty())
        // 세션 종료 뒤 전경 제한 없음(빈 expected → ok)
        assertFalse(g.evaluateForeground(launcher).abort)
    }

    // ── 5. capabilities — PR-3 필수 5키 활성 (선택 2키는 브리프대로 false 유지) ─

    @Test
    fun pr3ActivatesAllRequiredCapabilityKeysAndKeepsOptionalOff() {
        val impl = V024Contract.IMPLEMENTED_CAPABILITIES
        assertEquals(
            linkedSetOf(
                "foreground_abort", "multi_window_binding", "webview_doc_binding", "progress_lock_recheck",
                "targeted_type_text", "fresh_target_resolution", "actionable_node_ranking",
                "compound_field_guard", "sheet_context_verification",
            ),
            impl,
        )
        val caps = V024Contract.sessionCapabilities()
        assertEquals(11, caps.size)
        for (k in V024Contract.REQUIRED_CAPABILITIES) assertEquals("필수 키 $k = true", true, caps[k])
        // 호스트 판정 — 필수 9키 전부 충족 → 누락 0 (신규 미션을 열 수 있다)
        assertTrue(V024Contract.missingRequiredCapabilities(caps).isEmpty())
        // 선택 2키는 브리프 지시(나머지 5 필수 키만 활성)대로 false 유지 — 구현·테스트는 별도(ime_enter 키는 한 줄 전환 가능)
        assertEquals(false, caps["ime_enter"])
        assertEquals(false, caps["typed_target_evidence"])
        for (k in impl) assertTrue("구현 키 $k 는 필수 키여야 한다(선택 키 미포함)", k in V024Contract.REQUIRED_CAPABILITIES)
    }

    // ── 6. 컨트롤러 · 엔진 · 브리지 배선 (소스 대조) ─────────────────────────

    @Test
    fun controllerTapNodeWiresExtendedPolicyAndLabelEvidence() {
        val c = controllerSrc()
        // dispatchCommand — tap_node → handleTapNode
        assertTrue(c.contains("\"tap_node\" -> handleTapNode(id, svc, params, confirmed, epoch, t0)"))
        val fn = c.substringAfter("private suspend fun handleTapNode(").substringBefore("private suspend fun handleTargetedTypeText(")
        // 구형(v0.2.3) 경로 — 확장 파라미터가 없을 때만 NodeTarget.resolve (하위 호환)
        val legacyIdx = fn.indexOf("if (!V024TargetPolicy.isExtendedTapRequest(params))")
        val legacyResolve = fn.indexOf("NodeTarget.resolve(tree, index, text)")
        val extendedIdx = fn.indexOf("V024TargetPolicy.resolveTapNode(")
        assertTrue("구형 분기가 확장 정책보다 앞", legacyIdx in 0 until legacyResolve && legacyResolve < extendedIdx)
        assertTrue(fn.contains("val fresh = bool(params, \"fresh\") ?: true"))
        assertTrue(fn.contains("fresh = fresh || reuse <= 0L, maxAgeMs = if (fresh) 0L else reuse"))
        assertTrue(fn.contains("noteTargetObservation(tree, svc)"))
        assertTrue(fn.contains("expectedRev = expectedRev"))
        assertTrue(fn.contains("currentRev = svc.currentRev()"))
        assertTrue(fn.contains("prefer = str(params, \"prefer\") ?: V024TargetPolicy.PREFER_ACTIONABLE"))
        assertTrue(fn.contains("exclude = V024TargetPolicy.parseExclude(params)"))
        assertTrue(fn.contains("exact = bool(params, \"exact\") ?: false"))
        assertTrue(fn.contains("if (!res.ok) return semanticError(id, res.reason)"))
        // 응답 확장 — 선택 근거(원문 텍스트 없음)
        for (k in listOf("put(\"selected_index\"", "put(\"matched_by\"", "put(\"score\"", "put(\"candidates\"", "put(\"label_index\"")) {
            assertTrue("tap_node 응답 $k", fn.contains(k))
        }
        // X16 — '가격' 필터 라벨(연결 체크박스) 탭 성공 → 진입 증거 armed
        assertTrue(fn.contains("res.matchedBy.startsWith(\"label_text\") && res.labelText == V024TargetPolicy.PRICE_FILTER_LABEL"))
        assertTrue(fn.contains("v024TargetState.noteTapOnPriceFilterLabel()"))
    }

    @Test
    fun controllerTypeTextTargetedPathChecksRolesFocusStabilityAndPostVerify() {
        val c = controllerSrc()
        // dispatchCommand — type_text 확장 요청 분기
        assertTrue(c.contains("if (V024TargetPolicy.isTargetedTypeRequest(params)) {"))
        assertTrue(c.contains("handleTargetedTypeText(id, svc, params, text, confirmed, epoch, t0)"))
        // 구형 포커스 입력 경로는 그대로 남는다(하위 호환)
        assertTrue(c.contains("executePrepared(id, svc, buildPrepared(id, ActionKind.TYPE_TEXT, 0, 0, params, text = text), confirmed, method, epoch, t0)"))

        val fn = c.substringAfter("private suspend fun handleTargetedTypeText(").substringBefore("private suspend fun handleKeyEnter(")
        val iStale = fn.indexOf("V024TargetPolicy.STALE_SNAPSHOT")
        val iRole = fn.indexOf("V024TargetPolicy.searchFieldRoleVerdict(tree, field)")
        val iX16 = fn.indexOf("V024TargetPolicy.verifyPriceSheetContext(tree, v024TargetState.priceFilterEntryVerified, vw, vh)")
        val iSubmit = fn.indexOf("if (submit) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)")
        val iResolve = fn.indexOf("V024TargetPolicy.resolveFieldRole(tree, role!!, vw, vh)")
        val iSafe = fn.lastIndexOf("V024TargetPolicy.requireSafeEditable(")
        val iFocusTap = fn.indexOf("val focusPrepared = buildPrepared(id, ActionKind.TAP")
        val iStable = fn.indexOf("for (round in 0 until V024TargetPolicy.MAX_STABLE_READS)")
        val iFocused = fn.indexOf("val focused = V024TargetPolicy.focusedEditables(sTree, vw, vh)")
        val iType = fn.indexOf("val prepared = buildPrepared(id, ActionKind.TYPE_TEXT, 0, 0, params, text = finalText")
        val iAfter = fn.indexOf("val after = svc.readSemanticTree(fresh = true)")
        val iTypedMismatch = fn.indexOf("V024TargetPolicy.TYPED_MISMATCH")
        val iOtherChanged = fn.indexOf("V024TargetPolicy.OTHER_FIELD_CHANGED")
        assertTrue("expected_rev 검사가 먼저", iStale >= 0 && iStale < iRole)
        assertTrue("X14 → X16 → submit_not_allowed → 역할 재해석 → 안전 검사 순", iRole < iX16 && iX16 < iSubmit && iSubmit < iResolve && iResolve < iSafe)
        assertTrue("포커스 탭 → 화면 안정화 → 포커스 유일성 → 입력 → 후검증 순", iSafe < iFocusTap && iFocusTap < iStable && iStable < iFocused && iFocused < iType && iType < iAfter && iAfter < iTypedMismatch && iAfter < iOtherChanged)
        for (code in listOf(
            "V024TargetPolicy.SEARCH_FIELD_NOT_FOUND", "V024TargetPolicy.FOCUS_MISMATCH", "V024TargetPolicy.TARGET_CHANGED",
            "V024TargetPolicy.NO_FOCUSED_EDITABLE", "V024TargetPolicy.EDITABLE_AMBIGUOUS",
            "V024TargetPolicy.BOUNDS_UNSTABLE", "V024TargetPolicy.TARGET_OBSCURED", "V024TargetPolicy.TYPED_MISMATCH",
            "V024TargetPolicy.OTHER_FIELD_CHANGED",
        )) {
            assertTrue("오류 코드 $code", fn.contains(code))
        }
        // 포커스 없으면 1회 탭 · 연속 2회 안정 · 다른 칸 보존 스냅샷 · 응답 확장
        assertTrue(fn.contains("if (!targetNode0.isFocused)"))
        assertTrue(fn.contains("if (prevKey != null && key == prevKey)"))
        assertTrue(fn.contains("val beforeValues = V024TargetPolicy.fieldValues(sTree, vw, vh)"))
        assertTrue(fn.contains("val finalText = if (clear) text else beforeText + text"))
        assertTrue(fn.contains("val beforeLen = beforeText.length"))
        for (k in listOf(
            "put(\"typed_into\", typedInto)", "put(\"value_verified\", JsonPrimitive(true))",
            "put(\"other_fields_unchanged\", JsonPrimitive(true))", "put(\"before_text_len\", JsonPrimitive(beforeLen))",
            "put(\"submitted\", JsonPrimitive(true))",
        )) {
            assertTrue("type_text 응답 $k", fn.contains(k))
        }
        // 제출은 검색 역할 전용 — submit=true + search_query 만 performImeSubmit
        assertTrue(fn.contains("if (submit && role == V024TargetPolicy.ROLE_SEARCH_QUERY)"))
        assertTrue(fn.contains("val submitResp = performImeSubmit(id, svc, confirmed, epoch, t0)"))
    }

    @Test
    fun controllerKeyEnterWiresImeEnterAndX14() {
        val c = controllerSrc()
        // dispatchCommand — key enter → handleKeyEnter (back/home/recents 는 기존 경로)
        assertTrue(c.contains("if (key == \"enter\") return handleKeyEnter(id, svc, params, confirmed, epoch, t0)"))
        assertTrue(c.contains("\"back\" -> ActionKind.KEY_BACK"))
        val fn = c.substringAfter("private suspend fun performImeSubmit(").substringBefore("// v0.2.0 — `ui_diff` 알림 프레임")
        val iSheet = fn.indexOf("if (V024TargetPolicy.isPriceSheet(tree, vw, vh)) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)")
        val iFocused = fn.indexOf("val focused = V024TargetPolicy.focusedEditables(tree, vw, vh)")
        val iNoFocus = fn.indexOf("V024TargetPolicy.NO_FOCUSED_EDITABLE")
        val iAmbig = fn.indexOf("V024TargetPolicy.EDITABLE_AMBIGUOUS")
        val iPriceRole = fn.indexOf("V024TargetPolicy.nodeRole(tree, fieldIdx, vw, vh)")
        val iX14 = fn.indexOf("V024TargetPolicy.searchFieldRoleVerdict(tree, field)")
        val iIme = fn.indexOf("if (!field.hasImeEnterAction) return semanticError(id, V024TargetPolicy.IME_ACTION_UNSUPPORTED)")
        val iExec = fn.indexOf("buildPrepared(id, ActionKind.KEY_ENTER")
        val iUnverified = fn.indexOf("V024TargetPolicy.SUBMIT_UNVERIFIED")
        assertTrue("가격 시트 거절이 먼저", iSheet in 0 until iFocused)
        assertTrue("포커스 유일성", iFocused in 0 until iNoFocus && iNoFocus < iAmbig && iAmbig < iPriceRole)
        assertTrue("X14 → IME 지원 → 실행 → 전환 검증", iPriceRole < iX14 && iX14 < iIme && iIme < iExec && iExec < iUnverified)
        assertTrue(fn.contains("put(\"ime_action\", JsonPrimitive(\"ACTION_IME_ENTER\"))"))

        // 엔진 배선 — ActionKind.KEY_ENTER · ActionExecutor · AccessibilityBackend · NodeTreeReader · PostVerifyPolicy · ActionPhrases
        assertTrue(coreSrc("ActionEvent.kt").contains("KEY_ENTER(\"key_enter\")"))
        val executor = engineSrc("ActionExecutor.kt")
        assertTrue(executor.contains("ActionKind.KEY_ENTER -> backend.performImeEnter()"))
        assertTrue(engineSrc("ActionBackend.kt").contains("suspend fun performImeEnter(): ActionResult"))
        val backend = engineSrc("AccessibilityBackend.kt")
        assertTrue(backend.contains("override suspend fun performImeEnter(): ActionResult"))
        assertTrue(backend.contains("AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id"))
        assertTrue(backend.contains("focused.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id }"))
        assertTrue(backend.contains("focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)"))
        assertTrue(backend.contains("ime_action_unsupported"))
        val reader = engineSrc("NodeTreeReader.kt")
        assertTrue(reader.contains("val hasImeEnterAction: Boolean = false"))
        assertTrue(reader.contains("AccessibilityAction.ACTION_IME_ENTER.id"))
        assertTrue(engineSrc("PostVerifyPolicy.kt").contains("ActionKind.KEY_ENTER, ActionKind.CURSOR_MOVE -> VerifyBasis.UI_CHANGED"))
        val phrases = islandSrc("ActionPhrases.kt")
        assertTrue(phrases.contains("ActionKind.KEY_ENTER.key to \"검색 실행 중…\""))
        assertTrue(phrases.contains("ActionKind.KEY_ENTER -> Phrase("))
        assertEquals("검색 실행", CommandLabelPolicy.keyLabel("enter"))
        // validateSource — 컨트롤러 KEY_ENTER 는 GuardedAction.KEY 로 간다(탈출 화이트리스트 아님)
        assertTrue(c.contains("ActionKind.KEY_BACK, ActionKind.KEY_HOME, ActionKind.KEY_RECENTS, ActionKind.KEY_ENTER -> GuardedAction.KEY"))
        assertFalse(SafeNavigationPolicy.isEscapeKind(ActionKind.KEY_ENTER))
        assertEquals(PostVerifyPolicy.VerifyBasis.UI_CHANGED, PostVerifyPolicy.basisFor(ActionKind.KEY_ENTER))
    }

    @Test
    fun controllerBootstrapWiringGuardsCommandsAndMinimalTree() {
        val c = controllerSrc()
        // handleRequest — BOOTSTRAP 명령 가드가 전경 가드·세션 시작보다 앞
        val req = c.substringAfter("private suspend fun handleRequest(").substringBefore("private suspend fun dispatchCommand(")
        val locked = req.indexOf("V024GuardPolicy.sessionStartBlockCode(locked = isKeyguardLocked(), interactive = isInteractive())")
        val bootstrapGuard = req.indexOf("bootstrapCommandGuardResponse(id, req, svc)?.let { return it }")
        val cmdGuard = req.indexOf("foregroundCommandGuardResponse(id, req.method, svc)?.let { return it }")
        val begin = req.indexOf("beginCommandSession(req, svc)")
        assertTrue("잠금 차단 → BOOTSTRAP 가드 → 전경 가드 → 세션 시작", locked in 0 until bootstrapGuard && bootstrapGuard < cmdGuard && cmdGuard < begin)

        // bootstrapCommandGuardResponse — commandViolation → 4004 NOT_ALLOWED + semantic 코드
        val guardFn = c.substringAfter("private fun bootstrapCommandGuardResponse(").substringBefore("private fun abortBootstrapForegroundUnknown(")
        assertTrue(guardFn.contains("if (!bootstrapGate.isBootstrapping()) return null"))
        assertTrue(guardFn.contains("val violation = bootstrapGate.commandViolation(req.method, pkg)"))
        assertTrue(guardFn.contains("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, violation)"))
        // 전경 평가는 관찰(handleTree/handleScreenshot)에서만 1회 — 재관찰 이중 계산 금지
        assertFalse(guardFn.contains("foregroundAbortResponse"))

        // foregroundCommandGuardResponse — BOOTSTRAP 구간에서는 창·문서 결합을 건너뛴다
        val cmdGuardFn = c.substringAfter("private fun foregroundCommandGuardResponse(").substringBefore("private fun observationMetaJson(")
        val iEarly = cmdGuardFn.indexOf("if (bootstrapGate.isBootstrapping()) return null")
        val iWin = cmdGuardFn.indexOf("windowAmbiguityResponse(id, windows)")
        assertTrue("BOOTSTRAP 조기 반환이 창 결합보다 앞", iEarly in 0 until iWin)

        // foregroundAbortResponse — BOOTSTRAP 분기(대기/전이/foreground_unknown ABORT)
        val abortRespFn = c.substringAfter("private fun foregroundAbortResponse(").substringBefore("private fun abortForegroundEscape(")
        val iBoot = abortRespFn.indexOf("if (bootstrapGate.isBootstrapping()) {")
        val iEval = abortRespFn.indexOf("val bootVerdict = bootstrapGate.evaluateForeground(probe.actual, probe.windowKind, probe.activeAppPackage)")
        val iRestart = abortRespFn.indexOf("if (!bootstrapGate.isBootstrapping()) foregroundGuard.restartBindings()")
        val iAbortFn = abortRespFn.indexOf("abortBootstrapForegroundUnknown(bootVerdict.actual, atStep)")
        val iUnknownErr = abortRespFn.indexOf("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_FOREGROUND_UNKNOWN)")
        val iNormal = abortRespFn.indexOf("val verdict = V024GuardPolicy.evaluateForeground(expected, probe.actual, probe.windowKind, probe.activeAppPackage)")
        assertTrue("BOOTSTRAP 분기 → 평가 → ACTIVE 전이 → unknown ABORT 순", iBoot in 0 until iEval && iEval < iRestart && iRestart < iAbortFn && iAbortFn < iUnknownErr && iUnknownErr < iNormal)

        // abortBootstrapForegroundUnknown — 종료 사유 foreground_unknown · epoch 무효화(복귀 유예 0)
        val abortFn = c.substringAfter("private fun abortBootstrapForegroundUnknown(").substringBefore("private fun bootstrapTreeResponse(")
        assertTrue(abortFn.contains("SessionEndPolicy.abortInFlight(killSwitch)"))
        assertTrue(abortFn.contains("endSession(SessionEndReason.FOREGROUND_UNKNOWN, immediate = true)"))
        assertTrue(abortFn.contains("foregroundGuard.recordEscape(epoch, expected, actual, atStep)"))
        assertEquals("foreground_unknown", SessionEndReason.FOREGROUND_UNKNOWN.key)

        // handleTree — BOOTSTRAP 이면 readSemanticTree 전에 최소 응답(런처 내용 0)
        val treeFn = c.substringAfter("private fun handleTree(").substringBefore("private suspend fun handleScreenshot(")
        val iTreeCheck = treeFn.indexOf("foregroundAbortResponse(id, svc, \"tree\")?.let { return it }")
        val iBootMinimal = treeFn.indexOf("if (bootstrapGate.isBootstrapping()) return bootstrapTreeResponse(id, svc, t0)")
        val iTreeRead = treeFn.indexOf("val tree = svc.readSemanticTree(fresh = true)")
        assertTrue("전경 검사 → BOOTSTRAP 최소 응답 → 트리 읽기", iTreeCheck in 0 until iBootMinimal && iBootMinimal < iTreeRead)
        assertTrue(treeFn.contains("noteTargetObservation(tree, svc)"))
        val minimalFn = c.substringAfter("private fun bootstrapTreeResponse(").substringBefore("private fun centerOf(")
        assertTrue(minimalFn.contains("put(\"evidence\", JsonPrimitive(\"tree_bootstrap\"))"))
        assertTrue(minimalFn.contains("put(\"nodes\", JsonPrimitive(\"[]\"))"))
        assertTrue(minimalFn.contains("put(\"count\", JsonPrimitive(0))"))
        assertTrue(minimalFn.contains("put(\"bootstrap\", JsonPrimitive(true))"))
        assertFalse("최소 응답에서 semantic 트리 직렬화 호출 0", minimalFn.contains("summaryJson"))

        // handleScreenshot — BOOTSTRAP 이면 캡처 전 거절(픽셀 0)
        val shotFn = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        val iShotBoot = shotFn.indexOf("if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_WAIT)")
        val iShotCapture = shotFn.indexOf("val shotTree = svc.peekSemanticTree()")
        assertTrue("BOOTSTRAP 거절이 캡처보다 앞", iShotBoot in 0 until iShotCapture)
        assertTrue(shotFn.contains("noteTargetObservation(afterTree, svc)"))

        // beginCommandSession — session_start 마다 BOOTSTRAP 상태 결정
        val beginFn = c.substringAfter("private fun beginCommandSession(").substringBefore("private fun completeCommandSession(")
        assertTrue(beginFn.contains("bootstrapGate.onSessionStart(activitySession.expectedPackage, initialForeground)"))
        assertTrue(beginFn.contains("v024TargetState.onSessionStart()"))
        // clearActivitySession — 세션 종료 시 BOOTSTRAP·진입 증거 해제
        val clearFn = c.substringAfter("private fun clearActivitySession(").substringBefore("private fun endSession(")
        assertTrue(clearFn.contains("bootstrapGate.onSessionEnd()"))
        assertTrue(clearFn.contains("v024TargetState.onSessionEnd()"))
        // onWindowChanged — BOOTSTRAP 에서는 대상 앱 전경이면 ACTIVE 전이, 타 창은 이탈 아님
        val winFn = c.substringAfter("fun onWindowChanged(foregroundPackage: String?)").substringBefore("// ------------------------------------------------------------ v0.2.4 PR-2 전경·창·문서 가드")
        assertTrue(winFn.contains("if (bootstrapGate.isBootstrapping()) {"))
        assertTrue(winFn.contains("bootstrapGate.markTargetForeground()"))
        // open_app — BOOTSTRAP 승인 open_app 실행 시작 기록
        assertTrue(c.contains("if (bootstrapGate.isBootstrapping()) bootstrapGate.noteOpenApp(pkg)"))
        // sessionJson — BOOTSTRAP 전이 상태 노출(진단)
        assertTrue(c.contains("put(\"session_phase\", JsonPrimitive(bootstrapGate.phase))"))
        assertTrue(c.contains("put(\"bootstrap_opened\", JsonPrimitive(bootstrapGate.opened))"))
        assertTrue(c.contains("put(\"bootstrap_reads\", JsonPrimitive(bootstrapGate.bootstrapReads))"))
    }

    @Test
    fun bridgeForwardsExpectedPackageAndPr3Params() {
        val b = bridgeSrc()
        val startBlock = b.substringAfter("if method == \"POST\" and path_only in (\"/session/start\", \"/session/end\"):").substringBefore("if method == \"POST\" and path_only == \"/pairing/new\":")
        assertTrue(startBlock.contains("if \"expected_package\" in payload:"))
        assertTrue(startBlock.contains("params[\"expected_package\"] = [p.strip() for p in exp]"))
        assertTrue(startBlock.contains("params[\"on_foreground_escape\"] = \"abort\""))
        assertTrue(startBlock.contains("if payload.get(\"on_foreground_escape\") != \"abort\":"))
        // 세션 사본에 전경 계약을 남긴다 · 세션 종료 시 해제
        assertTrue(b.contains("\"expected_package\": [], \"on_foreground_escape\": None,"))
        assertTrue(b.contains("s[\"expected_package\"] = list(params.get(\"expected_package\") or [])"))
        assertTrue(b.contains("\"expected_package\": list(s.get(\"expected_package\") or []) if active else [],"))
        // /command 는 확장 파라미터를 그대로 전달한다(params 통과)
        assertTrue(b.contains("status, res = self.core.submit_command(\n                    name, params or {}, req_id=command_id, expires_at_ms=payload.get(\"expiresAtMs\"),\n                )"))
    }

    @Test
    fun docsPinPr3ContractAndNoRaw4012InController() {
        val contracts = doc("V024_CONTRACTS.md")
        for (token in listOf(
            "PR-3", "targeted_type_text", "fresh_target_resolution", "actionable_node_ranking",
            "compound_field_guard", "sheet_context_verification", "composite_field_blocked",
            "sheet_context_unverified", "stale_snapshot", "typed_into", "value_verified",
            "other_fields_unchanged", "prefer=actionable", "field_role", "key enter", "BOOTSTRAP",
            "bootstrap_violation", "foreground_unknown", "IME_ACTION_SEARCH", "label_text_exact",
        )) {
            assertTrue("V024_CONTRACTS.md 에 $token", contracts.contains(token))
        }
        val protocol = doc("PROTOCOL.md")
        for (token in listOf("prefer", "field_role", "expected_rev", "typed_into", "sheet_context_unverified", "BOOTSTRAP")) {
            assertTrue("PROTOCOL.md 에 $token", protocol.contains(token))
        }
        val testing = doc("TESTING.md")
        assertTrue(testing.contains("ControllerV024Pr3RegressionTest"))
        // 컨트롤러에 4012 숫자 리터럴 0(상수 단일 출처 — PR-1/2 규칙 유지)
        val rawUses = Regex("(?<![0-9])4012(?![0-9])").findAll(controllerSrc()).count()
        assertEquals("AgentController 에 4012 리터럴 0", 0, rawUses)
        // 서비스에는 새 노출이 필요 없다(기존 windowSnapshot·rootWindowPackage·focusedEditableSnapshot 재사용)
        assertTrue(serviceSrc().contains("fun windowSnapshot()"))
        assertTrue(serviceSrc().contains("fun rootWindowPackage(): String?"))
    }
}
