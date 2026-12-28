package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.security.GuardedAction
import com.chunbong.phoneagent.security.GuardDecision
import com.chunbong.phoneagent.security.V025NavGuardPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.5 — 고속·정밀 업데이트 배선 회귀 테스트 (소스 대조 · 순수 정책).
 *
 *  · Protocol 20메서드(batch · wait_for_text · wait_idle) · 브리지 · 실행기 목록
 *  · `handleBatch` — 단계 순차 dispatchCommand · 전경 재검사 · 실패 지점 · 직후 트리 델타
 *  · `handleWaitForText` / `handleWaitIdle` — 폰 내부 이벤트 기반 대기(awaitUiEvent · eventSeq)
 *  · `screenshot` maxWidth · quality 별칭(기존 max_w · q 호환)
 *  · `tap_node` role · resourceId · contentDesc + `type_text` resourceId 지정 · 입력 직전 트리 재확인
 *  · 4005/recents 가드 — 컨트롤러 navigationKey 배선 · GuardContext · AllowlistGuard
 *  · 문서 · 버전 v0.2.5(versionCode 19)
 */
class ControllerV025RegressionTest {

    private fun src(rel: String) = File("src/main/java/com/chunbong/phoneagent/$rel").readText()
    private fun controllerSrc() = src("service/AgentController.kt")
    private fun coreSrc(rel: String) = src("core/$rel")
    private fun securitySrc(rel: String) = src("security/$rel")
    private fun bridgeSrc() = File("../bridge/phone_agent_bridge.py").readText()
    private fun execSrc() = File("../exec/phone_agent_exec.py").readText()
    private fun doc(rel: String) = File("../docs/$rel").readText()
    private fun readme() = File("../README.md").readText()

    // ── 1. 프로토콜 · 목록 ──────────────────────────────────────────

    @Test
    fun protocolAddsV025FastMethodsAndBridgeExecAcceptThem() {
        assertEquals(20, Protocol.METHODS.size)
        for (m in listOf("batch", "wait_for_text", "wait_idle")) assertTrue("$m in METHODS", m in Protocol.METHODS)
        assertFalse("shell" in Protocol.METHODS)
        val b = bridgeSrc()
        val block = b.substringAfter("SUPPORTED_METHODS = {").substringBefore("}")
        for (m in listOf("batch", "wait_for_text", "wait_idle")) assertTrue("브리지 SUPPORTED_METHODS 에 $m", block.contains("\"$m\""))
        val e = execSrc()
        val eblock = e.substringAfter("SUPPORTED_METHODS = (").substringBefore("DEFAULT_TTL_SECONDS")
        for (m in listOf("batch", "wait_for_text", "wait_idle")) assertTrue("실행기 SUPPORTED_METHODS 에 $m", eblock.contains("\"$m\""))
        // batch · wait_* 는 활동 명령(세션 시작·연장) — NON_ACTIVITY_METHODS 에 넣지 않는다(브리지 · 폰 둘 다)
        val nonAct = b.substringAfter("NON_ACTIVITY_METHODS = {").substringBefore("}")
        for (m in listOf("batch", "wait_for_text", "wait_idle")) assertFalse("$m 는 활동 명령", nonAct.contains("\"$m\""))
        assertTrue(ActivitySessionPolicy.isSessionCommand("batch"))
        assertTrue(ActivitySessionPolicy.isSessionCommand("wait_for_text"))
        assertTrue(ActivitySessionPolicy.isSessionCommand("wait_idle"))
    }

    @Test
    fun dispatchRoutesV025Methods() {
        val c = controllerSrc()
        val dispatch = c.substringAfter("private suspend fun dispatchCommand(").substringBefore("private fun handleTree(")
        assertTrue(dispatch.contains("\"batch\" -> handleBatch(id, svc, params, epoch, t0)"))
        assertTrue(dispatch.contains("\"wait_for_text\" -> handleWaitForText(id, svc, params, epoch, t0)"))
        assertTrue(dispatch.contains("\"wait_idle\" -> handleWaitIdle(id, svc, params, epoch, t0)"))
    }

    // ── 2. batch · wait 배선 ────────────────────────────────────────

    @Test
    fun handleBatchRunsStepsSequentiallyWithFailurePointAndDelta() {
        val c = controllerSrc()
        val fn = c.substringAfter("private suspend fun handleBatch(").substringBefore("private suspend fun handleWaitForText(")
        val iGuard = fn.indexOf("foregroundAbortResponse(id, svc, \"batch\")")
        val iBoot = fn.indexOf("if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_VIOLATION)")
        val iParse = fn.indexOf("V025FastPolicy.parseBatch(params)")
        val iBefore = fn.indexOf("val beforeTree = svc.peekSemanticTree()")
        val iLoop = fn.indexOf("for (step in plan.steps)")
        val iStepGuard = fn.indexOf("foregroundAbortResponse(stepId, svc, \"batch_step_${'$'}{step.index}_${'$'}{step.method}\")")
        val iDispatch = fn.indexOf("dispatchCommand(stepReq, svc, confirmed = false, epoch = epoch)")
        val iFail = fn.indexOf("failedIndex = step.index", iDispatch)
        val iDelta = fn.indexOf("V025FastPolicy.treeDelta(beforeTree, afterTree)")
        assertTrue("전경 검사 → bootstrap → 파싱 → 기준 트리 → 단계 루프 → 단계 전경 검사 → dispatchCommand → 실패 지점 → 델타",
            iGuard in 0 until iBoot && iBoot < iParse && iParse < iBefore && iBefore < iLoop && iLoop < iStepGuard &&
                iStepGuard < iDispatch && iDispatch < iFail && iFail < iDelta)
        assertTrue(fn.contains("val stepReq = RpcRequest(id = stepId, method = step.method, params = step.params)"))
        for (k in listOf(
            "put(\"total\", JsonPrimitive(plan.steps.size))", "put(\"executed\", JsonPrimitive(executed))",
            "put(\"failed_step\"", "put(\"failed_step_id\"", "put(\"failed_method\"", "put(\"failed_code\"", "put(\"failed_error\"",
            "put(\"steps\", JsonArray(stepResults))", "deltaJson?.let { put(\"delta\", it) }",
            "V025FastPolicy.BATCH_TIMEOUT", "V025FastPolicy.CONFIRM_REQUIRED",
        )) assertTrue("batch 응답 $k", fn.contains(k))
        // 단계 응답의 전체 트리 · 스크린샷 base64 는 싣지 않는다(요약만) — 소스에 "data" 추출 없음
        assertFalse(fn.contains("str(rt0, \"data\")"))
        assertFalse(fn.contains("str(rt0, \"nodes\")"))
        // 중간 전경 이탈은 4012 로 즉시 반환(뒤 단계 0)
        assertTrue(fn.contains("return Protocol.foregroundEscaped(id, esc.expected, esc.actual, \"batch_after_${'$'}{step.index}_${'$'}{step.method}\", epochInvalidated = true)"))
        // 델타 뒤 rev · noteTargetObservation
        assertTrue(fn.contains("noteTargetObservation(afterTree, svc)"))
    }

    @Test
    fun handleWaitForTextAndWaitIdleAreEventBasedInsidePhone() {
        val c = controllerSrc()
        val wft = c.substringAfter("private suspend fun handleWaitForText(").substringBefore("private suspend fun handleWaitIdle(")
        assertTrue(wft.contains("foregroundAbortResponse(id, svc, \"wait_for_text\")"))
        assertTrue(wft.contains("val query = (str(params, \"text\") ?: str(params, \"for_text\"))?.trim().orEmpty()"))
        assertTrue(wft.contains("if (query.isEmpty()) return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, \"missing_text\")"))
        assertTrue(wft.contains("V025FastPolicy.clampWaitTimeout(num(params, \"timeout_ms\")?.toLong())"))
        assertTrue(wft.contains("val seq = svc.eventSeq()"))
        assertTrue(wft.contains("val tree = svc.readSemanticTree(fresh = true)"))
        assertTrue(wft.contains("V025FastPolicy.findTextMatch(tree, query, exact, vw, vh)"))
        assertTrue(wft.contains("svc.awaitUiEvent(seq, minOf(remaining, V025FastPolicy.WAIT_SLICE_MS))"))
        assertTrue(wft.contains("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, V025FastPolicy.WAIT_TIMEOUT)"))
        assertTrue(wft.contains("put(\"node\", V025FastPolicy.nodeSummaryJson(hit.index, hit.node))"))
        assertTrue(wft.contains("put(\"evidence\", JsonPrimitive(V025FastPolicy.WAIT_FOR_TEXT_DEFAULT_EVIDENCE))"))
        // 전경 이탈 · 잠금 · 화면 꺼짐 재확인
        assertTrue(wft.contains("if (isKeyguardLocked()) return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)"))
        assertTrue(wft.contains("if (!isInteractive()) return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)"))

        val wid = c.substringAfter("private suspend fun handleWaitIdle(").substringBefore("private fun isTablet(")
        assertTrue(wid.contains("foregroundAbortResponse(id, svc, \"wait_idle\")"))
        assertTrue(wid.contains("V025FastPolicy.clampQuietMs(num(params, \"quiet_ms\")?.toLong())"))
        assertTrue(wid.contains("val initialTree = svc.readSemanticTree(fresh = true)"))
        assertTrue(wid.contains("var lastDigest = PostVerifyPolicy.digestOf(initialTree.nodes)"))
        assertTrue(wid.contains("val gotEvent = svc.awaitUiEvent(seq, minOf(quietMs, remaining))"))
        assertTrue(wid.contains("if (gotEvent) continue"))
        assertTrue(wid.contains("val digest = PostVerifyPolicy.digestOf(tree.nodes)"))
        assertTrue(wid.contains("Protocol.error(id, Protocol.Errors.NOT_ALLOWED, V025FastPolicy.WAIT_TIMEOUT)"))
        assertTrue(wid.contains("put(\"idle\", JsonPrimitive(true))"))
        assertTrue(wid.contains("put(\"evidence\", JsonPrimitive(V025FastPolicy.WAIT_IDLE_DEFAULT_EVIDENCE))"))
    }

    // ── 3. screenshot maxWidth · quality ────────────────────────────

    @Test
    fun handleScreenshotUsesV025ShotOptionsAndKeepsLegacyCompatibility() {
        val c = controllerSrc()
        val shot = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        assertTrue(shot.contains("val shotOpts = V025FastPolicy.shotOptions(params)"))
        assertTrue(shot.contains("val maxW = shotOpts.maxWidth"))
        assertTrue(shot.contains("val quality = shotOpts.quality"))
        assertTrue(shot.contains("svc.screenshotter?.captureWithRetry(maxWidthPx = maxW, crop = crop)"))
        assertTrue(shot.contains("val b64 = encodeJpeg(bmp, quality)"))
        assertTrue(shot.contains("put(\"max_width\", JsonPrimitive(maxW))"))
        assertTrue(shot.contains("put(\"quality\", JsonPrimitive(quality))"))
        // 기존 하드코딩 파싱 제거(기본값 · 클램프는 V025FastPolicy.shotOptions 단일 출처)
        assertFalse(shot.contains("coerceIn(240, 1440)"))
        assertFalse(shot.contains("coerceIn(30, 90)"))
        // 기본 호환성 — shotOptions(null) = 720 · 70
        val def = V025FastPolicy.shotOptions(null)
        assertEquals(720, def.maxWidth)
        assertEquals(70, def.quality)
    }

    // ── 4. 정밀 node 타깃팅 · 입력 직전 재확인 ────────────────────

    @Test
    fun handleTapNodeWiresV025RoleResourceIdContentDescFilters() {
        val c = controllerSrc()
        val fn = c.substringAfter("private suspend fun handleTapNode(").substringBefore("private suspend fun handleTargetedTypeText(")
        for (k in listOf(
            "val roleParam = str(params, \"role\")",
            "if (!V025NodePolicy.isValidRole(roleParam)) return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, \"invalid_params\")",
            "val resourceIdParam = str(params, \"resourceId\") ?: str(params, \"resource_id\")",
            "val contentDescParam = str(params, \"contentDesc\") ?: str(params, \"content_desc\")",
            "role = roleParam,",
            "candidateFilter = V025NodePolicy.candidateFilter(roleParam, resourceIdParam, contentDescParam, exactFlag),",
            "V025NodePolicy.filterJson(roleParam, resourceIdParam, contentDescParam)?.let { put(\"node_filters\", it) }",
        )) assertTrue("tap_node $k", fn.contains(k))
        // PR-3 회귀 토큰 유지(구형 경로 · 기존 선택 인자)
        assertTrue(fn.contains("if (!V024TargetPolicy.isExtendedTapRequest(params))"))
        assertTrue(fn.contains("exact = bool(params, \"exact\") ?: false,"))
        assertTrue(fn.contains("prefer = str(params, \"prefer\") ?: V024TargetPolicy.PREFER_ACTIONABLE,"))
        assertTrue(fn.contains("exclude = V024TargetPolicy.parseExclude(params),"))
    }

    @Test
    fun handleTargetedTypeTextWiresResourceIdPickAndPreInputRecheck() {
        val c = controllerSrc()
        val fn = c.substringAfter("private suspend fun handleTargetedTypeText(").substringBefore("private suspend fun handleKeyEnter(")
        assertTrue(fn.contains("val resourceIdParam = str(params, \"resourceId\") ?: str(params, \"resource_id\")"))
        assertTrue(fn.contains("val contentDescParam = str(params, \"contentDesc\") ?: str(params, \"content_desc\")"))
        assertTrue(fn.contains("V025NodePolicy.resolveEditableTarget(tree, resourceIdParam, contentDescParam, vw, vh)"))
        assertTrue(fn.contains("is V025NodePolicy.EditablePick.Found -> targetIdx = pick.index"))
        assertTrue(fn.contains("V025NodePolicy.EditablePick.NotFound -> return semanticError(id, V024TargetPolicy.NODE_NOT_FOUND)"))
        // 입력 직전 트리 재확인 — 포커스 유일성 뒤 · 실제 입력(buildPrepared TYPE_TEXT) 앞
        val iFocused = fn.indexOf("val focused = V024TargetPolicy.focusedEditables(sTree, vw, vh)")
        val iConfirm = fn.indexOf("val confirmTree = svc.readSemanticTree(fresh = true)")
        val iSame = fn.indexOf("!V025NodePolicy.sameInputTarget(sNode, confirmFocused[0].second)")
        val iType = fn.indexOf("val prepared = buildPrepared(id, ActionKind.TYPE_TEXT, 0, 0, params, text = finalText")
        assertTrue("포커스 유일성 → 입력 직전 재확인 → 타입 순", iFocused in 0 until iConfirm && iConfirm < iSame && iSame < iType)
        assertTrue(fn.contains("val confirmFocused = V024TargetPolicy.focusedEditables(confirmTree, vw, vh)"))
        assertTrue(fn.contains("noteTargetObservation(confirmTree, svc)"))
        // 새 재확인은 requireSafeEditable 를 다시 부르지 않는다(PR-3 테스트의 lastIndexOf 규칙 유지)
        assertTrue(fn.lastIndexOf("V024TargetPolicy.requireSafeEditable(") < fn.indexOf("val focusPrepared = buildPrepared(id, ActionKind.TAP"))
    }

    // ── 5. 4005 / recents 가드 배선 ─────────────────────────────────

    @Test
    fun navigationKeyIsWiredFromControllerToAllowlistGuard() {
        val c = controllerSrc()
        // collectContext — navigationKey 파라미터 · GuardContext 로 전달
        val cc = c.substringAfter("private fun collectContext(").substringBefore("private fun appLabel(")
        assertTrue(cc.contains("navigationKey: Boolean = false,"))
        assertTrue(cc.contains("navigationKey = navigationKey,"))
        // executePrepared · recheck 두 곳 모두 navigationKey 를 넘긴다
        val count = Regex("navigationKey = SafeNavigationPolicy\\.isNavigationKind\\(prepared\\.kind\\)").findAll(c).count()
        assertEquals("executePrepared + recheck 2곳", 2, count)

        val guard = securitySrc("AllowlistGuard.kt")
        assertTrue(guard.contains("val navigationKey: Boolean = false,"))
        assertTrue(guard.contains("val launcherObserve = V025NavGuardPolicy.launcherAllowsObservation(ctx.action, ctx.navigationKey)"))
        assertTrue(guard.contains("V025NavGuardPolicy.systemUiAllowsNavigation(pkg, ctx.action, ctx.navigationKey)"))
        assertTrue(guard.contains("val launcherExemptFg = launcherObserve && fg in launcherPackages"))
        assertTrue(guard.contains("val launcherExempt = isLauncher && (isOpenApp || launcherObserve)"))
        // 안전선 — 차단 목록 검사는 예외보다 앞(그대로)
        assertTrue(guard.contains("if (pkg in blocked) return GuardDecision.Denied(StopReason.BLOCKED_APP, pkg)"))
        assertTrue(guard.contains("if (pkg in cfg.hardBlockedPackages) {"))
        val safe = securitySrc("SafeNavigationPolicy.kt")
        assertTrue(safe.contains("fun isNavigationKind(kind: ActionKind?): Boolean ="))
        // 키워드 탈출 화이트리스트(back·home)는 그대로 — recents 는 ESCAPE_KEYS 에 넣지 않는다
        assertTrue(safe.contains("val ESCAPE_KEYS: Set<String> = setOf(\"back\", \"home\")"))
        // 정책 헬퍼
        assertTrue(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.TREE, false))
        assertFalse(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.TAP, true))
        assertTrue(V025NavGuardPolicy.systemUiAllowsNavigation("com.android.systemui", GuardedAction.KEY, true))
        assertFalse(V025NavGuardPolicy.systemUiAllowsNavigation("com.android.systemui", GuardedAction.SCREENSHOT, true))
        assertNotNull(GuardDecision.Allowed)
    }

    // ── 6. 가드 · 라벨 · 활동 정책 ──────────────────────────────────

    @Test
    fun v025MethodsAreGuardedAndLabeled() {
        // 이탈 확정 뒤 차단 대상 · 쓰기 검사 대상
        assertTrue("batch" in ForegroundGuard.UI_COMMAND_METHODS)
        assertTrue("wait_for_text" in ForegroundGuard.UI_COMMAND_METHODS)
        assertTrue("wait_idle" in ForegroundGuard.UI_COMMAND_METHODS)
        assertTrue("batch" in ForegroundGuard.WRITE_METHODS)
        // BOOTSTRAP — batch 는 UI 조작으로 금지(bootstrap_violation) · wait_* 는 관찰 대기(허용 목록, 핸들러가 bootstrap_wait 거절)
        val gate = BootstrapGate()
        gate.onSessionStart(listOf("com.towneers.www"), "com.sec.android.app.launcher")
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, gate.commandViolation("batch"))
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, gate.commandViolation("tap_node"))
        assertEquals(BootstrapGate.CODE_BOOTSTRAP_VIOLATION, gate.commandViolation("open_app", "com.other"))
        // 라벨 · 관찰 활동
        assertEquals("연속 동작 실행 중", CommandLabelPolicy.fixedLabel("batch"))
        assertEquals("화면 글자 기다리는 중", CommandLabelPolicy.fixedLabel("wait_for_text"))
        assertEquals("화면 안정 기다리는 중", CommandLabelPolicy.fixedLabel("wait_idle"))
        assertTrue(ObservationActivity.countsAsActivity("wait_for_text"))
        assertTrue(ObservationActivity.countsAsActivity("wait_idle"))
        assertFalse(ObservationActivity.countsAsActivity("batch"))
        // 컨트롤러 소스 — wait 핸들러의 bootstrap_wait 거절
        val c = controllerSrc()
        assertTrue(c.contains("if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_WAIT)"))
    }

    // ── 7. 버전 · 문서 ──────────────────────────────────────────────

    @Test
    fun versionAndDocsPinV025() {
        val gradle = File("build.gradle.kts").readText()
        // v0.2.6 로 증가 — v0.2.5 기능 회귀 검증은 나머지 항목 그대로
        assertTrue(gradle.contains("versionCode = 20"))
        assertTrue(gradle.contains("versionName = \"0.2.6\""))
        val protocol = doc("PROTOCOL.md")
        for (t in listOf("v0.2.5", "batch", "wait_for_text", "wait_idle", "maxWidth", "quality", "role", "resourceId", "contentDesc", "250ms", "treeDelta")) {
            assertTrue("PROTOCOL.md 에 $t", protocol.contains(t))
        }
        val testing = doc("TESTING.md")
        assertTrue(testing.contains("V025FastPolicyTest"))
        assertTrue(testing.contains("ControllerV025RegressionTest"))
        assertTrue(testing.contains("V025NavGuardPolicyTest"))
        val rm = readme()
        assertTrue(rm.contains("v0.2.5"))
        assertTrue(rm.contains("phone.py"))
        // 새 소스가 V024Contract.SEMANTIC_ERRORS 를 건드리지 않았는지(53 계약 유지)
        assertEquals(53, V024Contract.SEMANTIC_ERRORS.size)
        assertTrue(coreSrc("V025FastPolicy.kt").contains("WAIT_TIMEOUT"))
        assertFalse(coreSrc("V025FastPolicy.kt").contains("V024Contract.SEMANTIC_ERRORS"))
    }
}
