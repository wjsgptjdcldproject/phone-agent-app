package com.chunbong.phoneagent.engine

import android.graphics.Bitmap
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.AuditLog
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
 * ActionExecutor 리드타임 파이프라인 · 감사 로그 토글(v0.1.4 후속).
 * JVM 단위 테스트(`isReturnDefaultValues = true`) — `SystemClock.uptimeMillis()` 가 0 으로 고정돼
 * delay 는 offsetMs 만큼 실제로 기다린다(테스트 1회 약 1.2초).
 */
class ActionExecutorTest {

    private class FakeBackend : ActionBackend {
        var taps = 0
        override suspend fun tap(x: Int, y: Int): ActionResult {
            taps++
            return ActionResult(true, evidence = "gesture_completed")
        }

        override suspend fun longPress(x: Int, y: Int, ms: Long): ActionResult = ActionResult(true)
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult = ActionResult(true)
        override suspend fun typeText(text: String): ActionResult = ActionResult(true)
        override suspend fun pressKey(key: Key): ActionResult = ActionResult(true)
        override suspend fun openApp(packageName: String): ActionResult = ActionResult(true)
        override suspend fun screenshot(): Result<Bitmap> = Result.failure(IllegalStateException("unused"))
    }

    private fun tapAction(commandId: String = "cmd-audit-1") = PreparedAction(
        commandId = commandId,
        kind = ActionKind.TAP,
        targetPackage = "com.kakao.talk",
        appLabel = "카카오톡",
        x = 540,
        y = 1200,
    )

    private fun runOnce(dir: File, auditEnabled: Boolean): Pair<List<ActionPhase>, Int> {
        val phases = ArrayList<ActionPhase>()
        val backend = FakeBackend()
        val executor = ActionExecutor(
            backend = backend,
            killSwitch = KillSwitch(),
            auditLog = AuditLog(dir),
            emit = { e: ActionEvent -> phases.add(e.phase) },
            auditEnabled = { auditEnabled },
        )
        val result = runBlocking {
            executor.run(
                action = tapAction(),
                generation = 0L,
                preview = { true },
                recheck = { null },
                postVerify = { true },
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
            val executor = ActionExecutor(backend, ks, AuditLog(dir), emit = { e: ActionEvent -> events.add(e) })
            val gen = ks.beginAction()!!
            val result = executor.run(
                action = tapAction("cmd-preview-fail"),
                generation = gen,
                preview = { false },
                recheck = { null },
                postVerify = { true },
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
            val executor = ActionExecutor(
                backend = backend,
                killSwitch = ks,
                auditLog = null,
                emit = { e: ActionEvent -> events.add(e); if (e.phase == ActionPhase.STARTED) ks.stop() },
            )
            val result = executor.run(tapAction("cmd-stop-1"), gen, preview = { true }, recheck = { null }, postVerify = { true })
            assertFalse(result.ok)
            assertEquals("stopped", result.error)
            assertEquals(0, backend.taps)  // STOP 후 새 동작 0건
            assertTrue(events.any { it.phase == ActionPhase.STOPPED })
        } finally {
            dir.deleteRecursively()
        }
    }
}
