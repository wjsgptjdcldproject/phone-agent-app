package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.1 — SM_S928N 「v0.2.0 심화 QA」(2026-12-26) 확정 결함 F1~F5 + 혜성 님 확정 UX(터치 흔적) 회귀 · 배선 가드.
 *  · F1 유리판 스테일 자동 제거 러너(showSeq · removeCallbacks · stop 후 프레임 재무장 차단)
 *  · F2 capture_secure 오탐 — AOSP 333ms 스로틀과 보안 오류 구분
 *  · F3 DispatchGate 거절 원인 분리(preview_lost · service_changed) + logcat
 *  · F4 app_map 힌트 전경 패키지 대조(handleTree · HybridReadPolicy.bestMatch · 브리지 ui_pkg 보정)
 *  · F5 if_none_match rev 비교를 fresh 읽기 전에 캡처
 *  · UX 터치 흔적 — 글래스/글로우 포인터 + 2중 리플, 0.85~1.1초, 실행 타임라인 불변
 */
class ControllerV021RegressionTest {

    private fun controllerSrc() = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
    private fun glassSrc() = File("src/main/java/com/chunbong/phoneagent/overlay/GlassOverlay.kt").readText()
    private fun shotSrc() = File("src/main/java/com/chunbong/phoneagent/engine/Screenshotter.kt").readText()
    private fun cursorSrc() = File("src/main/java/com/chunbong/phoneagent/overlay/CursorRenderer.kt").readText()
    private fun bridgeSrc() = File("../bridge/phone_agent_bridge.py").readText()

    @Test
    fun f1_glassOverlayHasShowSeqAndStaleFrameTokenGuard() {
        val g = glassSrc()
        // 표시 세대(showSeq) — 지연 자동 제거는 자기 세대가 아직 현재이고 창이 붙어 있을 때만
        assertTrue(g.contains("private var showSeq = 0"))
        assertTrue(g.contains("val seq = ++showSeq"))
        assertTrue(g.contains("if (seq != showSeq || !attached)"))
        assertTrue(g.contains("if (seq == showSeq && attached)"))
        // Handler(main Looper) + removeCallbacks — View.postDelayed 가 RunQueue 에 쌓이던 스테일 타이머 제거
        assertTrue(g.contains("private val mainHandler = Handler(Looper.getMainLooper())"))
        assertTrue(g.contains("mainHandler.removeCallbacks(it)"))
        assertTrue(g.contains("mainHandler.postDelayed(r, PreviewOverlayPolicy.GHOST_HOLD_MS)"))
        assertFalse("View.postDelayed 스테일 타이머 금지", g.contains("v.postDelayed"))
        // stop() 뒤 예약된 프레임 콜백 재무장 차단 — 토큰 비교
        assertTrue(g.contains("if (token != frameToken) return@postFrameCallback"))
        assertTrue(g.contains("frameToken++"))
        val stopBody = g.substringAfter("fun stop() {").substringBefore("private fun scheduleFrame()")
        assertTrue(stopBody.contains("frameToken++"))
        assertTrue(stopBody.contains("frameScheduled = false"))
        // removeWindow 는 세대 증가 + stop()
        val removeBody = g.substringAfter("private fun removeWindow(").substringBefore("fun show(")
        assertTrue(removeBody.contains("showSeq++"))
        assertTrue(removeBody.contains("v.stop()"))
        assertTrue(removeBody.contains("cancelAutoRemove()"))
        // show() 는 이전 자동 제거를 무장 해제한다
        val showBody = g.substringAfter("fun show(").substringBefore("suspend fun showAndAwaitCommit(")
        assertTrue(showBody.contains("cancelAutoRemove()"))
        assertTrue(showBody.contains("val seq = ++showSeq"))
        assertTrue(showBody.contains("v.start(target, tapX.toFloat(), tapY.toFloat(), label, theme, fromX, fromY, leadMs, seq)"))
        // onFinished 는 자기 세대를 넘긴다
        assertTrue(g.contains("var onFinished: ((Int) -> Unit)? = null"))
        assertTrue(g.contains("onFinished?.invoke(seq)"))
    }

    @Test
    fun ux_touchTraceIsGlowPointerAndDoubleRippleWithin085To11Seconds() {
        val g = glassSrc()
        val c = cursorSrc()
        // 타임라인(0.85~1.1초) + 등장 → 플래시 → 2중 리플 → 페이드아웃
        assertTrue(g.contains("this.plan = TouchTracePolicy.plan(leadMs, theme.rippleSpeedMs.toLong())"))
        assertTrue(g.contains("if (TouchTracePolicy.isActive(elapsed, plan))"))
        assertTrue(g.contains("TouchTracePolicy.globalAlpha(elapsed, p)"))
        assertTrue(g.contains("renderer.drawTouchPointer("))
        assertTrue(g.contains("TouchTracePolicy.appearScale(elapsed, p.appearMs)"))
        assertTrue(g.contains("TouchTracePolicy.tapFlash(elapsed, p)"))
        assertTrue(g.contains("renderer.drawGlowRing("))
        assertTrue(g.contains("TouchTracePolicy.rings(p, theme.rippleRings)"))
        assertTrue(c.contains("fun drawTouchPointer("))
        assertTrue(c.contains("fun drawGlowRing("))
        assertTrue(c.contains("RadialGradient"))
        // 0.85~1.1초 · 끝 페이드아웃 300ms · 유지 60ms
        assertEquals(950L, TouchTracePolicy.TOTAL_VISIBLE_MS)
        assertTrue(TouchTracePolicy.TOTAL_VISIBLE_MS in 850L..1100L)
        assertEquals(300L, TouchTracePolicy.FADE_OUT_MS)
        assertEquals(60L, PreviewOverlayPolicy.GHOST_HOLD_MS)
        // 빠른 등장 — 90ms 스케일 인
        assertEquals(90L, TouchTracePolicy.APPEAR_MS)
        // 고속 모드 실행 타임라인 불변 — leadMs(80ms) 를 그대로 탭 시점으로 쓴다
        assertTrue(g.contains("this.leadMs = leadMs"))
        assertTrue(g.contains("this.plan = TouchTracePolicy.plan(leadMs, theme.rippleSpeedMs.toLong())"))
        assertEquals(80L, TouchTracePolicy.plan(80).tapAtMs)
        // 좌상단 (0,0)·화면 전체 테두리 금지 불변식 유지
        assertTrue(controllerSrc().contains("val rect = if (!hasCoords) RectX.EMPTY"))
    }

    @Test
    fun f2_probeDistinguishesThrottleFromSecurity() {
        val s = shotSrc()
        assertTrue(s.contains("ScreenshotProbePolicy.shouldSkipForThrottle"))
        assertTrue(s.contains("ScreenshotProbePolicy.probeVerdict"))
        assertTrue(s.contains("var lastShotRequestAtMs: Long = 0L"))
        assertTrue(s.contains("markShotRequest()"))
        val probe = s.substringAfter("suspend fun probeSecureSignal()").substringBefore("suspend fun captureOnce(")
        assertTrue(probe.contains("shouldSkipForThrottle"))
        assertTrue(probe.contains("probeVerdict"))
        // 실제 보안 실패만 false 로
        assertFalse(ScreenshotProbePolicy.isSecurityFailure(ScreenshotProbePolicy.ERROR_INTERVAL_TIME_SHORT))
        assertTrue(ScreenshotProbePolicy.isSecurityFailure(ScreenshotProbePolicy.ERROR_SECURE_WINDOW))
        assertTrue(ScreenshotProbePolicy.probeVerdict(false, ScreenshotProbePolicy.ERROR_INTERVAL_TIME_SHORT))
        assertFalse(ScreenshotProbePolicy.probeVerdict(false, ScreenshotProbePolicy.ERROR_SECURE_WINDOW))
    }

    @Test
    fun f3_dispatchGateHasDistinctStopReasonsAndLogs() {
        val gate = File("src/main/java/com/chunbong/phoneagent/core/DispatchGate.kt").readText()
        assertTrue(gate.contains("!serviceSame -> StopReason.SERVICE_CHANGED"))
        assertTrue(gate.contains("!previewVisible -> StopReason.PREVIEW_LOST"))
        assertFalse(gate.contains("-> StopReason.UNKNOWN"))
        val exec = File("src/main/java/com/chunbong/phoneagent/engine/ActionExecutor.kt").readText()
        assertTrue(exec.contains("denied stage=beforeDispatch"))
        assertTrue(exec.contains("denied stage=recheck"))
        assertTrue(controllerSrc().contains("gate denied reason="))
        // 아일랜드 문구도 새 사유를 가진다
        val phrases = File("src/main/java/com/chunbong/phoneagent/overlay/island/ActionPhrases.kt").readText()
        assertTrue(phrases.contains("StopReason.PREVIEW_LOST ->"))
        assertTrue(phrases.contains("StopReason.SERVICE_CHANGED ->"))
        // 프로토콜 오류 매핑도 새 사유를 덮는다
        val proto = File("src/main/java/com/chunbong/phoneagent/core/Protocol.kt").readText()
        assertTrue(proto.contains("StopReason.PREVIEW_LOST, StopReason.SERVICE_CHANGED"))
    }

    @Test
    fun f4_treeHintRequiresForegroundPackageMatch() {
        val c = controllerSrc()
        val tree = c.substringAfter("private fun handleTree(").substringBefore("private suspend fun handleScreenshot(")
        assertTrue(tree.contains("val foreground = svc.foregroundPackage?.takeIf { it.isNotBlank() } ?: tree.rootPackage"))
        assertTrue(tree.contains("HybridReadPolicy.resolveHint(parsedHint, appMapCache.get(foreground), foreground)"))
        assertTrue(tree.contains("HybridReadPolicy.bestMatch(hint, tree.nodes.flatMap { listOf(it.text, it.contentDescription) }, foreground)"))
        assertTrue(tree.contains("put(\"package\", JsonPrimitive(foreground))"))
        val hybrid = File("src/main/java/com/chunbong/phoneagent/core/HybridReadPolicy.kt").readText()
        assertTrue(hybrid.contains("fun hintMatchesForeground("))
        assertTrue(hybrid.contains("fun resolveHint("))
        assertTrue(hybrid.contains("if (foregroundPackage != null && !hintMatchesForeground(hint, foregroundPackage)) return null"))
        // 브리지 — tree 응답의 실제 전경 패키지로 ui_pkg 보정(스트림 없이도 스테일 해소)
        val b = bridgeSrc()
        assertTrue(b.contains("result.get(\"evidence\") == \"tree\""))
        assertTrue(b.contains("self.ui_pkg = pkg.strip()"))
    }

    @Test
    fun f5_screenshotComparesRevCapturedBeforeFreshRead() {
        val c = controllerSrc()
        val shot = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        val revIdx = shot.indexOf("val revBefore = svc.currentRev()")
        val freshIdx = shot.indexOf("svc.readSemanticTree(fresh = true)")
        assertTrue("revBefore 캡처 존재", revIdx >= 0)
        assertTrue("fresh 읽기보다 먼저 rev 캡처", freshIdx >= 0 && revIdx < freshIdx)
        assertTrue(shot.contains("FrameHashPolicy.matchesRev(ifNoneMatch, revBefore)"))
        assertTrue(shot.contains("FrameHashPolicy.matchesHash(ifNoneMatch, hashBefore)"))
        assertTrue(shot.contains("lastScreenshotDigest"))
        assertFalse(shot.contains("FrameHashPolicy.matchesIfNoneMatch(ifNoneMatch, rev, hash)"))
    }
}
