package com.chunbong.phoneagent.overlay.island

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.ActivitySessionPolicy
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.engine.PostVerifyPolicy
import com.chunbong.phoneagent.overlay.ServiceLossGuard
import com.chunbong.phoneagent.overlay.StopPosition
import com.chunbong.phoneagent.overlay.StopSnapPlanner
import com.chunbong.phoneagent.service.AgentAccessibilityService

/**
 * 실시간 아일랜드 오버레이 컨트롤러(v1.2 §13-4).
 *
 * **창 1개 · 동작 중에만**: `TYPE_ACCESSIBILITY_OVERLAY` (접근성 서비스 컨텍스트의 `WindowManager.addView`).
 * 플래그 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_HARDWARE_ACCELERATED`,
 * `layoutInDisplayCutoutMode = ALWAYS`, `PixelFormat.TRANSLUCENT`, gravity `TOP|START`, 폭 `MATCH_PARENT`,
 * 높이 = compact(`round(cy + pillH/2 + 40dp)`) / 카드 펼침 시 `round(40dp + 카드 하단)`.
 * `SYSTEM_ALERT_WINDOW` 는 여전히 쓰지 않는다.
 *
 * 수명: `ActionEvent` 수신 → 창 없으면 add → 알약 등장 → 결과 유지(1.5초) → 접힘 → `visibility 0` → `removeView` + 뷰·비트맵 참조 해제.
 * OFF · ARMED(무동작) · 화면 꺼짐 · 잠금 → **창 0개 · 프레임 0**.
 */
class IslandOverlayController(
    private val service: AccessibilityService,
    private val configProvider: () -> IslandConfig,
) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: IslandView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var windowHeight = 0
    /** 가로 모드·넓은 분할 화면(v0.1.4) — 아일랜드 숨김 기본(마스터 플랜 [미확인 22]). STOP 은 계속 동작. */
    private var landscape = false
    /** v0.1.5 F-B — 접근성 서비스가 해제되면 false. 이후로는 새 오버레이 창을 절대 addView 하지 않는다. */
    @Volatile
    private var windowAddAllowed = true

    private fun serviceUsable(): Boolean = (service as? AgentAccessibilityService)?.isUsable() ?: true

    val isShowing: Boolean get() = attached
    val isLandscape: Boolean get() = landscape
    val currentStage: IslandDirector.Stage get() = view?.director?.stage ?: IslandDirector.Stage.HIDDEN

    /** 접근성 서비스의 화면 기하로 치수를 갱신한다(서비스 `onMetricsChanged`·회전 `onConfigurationChanged` 에서 호출). */
    fun updateScreenGeometry(screenW: Int, centerX: Float, centerY: Float, holeD: Float, isTablet: Boolean, landscape: Boolean = false) {
        val v = view ?: return
        applyGeometry(v, screenW, centerX, centerY, holeD, isTablet, landscape)
    }

    private fun applyGeometry(v: IslandView, screenW: Int, centerX: Float, centerY: Float, holeD: Float, isTablet: Boolean, landscape: Boolean) {
        val changed = v.metrics.update(screenW, centerX, centerY, holeD, isTablet)
        if (this.landscape != landscape) {
            this.landscape = landscape
            // 가로로 돌아가면 진행 중이던 아일랜드 창을 바로 뺀다(창 0 · 프레임 0).
            if (landscape) hideImmediately()
        }
        if (changed) {
            v.director.configure(configProvider())
            v.scene.needsWindowHeightUpdate = true
            if (attached) v.director.step(SystemClock.uptimeMillis(), 0f)
            v.scheduleFrame()
        }
    }

    /** 화면 기하가 아직 없으면 여기서 계산한다(서비스에서 실제 WindowMetrics 를 읽어 넘긴다). */
    fun ensureGeometry(screenW: Int, centerX: Float, centerY: Float, holeD: Float, isTablet: Boolean, landscape: Boolean = false) {
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        val v = ensureView()
        applyGeometry(v, screenW, centerX, centerY, holeD, isTablet, landscape)
    }

    /** 테마·아일랜드 설정만 바뀌었을 때 — 기하(screenW 등)를 건드리지 않고 색·치수 설정만 다시 적용한다(v0.1.4). */
    fun refreshConfig() {
        val v = view ?: return
        v.director.configure(configProvider())
        if (attached) {
            v.scheduleFrame()
            v.invalidate()
        }
    }

    /** 이 이벤트에서 카드가 자동 펼침되는가(§13-3) — 컨트롤러가 STOP 스냅(§13-5 규칙 2)을 먼저 판단할 때 쓴다. */
    fun willAutoExpand(event: ActionEvent): Boolean = IslandAutoExpand.decide(configProvider(), event, allowCard = true)

    private fun ensureView(): IslandView {
        view?.let { return it }
        val v = IslandView(service)
        v.director.configure(configProvider())
        v.director.onNeedsWindowAdd = { addWindow() }
        v.director.onNeedsWindowRemove = { removeWindow() }
        v.director.onNeedsWindowHeight = { h -> updateHeight(h) }
        view = v
        return v
    }

    private fun addWindow() {
        if (attached) return
        // v0.1.5 F-B — 서비스 unbind 중(토큰 무효)에는 addView 자체를 하지 않는다.
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) {
            Log.i(TAG, "addWindow skipped — service unbinding/unusable")
            return
        }
        val v = view ?: return
        val h = v.director.currentWindowHeight().coerceAtLeast(1)
        val lp = buildLayoutParams(h)
        try {
            windowManager.addView(v, lp)
        } catch (t: Throwable) {
            // BadTokenException(token is not valid) · IllegalStateException 등 — 앱을 죽이지 않고 이 오버레이만 닫는다.
            Log.w(TAG, "addView failed — island suppressed", t)
            attached = false
            windowHeight = 0
            runCatching { v.director.hideImmediately() }
            runCatching { v.release() }
            return
        }
        layoutParams = lp
        windowHeight = h
        attached = true
        v.scheduleFrame()
    }

    private fun updateHeight(newHeight: Int) {
        val v = view ?: return
        val h = newHeight.coerceAtLeast(1)
        if (!attached) return
        if (h == windowHeight) return
        val lp = layoutParams ?: return
        lp.height = h
        val updated = runCatching { windowManager.updateViewLayout(v, lp) }
        if (updated.isFailure) {
            Log.w(TAG, "updateViewLayout failed — remove island window", updated.exceptionOrNull())
            removeWindow()
            return
        }
        windowHeight = h
        v.invalidate()
    }

    private fun removeWindow() {
        val v = view ?: return
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "removeView failed", it) }
        attached = false
        windowHeight = 0
        runCatching { v.release() }.onFailure { Log.w(TAG, "release failed", it) }
    }

    private fun buildLayoutParams(heightPx: Int): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            heightPx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.x = 0
        lp.y = 0
        return lp
    }

    // ------------------------------------------------------------ v0.1.13 세션 상시 아일랜드
    /**
     * 세션 시작 — 아일랜드가 지금부터 계속 떠 있게 한다(지속 표시 · 결과 후에도 대기 문구로 복귀).
     * 표시 전용 — 프로토콜·감사 로그·STOP 위치를 바꾸지 않는다.
     */
    fun showSessionWaiting(text: String) {
        if (landscape) return
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        val v = ensureView()
        v.director.configure(configProvider())
        v.director.showPersistent(text, AgentMember.DEFAULT, SystemClock.uptimeMillis())
        v.scheduleFrame()
    }

    /** 대기 문구 갱신(경과 초) — 대기 중일 때만 조용히 바꾼다. */
    fun refreshSessionWaiting(text: String) {
        if (landscape) return
        val v = view ?: return
        if (!v.director.isPersistent) return
        v.director.refreshWaiting(text, AgentMember.DEFAULT, SystemClock.uptimeMillis())
        v.scheduleFrame()
    }

    /** 명령 한 줄 표시(세션 자동 시작 포함) — `앱 열기 · 당근` · `화면 구조 읽는 중` … */
    fun showSessionCommand(text: String) {
        if (landscape) return
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        val v = ensureView()
        v.director.configure(configProvider())
        v.director.showSessionCommand(text, AgentMember.DEFAULT, SystemClock.uptimeMillis())
        v.scheduleFrame()
    }

    /** 오류 한 줄(3초) 표시 후 세션 대기로 복귀. */
    fun showSessionError(text: String) {
        if (landscape) return
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        val v = ensureView()
        v.director.configure(configProvider())
        v.director.showSessionError(text, AgentMember.DEFAULT, SystemClock.uptimeMillis(), ActivitySessionPolicy.ERROR_HOLD_MS)
        v.scheduleFrame()
    }

    /** 연결 끊김 등 세션 종료 — 사유 한 줄(3초)을 보여 주고 스스로 내려간다. */
    fun showSessionEnded(text: String) {
        val v = view ?: return
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        v.director.configure(configProvider())
        v.director.showSessionEnded(text, AgentMember.DEFAULT, SystemClock.uptimeMillis(), ActivitySessionPolicy.DISCONNECT_HOLD_MS)
        v.scheduleFrame()
    }

    /** 세션 종료 — 대기 알약을 접고 창을 내린다. */
    fun endSession() {
        val v = view ?: return
        v.director.hideSession(SystemClock.uptimeMillis())
        v.scheduleFrame()
    }

    /** STOP 표시처럼 결과 하나만 보여 주고 내려가게 — 세션 유지 플래그만 해제한다. */
    fun clearPersistentSession() {
        view?.director?.clearPersistentFlag()
    }

    // ------------------------------------------------------------ 액션 이벤트 → 문구
    /**
     * 엔진이 보낸 실시간 이벤트 하나를 아일랜드에 반영한다.
     * 표시 전용 — 프로토콜·감사 로그·STOP 위치를 바꾸지 않는다.
     */
    fun onActionEvent(event: ActionEvent, allowCard: Boolean = true) {
        // 가로 모드·넓은 분할 화면에서는 아일랜드를 띄우지 않는다(창 0 · 프레임 0).
        if (landscape) return
        // v0.1.5 F-B — 서비스 해제 중(또는 해제 뒤)에는 새 창을 addView 하지 않는다.
        if (!ServiceLossGuard.mayAddOverlay(serviceUsable(), windowAddAllowed)) return
        val cfg = configProvider()
        val phrase = ActionPhrases.forEvent(event, cfg.templates) ?: return
        val avatar = AgentMember.DEFAULT
        val v = ensureView()
        v.director.configure(cfg)
        val now = SystemClock.uptimeMillis()

        when (event.phase) {
            ActionPhase.STARTED, ActionPhase.ACTING, ActionPhase.VERIFYING -> {
                // v0.2.0 (B-3) — v0.1.13 세션 명령 한 줄(`누르기 · 커뮤니티` · `앱 열기 · 당근` …)이 이미 떠 있으면
                //  옛 ActionPhrases 진행 문구(`커서 옮기는…` · `당근 누르는 중`)로 덮지 않는다. 결과 표시는 그대로 한다.
                if (!v.director.isShowingSessionCommand()) {
                    v.director.showActionPhrase(phrase.text, avatar, now)
                    v.scheduleFrame()
                }
            }

            ActionPhase.FINISHED_OK -> presentResult(
                v, phrase, event, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN, now,
                stopHoldMs = null, allowCard = allowCard,
            )

            ActionPhase.FINISHED_UNVERIFIED -> {
                // v0.2.2 (N-4) — no-op(변화 없음)은 빩간 ✕ 경고가 아니라 중립(!)으로 조용히 확인만 한다.
                val noChange = PostVerifyPolicy.isNoChange(event.evidence)
                presentResult(
                    v, phrase, event,
                    glyph = if (noChange) ResultGlyph.STOPPED else ResultGlyph.FAILED,
                    ringColor = if (noChange) IslandColors.WHITE else IslandColors.DESTRUCTIVE_RED,
                    now = now,
                    stopHoldMs = null, allowCard = allowCard,
                )
            }

            ActionPhase.NOT_ALLOWED -> presentResult(
                v, phrase, event, ResultGlyph.STOPPED, IslandColors.DESTRUCTIVE_RED, now,
                stopHoldMs = null, allowCard = allowCard,
            )

            ActionPhase.BLOCKED_SECURITY -> presentResult(
                v, phrase, event, ResultGlyph.STOPPED, IslandColors.DESTRUCTIVE_RED, now,
                stopHoldMs = null, allowCard = allowCard,
            )

            ActionPhase.CONFIRM_REQUIRED -> {
                presentResult(
                    v, phrase, event, ResultGlyph.STOPPED, IslandColors.CALL_GREEN, now,
                    stopHoldMs = CONFIRM_VISUAL_HOLD_MS, allowCard = allowCard,
                )
                v.director.extendHold(now + CONFIRM_VISUAL_HOLD_MS)
                v.scheduleFrame()
            }

            ActionPhase.STOPPED -> presentResult(
                v, phrase, event, ResultGlyph.STOPPED, IslandColors.WHITE, now,
                stopHoldMs = STOP_VISUAL_HOLD_MS, allowCard = allowCard,
            )
        }
    }

    /** CONFIRM 확인/만료 직후 — 남은 유지시간을 끝내고 접힌다. */
    fun finishConfirm() {
        val v = view ?: return
        v.director.finishNow(SystemClock.uptimeMillis())
        v.scheduleFrame()
    }

    private fun presentResult(
        v: IslandView,
        phrase: Phrase,
        event: ActionEvent,
        glyph: ResultGlyph,
        ringColor: Int,
        now: Long,
        stopHoldMs: Long?,
        allowCard: Boolean = true,
    ) {
        val cfg = configProvider()
        // §13-3 자동 펼침 판정을 한곳(IslandAutoExpand)에서 — 컨트롤러의 STOP 스냅 사전 판단과 같은 값.
        val auto = IslandAutoExpand.decide(cfg, event, allowCard)
        val cardData = if (auto) buildCardData(phrase, event, glyph) else null
        v.director.showResult(
            text = phrase.text,
            avatar = AgentMember.DEFAULT,
            glyph = glyph,
            ringColor = ringColor,
            now = now,
            autoExpandCard = auto,
            cardData = cardData,
            resultHoldMs = cfg.resultHoldMs.toLong(),
            stopHoldMs = stopHoldMs,
        )
        v.scheduleFrame()
    }

    /** 카드 내용 — 고정 문구 + 허용 목록 앱 라벨뿐(화면 내용 0). */
    private fun buildCardData(phrase: Phrase, event: ActionEvent, glyph: ResultGlyph): IslandCardData {
        val label = ActionPhrases.sanitizeAppLabel(event.appLabel)
        val target = if (label.isEmpty()) "대상 앱" else label
        val rows: List<IslandCardRow> = when (event.phase) {
            ActionPhase.FINISHED_OK -> listOf(
                IslandCardRow(RowGlyph.DONE, "커서 옮김"),
                IslandCardRow(RowGlyph.DONE, "$target 동작 실행"),
                IslandCardRow(RowGlyph.DONE, "동작 확인"),
            )

            ActionPhase.FINISHED_UNVERIFIED -> listOf(
                IslandCardRow(RowGlyph.DONE, "커서 옮김"),
                IslandCardRow(RowGlyph.ACTIVE, "$target 동작 실행"),
                IslandCardRow(RowGlyph.PENDING, "확인하지 못함"),
            )

            ActionPhase.BLOCKED_SECURITY -> listOf(
                IslandCardRow(RowGlyph.ACTIVE, "보안 화면 감지"),
                IslandCardRow(RowGlyph.PENDING, "동작 취소"),
            )

            ActionPhase.CONFIRM_REQUIRED -> listOf(
                IslandCardRow(RowGlyph.DONE, "민감 동작 감지"),
                IslandCardRow(RowGlyph.ACTIVE, "폰에서 확인 대기"),
            )

            ActionPhase.STOPPED -> listOf(
                IslandCardRow(RowGlyph.ACTIVE, "STOP 누름"),
                IslandCardRow(RowGlyph.PENDING, "새 동작 없음"),
            )

            ActionPhase.NOT_ALLOWED -> listOf(
                IslandCardRow(RowGlyph.ACTIVE, "안전 검사에서 거부"),
                IslandCardRow(RowGlyph.PENDING, "동작 실행 안 함"),
            )

            else -> listOf(IslandCardRow(RowGlyph.ACTIVE, phrase.title))
        }
        val footer = when (event.phase) {
            ActionPhase.CONFIRM_REQUIRED -> IslandCardData.FOOTER_CONFIRM
            ActionPhase.BLOCKED_SECURITY, ActionPhase.NOT_ALLOWED -> IslandCardData.FOOTER_BLOCKED
            ActionPhase.STOPPED -> IslandCardData.FOOTER_STOPPED
            else -> IslandCardData.FOOTER_NORMAL
        }
        return IslandCardData(
            actor = AgentMember.DEFAULT,
            actorName = AgentMember.DEFAULT.cardName(),
            title = phrase.title,
            subtitle = phrase.subtitle,
            rows = rows.take(3),
            footer = footer,
        )
    }

    // ------------------------------------------------------------ STOP 무충돌 지원
    /** 다음 동작 직전: 대상 원과 아일랜드 점유 영역을 피해 STOP 위치를 정한다(§13-5 규칙 1). */
    fun planStopForTarget(
        planner: StopSnapPlanner,
        current: StopPosition,
        targetX: Float,
        targetY: Float,
        touchRadiusPx: Float,
        rippleRadiusPx: Float,
        bufferPx: Float,
    ): SnapDecision = StopSnapIsland.forTarget(
        planner = planner,
        current = current,
        targetX = targetX,
        targetY = targetY,
        touchRadiusPx = touchRadiusPx,
        rippleRadiusPx = rippleRadiusPx,
        bufferPx = bufferPx,
        footprint = view?.footprint(),
    )

    /** 카드 펼침 직전: STOP 이 우상단이고 카드(+8dp)와 겹칠 예정이면 그 전에 옮긴다(§13-5 규칙 2). */
    fun planStopForCardExpansion(
        planner: StopSnapPlanner,
        current: StopPosition,
        rows: Int,
        bufferPx: Float,
        targetX: Float? = null,
        targetY: Float? = null,
        touchRadiusPx: Float = 0f,
        rippleRadiusPx: Float = 0f,
    ): SnapDecision {
        val v = view ?: return SnapDecision.Keep(current)
        val cardRect: RectX = v.predictedCardRect(rows)
        return StopSnapIsland.forCardExpansion(
            planner = planner,
            current = current,
            cardRect = cardRect,
            bufferPx = bufferPx,
            targetX = targetX,
            targetY = targetY,
            touchRadiusPx = touchRadiusPx,
            rippleRadiusPx = rippleRadiusPx,
        )
    }

    /**
     * 즉시 제거(OFF·화면 꺼짐·잠금·STOP 직후 강제 정리) — 창 0 · 프레임 0.
     */
    fun hideImmediately() {
        view?.director?.hideImmediately()
        removeWindow()
    }

    /** 유휴·OFF 전환 시 View 자체 참조까지 놓는다(뷰·비트맵 미생성). */
    fun releaseAll() {
        // v0.1.5 F-B — 해제 뒤에는 어떤 경로(프리뷰 코루틴 등)도 다시 창을 addView 하지 못하게 막는다.
        windowAddAllowed = false
        runCatching { hideImmediately() }
        view = null
        layoutParams = null
    }

    /**
     * v0.1.5 F-B — 접근성 서비스가 시스템에 의해 해제되는 중( onUnbind )에 호출.
     * 창 추가를 영구 금지하고 **기존 창만** 안전하게 제거한다(addView 0).
     */
    fun markServiceLost() {
        windowAddAllowed = false
        runCatching { hideImmediately() }
    }

    companion object {
        private const val TAG = "IslandOverlay"
        const val STOP_VISUAL_HOLD_MS = 2_000L
        const val CONFIRM_VISUAL_HOLD_MS = 60_000L
    }
}
