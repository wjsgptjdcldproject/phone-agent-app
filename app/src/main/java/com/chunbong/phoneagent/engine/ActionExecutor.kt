package com.chunbong.phoneagent.engine

import android.os.SystemClock
import android.util.Log
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.ActionTiming
import com.chunbong.phoneagent.core.AuditEntry
import com.chunbong.phoneagent.core.AuditLog
import com.chunbong.phoneagent.core.FastModePolicy
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.PreviewLeadPolicy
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
    /** v0.1.8 A06 — 준비 시점 대상 식별 정보(재검사 때 같은 대상인지 비교). */
    val identity: TargetIdentity? = null,
)

/**
 * 리드타임 파이프라인(v1.2 §4·§6·§13-6):
 * `0.00` 검증 완료(STARTED) → 첫 프레임 커밋(**커밋 시각 = 리드타임 시작**, v0.1.7 A03) →
 * `+0.270` 보안 확인 캡처·재확인 → `+0.250 이후` 실제 동작(ACTING) → `+0.650` 후검증 → 결과.
 *
 * · 리드타임은 폰이 강제(250ms) — 원격 요청으로 줄이거나 표시를 생략할 수 없다.
 * · 표시·첫 프레임 커밋을 못 하면(preview 가 null·커밋 시각 무효) 탭하지 않는다.
 * · STOP(킬 스위치 세대 무효화)이 감지되면 어떤 지점에서든 즉시 던지지 않고 STOPPED 결과를 돌려준다.
 *   기준: "STOP 후 새 동작 0건".
 * · v0.1.7 A01: 마지막 suspend(재확인) 뒤 메인 스레드에서 [beforeDispatch] 로 세대·상태·서비스·화면·시각화를
 *   한 번에 다시 확인하고, 통과했을 때만 `perform()` 으로 들어간다.
 * · v0.1.8 A05: `postVerify` 가 **상태명이 아니라 관측 결과**(`PostVerifyPolicy.PostVerifyOutcome`)를 돌려준다.
 *   관측하지 못한 동작은 `ok=true, verified=false` 로 분리한다.
 */
class ActionExecutor(
    private val backend: ActionBackend,
    private val killSwitch: KillSwitch,
    private val auditLog: AuditLog?,
    private val emit: (ActionEvent) -> Unit,
    /** 설정 「감사 로그 기록」 토글(v0.1.4 후속) — false 면 감사 파일에 쓰지 않는다. */
    private val auditEnabled: () -> Boolean = { true },
    /** 단조 시계(주입 가능 — 단위 테스트에서 가짜 시각 사용). */
    private val now: () -> Long = { SystemClock.uptimeMillis() },
    /** 대기 함수(주입 가능 — 단위 테스트에서 가짜 시계를 진행). */
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun run(
        action: PreparedAction,
        generation: Long,
        /** 첫 프레임 커밋 단조 시각(uptimeMillis). 표시 실패·커밋 타임아웃이면 null. */
        preview: suspend () -> Long?,
        recheck: suspend () -> StopReason?,
        postVerify: suspend () -> PostVerifyPolicy.PostVerifyOutcome,
        /** 마지막 suspend 뒤 메인 스레드에서 실행하는 최종 관문 — null 이면 허용(v0.1.7 A01). */
        beforeDispatch: () -> StopReason? = { null },
        /** v0.2.0 — 고속 모드 타임라인(기본 [FastModePolicy.NORMAL]). 고속 모드는 리드 80ms · 고정 650ms 대기 0. */
        timing: ActionTiming = FastModePolicy.NORMAL,
    ): ActionResult {
        val startedAt = now()
        var phase: ActionPhase = ActionPhase.STARTED

        emit(ActionEvent(ActionPhase.STARTED, action.kind, action.appLabel, action.targetPackage, 0L, null, action.commandId))

        // 0.02 — 첫 프레임 커밋 대기. 표시·커밋하지 못하면 탭하지 않는다(v0.1.7 A03).
        val commitAt = runCatching { preview() }.getOrNull()
        if (!PreviewLeadPolicy.isAcceptableCommit(commitAt, requestedAtUptimeMs = startedAt)) {
            return finishDenied(action, StopReason.UNKNOWN, startedAt, "preview_failed")
        }
        val leadStart = commitAt!!

        // 0.05~0.10 — 보안 확인 캡처(신호만, 비트맵 즉시 폐기)는 recheck 안에서 수행
        // +0.270 (컴밋 기준) — STOP·전경 앱·대상 위치·창 목록 재확인
        delayUntil(leadStart, timing.reconfirmAtMs)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)
        // v0.2.1 (F3) — 거절 사유를 단계와 함께 logcat 에 남긴다(재확인 단계).
        recheck()?.let { reason ->
            Log.w(TAG, "denied stage=recheck command=${action.commandId} kind=${action.kind.key} reason=${reason.key} elapsed=${now() - startedAt}ms")
            return finishDenied(action, reason, startedAt, reason.key)
        }

        // 커밋 뒤 최소 선행 노출 보장(v0.1.7 A03) — 일반 250ms · 고속 80ms(폰 로컬 토글에서만).
        delayUntil(leadStart, timing.leadMs)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)

        // 최종 관문(v0.1.7 A01) — 마지막 suspend 뒤 메인 스레드에서 세대·상태·서비스·화면·시각화 유지 재확인.
        // v0.2.1 (F3) — UNKNOWN 대신 preview_lost · service_changed 로 원인을 구분하고 logcat 에 남긴다.
        beforeDispatch()?.let { reason ->
            Log.w(TAG, "denied stage=beforeDispatch command=${action.commandId} kind=${action.kind.key} reason=${reason.key} elapsed=${now() - startedAt}ms")
            return finishDenied(action, reason, startedAt, reason.key)
        }
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)

        // 0.28~0.35 — 실제 동작
        phase = ActionPhase.ACTING
        emit(ActionEvent(ActionPhase.ACTING, action.kind, action.appLabel, action.targetPackage, now() - startedAt, null, action.commandId))
        val result = perform(action)

        // 0.65 — 후검증
        phase = ActionPhase.VERIFYING
        emit(ActionEvent(ActionPhase.VERIFYING, action.kind, action.appLabel, action.targetPackage, now() - startedAt, null, action.commandId))
        // v0.2.0 — 고속 모드는 고정 650ms 추기를 하지 않고 바로 이벤트 기반 후검증으로 들어간다.
        if (timing.postVerifyAtMs > 0L) delayUntil(leadStart, timing.postVerifyAtMs)
        if (!killSwitch.isCurrent(generation)) return finishStopped(action, startedAt)

        val elapsed = now() - startedAt
        // v0.1.8 A05 — 상태명(VERIFYING)이 아니라 동작 유형별 관측 결과로 판정한다.
        val post = runCatching { postVerify() }.getOrElse { PostVerifyPolicy.PostVerifyOutcome(false, "postverify:error") }
        val verified = result.ok && post.verified
        val evidence = if (result.ok && post.evidence.isNotBlank()) evidenceOf(result.evidence, post.evidence) else result.evidence
        val finalResult = ActionResult(ok = result.ok, verified = verified, evidence = evidence, error = if (result.ok) "" else result.error)
        val endPhase = if (result.ok && verified) ActionPhase.FINISHED_OK else ActionPhase.FINISHED_UNVERIFIED
        // v0.2.2 (N-4) — 결과 증거(예: gesture_completed+postverify:no_change)를 이벤트에 실어 아일랜드가 no-op 를 경고와 구분하게 한다.
        emit(ActionEvent(endPhase, action.kind, action.appLabel, action.targetPackage, elapsed, if (endPhase == ActionPhase.FINISHED_UNVERIFIED) StopReason.FAILED_UNVERIFIED else null, action.commandId, evidence))
        audit(action, if (endPhase == ActionPhase.FINISHED_OK) "ok" else "unverified", elapsed, if (endPhase == ActionPhase.FINISHED_OK) null else StopReason.FAILED_UNVERIFIED.key)
        return finalResult
    }

    private fun evidenceOf(actionEvidence: String, verifyEvidence: String): String =
        if (actionEvidence.isBlank()) verifyEvidence else "$actionEvidence+$verifyEvidence"

    private suspend fun perform(action: PreparedAction): ActionResult = when (action.kind) {
        ActionKind.TAP, ActionKind.CURSOR_MOVE -> backend.tap(action.x, action.y)
        ActionKind.LONG_PRESS -> backend.longPress(action.x, action.y, if (action.durationMs > 100L) action.durationMs else 600L)
        ActionKind.SWIPE -> backend.swipe(action.x, action.y, action.x2, action.y2, action.durationMs.coerceAtLeast(120L))
        ActionKind.TYPE_TEXT -> backend.typeText(action.text)
        ActionKind.KEY_BACK -> backend.pressKey(Key.BACK)
        ActionKind.KEY_HOME -> backend.pressKey(Key.HOME)
        ActionKind.KEY_RECENTS -> backend.pressKey(Key.RECENTS)
        // v0.2.4 PR-3 — 검색 전용 IME 제출(ACTION_IME_ENTER 1회). 미지원 노드면 ime_action_unsupported.
        ActionKind.KEY_ENTER -> backend.performImeEnter()
        ActionKind.OPEN_APP -> backend.openApp(action.openAppPackage)
        ActionKind.SCREENSHOT -> Result.success(Unit).let { ActionResult(true, evidence = "screenshot_handled_by_controller") }
    }

    private fun finishDenied(action: PreparedAction, reason: StopReason, startedAt: Long, error: String): ActionResult {
        val elapsed = now() - startedAt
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
        val elapsed = now() - startedAt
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
        val remaining = offsetMs - (now() - startAt)
        if (remaining > 0) sleeper(remaining)
    }

    companion object {
        private const val TAG = "ActionExecutor"
    }
}
