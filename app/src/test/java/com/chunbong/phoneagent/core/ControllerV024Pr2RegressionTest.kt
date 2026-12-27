package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.4 **PR-2 — 전경·취소 보강** 회귀 테스트 (기존 515 + PR-1 22 와 분리 집계 · `ControllerV024Pr2RegressionTest`).
 *
 * 범위(plan PR-2 · CONTRACTS.md §3.2·§3.3·§3.9 · 감사 X17·X21·X25·X30):
 *  · `onWindowChanged` expected_package 이탈 즉시 epoch 취소 · 4012 고정 · IME 창 오탐 제외 · 복귀 유예 0
 *  · `handleTree` / `handleScreenshot` 직렬화 전 전경 재검사(이탈 시 노드·픽셀 직렬화 0 · 4012)
 *  · 관찰 메타 `doc_generation`(X17) · `windows[]`/`window_id`/`display_id`(X21) · 복수 창 모호성 차단
 *  · 잠금 상태 세션 시작 차단(X25 후반) · 브리지/컨트롤러 롱폴 반환 직전 잠금·소유권·세션 재확인(X30)
 *  · 실제 구현·검증 키만 `IMPLEMENTED_CAPABILITIES` 활성 · 컨트롤러/서비스/브리지 배선 소스 대조
 */
class ControllerV024Pr2RegressionTest {

    private fun src(rel: String) = File("src/main/java/com/chunbong/phoneagent/$rel").readText()
    private fun controllerSrc() = src("service/AgentController.kt")
    private fun serviceSrc() = src("service/AgentAccessibilityService.kt")
    private fun bridgeSrc() = File("../bridge/phone_agent_bridge.py").readText()
    private fun doc(rel: String) = File("../docs/$rel").readText()

    private val expected = listOf("com.towneers.www")

    // ── 1. 전경 정책 (foreground_abort · IME 예외 · 복귀 유예 0) ──────────────

    @Test
    fun foregroundEvaluatesExpectedOkAndForeignEscapeAbort() {
        val ok = V024GuardPolicy.evaluateForeground(expected, actual = "com.towneers.www")
        assertFalse(ok.abort)
        assertEquals(V024GuardPolicy.CODE_OK, ok.code)
        assertTrue(ok.allowed)

        // 전경 이탈 — 즉시 ABORT(복귀 유예 0 · 사유 코드 foreground_escaped)
        val escaped = V024GuardPolicy.evaluateForeground(expected, actual = "com.pickle.client")
        assertTrue(escaped.abort)
        assertEquals("foreground_escaped", escaped.code)
        assertEquals(V024Contract.FOREGROUND_ESCAPED, escaped.code)
        assertEquals("com.pickle.client", escaped.actual)

        // 구형(v0.2.3) 세션 — expected_package 없음 → 전경 제한 없음(하위 호환)
        val legacy = V024GuardPolicy.evaluateForeground(emptyList(), actual = "com.pickle.client")
        assertFalse(legacy.abort)
        assertEquals(V024GuardPolicy.CODE_OK, legacy.code)
    }

    @Test
    fun foregroundAllowsImeWindowOnlyWhenActiveAppIsExpected() {
        // IME 창이지만 실제 앱 창(active)이 허용 패키지 → 오탐 아님(allow_ime_window · abort=false)
        val imeAllowed = V024GuardPolicy.evaluateForeground(
            expected,
            actual = "com.samsung.android.honeyboard",
            windowKind = V024GuardPolicy.WINDOW_KIND_IME,
            activeAppPackage = "com.towneers.www",
        )
        assertFalse(imeAllowed.abort)
        assertEquals(V024GuardPolicy.CODE_ALLOW_IME_WINDOW, imeAllowed.code)

        // 키보드 패키지를 허용 목록에 넣는 식으로 통과시키지 않는다 — 실제 앱 창이 허용 밖이면 ABORT
        val imeOnForeign = V024GuardPolicy.evaluateForeground(
            expected,
            actual = "com.samsung.android.honeyboard",
            windowKind = V024GuardPolicy.WINDOW_KIND_IME,
            activeAppPackage = "com.pickle.client",
        )
        assertTrue(imeOnForeign.abort)
        assertEquals("foreground_escaped", imeOnForeign.code)

        // 실제 앱 창 패키지가 없으면(불명) IME 라도 ABORT(fail-closed)
        val imeUnknown = V024GuardPolicy.evaluateForeground(
            expected,
            actual = "com.samsung.android.honeyboard",
            windowKind = V024GuardPolicy.WINDOW_KIND_IME,
            activeAppPackage = null,
        )
        assertTrue(imeUnknown.abort)

        // 일반 앱 창(IME 아님)은 activeAppPackage 가 허용이어도 실제 패키지가 밖이면 ABORT
        val appForeign = V024GuardPolicy.evaluateForeground(
            expected,
            actual = "com.pickle.client",
            windowKind = V024GuardPolicy.WINDOW_KIND_APP,
            activeAppPackage = "com.towneers.www",
        )
        assertTrue(appForeign.abort)
    }

    @Test
    fun foregroundFailsClosedWhenActualIsUnknown() {
        // 전경을 확인할 수 없으면(null·빈 문자열) 허용 아님 — ABORT
        assertTrue(V024GuardPolicy.evaluateForeground(expected, actual = null).abort)
        assertTrue(V024GuardPolicy.evaluateForeground(expected, actual = "").abort)
        assertEquals("foreground_escaped", V024GuardPolicy.evaluateForeground(expected, actual = null).code)
        // 다중 허용 패키지 중 하나면 OK
        val multi = V024GuardPolicy.evaluateForeground(listOf("com.towneers.www", "com.kakao.talk"), actual = "com.kakao.talk")
        assertFalse(multi.abort)
    }

    @Test
    fun foregroundBootstrapAllowsOpenOnlyAndUnknownAfterThreeReads() {
        // BOOTSTRAP: 아직 열지 않으면 열기 전 관찰 경로(abort 아님)
        val before = V024GuardPolicy.evaluateForeground(
            expected, actual = "com.sec.android.app.launcher",
            phase = V024GuardPolicy.PHASE_BOOTSTRAP, opened = false,
        )
        assertFalse(before.abort)
        assertEquals("bootstrap_allow_open_only", before.code)
        // open_app 뒤 제한 재관찰(3회) 안에는 대기(abort 아님)
        val waiting = V024GuardPolicy.evaluateForeground(
            expected, actual = "com.sec.android.app.launcher",
            phase = V024GuardPolicy.PHASE_BOOTSTRAP, opened = true, bootstrapReads = 2,
        )
        assertFalse(waiting.abort)
        assertEquals("bootstrap_wait", waiting.code)
        // 3회를 넘겨도 대상 앱이 전경이 아니면 foreground_unknown(abort)
        val unknown = V024GuardPolicy.evaluateForeground(
            expected, actual = "com.sec.android.app.launcher",
            phase = V024GuardPolicy.PHASE_BOOTSTRAP, opened = true, bootstrapReads = V024GuardPolicy.MAX_BOOTSTRAP_READS,
        )
        assertTrue(unknown.abort)
        assertEquals("foreground_unknown", unknown.code)
        // 대상 앱이 전경이면 BOOTSTRAP 이든 아니든 OK
        assertFalse(
            V024GuardPolicy.evaluateForeground(
                expected, actual = "com.towneers.www",
                phase = V024GuardPolicy.PHASE_BOOTSTRAP, opened = true,
            ).abort,
        )
    }

    // ── 2. X21 복수 창 결합 · 관찰 메타 ─────────────────────────────────────

    private fun win(id: Int, display: Int, pkg: String, type: String = "application", focused: Boolean = false) =
        V024GuardPolicy.WindowMeta(windowId = id, displayId = display, packageName = pkg, type = type, focused = focused)

    @Test
    fun windowMetaJsonRoundTripAndShape() {
        val w = win(11, 0, "com.towneers.www", focused = true)
        val json = w.toJson()
        assertEquals(11, json["window_id"]!!.jsonPrimitive.int)
        assertEquals(0, json["display_id"]!!.jsonPrimitive.int)
        assertEquals("com.towneers.www", json["package"]!!.jsonPrimitive.content)
        assertEquals("application", json["type"]!!.jsonPrimitive.content)
        assertTrue(json["focused"]!!.jsonPrimitive.boolean)
        // 직렬화 → 파싱 왕복
        val parsed = V024GuardPolicy.WindowMeta.parse(json)!!
        assertEquals(w, parsed)
        // 목록 키 names — windows[] 원소는 정확히 5키
        assertEquals(setOf("window_id", "display_id", "package", "type", "focused"), json.keys)
        // 잘못된 원소(null·window_id 없음)는 버린다
        assertNull(V024GuardPolicy.WindowMeta.parse(null))
        assertNull(V024GuardPolicy.WindowMeta.parse(JsonObject(mapOf("display_id" to JsonPrimitive(0)))))
        val list = V024GuardPolicy.WindowMeta.parseList(
            JsonArray(listOf(json, JsonPrimitive("nope"), JsonObject(mapOf("display_id" to JsonPrimitive(1))))),
        )
        assertEquals(listOf(w), list)
        // windowsJson — 배열로 실린다
        val arr = V024GuardPolicy.windowsJson(listOf(w, win(12, 2, "com.towneers.www")))
        assertEquals(2, arr.size)
        assertEquals(12, arr[1].jsonObject["window_id"]!!.jsonPrimitive.int)
        assertEquals(2, arr[1].jsonObject["display_id"]!!.jsonPrimitive.int)
    }

    @Test
    fun windowBindingBlocksAmbiguousMultiWindowAndBindsSingleAppWindow() {
        // 앱 창 1개 — 첫 관찰에서 그 창으로 결합
        val single = listOf(win(11, 0, "com.towneers.www"), win(5, 0, "com.samsung.android.honeyboard", type = "input_method"))
        assertEquals(11 to 0, V024GuardPolicy.bindWindow(single))
        assertNull(V024GuardPolicy.windowBindingVerdict(single, boundWindow = 11 to 0))

        // 앱 창 2개(분할·다른 디스플레이) — 결합 불가 → ambiguous_window(양쪽 다 차단)
        val two = listOf(win(11, 0, "com.towneers.www"), win(12, 2, "com.towneers.www"))
        assertNull("복수 앱 창은 자동 결합하지 않는다", V024GuardPolicy.bindWindow(two))
        assertEquals("ambiguous_window", V024GuardPolicy.windowBindingVerdict(two, boundWindow = null))
        // 이미 결합한 창이 있고 두 창 중 정확히 하나와 일치하면 허용(그 창만)
        assertNull(V024GuardPolicy.windowBindingVerdict(two, boundWindow = 11 to 0))
        // 같은 window_id 라도 display_id 가 다르면 일치 아님
        assertEquals("ambiguous_window", V024GuardPolicy.windowBindingVerdict(two, boundWindow = 11 to 2))
        // 두 창이 같은 (id, display) 로 겹치면(비정상) 유일하지 않아 차단
        val dup = listOf(win(11, 0, "com.towneers.www"), win(11, 0, "com.towneers.www"))
        assertEquals("ambiguous_window", V024GuardPolicy.windowBindingVerdict(dup, boundWindow = 11 to 0))

        // IME·오버레이 창은 후보에서 제외된다
        val imeOverlay = listOf(
            win(11, 0, "com.towneers.www"),
            win(5, 0, "com.samsung.android.honeyboard", type = "input_method"),
            win(9, 0, "com.android.systemui", type = "overlay"),
        )
        assertEquals(1, V024GuardPolicy.appWindows(imeOverlay).size)
        assertEquals(11 to 0, V024GuardPolicy.bindWindow(imeOverlay))
        assertNull(V024GuardPolicy.windowBindingVerdict(imeOverlay, boundWindow = 11 to 0))
    }

    @Test
    fun windowBindingRejectsChangedBoundWindow() {
        // 결합한 창이 바뀌면(앱 창 1개가 다른 창 id 가 됨) 재결합 전까지 ambiguous_window
        val changed = listOf(win(21, 0, "com.towneers.www"))
        assertEquals("ambiguous_window", V024GuardPolicy.windowBindingVerdict(changed, boundWindow = 11 to 0))
        // 앱 창이 0개면 차단하지 않는다(관찰 불가 — 기존 가드가 처리)
        assertNull(V024GuardPolicy.windowBindingVerdict(emptyList(), boundWindow = 11 to 0))
        assertEquals("ambiguous_window", V024GuardPolicy.CODE_AMBIGUOUS_WINDOW)
        // 의미 오류 어휘에 이미 등록(PR-1)
        assertTrue("ambiguous_window" in V024Contract.SEMANTIC_ERRORS)
    }

    // ── 3. X17 웹뷰 문서 세대 ────────────────────────────────────────────────

    private fun docNode(cls: String, id: String, bounds: List<Int>, depth: Int, text: String = "", desc: String = "") =
        V024GuardPolicy.DocNode(className = cls, viewId = id, bounds = bounds, depth = depth, text = text, description = desc)

    private fun webviewDoc(html: String) = listOf(
        docNode("android.webkit.WebView", "com.towneers.www:id/webview", listOf(0, 0, 100, 200), 1),
        docNode("android.view.View", "search-input", listOf(10, 10, 90, 30), 2, text = html),
    )

    private fun nativeDoc() = listOf(
        docNode("android.widget.EditText", "com.towneers.www:id/search-focusable-input", listOf(10, 10, 90, 30), 2, text = "노트북"),
    )

    @Test
    fun docGenerationNullForNativeTreeAndStableForSameWebviewDoc() {
        // 네이티브(당근 검색창) — 웹뷰 아님 → doc_generation 없음(null · 양성 대조)
        assertFalse(V024GuardPolicy.isWebview(nativeDoc()))
        assertNull(V024GuardPolicy.docGeneration(nativeDoc()))
        // 웹뷰 — 같은 문서면 같은 세대
        val d1 = V024GuardPolicy.docGeneration(webviewDoc("노트북 검색"))
        val d1again = V024GuardPolicy.docGeneration(webviewDoc("노트북 검색"))
        assertNotNull(d1)
        assertTrue(d1!!.startsWith("doc-"))
        // 해시 앞 16자 — 원문 텍스트가 그대로 들어가지 않는다
        assertEquals("doc-".length + 16, d1.length)
        assertFalse(d1.contains("노트북"))
        assertEquals(d1, d1again)
        // viewId 에 webview 표식이 있어도 웹뷰로 인식
        assertTrue(V024GuardPolicy.isWebviewNode("android.view.View", "com.x:id/myWebViewContainer"))
    }

    @Test
    fun docGenerationChangesWhenWebviewDocumentSwapped() {
        val d1 = V024GuardPolicy.docGeneration(webviewDoc("노트북 검색"))
        val d2 = V024GuardPolicy.docGeneration(webviewDoc("다른 서비스 문서"))
        assertNotNull(d1)
        assertNotNull(d2)
        assertNotEquals("문서가 바뀌면 세대가 달라진다(X17)", d1, d2)
        // 같은 문서인데 구조가 바뀌어도 세대가 달라진다
        val restructured = listOf(
            docNode("android.webkit.WebView", "com.towneers.www:id/webview", listOf(0, 0, 100, 200), 1),
            docNode("android.view.View", "other-field", listOf(10, 40, 90, 60), 2, text = "노트북 검색"),
        )
        assertNotEquals(d1, V024GuardPolicy.docGeneration(restructured))
    }

    @Test
    fun webviewWriteVerdictBlocksUnapprovedOrChangedDocAndAllowsNative() {
        val doc1 = V024GuardPolicy.docGeneration(webviewDoc("doc-1"))!!
        val doc2 = V024GuardPolicy.docGeneration(webviewDoc("doc-2"))!!
        // 네이티브 검색창은 세대 없이 허용
        assertNull(V024GuardPolicy.webviewWriteVerdict(nativeDoc(), approvedDocGeneration = null))
        assertNull(V024GuardPolicy.webviewWriteVerdict(nativeDoc(), approvedDocGeneration = doc1))
        // 웹뷰 + 승인 세대 일치 → 허용
        assertNull(V024GuardPolicy.webviewWriteVerdict(webviewDoc("doc-1"), approvedDocGeneration = doc1))
        // 웹뷰 + 승인 세대 없음 → webview_document_unverified
        assertEquals("webview_document_unverified", V024GuardPolicy.webviewWriteVerdict(webviewDoc("doc-1"), approvedDocGeneration = null))
        // 웹뷰 + 문서 교체(doc-1 → doc-2) → webview_document_unverified
        assertEquals("webview_document_unverified", V024GuardPolicy.webviewWriteVerdict(webviewDoc("doc-2"), approvedDocGeneration = doc1))
        assertNotEquals(doc1, doc2)
        assertTrue("webview_document_unverified" in V024Contract.SEMANTIC_ERRORS)
    }

    // ── 4. 세션 epoch 별 가드 상태 ──────────────────────────────────────────

    @Test
    fun guardEscapeBlocksUiCommandsUntilNewSessionStartOrEnd() {
        val g = ForegroundGuard()
        g.onSessionStart(epoch = 3, expectedPackage = expected)
        assertFalse(g.isAborted())
        // 이탈 확정 — 4012 사유 고정 · 복귀 유예 0
        val esc = g.recordEscape(epoch = 3, expected = expected, actual = "com.pickle.client", atStep = "window_changed")
        assertTrue(g.isAborted())
        assertEquals(3L, esc.epoch)
        assertEquals("com.pickle.client", esc.actual)
        assertEquals("window_changed", esc.atStep)
        // UI·관찰 명령 전부 차단
        for (m in listOf("tree", "screenshot", "tap", "tap_node", "type_text", "swipe", "key", "open_app")) {
            assertTrue("이탈 뒤 $m 차단", g.blocksCommand(m))
        }
        assertEquals(0, V024Contract.FOREGROUND_RETURN_GRACE_COMMANDS)
        // 조회·세션 제어는 허용(상태 확인·새 계약)
        for (m in listOf("session_start", "session_end", "session_status", "status", "stop", "hello", "stream_state", "stream_stop")) {
            assertFalse("$m 은 차단 아님", g.blocksCommand(m))
        }
        // 새 session_start(새 epoch) — 이탈 차단 해제·창·문서 결합 초기화
        g.bindWindowIfNeeded(listOf(win(11, 0, "com.towneers.www")))
        g.bindDocGenerationIfNeeded("doc-1")
        g.onSessionStart(epoch = 4, expectedPackage = expected)
        assertFalse(g.isAborted())
        assertNull(g.escape)
        assertNull(g.boundWindow)
        assertNull(g.approvedDocGeneration)
        assertEquals(4L, g.epoch)
        // session_end 로도 해제(정상 종료)
        g.recordEscape(4, expected, "com.pickle.client", "tree")
        assertTrue(g.isAborted())
        g.onSessionEnd()
        assertFalse(g.isAborted())
        assertFalse(g.blocksCommand("tree"))
    }

    @Test
    fun guardBindWindowAndDocAreFixedOncePerSession() {
        val g = ForegroundGuard()
        g.onSessionStart(epoch = 1, expectedPackage = expected)
        // 첫 관찰 — 단일 앱 창 결합
        assertEquals(11 to 0, g.bindWindowIfNeeded(listOf(win(11, 0, "com.towneers.www"))))
        // 이후 복수 창이 되어도 결합은 유지 — 결합 창과 정확히 1개 일치하면 허용
        val two = listOf(win(11, 0, "com.towneers.www"), win(12, 2, "com.towneers.www"))
        assertEquals(11 to 0, g.bindWindowIfNeeded(two))
        assertNull(g.windowVerdict(two))
        // 결합 창이 사라진 화면은 ambiguous_window
        assertEquals("ambiguous_window", g.windowVerdict(listOf(win(12, 2, "com.towneers.www"))))

        // X17 — 첫 웹뷰 관찰에서 문서 세대 고정(이후 다른 세대가 와도 재승인하지 않는다)
        val doc1 = g.bindDocGenerationIfNeeded("doc-1")
        assertEquals("doc-1", doc1)
        assertEquals("doc-1", g.bindDocGenerationIfNeeded("doc-2"))
        // 실제 다이제스트 흐름 — 처음 본 웹뷰 문서 세대를 승인하고, 다른 문서 쓰기는 차단한다
        val g3 = ForegroundGuard()
        g3.onSessionStart(epoch = 1, expectedPackage = expected)
        val realDoc1 = V024GuardPolicy.docGeneration(webviewDoc("doc-1"))!!
        assertEquals(realDoc1, g3.bindDocGenerationIfNeeded(realDoc1))
        assertNull(g3.docWriteVerdict(webviewDoc("doc-1")))
        assertEquals("webview_document_unverified", g3.docWriteVerdict(webviewDoc("doc-2")))
        // 웹뷰 아닌 관찰은 문서 세대를 만들지 않는다 (g2 리터럴 제거 — 아래 g2 그대로 사용)
        val g2 = ForegroundGuard()
        g2.onSessionStart(epoch = 1, expectedPackage = expected)
        assertNull(g2.bindDocGenerationIfNeeded(null))
        assertNull(g2.approvedDocGeneration)
    }

    // ── 5. X25 후반 · X30 · 4012 epoch_invalidated ─────────────────────────

    @Test
    fun sessionStartBlockCodeBlocksLockedAndScreenOff() {
        assertEquals("locked", V024GuardPolicy.sessionStartBlockCode(locked = true, interactive = true))
        assertEquals("locked", V024GuardPolicy.sessionStartBlockCode(locked = true, interactive = false))
        assertEquals("screen_off", V024GuardPolicy.sessionStartBlockCode(locked = false, interactive = false))
        assertNull(V024GuardPolicy.sessionStartBlockCode(locked = false, interactive = true))
    }

    @Test
    fun foregroundEscapedCarriesEpochInvalidatedFlag() {
        val resp = Protocol.foregroundEscaped(
            id = "cmd-1",
            expected = expected,
            actual = "com.pickle.client",
            atStep = "window_changed",
            epochInvalidated = true,
        )
        val err = resp.error!!
        assertEquals(Protocol.Errors.FOREGROUND_ESCAPED, err.code)
        assertEquals("foreground_escaped", err.message)
        val data = err.data!!
        assertTrue(data["epoch_invalidated"]!!.jsonPrimitive.boolean)
        assertEquals("window_changed", data["at_step"]!!.jsonPrimitive.content)
        // 기본값은 false(PR-1 계약 호출부 호환)
        val bare = Protocol.foregroundEscaped("cmd-2", expected).error!!.data!!
        assertFalse(bare["epoch_invalidated"]!!.jsonPrimitive.boolean)
        assertTrue(bare["actual"] is JsonNull)
        // 직렬화 왕복
        val round = Protocol.parseResponse(Protocol.encodeResponse(resp)).getOrThrow()
        assertTrue(round.error!!.data!!["epoch_invalidated"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun pollTerminationPriorityIsPinnedInKotlinAndBridge() {
        // 폰(V024Contract) — locked → owner_revoked → session_changed
        assertNull(V024Contract.pollTerminationCode(locked = false, ownershipValid = true, sessionActive = true))
        assertEquals("locked", V024Contract.pollTerminationCode(locked = true, ownershipValid = false, sessionActive = false))
        assertEquals("owner_revoked", V024Contract.pollTerminationCode(locked = false, ownershipValid = false, sessionActive = false))
        assertEquals("session_changed", V024Contract.pollTerminationCode(locked = false, ownershipValid = true, sessionActive = false))
        // 브리지 — 같은 우선순위(순수 함수 + 상수)
        val b = bridgeSrc()
        assertTrue(b.contains("PROGRESS_TERMINATION_CODES = (\"locked\", \"owner_revoked\", \"session_changed\")"))
        assertTrue(b.contains("def poll_termination_code(locked: bool, ownership_valid: bool, session_active: bool) -> Optional[str]:"))
        val fn = b.substringAfter("def poll_termination_code(").substringBefore("class PairingState")
        val iLocked = fn.indexOf("if locked:")
        val iOwner = fn.indexOf("if not ownership_valid:")
        val iSession = fn.indexOf("if not session_active:")
        assertTrue("우선순위 locked → owner_revoked → session_changed", iLocked in 0 until iOwner && iOwner < iSession)
        // 폰 코드 상수와 브리지 상수 같은 목록
        assertEquals(V024Contract.TERMINATION_CODES, listOf("locked", "owner_revoked", "session_changed"))
    }

    // ── 6. capabilities 활성 (실제 구현·검증 키만) ───────────────────────────

    @Test
    fun pr2ActivatesOnlyImplementedCapabilityKeys() {
        // v0.2.4 PR-3 이 나머지 필수 5키를 활성화했으므로 PR-2 시점 스냅샷(구현 키 4개)은 sessionCapabilities(pr2Impl) 로 재현한다.
        val pr2Impl = linkedSetOf("foreground_abort", "multi_window_binding", "webview_doc_binding", "progress_lock_recheck")
        val caps = V024Contract.sessionCapabilities(pr2Impl)
        assertEquals(11, caps.size)
        for (k in pr2Impl) assertEquals("구현 키 $k = true", true, caps[k])
        // PR-3 대상 키는 PR-2 시점 false — 구현 안 한 키를 올리지 않는다
        for (k in listOf(
            "targeted_type_text", "fresh_target_resolution", "actionable_node_ranking",
            "compound_field_guard", "sheet_context_verification", "ime_enter", "typed_target_evidence",
        )) {
            assertEquals("미구현 키 $k = false", false, caps[k])
        }
        // 호스트 판정 — 남은 필수 5키 누락(capability_missing)
        assertEquals(
            listOf(
                "targeted_type_text", "fresh_target_resolution", "actionable_node_ranking",
                "compound_field_guard", "sheet_context_verification",
            ),
            V024Contract.missingRequiredCapabilities(caps),
        )
        // 현재 구현 집합은 PR-2 의 4키를 그대로 포함한다(PR-3 활성화는 이 4키를 되돌리지 않는다).
        assertTrue(V024Contract.IMPLEMENTED_CAPABILITIES.containsAll(pr2Impl))
    }

    // ── 7. 컨트롤러 · 서비스 · 브리지 배선 (소스 대조) ───────────────────────

    @Test
    fun controllerWindowChangedAbortsOnExpectedPackageEscape() {
        val c = controllerSrc()
        val fn = c.substringAfter("fun onWindowChanged(foregroundPackage: String?)").substringBefore("// ------------------------------------------------------------ v0.2.4 PR-2 전경·창·문서 가드")
        // 우리 오버레이 창 이벤트는 이탈 아님 · 구형 세션은 전경 제한 없음
        assertTrue(fn.contains("if (pkg == context.packageName) return"))
        assertTrue(fn.contains("val expected = activitySession.expectedPackage"))
        assertTrue(fn.contains("if (expected.isEmpty()) return"))
        assertTrue(fn.contains("if (pkg in expected) return"))
        // IME 창은 실제 앱 창이 허용 목록 안일 때만 allow_ime_window
        assertTrue(fn.contains("V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD"))
        assertTrue(fn.contains("V024GuardPolicy.WINDOW_KIND_IME"))
        assertTrue(fn.contains("activeAppPackage = activeApp"))
        // 이탈 판정 → epoch 취소(4012 사유 고정 · 복귀 유예 0)
        assertTrue(fn.contains("V024GuardPolicy.evaluateForeground(expected, probe.actual, probe.windowKind, probe.activeAppPackage)"))
        assertTrue(fn.contains("if (verdict.abort) abortForegroundEscape(actual = verdict.actual ?: pkg, atStep = AT_STEP_WINDOW_CHANGED)"))

        // abortForegroundEscape — epoch 취소 · 세션 종료 사유 foreground_escaped · 진행 동작 무효화
        val abortFn = c.substringAfter("private fun abortForegroundEscape(").substringBefore("private fun windowAmbiguityResponse(")
        assertTrue(abortFn.contains("val epoch = activitySession.epoch"))
        assertTrue(abortFn.contains("foregroundGuard.recordEscape(epoch, expected, actual, atStep)"))
        assertTrue(abortFn.contains("SessionEndPolicy.abortInFlight(killSwitch)"))
        assertTrue(abortFn.contains("endSession(SessionEndReason.FOREGROUND_ESCAPED, immediate = true)"))
        assertTrue(abortFn.contains("sweep?.cancel(\"foreground_escaped\")"))
        // 종료 사유 enum 값
        assertEquals("foreground_escaped", SessionEndReason.FOREGROUND_ESCAPED.key)
        // session_start — 새 epoch 전경 계약 시작 · 정상 종료는 가드 해제(전경 이탈 종료만 차단 유지)
        assertTrue(c.contains("foregroundGuard.onSessionStart(epoch = activitySession.epoch, expectedPackage = activitySession.expectedPackage)"))
        assertTrue(c.contains("if (reason != SessionEndReason.FOREGROUND_ESCAPED) foregroundGuard.onSessionEnd()"))
        val clearFn = c.substringAfter("private fun clearActivitySession(").substringBefore("private fun endSession(")
        assertTrue("세션 종료 경로 공통에서 가드 해제", clearFn.contains("if (reason != SessionEndReason.FOREGROUND_ESCAPED) foregroundGuard.onSessionEnd()"))
    }

    @Test
    fun controllerTreeChecksForegroundBeforeReadAndBeforeSerializationAndAddsMeta() {
        val c = controllerSrc()
        val tree = c.substringAfter("private fun handleTree(").substringBefore("private suspend fun handleScreenshot(")
        val firstCheck = tree.indexOf("foregroundAbortResponse(id, svc, \"tree\"")
        val readTree = tree.indexOf("val tree = svc.readSemanticTree(fresh = true)")
        val summary = tree.indexOf("SemanticTreePolicy.summaryJson(tree.nodes")
        val secondCheck = tree.indexOf("foregroundAbortResponse(id, svc, \"tree\"", firstCheck + 1)
        assertTrue("입구 전경 검사", firstCheck in 0 until readTree)
        assertTrue("직렬화 직전 재검사", secondCheck > readTree && secondCheck < summary)
        // 창 모호성(X21) · 문서 세대(X17) 메타
        assertTrue(tree.contains("val windows = svc.windowSnapshot()"))
        assertTrue(tree.contains("windowAmbiguityResponse(id, windows)?.let { return it }"))
        assertTrue(tree.contains("foregroundAbortResponse(id, svc, \"tree\", windows)?.let { return it }"))
        assertTrue(tree.contains("val docGen = V024GuardPolicy.docGeneration(docNodes)"))
        assertTrue(tree.contains("foregroundGuard.bindDocGenerationIfNeeded(docGen)"))
        assertTrue(tree.contains("val meta = observationMetaJson(svc, windows, docGen)"))
        assertTrue(tree.contains("for ((k, v) in meta) put(k, v)"))
        // observationMetaJson — window_id · display_id · windows[] · doc_generation
        val metaFn = c.substringAfter("private fun observationMetaJson(").substringBefore("private fun controllerTerminationCode(")
        for (key in listOf("put(\"window_id\"", "put(\"display_id\"", "put(\"windows\"", "put(\"doc_generation\"")) {
            assertTrue("관찰 메타 $key", metaFn.contains(key))
        }
        assertTrue(metaFn.contains("V024GuardPolicy.windowsJson(windows)"))
    }

    @Test
    fun controllerScreenshotChecksBeforeCaptureAndBeforeEncodeAndRecycles() {
        val c = controllerSrc()
        val shot = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        val topCheck = shot.indexOf("foregroundAbortResponse(id, svc, \"screenshot\"")
        val peek = shot.indexOf("val shotTree = svc.peekSemanticTree()")
        val capture = shot.indexOf("svc.screenshotter?.captureWithRetry(maxWidthPx = maxW, crop = crop)")
        val encode = shot.indexOf("val b64 = encodeJpeg(bmp, quality)")
        val preEncodeCheck = shot.indexOf("foregroundAbortResponse(id, svc, \"screenshot\"", topCheck + 1)
        assertTrue("캐처 전 전경 검사", topCheck in 0 until peek && topCheck < capture)
        assertTrue("픽셀 직렬화(encodeJpeg) 직전 재검사", preEncodeCheck > capture && preEncodeCheck < encode)
        assertTrue("이탈 시 비트맵 폐기", shot.contains("foregroundAbortResponse(id, svc, \"screenshot\", shotWindows)?.let { bmp.recycle(); return it }"))
        assertTrue(shot.contains("windowAmbiguityResponse(id, shotWindows)?.let { bmp.recycle(); return it }"))
        assertTrue(shot.contains("for ((k, v) in shotMeta) put(k, v)"))
        // 이탈 반환에는 픽셀(data·encodeJpeg)이없다 — 체크가 encodeJpeg 앞에 있다
        assertTrue(encode > preEncodeCheck)
    }

    @Test
    fun controllerCommandGuardAndLockedStartBlockRunBeforeSessionStartWork() {
        val c = controllerSrc()
        val req = c.substringAfter("private suspend fun handleRequest(").substringBefore("private suspend fun dispatchCommand(")
        val lockedBlock = req.indexOf("V024GuardPolicy.sessionStartBlockCode(locked = isKeyguardLocked(), interactive = isInteractive())")
        val cmdGuard = req.indexOf("foregroundCommandGuardResponse(id, req.method, svc)?.let { return it }")
        val beginSession = req.indexOf("beginCommandSession(req, svc)")
        assertTrue("잠금 상태 시작 차단(X25 후반)", lockedBlock in 0 until beginSession)
        assertTrue("명령 준비 직전 가드가 세션 시작보다 앞", cmdGuard in 0 until beginSession)

        val guardFn = c.substringAfter("private fun foregroundCommandGuardResponse(").substringBefore("private fun observationMetaJson(")
        // 이탈 확정 뒤 4012 · 구형 세션 skip · 전경 → 창 결합 → 쓰기 웹뷰 문서 세대 순
        assertTrue(guardFn.contains("if (method !in ForegroundGuard.UI_COMMAND_METHODS) return null"))
        assertTrue(guardFn.contains("foregroundGuard.escape?.let { esc ->"))
        assertTrue(guardFn.contains("Protocol.foregroundEscaped(id, esc.expected, esc.actual, esc.atStep, epochInvalidated = true)"))
        assertTrue(guardFn.contains("if (!activitySession.active || expected.isEmpty()) return null"))
        val iFg = guardFn.indexOf("foregroundAbortResponse(id, svc, method, windows)?.let { return it }")
        val iWin = guardFn.indexOf("windowAmbiguityResponse(id, windows)?.let { return it }")
        val iDoc = guardFn.indexOf("if (method in ForegroundGuard.WRITE_METHODS && foregroundGuard.approvedDocGeneration != null)")
        assertTrue("검사 순서 전경 → 창 → 문서", iFg >= 0 && iFg < iWin && iWin < iDoc)
        assertTrue(guardFn.contains("foregroundGuard.docWriteVerdict(docNodesOf(tree))"))
        assertTrue(guardFn.contains("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, verdict)"))
    }

    @Test
    fun controllerReplyPreCheckUsesTerminationCodeAndDropsContent() {
        val c = controllerSrc()
        // handleFrame — 응답 송신 직전 재확인
        val frame = c.substringAfter("private suspend fun handleFrame(").substringBefore("private fun recoverAfterInternalError(")
        val gate = frame.indexOf("val gated = terminateReplyIfRevoked(request, epoch, response)")
        val send = frame.indexOf("reply(epoch, gated)")
        assertTrue("반환 직전 재확인(X30)", gate > 0 && gate < send)
        assertTrue(frame.contains("completeCommandSession(request.method, gated)"))

        val fn = c.substringAfter("private fun terminateReplyIfRevoked(").substringBefore("private fun controllerTerminationCode(")
        assertTrue(fn.contains("if (request.method !in ForegroundGuard.UI_COMMAND_METHODS) return response"))
        assertTrue(fn.contains("if (response.result == null) return response"))
        assertTrue(fn.contains("val termination = controllerTerminationCode(epoch) ?: return response"))
        // 종료 코드만 — 본문 0바이트 · 버퍼 폐기
        assertTrue(fn.contains("put(\"termination\", JsonPrimitive(termination))"))
        assertTrue(fn.contains("put(\"content_bytes\", JsonPrimitive(0))"))
        assertTrue(fn.contains("put(\"buffer_discarded\", JsonPrimitive(true))"))

        val term = c.substringAfter("private fun controllerTerminationCode(").substringBefore("private fun terminateReplyIfRevoked(")
        assertTrue(term.contains("V024Contract.pollTerminationCode("))
        assertTrue(term.contains("locked = isKeyguardLocked() || !isInteractive()"))
        assertTrue(term.contains("ownershipValid = isCurrentEpoch(epoch)"))
        assertTrue(term.contains("sessionActive = activitySession.active"))
    }

    @Test
    fun serviceExposesAccessibilityWindowSnapshotForMeta() {
        val s = serviceSrc()
        assertTrue(s.contains("fun windowSnapshot(): List<com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta>"))
        val fn = s.substringAfter("fun windowSnapshot()").substringBefore("fun displayRotation()")
        assertTrue(fn.contains("runCatching { windows }"))
        assertTrue(fn.contains("w.displayId"))
        assertTrue(fn.contains("w.isFocused"))
        assertTrue(fn.contains("AccessibilityWindowInfo.TYPE_APPLICATION"))
        assertTrue(fn.contains("AccessibilityWindowInfo.TYPE_INPUT_METHOD"))
        assertTrue(fn.contains("w.id"))
        assertTrue(s.contains("fun rootWindowPackage(): String?"))
        // v0.2.4 PR-2 — 전경 이탈 통지는 창 전환(STATE_CHANGED·WINDOWS_CHANGED)에만 (콘텐츠 변경은 오탐)
        assertTrue(s.contains("if (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {"))
        assertTrue(s.contains("PhoneAgentApp.from(this).controller.onWindowChanged(pkg)"))
    }

    @Test
    fun bridgeEventsLongPollRechecksBeforeReturnAndDiscardsBuffer() {
        val b = bridgeSrc()
        assertTrue(b.contains("def bind_progress_owner(self)"))
        assertTrue(b.contains("def ui_poll_termination(self, owner_session_id: Optional[str], was_active: bool)"))
        assertTrue(b.contains("def discard_ui_buffer(self) -> int"))
        val events = b.substringAfter("if method == \"GET\" and path_only == \"/events\":").substringBefore("if method == \"GET\" and path_only == \"/ui/state\":")
        assertTrue(events.contains("owner_sid, was_active = self.core.bind_progress_owner()"))
        assertTrue(events.contains("timed_out, events = await self.core.wait_ui_event(since, timeout_ms)"))
        val waitIdx = events.indexOf("await self.core.wait_ui_event(since, timeout_ms)")
        val termIdx = events.indexOf("termination = self.core.ui_poll_termination(owner_sid, was_active)")
        val respIdx = events.indexOf("await self._respond(writer, 200, {")
        assertTrue("롱폴 반환 직전 재확인", waitIdx in 0 until termIdx && termIdx < respIdx)
        assertTrue(events.contains("self.core.discard_ui_buffer()"))
        assertTrue(events.contains("\"terminated\": True"))
        assertTrue(events.contains("\"termination\": termination"))
        assertTrue(events.contains("\"events\": []"))
        assertTrue(events.contains("\"count\": 0"))
        assertTrue(events.contains("\"content_bytes\": 0"))
        // ui_poll_termination — 결합된 스트림이 없으면(구형 폴링) 종료 판정 안 함
        val pollFn = b.substringAfter("def ui_poll_termination(").substringBefore("def discard_ui_buffer(")
        assertTrue(pollFn.contains("if owner_session_id is None and not was_active:"))
        assertTrue(pollFn.contains("return None"))
        assertTrue(pollFn.contains("poll_termination_code(locked=locked, ownership_valid=ownership_valid, session_active=session_active)"))
    }

    @Test
    fun docsPinPr2Contract() {
        val contracts = doc("V024_CONTRACTS.md")
        for (token in listOf(
            "PR-2", "foreground_abort", "multi_window_binding", "webview_doc_binding", "progress_lock_recheck",
            "doc_generation", "windows[]", "window_id", "display_id", "ambiguous_window",
            "webview_document_unverified", "epoch_invalidated", "content_bytes", "buffer_discarded",
        )) {
            assertTrue("V024_CONTRACTS.md 에 $token", contracts.contains(token))
        }
        val protocol = doc("PROTOCOL.md")
        assertTrue(protocol.contains("epoch_invalidated"))
        assertTrue(protocol.contains("doc_generation"))
        assertTrue(protocol.contains("window_id"))
        // 컨트롤러에 4012 숫자 리터럴 0(상수 단일 출처 — PR-1 규칙 유지)
        val rawUses = Regex("(?<![0-9])4012(?![0-9])").findAll(controllerSrc()).count()
        assertEquals("AgentController 에 4012 리터럴 0", 0, rawUses)
    }
}
