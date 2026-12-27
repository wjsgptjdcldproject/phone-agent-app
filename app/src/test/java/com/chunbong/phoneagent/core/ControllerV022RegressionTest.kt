package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.engine.PostVerifyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.2 — SM_S928N v0.2.1 실기기 QA(`work/sm-s928n-v021-qa-2026-12-27/REPORT.md` §4) 결함 N-1~N-6 회귀 · 배선 가드.
 *  · N-1 `screenshot` 연속 호출(333ms 스로틀)의 `capture_secure` 오판 — captureOnce 도 ScreenshotProbePolicy 로
 *        안전 대기·errorCode 3 재시도·스로틀 소진(4008 capture_throttled) 구분·로그
 *  · N-2 `open_app` 첫 호출 verified:false(foreground_mismatch) — 전경 확정 최소 관측 창 900ms · 이벤트 대기 · 마지막 강제 재확인
 *  · N-3 앱 전환 직후 첫 `tree` app_map 힌트 없음 — 브리지 전체 힌트 카탈로그(app_map_hints) → 폰 패키지별 캐시 → 전경 패키지 선택
 *  · N-4 no-op(no_change) 탭의 「확인하지 못했어요」 경고 카드 — 조용한 한 줄(변화 없음) + 자동 펼침 금지
 *  · N-5 `if_none_match` unchanged 응답의 rev 불필요 +1 — peekSemanticTree(fresh, rev 유지)
 *  · N-6 AOSP 333ms 경계 여유 마진 확대 — SAFE_GAP_MS 380ms
 *  · 가벼운 트리 연산 — sortedBy·중간 map·O(n²) 멤버십 검사 제거(한 번의 순회로 보임/화면 밖 분리)
 */
class ControllerV022RegressionTest {

    private fun controllerSrc() = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
    private fun serviceSrc() = File("src/main/java/com/chunbong/phoneagent/service/AgentAccessibilityService.kt").readText()
    private fun shotSrc() = File("src/main/java/com/chunbong/phoneagent/engine/Screenshotter.kt").readText()
    private fun postVerifySrc() = File("src/main/java/com/chunbong/phoneagent/engine/PostVerifyPolicy.kt").readText()
    private fun semanticSrc() = File("src/main/java/com/chunbong/phoneagent/engine/SemanticTreePolicy.kt").readText()
    private fun bridgeSrc() = File("../bridge/phone_agent_bridge.py").readText()

    @Test
    fun n1_capturePathUsesSameThrottlePolicyWithSafeWaitRetryAndDistinctError() {
        val s = shotSrc()
        // captureOnce 는 호환 래퍼 — 실제 경로는 captureWithRetry (스로틀 안전 대기 + 재시도)
        assertTrue(s.contains("suspend fun captureOnce("))
        assertTrue(s.contains("): Bitmap? = captureWithRetry(maxWidthPx, crop).bitmap"))
        val capture = s.substringAfter("suspend fun captureWithRetry(").substringBefore("private suspend fun awaitThrottleGapMs(")
        assertTrue("안전 간격 대기", capture.contains("awaitThrottleGapMs()"))
        assertTrue("재시도 판정은 정책 하나로", capture.contains("ScreenshotProbePolicy.shouldRetryCapture(code, attempt)"))
        assertTrue("실패 코드 로그", capture.contains("Log.w(TAG, \"capture failed — \${ScreenshotProbePolicy.describe(false, code)}"))
        assertTrue("재시도 로그", capture.contains("Log.i(") && capture.contains("capture throttled"))
        // 대기 계산도 정책 함수
        assertTrue(s.contains("ScreenshotProbePolicy.waitForSafeGapMs(SystemClock.uptimeMillis(), lastShotRequestAtMs)"))
        // onFailure(errorCode) 를 그대로 돌려준다(무로그 null 금지)
        assertTrue(s.contains("override fun onFailure(errorCode: Int) {"))
        assertTrue(s.contains("cont.resume(null to errorCode)"))
        // CaptureOutcome — errorCode 구분 타입
        assertTrue(s.contains("data class CaptureOutcome("))
        assertTrue(s.contains("val errorCode: Int"))
        // 컨트롤러 — 스로틀 소진은 4005 가 아니라 재시도 가능한 CAPTURE_THROTTLED
        val c = controllerSrc()
        val shot = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        assertTrue(shot.contains("svc.screenshotter?.captureWithRetry(maxWidthPx = maxW, crop = crop)"))
        assertTrue(shot.contains("ScreenshotProbePolicy.isThrottleError(code)"))
        assertTrue(shot.contains("return Protocol.errorFor(StopReason.CAPTURE_THROTTLED, id)"))
        assertTrue(shot.contains("Log.w(TAG, \"screenshot failed — \${ScreenshotProbePolicy.describe(false, code)}"))
        // CAPTURE_THROTTLED → 4008 RATE_LIMITED (4005 아님)
        assertEquals(Protocol.Errors.RATE_LIMITED, Protocol.errorFor(StopReason.CAPTURE_THROTTLED, "x").error?.code)
        assertEquals("capture_throttled", Protocol.errorFor(StopReason.CAPTURE_THROTTLED, "x").error?.message)
        assertEquals(Protocol.Errors.BLOCKED_SECURITY, Protocol.errorFor(StopReason.CAPTURE_SECURE, "x").error?.code)
        // 정책 기본값·재시도 규칙
        assertEquals(380L, ScreenshotProbePolicy.SAFE_GAP_MS)
        assertEquals(2, ScreenshotProbePolicy.MAX_CAPTURE_ATTEMPTS)
        assertTrue(ScreenshotProbePolicy.shouldRetryCapture(ScreenshotProbePolicy.ERROR_INTERVAL_TIME_SHORT, 1))
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(ScreenshotProbePolicy.ERROR_INTERVAL_TIME_SHORT, 2))
        assertFalse(ScreenshotProbePolicy.shouldRetryCapture(ScreenshotProbePolicy.ERROR_SECURE_WINDOW, 1))
    }

    @Test
    fun n2_openAppForegroundVerificationWaitsLongerWithEventWaitAndFinalRecheck() {
        val p = postVerifySrc()
        assertTrue(p.contains("const val FOREGROUND_CONFIRM_MIN_TIMEOUT_MS = 900L"))
        assertTrue(p.contains("fun observeTimeoutMs(kind: ActionKind, timing: ActionTiming): Long"))
        assertTrue(p.contains("fun waitsForUiEvent(kind: ActionKind): Boolean"))
        assertTrue(p.contains("VerifyBasis.UI_CHANGED, VerifyBasis.HOME_PACKAGE, VerifyBasis.FOREGROUND_PACKAGE -> true"))
        assertEquals(900L, PostVerifyPolicy.observeTimeoutMs(ActionKind.OPEN_APP, FastModePolicy.FAST))
        assertEquals(350L, PostVerifyPolicy.observeTimeoutMs(ActionKind.TAP, FastModePolicy.FAST))
        val c = controllerSrc()
        val observe = c.substringAfter("private suspend fun observePostVerify(").substringBefore("private fun resolveHomePackage(")
        assertTrue("기한은 정책 함수로", observe.contains("val deadline = SystemClock.uptimeMillis() + PostVerifyPolicy.observeTimeoutMs(prepared.kind, timing)"))
        assertTrue("이벤트 대기 기준도 정책", observe.contains("val eventBasis = PostVerifyPolicy.waitsForUiEvent(prepared.kind)"))
        assertTrue("기한 직전 마지막 강제 재확인", observe.contains("runCatching { svc.refreshWindows() }"))
        assertTrue(observe.contains("open_app postverify — final recheck confirmed foreground"))
        // fast 경로(open_app)가 old 350ms 고정 비교로 돌아가지 않는다
        assertFalse(observe.contains("timing.observeTimeoutMs\n"))
    }

    @Test
    fun n3_firstTreeAfterAppSwitchUsesForegroundHintFromBridgeCatalog() {
        val c = controllerSrc()
        val tree = c.substringAfter("private fun handleTree(").substringBefore("private suspend fun handleScreenshot(")
        assertTrue(tree.contains("HybridReadPolicy.parseHintCatalog(params?.get(\"app_map_hints\") as? JsonArray).forEach { appMapCache.put(it) }"))
        // 기존 F4 계약 유지 — 전경 패키지 대조 필수
        assertTrue(tree.contains("HybridReadPolicy.resolveHint(parsedHint, appMapCache.get(foreground), foreground)"))
        val h = File("src/main/java/com/chunbong/phoneagent/core/HybridReadPolicy.kt").readText()
        assertTrue(h.contains("fun parseHintCatalog(arr: JsonArray?, max: Int = MAX_CATALOG_HINTS): List<AppMapHint>"))
        val b = bridgeSrc()
        assertTrue(b.contains("def app_map_catalog(self"))
        assertTrue(b.contains("out_params[\"app_map_hints\"] = catalog"))
        assertTrue(b.contains("if method == \"tree\":"))
    }

    @Test
    fun n4_noChangeTapShowsQuietPhraseAndNeverExpandsWarningCard() {
        // ActionEvent 가 결과 증거를 싣는다
        val ev = File("src/main/java/com/chunbong/phoneagent/core/ActionEvent.kt").readText()
        assertTrue(ev.contains("val evidence: String = \"\""))
        // ActionExecutor — 종료 이벤트에 evidence 전달
        val exec = File("src/main/java/com/chunbong/phoneagent/engine/ActionExecutor.kt").readText()
        assertTrue(exec.contains("StopReason.FAILED_UNVERIFIED else null, action.commandId, evidence))"))
        // ActionPhrases — no_change 는 조용한 문구
        val phrases = File("src/main/java/com/chunbong/phoneagent/overlay/island/ActionPhrases.kt").readText()
        assertTrue(phrases.contains("const val NO_CHANGE_TEXT = \"변화 없음 · 그대로예요\""))
        assertTrue(phrases.contains("fun noChange(): Phrase"))
        assertTrue(phrases.contains("ActionPhase.FINISHED_UNVERIFIED -> if (PostVerifyPolicy.isNoChange(event.evidence)) noChange() else unverified()"))
        // IslandAutoExpand — no-op 은 강제 펼침 아님 + decide false
        val expand = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandAutoExpand.kt").readText()
        assertTrue(expand.contains("fun isQuietNoChange(event: ActionEvent): Boolean"))
        assertTrue(expand.contains("ActionPhase.FINISHED_UNVERIFIED -> !PostVerifyPolicy.isNoChange(event.evidence)"))
        assertTrue(expand.contains("if (isQuietNoChange(event)) return false"))
        // IslandOverlayController — no-op 은 중립(!) 아이콘·흰 링(빨간 ✕ 아님)
        val overlay = File("src/main/java/com/chunbong/phoneagent/overlay/island/IslandOverlayController.kt").readText()
        assertTrue(overlay.contains("val noChange = PostVerifyPolicy.isNoChange(event.evidence)"))
        assertTrue(overlay.contains("glyph = if (noChange) ResultGlyph.STOPPED else ResultGlyph.FAILED"))
        assertTrue(overlay.contains("ringColor = if (noChange) IslandColors.WHITE else IslandColors.DESTRUCTIVE_RED"))
        // 정책 판별 — 합성 증거의 접미사
        assertTrue(PostVerifyPolicy.isNoChange("gesture_completed+postverify:no_change"))
        assertFalse(PostVerifyPolicy.isNoChange("launch_intent+postverify:foreground_mismatch"))
        // 기존 문구·계약 불변
        assertEquals("완료 확인 못 함 · 다시 시도 안 함", com.chunbong.phoneagent.overlay.island.ActionPhrases.unverified().text)
        assertEquals("변화 없음 · 그대로예요", com.chunbong.phoneagent.overlay.island.ActionPhrases.noChange().text)
    }

    @Test
    fun n5_unchangedScreenshotKeepsRevWithoutIncrement() {
        val svc = serviceSrc()
        assertTrue(svc.contains("fun peekSemanticTree(): TreeSnapshot = readSemanticTreeInternal(fresh = true, maxAgeMs = 0L, bumpRev = false)"))
        assertTrue(svc.contains("private fun readSemanticTreeInternal(fresh: Boolean, maxAgeMs: Long, bumpRev: Boolean): TreeSnapshot"))
        assertTrue(svc.contains("if (bumpRev) snapshotRev.incrementAndGet()"))
        // 기존 시그니처는 유지(readSemanticTree(fresh, maxAgeMs) → bumpRev=true)
        assertTrue(svc.contains("fun readSemanticTree(fresh: Boolean = true, maxAgeMs: Long = 0L): TreeSnapshot"))
        val c = controllerSrc()
        val shot = c.substringAfter("private suspend fun handleScreenshot(").substringBefore("private fun streamJson(")
        val peekIdx = shot.indexOf("val shotTree = svc.peekSemanticTree()")
        val revIdx = shot.indexOf("val revBefore = svc.currentRev()")
        assertTrue("revBefore 캐쳐", revIdx >= 0)
        assertTrue("peekSemanticTree 로 무변경 확인", peekIdx > revIdx)
        assertTrue("수정 전 fresh 읽기 제거", !shot.contains("val shotTree = svc.readSemanticTree(fresh = true)"))
        // unchanged 응답 rev 는 현재 rev(peek 가 올리지 않으므로 revBefore 와 같다)
        assertTrue(shot.contains("put(\"rev\", JsonPrimitive(rev))"))
        // 캡처 경로의 afterTree 는 종전대로 fresh(rev +1) — 캡처로 이어지면 rev 가 올라간다
        assertTrue(shot.contains("val afterTree = svc.readSemanticTree(fresh = true)"))
    }

    @Test
    fun n6_safeGapMarginIsExpandedBeyond333ms() {
        val p = File("src/main/java/com/chunbong/phoneagent/core/ScreenshotProbePolicy.kt").readText()
        assertTrue(p.contains("const val SAFE_GAP_MS = 380L"))
        assertTrue(p.contains("const val SAFE_MARGIN_MS = SAFE_GAP_MS - SERVER_MIN_INTERVAL_MS"))
        assertEquals(333L, ScreenshotProbePolicy.SERVER_MIN_INTERVAL_MS)
        assertEquals(47L, ScreenshotProbePolicy.SAFE_MARGIN_MS)
        // 경계 — 379ms 는 스킵, 380ms 는 허용
        assertTrue(ScreenshotProbePolicy.shouldSkipForThrottle(1000L, 621L))
        assertFalse(ScreenshotProbePolicy.shouldSkipForThrottle(1000L, 620L))
        assertEquals(280L, ScreenshotProbePolicy.waitForSafeGapMs(1000L, 900L))
    }

    @Test
    fun lightTreeComputationIsSinglePassWithoutSortOrQuadraticMembershipCheck() {
        val s = semanticSrc()
        assertFalse("sortedBy 정렬 제거", s.contains(".sortedBy {"))
        assertFalse("중간 map 할당 제거", s.contains("kept.map { n ->"))
        assertFalse("O(n²) 멤버십 검사 제거", s.contains("it !in limited"))
        assertTrue(s.contains("val visible = ArrayList<NodeSnapshot>"))
        assertTrue(s.contains("val offscreen = ArrayList<NodeSnapshot>()"))
        assertTrue(s.contains("val truncated = keptCount > limited.size"))
        // 기존 계약(상수·시그니처) 불변
        assertTrue(s.contains("fun toSemantic("))
        assertTrue(s.contains("const val MAX_TEXT_CHARS = 120"))
        assertTrue(s.contains("fun intersectsViewport(n: NodeSnapshot, viewportW: Int, viewportH: Int): Boolean"))
    }
}
