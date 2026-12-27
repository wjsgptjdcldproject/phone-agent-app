package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.PreviewLeadPolicy
import com.chunbong.phoneagent.core.PreviewOverlayPolicy
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.TouchTracePolicy
import com.chunbong.phoneagent.overlay.island.Easing
import com.chunbong.phoneagent.overlay.island.phoneAgentTypeface
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.coroutines.resume

/**
 * 「유리판」 — 터치 통과(`FLAG_NOT_TOUCHABLE`) 접근성 오버레이 창 1개.
 * 선행 시각화(리플·커서·배너·빛 테두리)만 그리고, 동작이 끝나면 페이드아웃 후 **창을 제거**한다(유휴 시 유리판 창 0개).
 * STOP 창은 별도 창(나중에 add → 위 z)이며 항상 터치 가능하다.
 * 리드타임 계산은 폰이 강제 — **첫 프레임이 실제로 커밋된 시각**(v0.1.7 A03)이 기준이다(요청 시각이 아니다).
 *
 * v0.2.1 (F1 · 혜성 님 UX):
 *  · **스테일 프레임 콜백 차단** — `stop()`/`start()` 마다 `frameToken` 을 올린다. 이미 Choreographer 에 예약된 옛 콜백은
 *    토큰이 달라 즉시 반환한다 → `stop()` 뒤에 콜백이 한 번 더 돌아 애니메이션을 **재무장**하던 v0.2.0 결함(다음 유리판을
 *    지연 제거 러너가 꺼 버려 `unknown` 연쇄)을 없앤다.
 *  · **터치 흔적 타임라인**(`TouchTracePolicy`) — 0.85~1.1초(950ms): 빠른 등장 → 탭 순간 글래스 점 플래시 + 2중 글로우
 *    리플 → 부드러운 페이드아웃. 실행 타임라인(고속 리드 80ms)은 그대로다.
 */
class GlassOverlayView(context: Context) : View(context) {
    private val density: Float = context.resources.displayMetrics.density
    private val renderer = CursorRenderer(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = phoneAgentTypeface(600)
        textSize = 13.5f * density
        fontFeatureSettings = "tnum"
    }

    private var theme = ThemeModel()
    private var target: RectX = RectX.EMPTY
    private var tapX = 0f
    private var tapY = 0f
    private var cursorFromX = 0f
    private var cursorFromY = 0f
    private var label = ""
    private var leadMs = Guardrails.LEAD_TIME_MS
    /** 첫 프레임 커밋 시각(단조). 0 이면 아직 커밋 전 — 그 전에는 아무것도 그리지 않는다. */
    private var startedAt = 0L
    private var committed = false
    private var finished = false
    /** 컨트롤러의 표시 세대 — onFinished 가 자신의 세대를 그대로 돌려준다(F1). */
    private var seq = 0
    private var plan: TouchTracePolicy.Plan = TouchTracePolicy.plan(Guardrails.LEAD_TIME_MS)
    /**
     * v0.2.3 — 「C · 펄 글래스 오로라」 터치 코어(232dp bounding 창)가 터치 점·리플을 그리는 중인가.
     * true 면 이 유리판은 ③ 글래스 포인터·④ 글로우 리플을 그리지 않는다(2중 그리기 금지).
     * 코어 창을 못 붙였으면 false 로 돌려 v0.2.1 글래스 포인터를 그대로 그린다(폴백).
     */
    var pearlActive: Boolean = false

    /** v0.2.1 (F1) — 프레임 콜백 토큰. `stop()`·`start()` 마다 +1 → 예약돼 있던 옛 콜백은 아무 일도 하지 않는다. */
    private var frameToken = 0
    private var frameScheduled = false

    /** 페이드아웃까지 끝났을 때(창 제거는 컨트롤러가 여유 시간 뒤에 한다) — 표시 세대를 넘긴다. */
    var onFinished: ((Int) -> Unit)? = null

    /** 첫 프레임 커밋 직후 한 번 — 커밋 시각(단조 uptime ms)을 넘긴다. */
    var onCommitted: ((Long) -> Unit)? = null

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun start(
        target: RectX,
        tapX: Float,
        tapY: Float,
        label: String,
        theme: ThemeModel,
        fromX: Float,
        fromY: Float,
        leadMs: Long,
        seq: Int,
    ) {
        this.seq = seq
        this.target = target
        this.tapX = tapX
        this.tapY = tapY
        this.label = label
        this.theme = theme
        this.cursorFromX = fromX
        this.cursorFromY = fromY
        this.leadMs = leadMs
        this.plan = TouchTracePolicy.plan(leadMs, theme.rippleSpeedMs.toLong())
        this.startedAt = 0L
        this.committed = false
        this.finished = false
        frameToken++            // 이전 표시의 예약 콜백 무효화
        frameScheduled = false
        invalidate()
        scheduleFrame()
    }

    /** 첫 프레임 커밋을 기다린다 — 커밋 전이면 커밋 콜백에서 깨어난다. */
    suspend fun awaitFirstFrameCommit(): Long = suspendCancellableCoroutine { cont ->
        if (committed) {
            cont.resume(startedAt)
        } else {
            onCommitted = { t -> if (cont.isActive) cont.resume(t) }
            cont.invokeOnCancellation { onCommitted = null }
        }
    }

    /**
     * v0.2.1 (F1) — 정지. `frameToken` 을 올려 **이미 예약된 프레임 콜백이 재무장하지 못하게** 한다.
     * (v0.2.0 은 stop() 뒤에도 예약된 콜백 한 번이 `committed=true; startedAt=now` 로 애니메이션을 다시 시작해
     *  430ms 뒤 onFinished → 지연 자동 제거 러너가 다음 유리판을 꺼 버렸다 → `unknown`.)
     */
    fun stop() {
        frameToken++
        frameScheduled = false
        startedAt = 0L
        committed = false
        finished = true
        onCommitted = null
    }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        val token = ++frameToken
        Choreographer.getInstance().postFrameCallback { _ ->
            if (token != frameToken) return@postFrameCallback   // stop()/start() 로 무효화된 스테일 콜백
            frameScheduled = false
            onFrame()
        }
    }

    private fun onFrame() {
        if (!committed) {
            // v0.1.7 A03 — 이 프레임이 그려질 프레임이다. 이 시각부터 리드타임을 잰다.
            committed = true
            startedAt = SystemClock.uptimeMillis()
            val cb = onCommitted
            onCommitted = null
            cb?.invoke(startedAt)
        }
        invalidate()
        val elapsed = SystemClock.uptimeMillis() - startedAt
        if (TouchTracePolicy.isActive(elapsed, plan)) {
            scheduleFrame()
        } else if (!finished) {
            finished = true
            onFinished?.invoke(seq)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (startedAt == 0L) return
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val p = plan
        val alpha = TouchTracePolicy.globalAlpha(elapsed, p)
        if (alpha <= 0.003f) return

        // ① 빛 테두리(대상 노드) — 리드타임 내내 1회 맥동, 페이드아웃과 함께 사라진다
        if (target.width > 0f && target.height > 0f) {
            val leadP = (elapsed.toFloat() / leadMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            val pulse = 0.75f + 0.25f * (1f - leadP)
            renderer.drawLightBorder(
                canvas, target.left, target.top, target.right, target.bottom,
                theme.borderColor.toInt(), theme.borderWidthDp * density, alpha * pulse,
            )
        }

        // ② 이동 커서(공식 AI 아바타/테마 커서) — 리드 동안 tap 지점으로 이동, 탭 순간 뒤 140ms 안에 사라진다
        val moveWindow = (leadMs * 0.85f).coerceAtLeast(1f)
        val moveP = Easing.easeOutCubic((elapsed.toFloat() / moveWindow).coerceIn(0f, 1f))
        val cursorFade = ((elapsed - p.tapAtMs).toFloat() / 140f).coerceIn(0f, 1f)
        val cursorAlpha = alpha * (1f - cursorFade)
        if (cursorAlpha > 0.003f) {
            val cx = cursorFromX + (tapX - cursorFromX) * moveP
            val cy = cursorFromY + (tapY - cursorFromY) * moveP
            renderer.drawCursor(canvas, theme.cursorStyle, theme.cursorSizeDp * density, cx, cy, cursorAlpha)
        }

        // ③④ v0.2.3 — 펄 글래스 오로라 터치 코어(별도 232dp 창)가 그리면 이 유리판은 건너뛴다.
        if (!pearlActive) {
        // ③ 글래스/글로우 터치 포인터(터치 점) — 빠른 등장 → 탭 순간 플래시 → 페이드아웃
        renderer.drawTouchPointer(
            canvas = canvas,
            cx = tapX,
            cy = tapY,
            scale = TouchTracePolicy.appearScale(elapsed, p.appearMs),
            accent = theme.accentColor.toInt(),
            alpha = alpha,
            flash = TouchTracePolicy.tapFlash(elapsed, p),
        )

        // ④ 2중 퍼지는 글로우 리플 링 — 탭 순간부터 바깥으로 확장
        if (theme.rippleStyle != "none") {
            val accent = theme.accentColor.toInt()
            val accent2 = CursorRenderer.lighten(accent, 0.32f)
            for ((i, ring) in TouchTracePolicy.rings(p, theme.rippleRings).withIndex()) {
                if (!TouchTracePolicy.ringActive(elapsed, ring.startMs, ring.durationMs)) continue
                val prog = TouchTracePolicy.ringProgress(elapsed, ring.startMs, ring.durationMs)
                val eased = 1f - (1f - prog) * (1f - prog)      // ease-out — 빠르게 퍼지고 천천히 멈춘다
                val fromPx = ring.fromDp * density
                val toPx = ring.toDp * density
                val radius = fromPx + (toPx - fromPx) * eased
                val ringAlpha = alpha * ring.alpha * (1f - prog)
                val thickness = max(1.5f, theme.rippleThicknessDp * density * (1f - 0.45f * prog))
                if (theme.rippleStyle == "comet") {
                    renderer.drawRipple(
                        canvas, "comet", 1, prog, tapX, tapY, fromPx, toPx, accent, thickness, alpha * ring.alpha,
                    )
                } else {
                    renderer.drawGlowRing(canvas, tapX, tapY, radius, thickness, if (i % 2 == 0) accent else accent2, ringAlpha)
                }
            }
        }
        } // !pearlActive

        // ⑤ 배너(선택적 미세 라벨 — 상단/하단 알약) — 문구 템플릿 `{누가} {무엇} 누르는 중…`
        if (theme.bannerEnabled && label.isNotEmpty()) {
            val w = min(width.toFloat() - 32f * density, max(120f * density, textPaint.measureText(label) + 32f * density))
            val h = 34f * density
            val left = (width - w) / 2f
            val top = if (theme.bannerPosition == "top") 52f * density else height - 120f * density - h
            // Aurora Glass 배너 — 어두운 반투명 인디고 알약 + 악센트 발광 테두리(2026-12-24)
            val accent = theme.accentColor.toInt()
            fill.color = CursorRenderer.withAlpha(accent, alpha * 0.22f)
            canvas.drawRoundRect(left - 2f * density, top - 2f * density, left + w + 2f * density, top + h + 2f * density, h / 2f + 2f * density, h / 2f + 2f * density, fill)
            fill.color = CursorRenderer.withAlpha(0xF00E1226.toInt(), alpha * 0.94f)
            canvas.drawRoundRect(left, top, left + w, top + h, h / 2f, h / 2f, fill)
            fill.color = CursorRenderer.withAlpha(0x40FFFFFF, alpha)
            canvas.drawRoundRect(left, top, left + w, top + h, h / 2f, h / 2f, fill)
            fill.color = CursorRenderer.withAlpha(0xF00E1226.toInt(), alpha * 0.94f)
            canvas.drawRoundRect(left + 1.2f * density, top + 1.2f * density, left + w - 1.2f * density, top + h - 1.2f * density, h / 2f, h / 2f, fill)
            textPaint.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), alpha)
            val fm = textPaint.fontMetrics
            val baseline = top + h / 2f - (fm.ascent + fm.descent) / 2f
            val shown = TextUtils.ellipsize(label, android.text.TextPaint(textPaint), w - 24f * density, TextUtils.TruncateAt.END).toString()
            canvas.drawText(shown, width / 2f, baseline, textPaint)
        }
    }

    companion object {
        /** v0.2.1 — 잔상 페이드아웃 길이(끝 300ms · [PreviewOverlayPolicy.GHOST_FADE_MS]). 전체 가시는 [TouchTracePolicy.TOTAL_VISIBLE_MS]. */
        const val FADE_OUT_MS = PreviewOverlayPolicy.GHOST_FADE_MS
    }
}

/**
 * 유리판 창 수명 관리 — 표시할 때만 `TYPE_ACCESSIBILITY_OVERLAY` 창을 add, 끝나면 remove(유휴 창 0).
 * `SYSTEM_ALERT_WINDOW` 미사용.
 *
 * v0.1.7 A03: `showAndAwaitCommit()` 이 **첫 프레임 커밋 시각**을 돌려준다(타임아웃·부착 실패면 null).
 * 페이드아웃이 끝나도 창은 [PreviewOverlayPolicy.GHOST_HOLD_MS] 동안 붙여 두어, 실행 직전 「표시 유지」 확인이
 * 느린 재확인(스크린샷 확인 캡처) 때문에 헛되이 실패하지 않게 한다. 이후 자동 제거(유휴 창 0).
 *
 * v0.2.1 (F1) — **표시 세대(`showSeq`)** 로 지연 자동 제거를 무장 해제한다:
 *  · `show()` 마다 `showSeq++` → 이전 표시의 지연 러너는 세대가 달라 아무 일도 하지 않는다(진행 중 유리판을 절대 끄지 못한다).
 *  · 지연 제거는 **Looper.mainHandler** 로 예약한다(뷰가 창에서 떨어진 뒤 `View.postDelayed` 가 RunQueue 에 쌓였다가
 *    다음 `addView` 때 튀어나오던 스테일 타이머 제거). `removeWindow()`·`show()` 마다 `removeCallbacks`.
 *  · `removeWindow()` 는 `showSeq++` + `view.stop()`(프레임 콜백 토큰 무효화)까지 함께 한다.
 */
class GlassOverlayController(private val service: AccessibilityService) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    /** v0.2.3 — 「C · 펄 글래스 오로라」 터치 코어 232dp bounding 창(유리판과 같은 시계·같은 수명). */
    private val pearlCore = AuroraPearlTouchOverlay(service)
    private var view: GlassOverlayView? = null
    private var attached = false
    private var lastCursorX = -1f
    private var lastCursorY = -1f

    /** v0.2.1 (F1) — 표시 세대. `show()` 마다 +1, 지연 자동 제거 러너는 자기 세대가 아직 현재일 때만 창을 내린다. */
    private var showSeq = 0
    private var autoRemoveRunnable: Runnable? = null

    val isShowing: Boolean get() = attached

    private fun ensureView(): GlassOverlayView {
        view?.let { return it }
        val v = GlassOverlayView(service)
        v.onFinished = { seq -> onTraceFinished(seq) }
        view = v
        return v
    }

    private fun cancelAutoRemove() {
        autoRemoveRunnable?.let { mainHandler.removeCallbacks(it) }
        autoRemoveRunnable = null
    }

    /** 유리판 애니메이션이 끝났다 — **그 표시 세대가 아직 현재이고 창이 붙어 있을 때만** 잠시 뒤 자동 제거한다. */
    private fun onTraceFinished(seq: Int) {
        if (seq != showSeq || !attached) {
            Log.i(TAG, "stale onFinished ignored seq=$seq showSeq=$showSeq attached=$attached")
            return
        }
        cancelAutoRemove()
        val r = Runnable {
            if (seq == showSeq && attached) {
                Log.i(TAG, "auto-remove after trace seq=$seq")
                removeWindow("auto_remove")
            } else {
                Log.i(TAG, "auto-remove skipped seq=$seq showSeq=$showSeq attached=$attached")
            }
        }
        autoRemoveRunnable = r
        mainHandler.postDelayed(r, PreviewOverlayPolicy.GHOST_HOLD_MS)
    }

    private fun addWindow(): Boolean {
        if (attached) return true
        // v0.1.5 F-B — 접근성 서비스가 해제 중이면 토큰이 무효라 addView 하지 않는다.
        if ((service as? com.chunbong.phoneagent.service.AgentAccessibilityService)?.isUsable() == false) {
            Log.i(TAG, "addWindow skipped — accessibility service unbinding")
            return false
        }
        val v = ensureView()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        try {
            windowManager.addView(v, lp)
        } catch (t: Throwable) {
            // BadTokenException 등 — 앱을 죽이지 않고 유리판만 포기한다(v0.1.5 F-B).
            Log.w(TAG, "addView failed — glass suppressed", t)
            v.stop()
            attached = false
            return false
        }
        attached = true
        return true
    }

    private fun removeWindow(reason: String = "hide") {
        cancelAutoRemove()
        showSeq++               // 대기 중인 지연 러너·스테일 onFinished 무효화
        val v = view ?: return
        v.stop()                // 프레임 콜백 토큰 무효화 — stop 뒤 재무장 금지(F1)
        pearlCore.hide()        // v0.2.3 — 터치 코어 창도 같은 시점에 제거(유휴 창 0)
        if (attached) {
            runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "removeView failed", it) }
        }
        attached = false
        Log.i(TAG, "removeWindow reason=$reason showSeq=$showSeq")
    }

    /**
     * 선행 시각화 첫 프레임을 표시한다.
     * @return 실제로 창이 붙었는지 — `addWindow()` 실패(토큰 무효·서비스 해제 중 등)면 false.
     *   v0.1.6 PA-4: 컨트롤러의 preview 람다가 이 반환값을 그대로 돌려줘 "시각화 못 하면 탭 안 함"을 강제한다.
     */
    fun show(
        target: RectX,
        tapX: Int,
        tapY: Int,
        label: String,
        theme: ThemeModel,
        leadMs: Long = Guardrails.LEAD_TIME_MS,
    ): Boolean {
        // v0.2.1 (F1) — 이전 표시의 지연 자동 제거를 무장 해제하고 새 세대로 시작한다.
        cancelAutoRemove()
        val seq = ++showSeq
        val v = ensureView()
        if (!addWindow()) return false
        val fromX = if (lastCursorX >= 0f) lastCursorX else tapX.toFloat()
        val fromY = if (lastCursorY >= 0f) lastCursorY else tapY.toFloat()
        v.start(target, tapX.toFloat(), tapY.toFloat(), label, theme, fromX, fromY, leadMs, seq)
        // v0.2.3 — 펄 코어 창이 뜨면 이 유리판은 ③④(글래스 포인터·글로우 링)를 끈다.
        //  코어 창을 못 붙였으면 showAndAwaitCommit 이 pearlActive=false 로 되돌려 v0.2.1 포인터로 폴백한다.
        v.pearlActive = true
        lastCursorX = tapX.toFloat()
        lastCursorY = tapY.toFloat()
        return true
    }

    /**
     * v0.1.7 A03 — 창 부착 + **첫 프레임 커밋**까지 기다린다.
     * @return 첫 프레임이 커밋된 단조 시각(uptime ms) · 부착 실패·커밋 타임아웃이면 null(창을 정리하고 거절).
     */
    suspend fun showAndAwaitCommit(
        target: RectX,
        tapX: Int,
        tapY: Int,
        label: String,
        theme: ThemeModel,
        leadMs: Long = Guardrails.LEAD_TIME_MS,
    ): Long? {
        if (!show(target, tapX, tapY, label, theme, leadMs)) return null
        val v = view ?: run {
            removeWindow("no_view")
            return null
        }
        val commitAt = withTimeoutOrNull(PreviewLeadPolicy.COMMIT_TIMEOUT_MS) { v.awaitFirstFrameCommit() }
        if (commitAt == null) {
            Log.w(TAG, "first frame commit timeout (${PreviewLeadPolicy.COMMIT_TIMEOUT_MS}ms) — preview rejected")
            removeWindow("commit_timeout")
            return null
        }
        // v0.2.3 — 첫 프레임 커밋 시각을 그대로 넘겨 「C · 펄 글래스 오로라」 터치 코어(232dp 창)를 같은 시계로 띄운다.
        //  실패하면 유리판이 v0.2.1 글래스 포인터를 대신 그린다(회귀 0).
        val coreOk = pearlCore.show(tapX, tapY, leadMs, commitAt, theme)
        if (!coreOk) {
            v.pearlActive = false
            v.invalidate()
            Log.i(TAG, "pearl core not shown — glass pointer fallback")
        }
        return commitAt
    }

    /** 취소·STOP 시 즉시 제거. */
    fun hide() = removeWindow("hide")

    fun releaseAll() {
        hide()
        pearlCore.release()
        view = null
        lastCursorX = -1f
        lastCursorY = -1f
    }

    companion object {
        private const val TAG = "GlassOverlay"
        const val STOP_MARGIN_CHECK_DP = 8f

        @Suppress("unused")
        fun nearly(a: Float, b: Float, eps: Float = 0.5f): Boolean = abs(a - b) <= eps
    }
}
