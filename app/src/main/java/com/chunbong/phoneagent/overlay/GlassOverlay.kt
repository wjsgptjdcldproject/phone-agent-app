package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.overlay.island.Easing
import com.chunbong.phoneagent.overlay.island.phoneAgentTypeface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 「유리판」 — 터치 통과(`FLAG_NOT_TOUCHABLE`) 접근성 오버레이 창 1개.
 * 선행 시각화(리플·커서·배너·빛 테두리)만 그리고, 동작이 끝나면 페이드아웃 후 **창을 제거**한다(유휴 시 유리판 창 0개).
 * STOP 창은 별도 창(나중에 add → 위 z)이며 항상 터치 가능하다.
 * 리드타임 계산은 폰이 강제 — 이 View 의 애니메이션 진행이 아니라 첫 프레임 표시 시각이 기준이다.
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

    private var theme = com.chunbong.phoneagent.overlay.ThemeModel()
    private var target: RectX = RectX.EMPTY
    private var tapX = 0f
    private var tapY = 0f
    private var cursorFromX = 0f
    private var cursorFromY = 0f
    private var label = ""
    private var leadMs = Guardrails.LEAD_TIME_MS
    private var startedAt = 0L
    private var running = false

    var onFinished: (() -> Unit)? = null

    private val frameCallback = Choreographer.FrameCallback {
        running = false
        invalidate()
        val elapsed = SystemClock.uptimeMillis() - startedAt
        if (elapsed < leadMs + FADE_OUT_MS) scheduleFrame() else onFinished?.invoke()
    }

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun start(target: RectX, tapX: Float, tapY: Float, label: String, theme: ThemeModel, fromX: Float, fromY: Float, leadMs: Long) {
        this.target = target
        this.tapX = tapX
        this.tapY = tapY
        this.label = label
        this.theme = theme
        this.cursorFromX = fromX
        this.cursorFromY = fromY
        this.leadMs = leadMs
        this.startedAt = SystemClock.uptimeMillis()
        invalidate()
        scheduleFrame()
    }

    fun stop() {
        running = false
        startedAt = 0L
    }

    private fun scheduleFrame() {
        if (running) return
        running = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onDraw(canvas: Canvas) {
        if (startedAt == 0L) return
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val leadP = (elapsed.toFloat() / leadMs).coerceIn(0f, 1f)
        val fadeP = ((elapsed - leadMs).toFloat() / FADE_OUT_MS).coerceIn(0f, 1f)
        val alpha = 1f - fadeP
        if (alpha <= 0.003f) return

        // 빛 테두리(대상 노드) — 리드타임 내내 1회 맥동
        if (target.width > 0f && target.height > 0f) {
            val pulse = 0.75f + 0.25f * (1f - leadP)
            renderer.drawLightBorder(
                canvas, target.left, target.top, target.right, target.bottom,
                theme.borderColor.toInt(), theme.borderWidthDp * density, alpha * pulse,
            )
        }

        // 리플(탭 지점) — 리드타임의 0..0.6초 안에 1회
        val rippleP = (elapsed.toFloat() / max(theme.rippleSpeedMs, 100).toFloat()).coerceIn(0f, 1f)
        renderer.drawRipple(
            canvas = canvas,
            style = theme.rippleStyle,
            rings = theme.rippleRings,
            progress = rippleP,
            cx = tapX,
            cy = tapY,
            startRadiusPx = 10f * density,
            maxRadiusPx = 44f * density,
            color = theme.accentColor.toInt(),
            thicknessPx = theme.rippleThicknessDp * density,
            alpha = alpha,
        )

        // 커서(공식 AI 아바타) — 시작점에서 대상으로 이동(ease-out), 리드타임이 끝나면 대상 위에 머문다
        val moveP = Easing.easeOutCubic((elapsed.toFloat() / (leadMs * 0.85f)).coerceIn(0f, 1f))
        val cx = cursorFromX + (tapX - cursorFromX) * moveP
        val cy = cursorFromY + (tapY - cursorFromY) * moveP
        renderer.drawCursor(canvas, theme.cursorStyle, theme.cursorSizeDp * density, cx, cy, alpha)

        // 배너(상단/하단 알약) — 문구 템플릿 `{누가} {무엇} 누르는 중…`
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
        const val FADE_OUT_MS = 150L
    }
}

/**
 * 유리판 창 수명 관리 — 표시할 때만 `TYPE_ACCESSIBILITY_OVERLAY` 창을 add, 끝나면 remove(유휴 창 0).
 * `SYSTEM_ALERT_WINDOW` 미사용.
 */
class GlassOverlayController(private val service: AccessibilityService) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: GlassOverlayView? = null
    private var attached = false
    private var lastCursorX = -1f
    private var lastCursorY = -1f

    val isShowing: Boolean get() = attached

    private fun ensureView(): GlassOverlayView {
        view?.let { return it }
        val v = GlassOverlayView(service)
        v.onFinished = { removeWindow() }
        view = v
        return v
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

    private fun removeWindow() {
        val v = view ?: return
        v.stop()
        if (attached) {
            runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "removeView failed", it) }
        }
        attached = false
    }

    /**
     * 선행 시각화 첫 프레임을 표시한다(호출 시각 = 리드타임 시작).
     * @param target 대상 노드 사각형(빛 테두리)
     * @return 실제로 표시됐는지 — `addWindow()` 실패(토큰 무효·서비스 해제 중 등)면 false.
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
        val v = ensureView()
        if (!addWindow()) return false
        val fromX = if (lastCursorX >= 0f) lastCursorX else tapX.toFloat()
        val fromY = if (lastCursorY >= 0f) lastCursorY else tapY.toFloat()
        v.start(target, tapX.toFloat(), tapY.toFloat(), label, theme, fromX, fromY, leadMs)
        lastCursorX = tapX.toFloat()
        lastCursorY = tapY.toFloat()
        return true
    }

    /** 취소·STOP 시 즉시 제거. */
    fun hide() = removeWindow()

    fun releaseAll() {
        hide()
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
