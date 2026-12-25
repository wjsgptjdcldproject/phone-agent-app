package com.chunbong.phoneagent.engine

import android.os.SystemClock
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.AuditEntry
import com.chunbong.phoneagent.core.AuditLog
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.StopReason
import com.chunbong.phoneagent.security.KillSwitch
import kotlinx.coroutines.delay

/** 가드·승인을 통과한 실행 준비 완료 액션. */
data class PreparedAction(
    val commandId: String,
    val kind: ActionKind,
    val targetPackage: String,
    val appLabel: String,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val durationMs: Long = AccessibilityBackend.TAP_DURATION_MS,
    val text: String = "",
    val key: Key? = null,
    val openAppPackage: String = "",
    val targetRect: RectX = RectX.EMPTY,
    val sensitive: Boolean = false,
)

/**
 * 리드타임 파이프라인(v1.2 §4·§6·§13-6):
 * `0.00` 검증 완료(STARTED) → 첫 프레임(리드타임 시작) → `0.05~0.10` 보안 확인 캡처 → `0.27` 재확인 →
 * `0.28~0.35` 실제 동작(ACTING) → `0.65` 후검증 → 결과(FINISHED_OK / FINISHED_UNVERIFIED).
 *
 * · 리드타임은 폰이 강제(250ms) — 원격 요청으로 줄이거나 표시를 생략할 수 없다.
 * · 표시를 못 하면(preview 예외) 탭하지 않는다.
 * · STOP(킬 스위치 세대 무효화)이 감지되면 어떤 지점에서든 즉시 던지지 않고 STOPPED 결과를 돌려준다.
 *   기준: "STOP 후 새 동작 0건".
 */
class ActionExecutor(
    private val backend: ActionBackend,
    private val killSwitch: KillSwitch,
    private val auditLog: AuditLog?,
    private val emit: (ActionEvent) -> Unit,
    /** 설정 「감사 로그 기록」 토글(v0.1.4 후속) — false 면 감사 파일에 쓰지 않는다. */
    private val auditEnabled: () -> Boolean = { true },
) {
    suspend fun run(
        action: PreparedAction,
        generation: Long,
        preview: suspend () -> Boolean,
        recheck: suspend () -> StopReason?,
        postVerify: suspend () -> Boolean,
    ): ActionResult {
        val startedAt = SystemClock.uptimeMillis()
        var phase: ActionPhase = ActionPhase.STARTED

        emit(ActionEvent(ActionPhase.STARTED, action.kind, action.appLabel, action.targetPackage, 0L, null, action.commandId))

        // 0.02 — 첫 프레임. 표시하지 못하면 탭하지 않는다.
        val previewShown = runCatching { preview() }.getOrDefault(false)
        if (!previewShown) {
            return finishDenied(action, StopReason.UNKNOWN, startedAt, "preview_failed")
        }
        val leadStart = SystemClock.uptimeMillis()

        // 0.05~0.10 — 보안 확인 캡처(신호만, 비트맵 즉시 폐기)는 recheck 안에서 수행
        // 0.27 — STOP·전경 앱·대상 위치·창 목록 재확인
        delayUntil(leadStart, Guardrails.RECONFIRM_AT_MS)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)
        recheck()?.let { reason -> return finishDenied(action, reason, startedAt, reason.key) }

        // 0.28~0.35 — 실제 동작
        delayUntil(leadStart, Guardrails.LEAD_TIME_MS)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)

        phase = ActionPhase.ACTING
        emit(ActionEvent(ActionPhase.ACTING, action.kind, action.appLabel, action.targetPackage, SystemClock.uptimeMillis() - startedAt, null, action.commandId))
        val result = if (action.sensitive) {
            // 민감 동작은 폰 로컬 확인(CONFIRM)을 마친 뒤에만 여기 도달한다(컨트롤러가 라우팅).
            perform(action)
        } else {
            perform(action)
        }

        // 0.65 — 후검증
        phase = ActionPhase.VERIFYING
        emit(ActionEvent(ActionPhase.VERIFYING, action.kind, action.appLabel, action.targetPackage, SystemClock.uptimeMillis() - startedAt, null, action.commandId))
        delayUntil(leadStart, Guardrails.POST_VERIFY_AT_MS)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)

        val elapsed = SystemClock.uptimeMillis() - startedAt
        val verified = result.ok && runCatching { postVerify() }.getOrDefault(false)
        val finalResult = ActionResult(ok = result.ok, verified = verified, evidence = result.evidence, error = if (result.ok) "" else result.error)
        val endPhase = if (result.ok && verified) ActionPhase.FINISHED_OK else ActionPhase.FINISHED_UNVERIFIED
        emit(ActionEvent(endPhase, action.kind, action.appLabel, action.targetPackage, elapsed, if (endPhase == ActionPhase.FINISHED_UNVERIFIED) StopReason.FAILED_UNVERIFIED else null, action.commandId))
        audit(action, if (endPhase == ActionPhase.FINISHED_OK) "ok" else "unverified", elapsed, if (endPhase == ActionPhase.FINISHED_OK) null else StopReason.FAILED_UNVERIFIED.key)
        return finalResult
    }

    private suspend fun perform(action: PreparedAction): ActionResult = when (action.kind) {
        ActionKind.TAP, ActionKind.CURSOR_MOVE -> backend.tap(action.x, action.y)
        ActionKind.LONG_PRESS -> backend.longPress(action.x, action.y, if (action.durationMs > 100L) action.durationMs else 600L)
        ActionKind.SWIPE -> backend.swipe(action.x, action.y, action.x2, action.y2, action.durationMs.coerceAtLeast(120L))
        ActionKind.TYPE_TEXT -> backend.typeText(action.text)
        ActionKind.KEY_BACK -> backend.pressKey(Key.BACK)
        ActionKind.KEY_HOME -> backend.pressKey(Key.HOME)
        ActionKind.KEY_RECENTS -> backend.pressKey(Key.RECENTS)
        ActionKind.OPEN_APP -> backend.openApp(action.openAppPackage)
        ActionKind.SCREENSHOT -> Result.success(Unit).let { ActionResult(true, evidence = "screenshot_handled_by_controller") }
    }

    private fun finishDenied(action: PreparedAction, reason: StopReason, startedAt: Long, error: String): ActionResult {
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val phase = when (reason) {
            StopReason.KEYWORD_GUARD, StopReason.PASSWORD_FIELD, StopReason.CAPTURE_SECURE,
            StopReason.BLOCKED_APP, StopReason.HARD_BLOCKED -> ActionPhase.BLOCKED_SECURITY
            StopReason.CONFIRM_ACTIVE, StopReason.CONFIRM_NEEDED -> ActionPhase.CONFIRM_REQUIRED
            else -> ActionPhase.NOT_ALLOWED
        }
        emit(ActionEvent(phase, action.kind, action.appLabel, action.targetPackage, elapsed, reason, action.commandId))
        audit(action, "denied", elapsed, reason.key)
        return ActionResult(ok = false, verified = false, error = error)
    }

    private fun finishStopped(action: PreparedAction, startedAt: Long): ActionResult {
        val elapsed = SystemClock.uptimeMillis() - startedAt
        emit(ActionEvent(ActionPhase.STOPPED, action.kind, action.appLabel, action.targetPackage, elapsed, StopReason.STOPPED_BY_USER, action.commandId))
        audit(action, "stopped", elapsed, StopReason.STOPPED_BY_USER.key)
        return ActionResult(ok = false, verified = false, error = "stopped")
    }

    private fun audit(action: PreparedAction, result: String, elapsedMs: Long, reason: String?) {
        val log = auditLog ?: return
        if (!auditEnabled()) return
        runCatching {
            log.append(
                AuditEntry(
                    ts = SystemClock.currentThreadTimeMillis().let { System.currentTimeMillis() },
                    commandId = action.commandId,
                    action = action.kind.key,
                    targetPackage = action.targetPackage,
                    targetLabel = action.appLabel,
                    result = result,
                    elapsedMs = elapsedMs,
                    reason = reason,
                )
            )
        }
    }

    private suspend fun delayUntil(startAt: Long, offsetMs: Long) {
        val remaining = offsetMs - (SystemClock.uptimeMillis() - startAt)
        if (remaining > 0) delay(remaining)
    }
}
