package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.chunbong.phoneagent.core.KeepScreenOnPolicy
import com.chunbong.phoneagent.core.KeepScreenOnTracker
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.StopEdgeGeometry
import com.chunbong.phoneagent.core.StopHitArea
import com.chunbong.phoneagent.core.StopRevealEvent
import com.chunbong.phoneagent.core.StopRevealPolicy
import com.chunbong.phoneagent.core.StopRevealState
import com.chunbong.phoneagent.core.StopRevealStateMachine
import com.chunbong.phoneagent.overlay.island.phoneAgentTypeface

/**
 * v0.1.11 — 우측 상단 엣지 숨김형 STOP 핸들/버튼 뷰.
 *  · DOCKED(접힘): 화면 오른쪽 엣지에 붙은 얇은 빨간 핸들(18dp × 56dp · 둥근 끝 · 왼쪽 「‹」 셰브런).
 *  · EXPANDED(펼침): 왼쪽으로 슬라이드되어 나온 빨간 STOP 원(56dp, 「STOP」 글자) + 오른쪽 접기 띠(18dp, 「›」).
 *     창 폭 82dp = STOP 56 + 간격 8 + 핸들 띠 18 · 높이 56dp.
 *  · 터치: DOCKED — 1회 탭 또는 왼쪽 스와이프 → 펼침. EXPANDED — STOP 원 탭 → 즉시 중단 · 접기 띠 탭 → 접힘 ·
 *    바깥 터치(FLAG_WATCH_OUTSIDE_TOUCH → ACTION_OUTSIDE) → 접힘.
 *  · 창은 FLAG_NOT_FOCUSABLE 로 앱 입력 포커스를 가져가지 않는다(본문 터치는 창 사각형 밖이면 그대로 앱으로 간다).
 */
class StopButtonView(
    context: Context,
    private val colorProvider: () -> Int = { 0xFFFF5A6E.toInt() },
) : View(context) {
    private val density: Float = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xE6FFFFFF.toInt()
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = phoneAgentTypeface(700)
        textSize = 12.5f * density
    }
    private val capsule = RectF()
    private val outline = RectF()
    private val chevronPath = Path()

    /** 현재 모드 — 컨트롤러가 접힘/펼침 전환을 시작할 때 맞춘다. */
    var revealState: StopRevealState = StopRevealState.DOCKED
        set(value) {
            if (field != value) {
                field = value
                contentDescription = if (value == StopRevealState.EXPANDED) {
                    "STOP — 즉시 중단"
                } else {
                    "STOP 핸들 — 탭하거나 왼쪽으로 밀어 열기"
                }
                invalidate()
            }
        }

    /** 펼침 애니메이션 진행도(0 = 접힘 폭, 1 = 펼친 폭) — STOP 글자 투명도에 쓴다. */
    var expandFraction: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    var onHandleTap: () -> Unit = {}
    var onHandleSwipeLeft: () -> Unit = {}
    var onStopPressed: () -> Unit = {}
    var onCollapseRequested: () -> Unit = {}
    var onOutsideTouch: () -> Unit = {}
    var onTouchActivity: () -> Unit = {}

    /** v0.1.7 A02 — 창이 예기치 않게 떨어졌을 때(컨트롤러가 스스로 제거한 경우 제외). */
    var onUnexpectedDetach: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "STOP 핸들 — 탭하거나 왼쪽으로 밀어 열기"
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        onUnexpectedDetach?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val d = density
        val c = colorProvider()
        val rgb = c and 0x00FFFFFF
        val r = h / 2f
        val handleW = StopRevealPolicy.HANDLE_WIDTH_DP * d
        val stopSize = StopRevealPolicy.STOP_SIZE_DP * d

        // 1) 캡슐 — 접힘일 땐 엣지에 붙은 얇은 핸들, 펼치면 STOP 원 + 접기 띠를 감싸는 알약.
        fill.color = (0xCC shl 24) or rgb
        capsule.set(0f, 0f, w, h)
        canvas.drawRoundRect(capsule, r, r, fill)
        stroke.color = 0x8CFFFFFF.toInt()
        stroke.strokeWidth = 1.5f * d
        outline.set(0.75f * d, 0.75f * d, w - 0.75f * d, h - 0.75f * d)
        canvas.drawRoundRect(outline, r, r, stroke)

        // 2) STOP 원 — 창 왼쪽에 고정(창이 왼쪽으로 자라며 엣지 밖에서 슬라이드되어 나온다).
        if (w > handleW + 1f) {
            val cx = 2f * d + stopSize / 2f
            val cy = h / 2f
            fill.color = (0x40 shl 24) or rgb
            canvas.drawCircle(cx, cy, stopSize / 2f + 3.5f * d, fill)
            fill.color = (0xF5 shl 24) or rgb
            canvas.drawCircle(cx, cy, stopSize / 2f, fill)
            stroke.color = 0xB3FFFFFF.toInt()
            stroke.strokeWidth = 1.5f * d
            canvas.drawCircle(cx, cy, stopSize / 2f - stroke.strokeWidth / 2f, stroke)
            val textAlpha = ((expandFraction - 0.65f) / 0.35f * 255f).toInt().coerceIn(0, 255)
            if (textAlpha > 0) {
                label.alpha = textAlpha
                val fm = label.fontMetrics
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText("STOP", cx, baseline, label)
            }
        }

        // 3) 오른쪽 접기 띠 — 펼쳤을 때만 구분선, 셰브런은 접힘이면 「‹」(꺼내기), 펼침이면 「›」(접기).
        val stripLeft = w - handleW
        if (w > handleW + 1f) {
            stroke.color = 0x4DFFFFFF
            stroke.strokeWidth = 1f * d
            canvas.drawLine(stripLeft, 10f * d, stripLeft, h - 10f * d, stroke)
        }
        val ccx = w - handleW / 2f
        val ccy = h / 2f
        chevronPath.reset()
        if (revealState == StopRevealState.DOCKED) {
            chevronPath.moveTo(ccx + 2.5f * d, ccy - 5f * d)
            chevronPath.lineTo(ccx - 2.5f * d, ccy)
            chevronPath.lineTo(ccx + 2.5f * d, ccy + 5f * d)
        } else {
            chevronPath.moveTo(ccx - 2.5f * d, ccy - 5f * d)
            chevronPath.lineTo(ccx + 2.5f * d, ccy)
            chevronPath.lineTo(ccx - 2.5f * d, ccy + 5f * d)
        }
        canvas.drawPath(chevronPath, chevronPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                alpha = 0.85f
                onTouchActivity()
                return true
            }

            MotionEvent.ACTION_MOVE -> return true

            MotionEvent.ACTION_UP -> {
                alpha = 1f
                val dx = event.x - downX
                val dy = event.y - downY
                if (revealState == StopRevealState.DOCKED) {
                    when {
                        StopRevealPolicy.isSwipeLeft(dx, dy, density) -> onHandleSwipeLeft()
                        StopRevealPolicy.isTap(dx, dy, density) -> performClick()
                    }
                } else {
                    when (StopRevealPolicy.hitTestExpanded(event.x, width.toFloat(), density)) {
                        StopHitArea.STOP -> performClick()
                        StopHitArea.COLLAPSE -> onCollapseRequested()
                    }
                }
                return true
            }

            MotionEvent.ACTION_OUTSIDE -> {
                alpha = 1f
                onOutsideTouch()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                alpha = 1f
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (revealState == StopRevealState.DOCKED) onHandleTap() else onStopPressed()
        return true
    }
}

/**
 * v0.1.11 — STOP 창 컨트롤러 — 우측 상단 엣지 숨김형 핸들(접힘) ↔ 펼친 STOP(중단 버튼).
 * · 단일 경로(STOP 하드 킬)로 `onStop` 을 부른다(펼친 STOP 원 탭에서만).
 * · 펼침/접힘은 창 폭(18dp ↔ 82dp)과 x(오른쪽 엣지 고정)를 ≤180ms 슬라이드로 바꾼다.
 * · 펼친 뒤 4초 무조작 · 접기 띠 탭 · 바깥 터치 → 자동으로 접힘.
 * · 원격 요청은 STOP 위치를 바꾸거나 숨길 수 없다. 부착 실패 시 show()=false → 호출자가 ON 롤백(A02 fail-closed).
 */
class StopWindowController(
    private val service: AccessibilityService,
    private val geometryProvider: () -> StopEdgeGeometry?,
    private val onStop: () -> Unit,
    private val colorProvider: () -> Int = { 0xFFFF5A6E.toInt() },
) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: StopButtonView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var animator: ValueAnimator? = null
    /** 취소·대체된 애니메이션의 onAnimationEnd 가 옛 상태를 덮지 않게 하는 세대 번호. */
    private var animGeneration = 0
    /** v0.1.7 A02 — 스스로 제거하는 중(예기치 않은 detach 아님). */
    private var removing = false
    /** v0.1.11 — 접힘/펼침 상태 머신(4초 무조작 자동 접힘 포함). */
    private val revealSm = StopRevealStateMachine()

    val revealState: StopRevealState get() = revealSm.state
    /** v0.1.7 A02 — STOP 창이 예기치 않게 떨어졌을 때 알림(ON 세션 롤백용). */
    var onUnexpectedDetach: (() -> Unit)? = null
    /**
     * v0.1.5 — 활성 작동 중 화면 켜짐 유지(FLAG_KEEP_SCREEN_ON).
     * v0.1.9 A27 — 원하는 값(desired)과 창에 실제 적용된 값(applied)을 분리한다(KeepScreenOnTracker).
     */
    private val keepScreenTracker = KeepScreenOnTracker()
    private val autoCollapseRunnable = Runnable {
        if (!attached || !revealSm.isExpanded) return@Runnable
        if (revealSm.onTick(SystemClock.uptimeMillis()) == StopRevealState.DOCKED) {
            applyReveal(StopRevealState.DOCKED, animate = true)
        } else {
            // 타이머가 아주 조금 일찍 깨어난 경우 — 남은 시간만큼 다시 예약한다(펼침 고착 방지).
            scheduleAutoCollapse()
        }
    }

    val isShowing: Boolean get() = attached

    /** v0.1.12 — STOP 창에 `FLAG_KEEP_SCREEN_ON` 이 실제로 적용돼 있는가(진단·저전력 대기 확인용). */
    val isKeepScreenOnHeld: Boolean get() = attached && keepScreenTracker.applied
    /**
     * v0.1.7 A02 — 부착 결과를 돌려준다.
     * @return 실제로 창이 붙어 있는가. addView 실패·기하 없음·서비스 해제 중이면 false → 호출자가 ON 을 롤백한다.
     */
    fun show(): Boolean {
        if (attached) return true
        // v0.1.5 F-B — 접근성 서비스가 해제 중이면 토큰이 무효라 addView 하지 않는다.
        if ((service as? com.chunbong.phoneagent.service.AgentAccessibilityService)?.isUsable() == false) {
            Log.i(TAG, "show skipped — accessibility service unbinding")
            return false
        }
        val g = geometryProvider() ?: return false
        revealSm.reset()
        val rect = StopRevealPolicy.dockedRect(g)
        val v = view ?: StopButtonView(service) { colorProvider() }.also { created ->
            wire(created)
            view = created
        }
        v.revealState = StopRevealState.DOCKED
        v.expandFraction = 0f
        val lp = WindowManager.LayoutParams(
            rect.width.toInt().coerceAtLeast(1),
            rect.height.toInt().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            KeepScreenOnPolicy.withFlag(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                keepScreenTracker.desired,
            ),
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.x = rect.left.toInt()
        lp.y = rect.top.toInt()
        try {
            windowManager.addView(v, lp)
        } catch (t: Throwable) {
            // 해제 직후 토큰 무효(BadTokenException) 등 — 앱을 죽이지 않고 STOP 창만 포기한다(v0.1.5 F-B).
            Log.w(TAG, "addView failed — STOP window suppressed", t)
            attached = false
            layoutParams = null
            view = null
            keepScreenTracker.onWindowRemoved()
            return false
        }
        layoutParams = lp
        attached = true
        // addView 에 넘긴 flags 가 desired 와 같다 — applied 를 맞춰 둔다.
        keepScreenTracker.onApplied(true)
        return true
    }

    private fun wire(v: StopButtonView) {
        v.onHandleTap = { expand() }
        v.onHandleSwipeLeft = { expand() }
        v.onStopPressed = { stopFromButton() }
        v.onCollapseRequested = { collapse() }
        v.onOutsideTouch = { if (revealSm.isExpanded) collapse() }
        v.onTouchActivity = {
            if (revealSm.isExpanded) {
                revealSm.onTouchActivity(SystemClock.uptimeMillis())
                scheduleAutoCollapse()
            }
        }
        v.onUnexpectedDetach = {
            if (!removing) onUnexpectedDetach?.invoke()
        }
    }

    /** STOP 원 탭 — 접힘 타이머·애니메이션을 멈추고 단일 STOP 경로를 부른다. */
    private fun stopFromButton() {
        cancelAutoCollapse()
        animGeneration++
        animator?.cancel()
        animator = null
        onStop()
    }

    /** 펼침 — 핸들 탭/좌측 스와이프. 이미 펼쳐져 있으면 아무 일도 하지 않는다. */
    fun expand() {
        if (!attached || revealSm.isExpanded) return
        revealSm.dispatch(StopRevealEvent.HANDLE_TAP, SystemClock.uptimeMillis())
        applyReveal(StopRevealState.EXPANDED, animate = true)
        scheduleAutoCollapse()
    }

    /** 접힘 — 접기 띠 탭 · 바깥 터치 · 자동 접힘. */
    fun collapse() {
        cancelAutoCollapse()
        if (!attached) {
            revealSm.reset()
            return
        }
        if (!revealSm.isExpanded) return
        revealSm.dispatch(StopRevealEvent.COLLAPSE_TAP, SystemClock.uptimeMillis())
        applyReveal(StopRevealState.DOCKED, animate = true)
    }

    private fun scheduleAutoCollapse() {
        val v = view ?: return
        v.removeCallbacks(autoCollapseRunnable)
        v.postDelayed(autoCollapseRunnable, StopRevealPolicy.AUTO_COLLAPSE_MS)
    }

    private fun cancelAutoCollapse() {
        view?.removeCallbacks(autoCollapseRunnable)
    }

    /** 창을 접힘/펼침 사각형으로 옮긴다 — 오른쪽 엣지 고정, 폭만 슬라이드. */
    private fun applyReveal(target: StopRevealState, animate: Boolean) {
        if (!attached) return
        val g = geometryProvider() ?: return
        val v = view ?: return
        val lp = layoutParams ?: return
        v.revealState = target
        val from = RectX(lp.x.toFloat(), lp.y.toFloat(), (lp.x + lp.width).toFloat(), (lp.y + lp.height).toFloat())
        val to = StopRevealPolicy.rectFor(target, g)
        animGeneration++
        val gen = animGeneration
        animator?.cancel()
        animator = null

        fun applyWidth(widthPx: Float) {
            val w = widthPx.toInt().coerceAtLeast(1)
            lp.width = w
            lp.height = to.height.toInt().coerceAtLeast(1)
            lp.x = (to.right - w).toInt()
            lp.y = to.top.toInt()
            v.expandFraction = StopRevealPolicy.fractionForWidth(w.toFloat(), g.density)
            runCatching { windowManager.updateViewLayout(v, lp) }
                .onFailure { Log.w(TAG, "applyReveal updateViewLayout failed", it) }
            v.invalidate()
        }

        if (!animate || !v.isAttachedToWindow || from.width <= 0f) {
            v.expandFraction = if (target == StopRevealState.EXPANDED) 1f else 0f
            lp.x = to.left.toInt()
            lp.y = to.top.toInt()
            lp.width = to.width.toInt().coerceAtLeast(1)
            lp.height = to.height.toInt().coerceAtLeast(1)
            runCatching { windowManager.updateViewLayout(v, lp) }
                .onFailure { Log.w(TAG, "applyReveal(no anim) updateViewLayout failed", it) }
            v.invalidate()
            return
        }
        val fromW = from.width
        val toW = to.width
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = REVEAL_ANIM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (gen != animGeneration) return@addUpdateListener
                val t = anim.animatedValue as Float
                applyWidth(fromW + (toW - fromW) * t)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (gen != animGeneration) return
                    applyWidth(toW)
                }
            })
            start()
        }
    }

    /** 창 참조까지 놓는다 — 접근성 서비스 해제 시 호출(v0.1.5). */
    fun release() {
        hide()
        view = null
    }

    /**
     * v0.1.5 — 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」.
     * STOP 오버레이 창의 `LayoutParams.flags` 에 `FLAG_KEEP_SCREEN_ON` 을 토글한다(별도 권한 0 · 창 제거 시 자동 해제).
     * `updateViewLayout` 은 `isAttachedToWindow` + try/catch 안에서만 호출한다(해제 순간 BadTokenException 방지).
     */
    fun setKeepScreenOn(enabled: Boolean) {
        // v0.1.9 A27 — 원하는 값만 바꾸고, applied 와 다르면 지금 적용을 시도한다.
        //  updateViewLayout 이 실패하면 applied 를 바꾸지 않으므로, 다음 통지에서 같은 값이 와도 재시도된다.
        keepScreenTracker.setDesired(enabled)
        applyKeepScreenOn()
    }

    private fun applyKeepScreenOn() {
        if (!attached) return
        val lp = layoutParams ?: return
        val v = view ?: return
        if (!keepScreenTracker.needsApply()) return
        val want = keepScreenTracker.desired
        if (v.isAttachedToWindow) {
            updateKeepScreenOnFlag(v, lp, want)
        } else {
            // addView 직후 첫 레이아웃 전 — 다음 프레임에 한 번 더 시도한다(가드 안).
            v.post {
                if (attached && view === v && layoutParams === lp && v.isAttachedToWindow && keepScreenTracker.needsApply()) {
                    updateKeepScreenOnFlag(v, lp, keepScreenTracker.desired)
                }
            }
        }
    }

    private fun updateKeepScreenOnFlag(v: StopButtonView, lp: WindowManager.LayoutParams, want: Boolean) {
        val prevFlags = lp.flags
        val next = KeepScreenOnPolicy.withFlag(prevFlags, want)
        if (next == prevFlags) {
            keepScreenTracker.onApplied(true)
            return
        }
        lp.flags = next
        try {
            windowManager.updateViewLayout(v, lp)
            keepScreenTracker.onApplied(true)
        } catch (t: Throwable) {
            // 실패 — flags 도 되돌리고 applied 를 올리지 않는다(다음 기회에 재시도).
            lp.flags = prevFlags
            keepScreenTracker.onApplied(false)
            Log.w(TAG, "keepScreenOn=$want updateViewLayout failed", t)
        }
    }

    fun hide() {
        cancelAutoCollapse()
        animGeneration++ // 진행 중 애니메이션의 onAnimationEnd 무효화
        animator?.cancel()
        animator = null
        val v = view
        if (attached && v != null) {
            removing = true
            runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "removeView failed", it) }
            removing = false
        }
        attached = false
        layoutParams = null
        revealSm.reset()
        if (v != null) {
            v.revealState = StopRevealState.DOCKED
            v.expandFraction = 0f
        }
        // v0.1.9 A27 — 창이 사라지면 플래그도 사라진다. applied 를 내려 다음 show 에서 다시 반영되게 한다.
        keepScreenTracker.onWindowRemoved()
    }

    /** 화면 회전 등 기하 변경 시 현재 상태(접힘/펼침)의 좌표를 다시 잡는다. */
    fun refreshGeometry() {
        if (!attached) return
        val lp = layoutParams ?: return
        val v = view ?: return
        if (!v.isAttachedToWindow) return
        val g = geometryProvider() ?: return
        animGeneration++
        animator?.cancel()
        animator = null
        val rect = StopRevealPolicy.rectFor(revealSm.state, g)
        lp.x = rect.left.toInt()
        lp.y = rect.top.toInt()
        lp.width = rect.width.toInt().coerceAtLeast(1)
        lp.height = rect.height.toInt().coerceAtLeast(1)
        v.expandFraction = if (revealSm.isExpanded) 1f else 0f
        runCatching { windowManager.updateViewLayout(v, lp) }
            .onFailure { Log.w(TAG, "refreshGeometry updateViewLayout failed", it) }
        v.invalidate()
    }

    companion object {
        private const val TAG = "StopWindow"
        /** 펼침/접힘 슬라이드 길이(ms). */
        const val REVEAL_ANIM_MS = 180L
    }
}
