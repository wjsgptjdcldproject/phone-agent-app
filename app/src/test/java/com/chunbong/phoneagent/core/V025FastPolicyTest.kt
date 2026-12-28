package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.TreeSnapshot
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.5 — 고속·정밀 정책 단위 테스트 (순수 Kotlin · Android 의존 0).
 *
 *  · `batch` 파싱 · 별칭(type_into · ime_enter · wait) · 거절(빈 목록 · 20개 초과 · 중첩 batch · 금지 메서드 · 잘못된 단계)
 *  · `screenshot` maxWidth · quality 별칭(기존 max_w · q 호환 · 기본값 720/70 불변 · 클램프)
 *  · `wait_for_text` 매칭(정확→부분 · 비밀번호·화면 밖 제외) · `treeDelta`(added/removed/changed · 마스킹 · 상한)
 *  · 정밀 node 타깃팅 — role · resourceId · contentDesc 필터 · EditText 우선/배제 · 입력 직전 재확인(sameInputTarget)
 */
class V025FastPolicyTest {

    private fun node(
        cls: String = "android.widget.TextView",
        bounds: List<Int> = listOf(0, 0, 200, 100),
        text: String = "",
        desc: String = "",
        id: String = "",
        f: Int = 0,
        pkg: String = "com.towneers.www",
        focused: Boolean = (f and 16) != 0,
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
        isFocused = focused,
        isScrollable = (f and 32) != 0,
        isLongClickable = (f and 64) != 0,
        offscreen = (f and 256) != 0,
    )

    private fun tree(vararg nodes: NodeSnapshot, rootPkg: String = "com.towneers.www") =
        TreeSnapshot(nodes.toList(), listOf(rootPkg), truncated = false, rootPackage = rootPkg)

    private fun obj(vararg pairs: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf(*pairs))
    private fun s(v: String) = JsonPrimitive(v)
    private fun n(v: Int) = JsonPrimitive(v)
    private fun b(v: Boolean) = JsonPrimitive(v)

    // ── 1. batch ──────────────────────────────────────────────────────

    @Test
    fun batchParsesStepsAliasesAndDefaults() {
        val params = obj(
            "steps" to buildJsonArray {
                add(obj("method" to s("tap_node"), "params" to obj("text" to s("노트북"), "prefer" to s("actionable")), "id" to s("pick")))
                add(obj("method" to s("wait"), "params" to obj("text" to s("검색 결과"), "timeout_ms" to n(2500))))
                add(obj("method" to s("type_into"), "params" to obj("resourceId" to s("search-focusable-input"), "text" to s("노트북"), "clear" to b(true))))
                add(obj("method" to s("ime_enter")))
                add(obj("method" to s("wait"), "params" to obj("quiet_ms" to n(300))))
                add(obj("method" to s("tree")))
                add(obj("method" to s("screenshot"), "params" to obj("maxWidth" to n(540), "quality" to n(60))))
            },
        )
        val parsed = V025FastPolicy.parseBatch(params) as V025FastPolicy.BatchParse.Valid
        assertEquals(7, parsed.steps.size)
        assertTrue("기본 delta=true", parsed.delta)
        assertTrue("기본 on_error=stop", parsed.stopOnError)
        assertEquals(V025FastPolicy.DEFAULT_BATCH_TIMEOUT_MS, parsed.timeoutMs)

        // ① tap_node — 그대로
        assertEquals("tap_node", parsed.steps[0].method)
        assertEquals("pick", parsed.steps[0].id)
        assertEquals("노트북", parsed.steps[0].params["text"]?.let { (it as JsonPrimitive).content })
        // ② wait + text → wait_for_text
        assertEquals("wait_for_text", parsed.steps[1].method)
        assertEquals("wait", parsed.steps[1].originalMethod)
        // ③ type_into → type_text
        assertEquals("type_text", parsed.steps[2].method)
        // ④ ime_enter → key{key:enter}
        assertEquals("key", parsed.steps[3].method)
        assertEquals("enter", (parsed.steps[3].params["key"] as JsonPrimitive).content)
        // ⑤ wait(text 없음) → wait_idle
        assertEquals("wait_idle", parsed.steps[4].method)
        // ⑥⑦ 그대로
        assertEquals("tree", parsed.steps[5].method)
        assertEquals("screenshot", parsed.steps[6].method)
        assertFalse(parsed.steps[0].continuesOnError)
    }

    @Test
    fun batchRejectsEmptyTooManyNestedAndForbiddenSteps() {
        // steps 없음 · 빈 배열
        assertEquals(V025FastPolicy.INVALID_STEP, (V025FastPolicy.parseBatch(obj()) as V025FastPolicy.BatchParse.Invalid).message)
        assertEquals(V025FastPolicy.BATCH_EMPTY, (V025FastPolicy.parseBatch(obj("steps" to JsonArray(emptyList()))) as V025FastPolicy.BatchParse.Invalid).message)
        // 21개 초과 → too_many_steps
        val tooMany = buildJsonArray { repeat(21) { add(obj("method" to s("tree"))) } }
        assertEquals(V025FastPolicy.TOO_MANY_STEPS, (V025FastPolicy.parseBatch(obj("steps" to tooMany)) as V025FastPolicy.BatchParse.Invalid).message)
        // 중첩 batch → nested_batch
        val nested = buildJsonArray { add(obj("method" to s("batch"), "params" to obj("steps" to buildJsonArray { add(obj("method" to s("tree"))) }))) }
        assertEquals(V025FastPolicy.NESTED_BATCH, (V025FastPolicy.parseBatch(obj("steps" to nested)) as V025FastPolicy.BatchParse.Invalid).message)
        // 세션 · 스트림 · 중지 · 모르는 메서드 → invalid_step
        for (m in listOf("session_start", "session_end", "status", "stop", "stream_start", "stream_stop", "stream_state", "hello", "shell", "nope")) {
            val arr = buildJsonArray { add(obj("method" to s(m))) }
            assertEquals("$m → invalid_step", V025FastPolicy.INVALID_STEP, (V025FastPolicy.parseBatch(obj("steps" to arr)) as V025FastPolicy.BatchParse.Invalid).message)
        }
        // 형식 오류 — method 없음 · params 비객체 · 단계 비객체
        assertEquals(V025FastPolicy.INVALID_STEP, (V025FastPolicy.parseBatch(obj("steps" to buildJsonArray { add(obj("params" to obj())) })) as V025FastPolicy.BatchParse.Invalid).message)
        assertEquals(V025FastPolicy.INVALID_STEP, (V025FastPolicy.parseBatch(obj("steps" to buildJsonArray { add(obj("method" to s("tree"), "params" to s("x"))) })) as V025FastPolicy.BatchParse.Invalid).message)
        assertEquals(V025FastPolicy.INVALID_STEP, (V025FastPolicy.parseBatch(obj("steps" to buildJsonArray { add(s("tree")) })) as V025FastPolicy.BatchParse.Invalid).message)
    }

    @Test
    fun batchOnErrorPerStepAndTimeoutClamp() {
        val params = obj(
            "on_error" to s("continue"),
            "delta" to b(false),
            "timeout_ms" to n(999_999),
            "steps" to buildJsonArray {
                add(obj("method" to s("tap_node"), "params" to obj("text" to s("없는 버튼"))))
                add(obj("method" to s("tree"), "id" to s("read"), "on_error" to s("stop")))
            },
        )
        val parsed = V025FastPolicy.parseBatch(params) as V025FastPolicy.BatchParse.Valid
        assertFalse("batch 기본 on_error=continue → stopOnError=false", parsed.stopOnError)
        assertFalse("delta=false", parsed.delta)
        assertEquals(V025FastPolicy.MAX_BATCH_TIMEOUT_MS, parsed.timeoutMs)
        assertTrue("단계 기본값은 continue", parsed.steps[0].continuesOnError)
        assertFalse("단계 on_error=stop 우선", parsed.steps[1].continuesOnError)
        // 하한 클램프 · id 64자 절단
        val small = V025FastPolicy.parseBatch(
            obj("timeout_ms" to n(1), "steps" to buildJsonArray { add(obj("method" to s("tree"), "id" to s("x".repeat(200)))) }),
        ) as V025FastPolicy.BatchParse.Valid
        assertEquals(V025FastPolicy.MIN_BATCH_TIMEOUT_MS, small.timeoutMs)
        assertEquals(V025FastPolicy.MAX_STEP_ID_CHARS, small.steps[0].id!!.length)
    }

    // ── 2. screenshot maxWidth · quality ─────────────────────────────

    @Test
    fun shotOptionsSupportsMaxWidthQualityAndKeepsLegacyDefaults() {
        val def = V025FastPolicy.shotOptions(null)
        assertEquals(720, def.maxWidth)
        assertEquals(70, def.quality)
        val v025 = V025FastPolicy.shotOptions(obj("maxWidth" to n(540), "quality" to n(60)))
        assertEquals(540, v025.maxWidth)
        assertEquals(60, v025.quality)
        val legacy = V025FastPolicy.shotOptions(obj("max_w" to n(480), "q" to n(45)))
        assertEquals(480, legacy.maxWidth)
        assertEquals(45, legacy.quality)
        // 둘 다 있으면 기존 키(max_w · q) 우선
        val both = V025FastPolicy.shotOptions(obj("max_w" to n(480), "maxWidth" to n(540), "q" to n(40), "quality" to n(60)))
        assertEquals(480, both.maxWidth)
        assertEquals(40, both.quality)
        // 클램프 — 너무 작거나 큰 값은 경계로
        assertEquals(240, V025FastPolicy.shotOptions(obj("maxWidth" to n(10))).maxWidth)
        assertEquals(1440, V025FastPolicy.shotOptions(obj("maxWidth" to n(9999))).maxWidth)
        assertEquals(30, V025FastPolicy.shotOptions(obj("quality" to n(1))).quality)
        assertEquals(90, V025FastPolicy.shotOptions(obj("quality" to n(100))).quality)
        // 문자열 값은 무시(숫자만) → 기본값
        assertEquals(720, V025FastPolicy.shotOptions(obj("maxWidth" to s("540"))).maxWidth)
    }

    // ── 3. wait_for_text 매칭 ────────────────────────────────────────

    @Test
    fun findTextMatchExactBeforePartialAndExcludesPasswordAndOffscreen() {
        val t = tree(
            node(cls = "android.widget.Button", bounds = listOf(0, 0, 1200, 90), text = "노트북 케이스 할인"),
            node(cls = "android.widget.Button", bounds = listOf(0, 100, 1200, 190), text = "노트북"),
            node(cls = "android.widget.EditText", bounds = listOf(0, 200, 1200, 290), text = "노트북", f = 130), // 비밀번호 → 제외
            node(cls = "android.widget.TextView", bounds = listOf(0, 300, 0, 390), text = "노트북"), // 0크기 → 제외
            node(cls = "android.widget.TextView", bounds = listOf(0, 400, 300, 490), text = "노트북", f = 256), // offscreen → 제외
            node(cls = "android.widget.ImageButton", bounds = listOf(1000, 500, 1100, 600), desc = "검색 결과"),
        )
        // 정확 일치가 부분 일치보다 먼저(i=1)
        val exact = V025FastPolicy.findTextMatch(t, "노트북")!!
        assertEquals(1, exact.index)
        assertEquals("text_exact", exact.matchedBy)
        // exact=true → 부분 일치 무시 · 정확 후보 없으면 null
        assertNull(V025FastPolicy.findTextMatch(t, "노트북", exact = true).let { if (it?.index == 1) null else it })
        assertNull(V025FastPolicy.findTextMatch(t, "노트북 케이스", exact = true))
        val partial = V025FastPolicy.findTextMatch(t, "케이스")!!
        assertEquals(0, partial.index)
        assertEquals("text_partial", partial.matchedBy)
        // contentDescription 매칭
        val desc = V025FastPolicy.findTextMatch(t, "검색 결과")!!
        assertEquals(5, desc.index)
        assertEquals("content_description_exact", desc.matchedBy)
        // 빈 검색어 → null
        assertNull(V025FastPolicy.findTextMatch(t, "  "))
        // 비밀번호 노드(2) 는 절대 매칭되지 않는다 — 텍스트가 같아도 후보에서 빠졌다
        assertTrue(V025FastPolicy.findTextMatch(t, "노트북")!!.index != 2)
    }

    @Test
    fun nodeSummaryJsonMasksDataShapesAndHidesPasswordText() {
        val pwd = node(cls = "android.widget.EditText", bounds = listOf(0, 0, 300, 80), text = "비밀", f = 130)
        val pj = V025FastPolicy.nodeSummaryJson(3, pwd)
        assertEquals(true, (pj["password"] as JsonPrimitive).content.toBoolean())
        assertFalse("비밀번호 노드 텍스트 없음", pj.containsKey("t"))
        val masked = node(text = "연락처 010-1234-5678", bounds = listOf(0, 0, 300, 80))
        val mj = V025FastPolicy.nodeSummaryJson(4, masked)
        val mt = (mj["t"] as JsonPrimitive).content
        assertTrue("데이터 모양 마스킹: $mt", mt.contains("[redacted:phone]"))
        assertFalse("원문 숫자 없음", mt.contains("5678"))
    }

    // ── 4. treeDelta ────────────────────────────────────────────────

    @Test
    fun treeDeltaReportsAddedRemovedChangedWithMaskingAndCap() {
        val before = tree(
            node(cls = "android.widget.Button", bounds = listOf(0, 0, 200, 80), text = "뒤로가기", f = 1),
            node(cls = "android.widget.TextView", bounds = listOf(0, 100, 400, 180), text = "원래 글자"),
            node(cls = "android.widget.TextView", bounds = listOf(0, 200, 400, 280), text = "같은 노드"),
            node(cls = "android.widget.TextView", bounds = listOf(0, 300, 400, 380), text = "사라질 노드"),
            node(cls = "android.widget.TextView", bounds = listOf(0, 400, 400, 480), text = "꼬리"),
        )
        val after = tree(
            node(cls = "android.widget.Button", bounds = listOf(0, 0, 200, 80), text = "뒤로가기", f = 1),
            node(cls = "android.widget.TextView", bounds = listOf(0, 100, 400, 180), text = "바뀐 글자 010-1234-5678"),
            node(cls = "android.widget.TextView", bounds = listOf(0, 200, 400, 280), text = "같은 노드"),
            node(cls = "android.widget.EditText", bounds = listOf(0, 300, 400, 380), text = "새 입력", f = 2),
        )
        val d = V025FastPolicy.treeDelta(before, after)
        assertEquals(true, (d["changed"] as JsonPrimitive).content.toBoolean())
        assertEquals(2, (d["changed_count"] as JsonPrimitive).content.toInt())
        assertEquals(0, (d["added_count"] as JsonPrimitive).content.toInt())
        assertEquals(1, (d["removed_count"] as JsonPrimitive).content.toInt())
        assertEquals(5, (d["before_count"] as JsonPrimitive).content.toInt())
        assertEquals(4, (d["after_count"] as JsonPrimitive).content.toInt())
        val changedNodes = d["changed_nodes"] as JsonArray
        assertEquals(2, changedNodes.size)
        val changed = changedNodes[0] as JsonObject
        assertEquals(1, (changed["i"] as JsonPrimitive).content.toInt())
        val fields = (changed["fields"] as JsonArray).map { (it as JsonPrimitive).content }
        assertTrue("텍스트 변경 필드", "t" in fields)
        val ct = (changed["t"] as JsonPrimitive).content
        assertTrue("델타도 데이터 모양 마스킹: $ct", ct.contains("[redacted:phone]"))
        // i=3 — TextView → EditText(편집 가능) 으로 바뀜
        val third = changedNodes[1] as JsonObject
        assertEquals(3, (third["i"] as JsonPrimitive).content.toInt())
        assertTrue("클래스 변경 필드", (third["fields"] as JsonArray).map { (it as JsonPrimitive).content }.contains("cls"))
        val removed = d["removed"] as JsonArray
        assertEquals(1, removed.size)
        assertEquals(4, ((removed[0] as JsonObject)["i"] as JsonPrimitive).content.toInt())
        assertEquals(0, (d["added"] as JsonArray).size)
        assertEquals(false, (d["truncated"] as JsonPrimitive).content.toBoolean())
        // after 가 더 길면 꼬리 색인이 added 로 (before 3개 · after 4개 → i=3 added)
        val before3 = tree(
            node(text = "가"), node(text = "나"), node(text = "다"),
        )
        val after4 = tree(
            node(text = "가"), node(text = "나"), node(text = "다"), node(text = "라"),
        )
        val dPlus = V025FastPolicy.treeDelta(before3, after4)
        assertEquals(0, (dPlus["changed_count"] as JsonPrimitive).content.toInt())
        assertEquals(1, (dPlus["added_count"] as JsonPrimitive).content.toInt())
        assertEquals(0, (dPlus["removed_count"] as JsonPrimitive).content.toInt())
        assertEquals(3, (((dPlus["added"] as JsonArray)[0] as JsonObject)["i"] as JsonPrimitive).content.toInt())
        // 비밀번호 노드 텍스트는 델타에도 싣지 않는다
        val pwdBefore = tree(node(cls = "android.widget.EditText", text = "****", f = 130))
        val pwdAfter = tree(node(cls = "android.widget.EditText", text = "****", f = 130, bounds = listOf(0, 0, 100, 50)))
        val pd = V025FastPolicy.treeDelta(pwdBefore, pwdAfter)
        val pChanged = (pd["changed_nodes"] as JsonArray)[0] as JsonObject
        assertFalse("비밀번호 텍스트 없음", pChanged.containsKey("t"))
        assertTrue((pChanged["password"] as JsonPrimitive).content.toBoolean())
    }

    @Test
    fun treeDeltaUnchangedIsEmptyAndCapTruncates() {
        val same = tree(node(text = "그대로"), node(text = "둘째"))
        val d = V025FastPolicy.treeDelta(same, same)
        assertEquals(false, (d["changed"] as JsonPrimitive).content.toBoolean())
        assertEquals(0, (d["added_count"] as JsonPrimitive).content.toInt())
        assertEquals(0, (d["changed_count"] as JsonPrimitive).content.toInt())
        // 45개 추가 → 목록은 40개로 자르고 개수는 정확히 45 · truncated=true
        val bigAfter = TreeSnapshot(
            nodes = (0 until 45).map { node(bounds = listOf(0, it * 10, 100, it * 10 + 9), text = "n$it") },
            packageChain = listOf("com.towneers.www"), truncated = false, rootPackage = "com.towneers.www",
        )
        val d2 = V025FastPolicy.treeDelta(tree(), bigAfter)
        assertEquals(45, (d2["added_count"] as JsonPrimitive).content.toInt())
        assertEquals(V025FastPolicy.DELTA_MAX_ITEMS, (d2["added"] as JsonArray).size)
        assertEquals(true, (d2["truncated"] as JsonPrimitive).content.toBoolean())
        // maxItems 작게 — 1개만
        val d3 = V025FastPolicy.treeDelta(tree(), bigAfter, maxItems = 1)
        assertEquals(1, (d3["added"] as JsonArray).size)
        assertEquals(45, (d3["added_count"] as JsonPrimitive).content.toInt())
    }

    // ── 5. 정밀 node 타깃팅 ─────────────────────────────────────────

    @Test
    fun nodePolicyRolesResourceIdContentDescAndFilter() {
        val edit = node(cls = "android.widget.EditText", id = "com.towneers.www:id/search-focusable-input", f = 2)
        val button = node(cls = "android.widget.Button", f = 1)
        val check = node(cls = "android.widget.CheckBox", f = 1)
        val switchNode = node(cls = "android.widget.Switch", f = 1)
        val text = node(cls = "android.widget.TextView", text = "가격")
        val image = node(cls = "android.widget.ImageView", desc = "사진")
        assertEquals("editable", V025NodePolicy.roleOf(edit))
        assertEquals("button", V025NodePolicy.roleOf(button))
        assertEquals("checkbox", V025NodePolicy.roleOf(check))
        assertEquals("switch", V025NodePolicy.roleOf(switchNode))
        assertEquals("text", V025NodePolicy.roleOf(text))
        assertEquals("image", V025NodePolicy.roleOf(image))
        // role 매칭
        assertTrue(V025NodePolicy.matchesRole(edit, "editable"))
        assertFalse(V025NodePolicy.matchesRole(edit, "button"))
        assertTrue("any 는 전부", V025NodePolicy.matchesRole(text, "any"))
        assertTrue("role 없음 → 조건 없음", V025NodePolicy.matchesRole(text, null))
        assertTrue(V025NodePolicy.matchesRole(button, "button"))
        assertFalse("editable 은 button 이 아니다", V025NodePolicy.matchesRole(edit, "button"))
        // resourceId — 전체 id · 꼬리 조각 모두
        assertTrue(V025NodePolicy.matchesResourceId(edit, "search-focusable-input"))
        assertTrue(V025NodePolicy.matchesResourceId(edit, "com.towneers.www:id/search-focusable-input"))
        assertTrue(V025NodePolicy.matchesResourceId(edit, "SEARCH-FOCUSABLE-INPUT"))
        assertFalse(V025NodePolicy.matchesResourceId(edit, "search"))
        assertFalse(V025NodePolicy.matchesResourceId(button, "search-focusable-input"))
        assertTrue("빈 id 조건 없음", V025NodePolicy.matchesResourceId(button, null))
        // contentDesc
        assertTrue(V025NodePolicy.matchesContentDesc(image, "사진"))
        assertTrue(V025NodePolicy.matchesContentDesc(image, "사진", exact = true))
        assertFalse(V025NodePolicy.matchesContentDesc(image, "음식"))
        assertTrue(V025NodePolicy.matchesContentDesc(image, "사"))
        // 필터 — 아무 조건도 없으면 null(기존 동작)
        assertNull(V025NodePolicy.candidateFilter(null, null, null))
        val f = V025NodePolicy.candidateFilter("button", "search", null)!!
        assertFalse("button & id=search → edit 불일치", f(edit))
        val f2 = V025NodePolicy.candidateFilter("editable", "search-focusable-input", null)!!
        assertTrue(f2(edit))
        assertFalse(f2(button))
        val fj = V025NodePolicy.filterJson("editable", "search-focusable-input", null)!!
        assertEquals("editable", (fj["role"] as JsonPrimitive).content)
        assertEquals("search-focusable-input", (fj["resourceId"] as JsonPrimitive).content)
        assertNull(V025NodePolicy.filterJson(null, " ", null))
        // role 허용 목록
        assertTrue(V025NodePolicy.isValidRole("BUTTON"))
        assertFalse(V025NodePolicy.isValidRole("slider"))
        assertTrue(V025NodePolicy.isValidRole(null))
    }

    @Test
    fun resolveTapNodeWithResourceIdDescRoleEditableAndIndexFilter() {
        val t = tree(
            node(cls = "android.widget.EditText", bounds = listOf(228, 142, 1095, 315), text = "노트북", id = "search-focusable-input", f = 19),
            node(cls = "android.widget.Button", bounds = listOf(60, 322, 1263, 495), desc = "노트북", f = 1),
            node(cls = "android.widget.Button", bounds = listOf(60, 487, 1263, 660), desc = "게이밍노트북", f = 1),
            node(cls = "android.widget.CheckBox", bounds = listOf(1100, 600, 1440, 700), id = "flea:filter:price", desc = "가격", f = 1),
        )
        // 기존: prefer=actionable → i=1 Button (EditText 배제)
        val base = V024TargetPolicy.resolveTapNode(t, text = "노트북")
        assertTrue(base.ok)
        assertEquals(1, base.index)
        // resourceId 필터 — EditText 를 명시 지정(role=editable 이면 기본 prefer 도 editable 로)
        val byId = V024TargetPolicy.resolveTapNode(
            t, text = "노트북", role = "editable",
            candidateFilter = V025NodePolicy.candidateFilter("editable", "search-focusable-input", null),
        )
        assertTrue(byId.ok)
        assertEquals(0, byId.index)
        // role 필터 — button 만: EditText 가 exact 라도 제외되고 Button(부분) 선택
        val byRole = V024TargetPolicy.resolveTapNode(t, text = "노트북", candidateFilter = V025NodePolicy.candidateFilter("button", null, null))
        assertTrue(byRole.ok)
        assertEquals(1, byRole.index)
        // contentDesc 필터 — desc 가 "가격" 인 CheckBox
        val byDesc = V024TargetPolicy.resolveTapNode(t, desc = "가격", candidateFilter = V025NodePolicy.candidateFilter(null, null, "가격"))
        assertTrue(byDesc.ok)
        assertEquals(3, byDesc.index)
        assertEquals("content_description_exact", byDesc.matchedBy)
        // 필터에 맞는 후보 없음 → node_not_found
        val none = V024TargetPolicy.resolveTapNode(t, text = "노트북", candidateFilter = V025NodePolicy.candidateFilter(null, "no-such-id", null))
        assertFalse(none.ok)
        assertEquals(V024TargetPolicy.NODE_NOT_FOUND, none.reason)
        // index 경로 + 필터 불일치 → target_changed
        val idxMismatch = V024TargetPolicy.resolveTapNode(t, index = 0, candidateFilter = V025NodePolicy.candidateFilter("button", null, null))
        assertFalse(idxMismatch.ok)
        assertEquals(V024TargetPolicy.TARGET_CHANGED, idxMismatch.reason)
        val idxOk = V024TargetPolicy.resolveTapNode(t, index = 0, role = "editable", candidateFilter = V025NodePolicy.candidateFilter("editable", null, null))
        assertTrue(idxOk.ok)
        assertEquals(0, idxOk.index)
        // 확장 요청 판별 — v0.2.5 키
        assertTrue(V024TargetPolicy.isExtendedTapRequest(obj("role" to s("button"))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(obj("resourceId" to s("x"))))
        assertTrue(V024TargetPolicy.isExtendedTapRequest(obj("contentDesc" to s("가격"))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(obj("text" to s("x"), "resourceId" to s("search-focusable-input"))))
        assertTrue(V024TargetPolicy.isTargetedTypeRequest(obj("text" to s("x"), "contentDesc" to s("검색"))))
        assertFalse(V024TargetPolicy.isTargetedTypeRequest(obj("text" to s("x"))))
    }

    @Test
    fun resolveEditableTargetFoundNotFoundAmbiguous() {
        val t = tree(
            node(cls = "android.widget.EditText", bounds = listOf(228, 142, 1068, 315), id = "search-focusable-input", f = 19),
            node(cls = "android.widget.EditText", bounds = listOf(100, 800, 1300, 950), id = "flea:price:min", desc = "최소 금액", f = 2),
            node(cls = "android.widget.EditText", bounds = listOf(100, 970, 1300, 1120), id = "flea:price:max", desc = "최대 금액", f = 2),
            node(cls = "android.widget.EditText", bounds = listOf(100, 1200, 1300, 1350), id = "flea:price:max2", desc = "최대 금액", f = 2),
            node(cls = "android.widget.EditText", bounds = listOf(100, 1400, 1300, 1550), id = "secret", f = 130), // 비밀번호 → 제외
        )
        val found = V025NodePolicy.resolveEditableTarget(t, "search-focusable-input", null)
        assertTrue(found is V025NodePolicy.EditablePick.Found)
        assertEquals(0, (found as V025NodePolicy.EditablePick.Found).index)
        val byDesc = V025NodePolicy.resolveEditableTarget(t, "flea:price:min", "최소 금액")
        assertEquals(1, (byDesc as V025NodePolicy.EditablePick.Found).index)
        val ambiguous = V025NodePolicy.resolveEditableTarget(t, null, "최대 금액")
        assertTrue(ambiguous is V025NodePolicy.EditablePick.Ambiguous)
        assertEquals(2, (ambiguous as V025NodePolicy.EditablePick.Ambiguous).candidates)
        val notFound = V025NodePolicy.resolveEditableTarget(t, "no-such-id", null)
        assertEquals(V025NodePolicy.EditablePick.NotFound, notFound)
        // 비밀번호 필드는 resourceId 가 맞아도 절대 고르지 않는다
        assertEquals(V025NodePolicy.EditablePick.NotFound, V025NodePolicy.resolveEditableTarget(t, "secret", null))
    }

    @Test
    fun sameInputTargetRequiresSameClassIdBoundsFocusText() {
        val a = node(cls = "android.widget.EditText", bounds = listOf(228, 142, 1068, 315), id = "search-focusable-input", text = "노트북", f = 19)
        val same = a.copy()
        assertTrue(V025NodePolicy.sameInputTarget(a, same))
        assertFalse("포커스 아님", V025NodePolicy.sameInputTarget(a, same.copy(isFocused = false)))
        assertFalse("경계 바뀜(키보드 상승)", V025NodePolicy.sameInputTarget(a, same.copy(bounds = RectX(228f, 100f, 1068f, 315f))))
        assertFalse("텍스트 바뀜", V025NodePolicy.sameInputTarget(a, same.copy(text = "노트북2")))
        assertFalse("다른 칸(id)", V025NodePolicy.sameInputTarget(a, same.copy(viewId = "other-input")))
        assertFalse("다른 클래스", V025NodePolicy.sameInputTarget(a, same.copy(className = "android.widget.TextView")))
    }

    // ── 6. 오류 코드 매핑 ────────────────────────────────────────────

    @Test
    fun v025ErrorCodeMapping() {
        assertEquals(Protocol.Errors.INVALID_PARAMS, V025FastPolicy.errorCode(V025FastPolicy.INVALID_STEP))
        assertEquals(Protocol.Errors.INVALID_PARAMS, V025FastPolicy.errorCode(V025FastPolicy.BATCH_EMPTY))
        assertEquals(Protocol.Errors.INVALID_PARAMS, V025FastPolicy.errorCode(V025FastPolicy.TOO_MANY_STEPS))
        assertEquals(Protocol.Errors.INVALID_PARAMS, V025FastPolicy.errorCode(V025FastPolicy.NESTED_BATCH))
        assertEquals(Protocol.Errors.NOT_ALLOWED, V025FastPolicy.errorCode(V025FastPolicy.WAIT_TIMEOUT))
        assertEquals(Protocol.Errors.NOT_ALLOWED, V025FastPolicy.errorCode(V025FastPolicy.BATCH_TIMEOUT))
        assertEquals("wait_timeout", V025FastPolicy.WAIT_TIMEOUT)
        assertEquals("batch_timeout", V025FastPolicy.BATCH_TIMEOUT)
        // V024Contract.SEMANTIC_ERRORS(53개 계약)는 v0.2.5 에서 손대지 않는다
        assertEquals(53, V024Contract.SEMANTIC_ERRORS.size)
    }
}
