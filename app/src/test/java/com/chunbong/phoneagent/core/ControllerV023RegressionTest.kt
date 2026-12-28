package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.overlay.AuroraPearlShaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.3 — 「C · 펄 글래스 오로라」 AGSL 구현 · 배선 가드(소스 대조 · 순수 로직).
 *  · AGSL 유니폼 이름과 Kotlin 렌더러의 `setFloatUniform(...)` 이 1:1 인가
 *  · 셰이더 수식이 시안 정본 C 파라미터(Ø172px · 1.5px 림 · 420ms 2겹 · front 20+1100·p^0.92 · ±13px 사인 리본)인가
 *  · 232dp bounding 창 · API 33+ RuntimeShader / API<33 스프라이트 폴백 · 미지원 스위치
 *  · open_app 직전 옛 화면 1장(probeSecureSnapshot) → ACTING 스윕 · 취소 지점(새 명령·STOP·화면 꺼짐·잠금·오류)
 *  · v0.2.1 TouchTracePolicy 타임라인 · v0.2.2 N-1~N-6 수정분 불변(회귀 0)
 */
class ControllerV023RegressionTest {

    private fun src(rel: String) = File("src/main/java/com/chunbong/phoneagent/$rel").readText()

    private fun touchOverlaySrc() = src("overlay/AuroraPearlTouchOverlay.kt")
    private fun sweepOverlaySrc() = src("overlay/ScreenSweepOverlay.kt")
    private fun glassSrc() = src("overlay/GlassOverlay.kt")
    private fun controllerSrc() = src("service/AgentController.kt")
    private fun screenshotterSrc() = src("engine/Screenshotter.kt")
    private fun policySrc() = src("core/AuroraPearlPolicy.kt")
    private fun touchPolicySrc() = src("core/TouchTracePolicy.kt")

    private fun uniformsOf(shader: String): List<String> =
        Regex("""uniform\s+(?:float2|float3|float4|float|int)\s+(\w+)\s*;""").findAll(shader).map { it.groupValues[1] }.toList()

    @Test
    fun touchShaderUniformsMatchUniformListAndRendererSetters() {
        val declared = uniformsOf(AuroraPearlShaders.TOUCH)
        assertEquals(AuroraPearlShaders.TOUCH_UNIFORMS, declared)
        val renderer = touchOverlaySrc()
        for (name in declared) {
            assertTrue("터치 렌더러가 유니폼 $name 를 설정해야 한다", renderer.contains("setFloatUniform(\"$name\""))
        }
        // uCenter 는 float2 — 2인자 설정
        assertTrue(renderer.contains("shader.setFloatUniform(\"uCenter\", cx, cy)"))
        // 3패스 — 가산(0) · 오브 SRC_OVER(1) · 가산(2)
        assertTrue(renderer.contains("setFloatUniform(\"uPass\", 0f)"))
        assertTrue(renderer.contains("setFloatUniform(\"uPass\", 1f)"))
        assertTrue(renderer.contains("setFloatUniform(\"uPass\", 2f)"))
        assertTrue(renderer.contains("BlendMode.PLUS") && renderer.contains("BlendMode.SRC_OVER"))
    }

    @Test
    fun sweepShaderUniformsMatchUniformListAndRendererSetters() {
        val declared = uniformsOf(AuroraPearlShaders.SWEEP)
        assertEquals(AuroraPearlShaders.SWEEP_UNIFORMS, declared)
        assertTrue(AuroraPearlShaders.SWEEP.contains("uniform shader ${AuroraPearlShaders.SWEEP_OLD_CHILD};"))
        val renderer = sweepOverlaySrc()
        for (name in declared) {
            assertTrue("스윕 렌더러가 유니폼 $name 를 설정해야 한다", renderer.contains("setFloatUniform(\"$name\""))
        }
        assertTrue(renderer.contains("setInputShader(AuroraPearlShaders.SWEEP_OLD_CHILD, child)"))
        assertTrue(renderer.contains("BitmapShader(bmp"))
    }

    @Test
    fun touchShaderIsConceptC_pearlOrbRimAndTwoRings() {
        val s = AuroraPearlShaders.TOUCH
        // 진주빛 광원 렌즈 코어 Ø172px (R = 86)
        assertTrue(s.contains("float R = 86.0 * k * s;"))
        // 1.5px 콘익 오로라 림(콘익 팔레트 aqua→pink→lav→mint→gold)
        assertTrue(s.contains("float3 conicPalette(float f)"))
        assertTrue(s.contains("float rRim = R * 0.985;"))
        assertTrue(s.contains("crisp(d - rRim, 0.95 * s * k)"))       // 1.9px 폭 → 1.5px 림
        // 2겹 리플(uRing1·uRing2) + 콘익 얇은 림
        assertTrue(s.contains("float3 rippleLayer("))
        assertTrue(s.contains("rippleLayer(q, d, ang, uRing1T, uRing1R, uRing1A, 0.0, uRot, k, A)"))
        assertTrue(s.contains("rippleLayer(q, d, ang, uRing2T, uRing2R, uRing2A, 1.0, uRot, k, A)"))
        // 3패스 분기
        assertTrue(s.contains("if (uPass < 0.5)"))
        assertTrue(s.contains("if (uPass < 1.5)"))
        // 팔레트 C 정본
        for (hex in listOf("C_PEARL", "C_PINK", "C_AQUA", "C_LAV", "C_GOLD", "C_MINT")) {
            assertTrue("팔레트 $hex", s.contains("const float3 $hex"))
        }
        // A·B 시안(실크 오로라 · 비비드 오로라) 색은 들어오지 않는다
        assertFalse(s.contains("0.2471, 0.8510, 1.0"))   // B cyan #3FD9FF
        assertFalse(s.contains("0.5922, 0.4392, 1.0"))   // B lavender #9770FF
        assertFalse(s.contains("0.4902, 0.8784, 1.0"))   // A cyan #7DE0FF
    }

    @Test
    fun sweepShaderIsConceptC_glassBandAndBoundaryRibbon() {
        val s = AuroraPearlShaders.SWEEP
        assertTrue(s.contains("float front = (20.0 + 1100.0 * pow(p01, 0.92)) * sx;"))
        assertTrue(s.contains("float curve = (58.0 * (0.5 - yn) + 13.0 * sin(yn * PI * 2.2 + 0.4)) * sx;"))
        assertTrue(s.contains("float oldOff = enter * 58.0 * sx;"))
        assertTrue(s.contains("-280.0 * sx") && s.contains("160.0 * sx"))
        assertTrue(s.contains("(p.x - (front - 280.0 * sx)) / (440.0 * sx)"))
        assertTrue(s.contains("uHasOld > 0.5 && dx >= 0.0"))
        assertTrue(s.contains("float4 bandRamp(float g)"))
        assertTrue(s.contains("for (int s = 0; s < 12; s++)"))          // 진주 글린트 12점
        // 새 화면(−76→0)은 오버레이가 다른 앱 창을 옮길 수 없어 경계 리드로 근사 — 정책 함수는 유지
        assertTrue(policySrc().contains("fun sweepNewOffsetPx("))
    }

    @Test
    fun pearlCoreUses232dpBoundingWindowWithApi33GuardAndSpriteFallback() {
        val s = touchOverlaySrc()
        // 232dp bounding 창 · 접근성 오버레이 · 터치 통과
        assertTrue(s.contains("AuroraPearlPolicy.windowSizePx(density)"))
        assertTrue(s.contains("WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue(s.contains("FLAG_NOT_TOUCHABLE"))
        assertTrue(s.contains("AuroraPearlPolicy.windowOrigin(tapX, tapY, screenW, screenH, size)"))
        // API 33+ RuntimeShader · API<33 스프라이트 폴백
        assertTrue(s.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU"))
        assertTrue(s.contains("RuntimeShader(AuroraPearlShaders.TOUCH)"))
        assertTrue(s.contains("R.drawable.pearl_bloom"))
        assertTrue(s.contains("R.drawable.pearl_orb"))
        assertTrue(s.contains("R.drawable.pearl_rim"))
        assertTrue(s.contains("R.drawable.pearl_ripple"))
        // 컴파일 실패 → null → 스프라이트 폴백(크래시 0)
        assertTrue(s.contains("catch (t: Throwable)"))
        assertTrue(s.contains("PeralSpriteFallback") || s.contains("스프라이트 폴백"))
        // 폴백 스프라이트 자산 존재
        for (f in listOf("pearl_bloom.png", "pearl_orb.png", "pearl_rim.png", "pearl_ripple.png", "pearl_sweep_band.png")) {
            val file = File("src/main/res/drawable-nodpi/$f")
            assertTrue("자산 $f", file.exists() && file.length() > 1024)
        }
    }

    @Test
    fun glassOverlayHostsPearlCoreOnTheSameClockAndKeepsLegacyFallback() {
        val g = glassSrc()
        assertTrue(g.contains("private val pearlCore = AuroraPearlTouchOverlay(service)"))
        assertTrue(g.contains("val coreOk = pearlCore.show(tapX, tapY, leadMs, commitAt, theme)"))
        assertTrue(g.contains("if (!coreOk) {"))
        assertTrue(g.contains("v.pearlActive = false"))
        assertTrue(g.contains("var pearlActive: Boolean = false"))
        assertTrue(g.contains("if (!pearlActive) {"))
        assertTrue(g.contains("pearlCore.hide()"))
        assertTrue(g.contains("pearlCore.release()"))
        // 232dp 창이 그리면 유리판은 ③④(v0.2.1 글래스 포인터·글로우 링)를 건너뛴다
        assertTrue(g.contains("v.pearlActive = true"))
    }

    @Test
    fun sweepIsWiredToOpenAppWithOldScreenSnapshotAndCancelPoints() {
        val c = controllerSrc()
        assertTrue(c.contains("sweep = ScreenSweepOverlay(service)"))
        assertTrue(c.contains("sweep?.releaseAll()"))
        // open_app recheck — 옛 화면 1장(정책은 probeSecureSignal 과 동일)
        assertTrue(c.contains("if (prepared.kind == ActionKind.OPEN_APP) {"))
        assertTrue(c.contains("val probe = svc.screenshotter?.probeSecureSnapshot()"))
        assertTrue(c.contains("pendingSweepBitmap = probe.bitmap"))
        assertTrue(c.contains("return@run StopReason.CAPTURE_SECURE"))
        // ACTING 순간 스윕 · 새 명령이면 즉시 취소
        assertTrue(c.contains("event.phase == ActionPhase.STARTED -> sweep?.cancel(\"new_command\")"))
        assertTrue(c.contains("event.phase == ActionPhase.ACTING && event.kind == ActionKind.OPEN_APP -> {"))
        assertTrue(c.contains("val shown = sweep?.show(old) ?: false"))
        // 취소 지점 — STOP · 세션 종료 · 화면 꺼짐 · 잠금 · 오류
        for (reason in listOf("stopped", "session_end", "screen_off", "locked", "error")) {
            assertTrue("취소 사유 $reason", c.contains("sweep?.cancel(\"$reason\")"))
        }
        assertTrue(c.contains("private fun discardPendingSweep()"))
    }

    @Test
    fun screenshotterHasProbeSecureSnapshotWithSamePolicyAsProbe() {
        val s = screenshotterSrc()
        assertTrue(s.contains("data class ProbeOutcome("))
        assertTrue(s.contains("suspend fun probeSecureSnapshot(maxWidthPx: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX): ProbeOutcome {"))
        val fn = s.substringAfter("suspend fun probeSecureSnapshot(").substringBefore("/** 요청 시 1회성 스크린샷")
        assertTrue(fn.contains("ScreenshotProbePolicy.shouldSkipForThrottle(now, lastShotRequestAtMs)"))
        assertTrue(fn.contains("captureAttempt(maxWidthPx, null)"))
        assertTrue(fn.contains("ScreenshotProbePolicy.probeVerdict(false, code)"))
        assertTrue(fn.contains("ProbeOutcome(true, null)"))     // 스로틀 skip → 밴드 온리 폴백
        assertTrue(fn.contains("ProbeOutcome(verdict, null)"))
        // 기존 프로브·캡처 경로(v0.2.1 F2 · v0.2.2 N-1/N-6) 그대로
        assertTrue(s.contains("suspend fun probeSecureSignal(): Boolean {"))
        assertTrue(s.contains("suspend fun captureWithRetry("))
    }

    @Test
    fun sweepViewRuns720msClockAndRecyclesBitmap() {
        val s = sweepOverlaySrc()
        assertTrue(s.contains("AuroraPearlPolicy.sweepActive(elapsed)"))
        assertTrue(s.contains("AuroraPearlPolicy.sweepProgress(elapsed)"))
        assertTrue(s.contains("it.onFinished = { removeWindow(\"finished\") }"))
        assertTrue(s.contains("runCatching { bmp.recycle() }"))
        assertTrue(s.contains("RuntimeShader(AuroraPearlShaders.SWEEP)"))
        assertTrue(s.contains("R.drawable.pearl_sweep_band"))
        assertTrue(s.contains("Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU"))
    }

    @Test
    fun touchTraceTimelineAndV022FixesAreUnchanged() {
        // v0.2.1 TouchTracePolicy 정본값 불변
        val t = touchPolicySrc()
        assertTrue(t.contains("const val TOTAL_VISIBLE_MS = 950L"))
        assertTrue(t.contains("const val MIN_VISIBLE_MS = 850L"))
        assertTrue(t.contains("const val MAX_VISIBLE_MS = 1100L"))
        assertTrue(t.contains("const val APPEAR_MS = 90L"))
        assertTrue(t.contains("const val FADE_OUT_MS = 300L"))
        assertTrue(t.contains("const val RING_CYCLE_MAX_MS = 520L"))
        assertTrue(t.contains("const val FLASH_MS = 240L"))
        // 펄 프레임은 TouchTracePolicy 함수만 쓴다(자체 시간 계산 0)
        val p = policySrc()
        assertTrue(p.contains("TouchTracePolicy.globalAlpha(elapsedMs, plan)"))
        assertTrue(p.contains("TouchTracePolicy.appearScale(elapsedMs, plan.appearMs)"))
        assertTrue(p.contains("TouchTracePolicy.tapFlash(elapsedMs, plan)"))
        assertTrue(p.contains("TouchTracePolicy.rings(plan, ringCount.coerceIn(1, RIPPLE_RINGS))"))
        // v0.2.2 N-1~N-6 수정분 불변
        assertEquals(380L, ScreenshotProbePolicy.SAFE_GAP_MS)
        assertEquals(2, ScreenshotProbePolicy.MAX_CAPTURE_ATTEMPTS)
        assertEquals(900L, com.chunbong.phoneagent.engine.PostVerifyPolicy.observeTimeoutMs(ActionKind.OPEN_APP, FastModePolicy.FAST))
        // 버전 (v0.2.7 로 증가 — v0.2.3 회귀 검증은 나머지 항목 그대로)
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("versionCode = 21"))
        assertTrue(gradle.contains("versionName = \"0.2.7\""))
    }
}
