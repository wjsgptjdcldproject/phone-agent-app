package com.chunbong.phoneagent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.0 — 실기기 QA(`SM_S928N v0.1.13 · 당근 22화면`)에서 확정된 결함 B-1~B-5 회귀 + v0.2 배선 소스 가드.
 *  · B-1 `session_start` RPC 분기 누락(-32601 · 아일랜드 「오류 · 모르는 명령」) → dispatchCommand 분기 존재
 *  · B-2 `open_app` 진행 문구가 직전 전경 앱 이름 → 대상 패키지 라벨
 *  · B-3 v0.1.13 라벨이 옛 ActionPhrases 로 덮임 → 세션 명령 한 줄이 떠 있으면 덮지 않음
 *  · B-4 좌표 없는 동작 (0,0) 번쩍임 → 유리판 생략
 *  · B-5 클릭 잔상 400ms → 350ms 페이드아웃 · 즉시 hide() 금지
 */
class ControllerV020RegressionTest {

    private fun controllerSrc() = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
    private fun serviceSrc() = File("src/main/java/com/chunbong/phoneagent/service/AgentAccessibilityService.kt").readText()

    @Test
    fun b1_dispatchCommandHandlesSessionStartAndNewV02Methods() {
        val src = controllerSrc()
        val dispatch = src.substringAfter("private suspend fun dispatchCommand(").substringBefore("private fun handleTree(")
        assertTrue("B-1: session_start 분기", dispatch.contains("\"session_start\" -> Protocol.ok(id, sessionJson())"))
        assertTrue("v0.2: stream_start", dispatch.contains("\"stream_start\" ->"))
        assertTrue("v0.2: stream_stop", dispatch.contains("\"stream_stop\" ->"))
        assertTrue("v0.2: tree → handleTree", dispatch.contains("\"tree\" -> handleTree(id, svc, params, t0)"))
        assertTrue("v0.2: screenshot → handleScreenshot", dispatch.contains("\"screenshot\" -> handleScreenshot(id, svc, params, t0)"))
        // session_end 는 handleRequest 분기(기존) — 그리고 stream_state 도 조기 반환
        val handle = src.substringAfter("private suspend fun handleRequest(").substringBefore("private suspend fun dispatchCommand(")
        assertTrue(handle.contains("if (req.method == \"session_end\")"))
        assertTrue(handle.contains("if (req.method == \"stream_state\")"))
        // stream_stop 은 새 세션을 열지 않는다
        assertTrue(handle.contains("StandbyPolicy.shouldWake(req.method) && ActivitySessionPolicy.isSessionCommand(req.method)"))
    }

    @Test
    fun b2_openAppLabelUsesTargetPackageNotPreviousForeground() {
        val src = controllerSrc()
        assertTrue(src.contains("val labelPkg = if (kind == ActionKind.OPEN_APP) openAppPackage else svc?.foregroundPackage"))
        assertFalse(src.contains("val label = svc?.let { appLabel(it, it.foregroundPackage) }.orEmpty()"))
    }

    @Test
    fun b3_sessionCommandLabelIsNotOverriddenByLegacyActionPhrases() {
        val overlay = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandOverlayController.kt").readText()
        assertTrue(overlay.contains("if (!v.director.isShowingSessionCommand())"))
        val director = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandDirector.kt").readText()
        assertTrue(director.contains("fun isShowingSessionCommand(): Boolean = isPersistent && !waitingMode"))
        // 배너 문구는 세션 명령 한 줄과 통일
        assertTrue(controllerSrc().contains("label = currentCommandLabel.ifEmpty { bannerLabel(prepared.appLabel, prepared.kind) }"))
    }

    @Test
    fun b4_coordinateLessActionsSkipGlassOverlayCompletely() {
        val src = controllerSrc()
        assertTrue(src.contains("val coordinateOverlay = PreviewOverlayPolicy.needsGlassOverlay(prepared.kind)"))
        assertTrue(src.contains("if (!coordinateOverlay) {"))
        // 좌표 없는 동작의 대상 사각형은 비운다(화면 전체 테두리 방지)
        assertTrue(src.contains("val rect = if (!hasCoords) RectX.EMPTY"))
        // beforeDispatch — 좌표 없는 동작은 유리판 표시 유지 조건 대상 아님
        assertTrue(src.contains("previewVisible = if (coordinateOverlay) glass?.isShowing == true else true"))
    }

    @Test
    fun b5_ghostFade350msAndNoImmediateHideOnSuccess() {
        val src = controllerSrc()
        assertTrue(src.contains("if (!PreviewOverlayPolicy.keepsGhostAfterAction(coordinateOverlay, result.ok, result.error)) {"))
        val glass = File("src/main/java/com/chunbong/phoneagent/overlay/GlassOverlay.kt").readText()
        assertTrue(glass.contains("const val FADE_OUT_MS = PreviewOverlayPolicy.GHOST_FADE_MS"))
        assertTrue(glass.contains("PreviewOverlayPolicy.GHOST_HOLD_MS"))
        // 옛 「동작 뒤 유리판 정리(자동 제거보다 먼저 확실히 내린다). glass?.hide()」 즉시 제거가 남아 있으면 안 된다
        assertFalse(src.contains("동작 뒤 유리판 정리(자동 제거보다 먼저 확실히 내린다)"))
        // STOP·취소·화면 꺼짐 경로의 즉시 hide() 는 유지된다
        assertTrue(src.contains("glass?.hide()"))
    }

    @Test
    fun v02_eventHandlerDoesNoTreeReadOrWindowRefreshOnCodeLines() {
        val src = serviceSrc()
        val body = src.substringAfter("override fun onAccessibilityEvent(").substringBefore("override fun onInterrupt")
        val codeLines = body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") }
        val code = codeLines.joinToString("\n")
        assertFalse("이벤트마다 refreshWindows() 금지(B8)", code.contains("refreshWindows()"))
        assertFalse("이벤트마다 트리 읽기 금지", code.contains("treeReader.read"))
        assertTrue(code.contains("onStreamEvent("))
        // 스트림 구독·스냅샷 저장소·경량 프로브 배선
        assertTrue(src.contains("fun startStream(config: StreamConfig): StreamConfig"))
        assertTrue(src.contains("fun readSemanticTree(fresh: Boolean = true, maxAgeMs: Long = 0L): TreeSnapshot"))
        assertTrue(src.contains("suspend fun awaitUiEvent(afterSeq: Long, timeoutMs: Long): Boolean"))
        val shot = File("src/main/java/com/chunbong/phoneagent/engine/Screenshotter.kt").readText()
        val probe = shot.substringAfter("suspend fun probeSecureSignal()").substringBefore("suspend fun captureOnce(")
        assertFalse("프로브가 비트맵을 복사하면 안 된다(18MB copy 제거)", probe.contains("wrapHardwareBuffer"))
        assertFalse(probe.contains("copy(Bitmap.Config.ARGB_8888"))
        // 타이밍은 고속 모드 정책을 쓴다 — 컨트롤러는 currentTiming() 을 executor.run(timing = timing) 으로 넘긴다
        val cs = controllerSrc()
        assertTrue(cs.contains("private fun currentTiming(): ActionTiming = FastModePolicy.timingOf(isFastMode())"))
        assertTrue(cs.contains("timing = timing,"))
        val exec = File("src/main/java/com/chunbong/phoneagent/engine/ActionExecutor.kt").readText()
        assertTrue(exec.contains("timing: ActionTiming = FastModePolicy.NORMAL"))
        assertTrue(exec.contains("if (timing.postVerifyAtMs > 0L) delayUntil(leadStart, timing.postVerifyAtMs)"))
    }

    @Test
    fun v02_templateFactsStayUnchanged() {
        // v0.1.13 자산 유지: 아일랜드 상시·already_open·15초 ping·launcher 허용
        val src = controllerSrc()
        assertTrue(src.contains("already_open"))
        assertTrue(src.contains("activitySession"))
        val wss = File("src/main/java/com/chunbong/phoneagent/net/ReverseWssClient.kt").readText()
        assertTrue(wss.contains("15"))
        assertTrue(File("src/main/java/com/chunbong/phoneagent/security/AllowlistGuard.kt").readText().contains("launcherPackages"))
    }
}
