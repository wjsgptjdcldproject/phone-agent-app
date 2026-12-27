package com.chunbong.phoneagent.engine

import android.graphics.Bitmap
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.AuditLog
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.PreviewLeadPolicy
import com.chunbong.phoneagent.core.StopReason
import com.chunbong.phoneagent.security.KillSwitch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * ActionExecutor 리드타임 파이프라인 · 감사 로그 토글(v0.1.4 후속) · v0.1.7 A01/A03.
 *
 * v0.1.7 부터 시계와 대기를 주입한다 — 가짜 시계가 `sleeper` 호출만큼 실제로 흐르므로
 * "커밋 시각 기준 250ms" 같은 시간 조건을 실제 지연 없이 결정적으로 검증한다.
 */
class ActionExecutorTest {

    /** 가짜 단조 시계 — sleeper(ms) 가 시각을 그만큼 진행시킨다. */
    private class FakeTime(start: Long = 10_000L) {
        var t: Long = start
        val now: () -> Long = { t }
        val sleep: suspend (Long) -> Unit = { ms -> if (ms > 0) t += ms }
    }

    private class FakeBackend : ActionBackend {
        var taps = 0
        var onTap: (() -> Unit)? = null
        override suspend fun tap(x: Int, y: Int): ActionResult {
            taps++
            onTap?.invoke()
            return ActionResult(true, evidence = "gesture_completed")
        }

        override suspend fun longPress(x: Int, y: Int, ms: Long): ActionResult = ActionResult(true)
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult = ActionResult(true)
        override suspend fun typeText(text: String): ActionResult = ActionResult(true)
        override suspend fun pressKey(key: Key): ActionResult = ActionResult(true)
        override suspend fun openApp(packageName: String): ActionResult = ActionResult(true)
        override suspend fun screenshot(): Result<Bitmap> = Result.failure(IllegalStateException("unused"))
    }

    /** v0.1.8 A05 — 관측 결과(verified=true) 기본값. */
    private fun verifiedOutcome() = PostVerifyPolicy.PostVerifyOutcome(true, "postverify:ui_changed")

    /** v0.1.8 A05 — 관측하지 못한 결과(ok=true, verified=false). */
    private fun unverifiedOutcome() = PostVerifyPolicy.PostVerifyOutcome(false, "postverify:no_change")

    private fun tapAction(commandId: String = "cmd-audit-1") = PreparedAction(
        commandId = commandId,
        kind = ActionKind.TAP,
        targetPackage = "com.kakao.talk",
        appLabel = "카카오톡",
        x = 540,
        y = 1200,
    )

    private fun executor(
        backend: ActionBackend,
        killSwitch: KillSwitch,
        auditLog: AuditLog?,
        emit: (ActionEvent) -> Unit,
        auditEnabled: () -> Boolean = { true },
        time: FakeTime = FakeTime(),
    ) = ActionExecutor(
        backend = backend,
        killSwitch = killSwitch,
        auditLog = auditLog,
        emit = emit,
        auditEnabled = auditEnabled,
        now = time.now,
        sleeper = time.sleep,
    )

    /** preview 가 요청 시각(now)에 바로 커밋된 것처럼 돌려주는 기본값. */
    private fun ActionExecutorTest.commitNow(time: FakeTime): suspend () -> Long? = { time.t }

    private fun runOnce(dir: File, auditEnabled: Boolean): Pair<List<ActionPhase>, Int> {
        val phases = ArrayList<ActionPhase>()
        val backend = FakeBackend()
        val time = FakeTime()
        val executor = executor(backend, KillSwitch(), AuditLog(dir), { e: ActionEvent -> phases.add(e.phase) }, { auditEnabled }, time)
        val result = runBlocking {
            executor.run(
                action = tapAction(),
                generation = 0L,
                preview = commitNow(time),
                recheck = { null },
                postVerify = { verifiedOutcome() },
            )
        }
        assertTrue(result.ok)
        assertTrue(result.verified)
        return phases to backend.taps
    }

    @Test
    fun auditDisabledByToggleWritesNoFile() {
        val dir = Files.createTempDirectory("audit-toggle-off").toFile()
        try {
            val (phases, taps) = runOnce(dir, auditEnabled = false)
            assertEquals(1, taps)
            assertTrue(phases.contains(ActionPhase.FINISHED_OK))
            // 「감사 로그 기록」을 끄면 파일 자체가 만들어지지 않는다(v0.1.4 후속 — 이전엔 꺼도 기록함)
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") }?.toList().orEmpty()
            assertEquals(0, files.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun auditEnabledWritesWhitelistedEntry() {
        val dir = Files.createTempDirectory("audit-toggle-on").toFile()
        try {
            val (_, taps) = runOnce(dir, auditEnabled = true)
            assertEquals(1, taps)
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("audit-") }?.toList().orEmpty()
            assertEquals(1, files.size)
            val text = files[0].readText()
            assertTrue(text.contains("cmd-audit-1"))
            assertTrue(text.contains("\"result\":\"ok\""))
            assertFalse(text.contains("540"))   // 좌표·화면 내용은 저장하지 않는다
            assertFalse(text.contains("1200"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun previewFailureNeverExecutesGesture() = runBlocking {
        // v0.1.6 PA-4 — 선행 시각화(glass.show)가 false 면(glass 없음·addWindow 실패) 탭하지 않고 preview_failed 로 중단한다.
        val dir = Files.createTempDirectory("audit-preview-fail").toFile()
        try {
            val backend = FakeBackend()
            val ks = KillSwitch()
            val events = ArrayList<ActionEvent>()
            val time = FakeTime()
            val executor = executor(backend, ks, AuditLog(dir), { e: ActionEvent -> events.add(e) }, time = time)
            val gen = ks.beginAction()!!
            val result = executor.run(
                action = tapAction("cmd-preview-fail"),
                generation = gen,
                preview = { null },   // v0.1.7 A03 — 부착 실패·커밋 타임아웃은 null
                recheck = { null },
                postVerify = { verifiedOutcome() },
            )
            assertFalse(result.ok)
            assertEquals("preview_failed", result.error)
            assertEquals(0, backend.taps)   // 시각화 실패 시 제스처 0
            assertTrue(events.any { it.phase == ActionPhase.NOT_ALLOWED && it.reason == StopReason.UNKNOWN })
            assertFalse(events.any { it.phase == ActionPhase.ACTING || it.phase == ActionPhase.FINISHED_OK })
            // 세대는 계속 유효하다(STOP 아님) — 다음 동작은 받는다
            assertTrue(ks.isCurrent(gen))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stoppedGenerationNeverExecutesGesture() = runBlocking {
        val dir = Files.createTempDirectory("audit-stop").toFile()
        try {
            val backend = FakeBackend()
            val ks = KillSwitch()
            val gen = ks.beginAction()!!
            val events = ArrayList<ActionEvent>()
            val time = FakeTime()
            val executor = executor(
                backend, ks, null,
                { e: ActionEvent -> events.add(e); if (e.phase == ActionPhase.STARTED) ks.stop() },
                time = time,
            )
            val result = executor.run(tapAction("cmd-stop-1"), gen, preview = commitNow(time), recheck = { null }, postVerify = { verifiedOutcome() })
            assertFalse(result.ok)
            assertEquals("stopped", result.error)
            assertEquals(0, backend.taps)  // STOP 후 새 동작 0건
            assertTrue(events.any { it.phase == ActionPhase.STOPPED })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------ v0.1.7 A03 — 커밋 기준 리드타임

    @Test
    fun lateFirstFrameCommitBeyondTimeoutNeverExecutesGesture() = runBlocking {
        // A03 — 첫 프레임 커밋이 t0+500ms 를 넘기면 '지연된 성공'이 아니라 거절이다(탭 0).
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val gen = ks.beginAction()!!
        val events = ArrayList<ActionEvent>()
        val executor = executor(backend, ks, null, { e: ActionEvent -> events.add(e) }, time = time)
        val t0 = time.t
        val result = executor.run(
            action = tapAction("cmd-late-commit"), generation = gen,
            preview = { t0 + PreviewLeadPolicy.COMMIT_TIMEOUT_MS + 1L },
            recheck = { null }, postVerify = { verifiedOutcome() },
        )
        assertFalse(result.ok)
        assertEquals("preview_failed", result.error)
        assertEquals(0, backend.taps)
        assertFalse(events.any { it.phase == ActionPhase.ACTING })
    }

    @Test
    fun commitBeforeRequestOrZeroIsRejected() = runBlocking {
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, {}, time = time)
        val t0 = time.t
        for (bad in listOf(0L, null, t0 - 1L)) {
            val r = executor.run(tapAction("cmd-bad-commit"), gen, preview = { bad }, recheck = { null }, postVerify = { verifiedOutcome() })
            assertEquals("preview_failed", r.error)
        }
        assertEquals(0, backend.taps)
    }

    @Test
    fun leadTimeIsMeasuredFromCommitNotFromRequest() = runBlocking {
        // A03 — 요청 시각이 아니라 **첫 프레임 커밋 시각** 기준으로 최소 250ms 뒤에 실행해야 한다.
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        var tapAt = -1L
        backend.onTap = { tapAt = time.t }
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, {}, time = time)
        val t0 = time.t
        val commitAt = t0 + 120L   // 첫 프레임이 120ms 늦게 커밋된 상황
        val result = executor.run(
            action = tapAction("cmd-lead"), generation = gen,
            preview = { time.t = commitAt; commitAt },
            recheck = { null }, postVerify = { verifiedOutcome() },
        )
        assertTrue(result.ok)
        assertEquals(1, backend.taps)
        assertTrue("tap at $tapAt must be >= commit+250", tapAt >= commitAt + Guardrails.LEAD_TIME_MS)
        // 재확인도 커밋 기준(270ms) 뒤에 일어나야 한다
        assertTrue(tapAt >= commitAt + Guardrails.RECONFIRM_AT_MS)
    }

    @Test
    fun recheckIsScheduledFromCommitTime() = runBlocking {
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        var recheckAt = -1L
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, {}, time = time)
        val commitAt = time.t + 50L
        executor.run(
            action = tapAction("cmd-recheck"), generation = gen,
            preview = { time.t = commitAt; commitAt },
            recheck = { recheckAt = time.t; null },
            postVerify = { verifiedOutcome() },
        )
        assertEquals(commitAt + Guardrails.RECONFIRM_AT_MS, recheckAt)
    }

    // ------------------------------------------------------------ v0.1.7 A01 — 마지막 관문

    @Test
    fun generationInvalidatedDuringRecheckAbortsBeforeDispatch() = runBlocking {
        // A01 — 재검사(스크린샷 확인 캡처) 도중 OFF·화면 꺼짐으로 세대가 무효화되면 탭 0.
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val events = ArrayList<ActionEvent>()
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, { e: ActionEvent -> events.add(e) }, time = time)
        val result = executor.run(
            action = tapAction("cmd-gen-invalid"), generation = gen,
            preview = commitNow(time),
            recheck = { ks.cancelRunning(); null },   // 화면 꺼짐·잠금과 같은 취소
            postVerify = { verifiedOutcome() },
        )
        assertFalse(result.ok)
        assertEquals("stopped", result.error)
        assertEquals(0, backend.taps)
        assertTrue(events.any { it.phase == ActionPhase.STOPPED })
        assertFalse(events.any { it.phase == ActionPhase.ACTING })
    }

    @Test
    fun beforeDispatchGateDenialExecutesNothing() = runBlocking {
        // A01 — 재확인 직후 상태·서비스·화면·시각화가 달라졌으면 DispatchGate 가 사유를 돌려주고 실행하지 않는다.
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val events = ArrayList<ActionEvent>()
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, { e: ActionEvent -> events.add(e) }, time = time)
        val result = executor.run(
            action = tapAction("cmd-gate-denied"), generation = gen,
            preview = commitNow(time),
            recheck = { null },
            postVerify = { verifiedOutcome() },
            beforeDispatch = { StopReason.SCREEN_OFF },
        )
        assertFalse(result.ok)
        assertEquals("screen_off", result.error)
        assertEquals(0, backend.taps)
        assertTrue(events.any { it.phase == ActionPhase.NOT_ALLOWED && it.reason == StopReason.SCREEN_OFF })
        assertFalse(events.any { it.phase == ActionPhase.ACTING })
    }

    @Test
    fun beforeDispatchGateRunsAfterRecheckAndBeforeActing() = runBlocking {
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val order = ArrayList<String>()
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, { e: ActionEvent -> if (e.phase == ActionPhase.ACTING) order.add("acting") }, time = time)
        backend.onTap = { order.add("tap") }
        val result = executor.run(
            action = tapAction("cmd-gate-pass"), generation = gen,
            preview = commitNow(time),
            recheck = { order.add("recheck"); null },
            postVerify = { verifiedOutcome() },
            beforeDispatch = { order.add("gate"); null },
        )
        assertTrue(result.ok)
        assertEquals(listOf("recheck", "gate", "acting", "tap"), order)
    }

    // ------------------------------------------------------------ v0.1.8 A05 — 관측 결과로 판정

    @Test
    fun postVerifyOutcomeFalseKeepsOkTrueButVerifiedFalse() = runBlocking {
        // A05 — 관측하지 못한 동작은 ok=true, verified=false 로 분리한다(성공 선언 금지).
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val gen = ks.beginAction()!!
        val events = ArrayList<ActionEvent>()
        val executor = executor(backend, ks, null, { e: ActionEvent -> events.add(e) }, time = time)
        val result = executor.run(
            action = tapAction("cmd-unverified"), generation = gen,
            preview = commitNow(time),
            recheck = { null },
            postVerify = { unverifiedOutcome() },
        )
        assertEquals(1, backend.taps)
        assertTrue(result.ok)
        assertFalse(result.verified)
        assertEquals("gesture_completed+postverify:no_change", result.evidence)
        assertTrue(events.any { it.phase == ActionPhase.FINISHED_UNVERIFIED })
        assertFalse(events.any { it.phase == ActionPhase.FINISHED_OK })
        // v0.2.2 (N-4) — 종료 이벤트에 결과 증거가 실려 아일랜드가 no-op 를 경고와 구분한다
        val end = events.last { it.phase == ActionPhase.FINISHED_UNVERIFIED }
        assertEquals("gesture_completed+postverify:no_change", end.evidence)
        assertTrue(PostVerifyPolicy.isNoChange(end.evidence))
        assertEquals(StopReason.FAILED_UNVERIFIED, end.reason)
    }

    @Test
    fun postVerifyIsCalledAfterPerformAndExceptionCountsAsUnverified() = runBlocking {
        val backend = FakeBackend()
        val ks = KillSwitch()
        val time = FakeTime()
        val order = ArrayList<String>()
        backend.onTap = { order.add("tap") }
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, {}, time = time)
        val ok = executor.run(
            action = tapAction("cmd-verify-order"), generation = gen,
            preview = commitNow(time),
            recheck = { null },
            postVerify = { order.add("verify"); verifiedOutcome() },
        )
        assertTrue(ok.verified)
        assertEquals(listOf("tap", "verify"), order)

        // postVerify 가 던져도 성공으로 넘어가지 않는다(verified=false).
        val gen2 = ks.beginAction()!!
        val thrown = executor.run(
            action = tapAction("cmd-verify-throw"), generation = gen2,
            preview = commitNow(time),
            recheck = { null },
            postVerify = { throw IllegalStateException("boom") },
        )
        assertTrue(thrown.ok)
        assertFalse(thrown.verified)
        assertTrue(thrown.evidence.endsWith("+postverify:error"))
    }

    @Test
    fun failedPerformIsNeverVerifiedEvenIfPostVerifySaysTrue() = runBlocking {
        // A05 — 동작 자체가 실패(ok=false)면 관측 결과와 무관하게 verified=false.
        val backend = object : ActionBackend {
            override suspend fun tap(x: Int, y: Int): ActionResult = ActionResult(false, error = "gesture_timeout")
            override suspend fun longPress(x: Int, y: Int, ms: Long): ActionResult = ActionResult(true)
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult = ActionResult(true)
            override suspend fun typeText(text: String): ActionResult = ActionResult(true)
            override suspend fun pressKey(key: Key): ActionResult = ActionResult(true)
            override suspend fun openApp(packageName: String): ActionResult = ActionResult(true)
            override suspend fun screenshot(): Result<Bitmap> = Result.failure(IllegalStateException("unused"))
        }
        val ks = KillSwitch()
        val time = FakeTime()
        val gen = ks.beginAction()!!
        val executor = executor(backend, ks, null, {}, time = time)
        val result = executor.run(
            action = tapAction("cmd-timeout"), generation = gen,
            preview = commitNow(time),
            recheck = { null },
            postVerify = { verifiedOutcome() },
        )
        assertFalse(result.ok)
        assertFalse(result.verified)
        assertEquals("gesture_timeout", result.error)
    }
}
