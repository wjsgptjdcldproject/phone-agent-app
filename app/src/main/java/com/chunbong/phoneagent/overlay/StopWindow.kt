package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.KeepScreenOnPolicy
import com.chunbong.phoneagent.core.KeepScreenOnTracker
import com.chunbong.phoneagent.core.PendingMoveAwaiter
import com.chunbong.phoneagent.overlay.island.phoneAgentTypeface
import kotlin.math.min

/**
 * STOP 버튼(항상 터치 가능 · ON 세션 동안 유지 · OFF 시 0).
 * 고정 3위치(우하단 기본 → 좌하단 → 우상단)만 쓰며 자유 이동·드래그는 없다.
 * 아일랜드·유리판보다 **나중에 add** 되어 z 순서가 위다.
 */
class StopButtonView(
    context: Context,
    private val colorProvider: () -> Int = { 0xFFFF5A6E.toInt() },
) : View(context) {
    private val density: Float = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = phoneAgentTypeface(700)
        textSize = 12.5f * density
    }

    var onStopPressed: () -> Unit = {}

    /** v0.1.7 A02 — 창이 예기치 않게 떨어졌을 때(컨트롤러가 스스로 제거한 경우 제외). */
    var onUnexpectedDetach: (() -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "STOP — 즉시 중단"
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        onUnexpectedDetach?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - 2f * density
        // Aurora Glass STOP — 선택 테마 down 색 발광 할로 + 반투명 링 + 흰 테두리 + STOP 글자
        val c = colorProvider()
        fill.color = (0x40 shl 24) or (c and 0x00FFFFFF)
        canvas.drawCircle(cx, cy, r + 3.5f * density, fill)
        fill.color = (0x66 shl 24) or (c and 0x00FFFFFF)
        canvas.drawCircle(cx, cy, r + 1.5f * density, fill)
        fill.color = (0xF2 shl 24) or (c and 0x00FFFFFF)
        canvas.drawCircle(cx, cy, r, fill)
        stroke.color = 0x8CFFFFFF.toInt()
        stroke.strokeWidth = 1.5f * density
        canvas.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
        val fm = label.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText("STOP", cx, baseline, label)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                alpha = 0.85f
                return true
            }

            MotionEvent.ACTION_UP -> {
                alpha = 1f
                performClick()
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
        onStopPressed()
        return true
    }
}

/**
 * STOP 창 컨트롤러 — 단일 경로(STOP 하드 킬)로 `onStop` 을 부른다.
 * · 스냅 이동 ≤120ms(이동 중 alpha 0.6 → 도착 후 1, 이동 중에도 터치 가능)
 * · 동작 종료 후 1.5초 무동작이면 기본 위치(우하단)로 복귀
 * · 원격 요청은 STOP 위치를 바꾸거나 숨길 수 없다.
 */
class StopWindowController(
    private val service: AccessibilityService,
    private val plannerProvider: () -> StopSnapPlanner?,
    private val onStop: () -> Unit,
    private val colorProvider: () -> Int = { 0xFFFF5A6E.toInt() },
) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: StopButtonView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var animator: ValueAnimator? = null
    /** 취소·대체된 애니메이션의 onAnimationEnd 가 옛 onEnd 콜백을 부르지 않게 하는 세대 번호(v0.1.4). */
    private var moveGeneration = 0
    /** v0.1.7 A07 — 대기 중인 스냅 이동 완료 콜백을 정확히 한 번만 깨우는 홀더. */
    private val moveAwaiter = PendingMoveAwaiter()
    /** v0.1.7 A02 — 스스로 제거하는 중(예기치 않은 detach 아님). */
    private var removing = false
    /** v0.1.7 A02 — STOP 창이 예기치 않게 떨어졌을 때 알림(ON 세션 롤백용). */
    var onUnexpectedDetach: (() -> Unit)? = null
    /**
     * v0.1.5 — 활성 작동 중 화면 켜짐 유지(FLAG_KEEP_SCREEN_ON).
     * v0.1.9 A27 — 원하는 값(desired)과 창에 실제 적용된 값(applied)을 분리한다(KeepScreenOnTracker).
     */
    private val keepScreenTracker = KeepScreenOnTracker()
    private val returnRunnable = Runnable {
        if (attached && position != StopPosition.DEFAULT) {
            moveTo(StopPosition.DEFAULT, Guardrails.STOP_SNAP_ANIM_MS.toInt())
        }
    }

    var position: StopPosition = StopPosition.DEFAULT
        private set

    val isShowing: Boolean get() = attached

    /**
     * v0.1.7 A02 — 부착 결과를 돌려준다.
     * @return 실제로 창이 붙어 있는가. addView 실패·좌표 계획 없음·서비스 해제 중이면 false.
     */
    fun show(): Boolean {
        if (attached) return true
        // v0.1.5 F-B — 접근성 서비스가 해제 중이면 토큰이 무효라 addView 하지 않는다.
        if ((service as? com.chunbong.phoneagent.service.AgentAccessibilityService)?.isUsable() == false) {
            Log.i(TAG, "show skipped — accessibility service unbinding")
            return false
        }
        val planner = plannerProvider() ?: return false
        val rect = planner.rectFor(position)
        val v = view ?: StopButtonView(service) {
            colorProvider()
        }.also {
            it.onStopPressed = {
                cancelReturnToDefault()
                onStop()
            }
            it.onUnexpectedDetach = {
                if (!removing) onUnexpectedDetach?.invoke()
            }
            view = it
        }
        val lp = WindowManager.LayoutParams(
            rect.width.toInt().coerceAtLeast(1),
            rect.height.toInt().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            KeepScreenOnPolicy.withFlag(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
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
        cancelReturnToDefault()
        moveGeneration++ // 진행 중 이동 애니메이션의 onEnd 콜백 무효화
        moveAwaiter.supersede() // v0.1.7 A07 — 대기 중인 이동 완료를 미도착(false)으로 정확히 한 번 깨운다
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
        position = StopPosition.DEFAULT
        // v0.1.9 A27 — 창이 사라지면 플래그도 사라진다. applied 를 내려 다음 show 에서 다시 반영되게 한다.
        keepScreenTracker.onWindowRemoved()
    }

    /** 화면 회전 등 기하 변경 시 현재 위치의 좌표를 다시 잡는다. */
    fun refreshGeometry() {
        if (!attached) return
        val lp = layoutParams ?: return
        val v = view ?: return
        if (!v.isAttachedToWindow) return
        val rect = plannerProvider()?.rectFor(position) ?: return
        lp.x = rect.left.toInt()
        lp.y = rect.top.toInt()
        lp.width = rect.width.toInt()
        lp.height = rect.height.toInt()
        runCatching { windowManager.updateViewLayout(v, lp) }
            .onFailure { Log.w(TAG, "refreshGeometry updateViewLayout failed", it) }
    }

    /**
     * 스냅 이동(≤120ms). 도착 후 [onEnd](true).
     * v0.1.7 A07 —
     *  · 이동을 시작하면 예약된 「기본 위치 복귀」([returnRunnable]) 를 먼저 취소한다.
     *  · 대기 중이던 이전 이동의 완료 콜백은 **미도착(false)으로 정확히 한 번** 깨운다(영원히 안 끝나는 대기 0).
     *  · 도착하지 못하면(취소·대체·미부착) [onEnd](false).
     */
    fun moveTo(pos: StopPosition, animateMs: Int = Guardrails.STOP_SNAP_ANIM_MS.toInt(), onEnd: ((Boolean) -> Unit)? = null) {
        cancelReturnToDefault()
        moveAwaiter.supersede()
        if (onEnd != null) moveAwaiter.await(onEnd)
        if (pos == position) {
            moveAwaiter.complete(true)
            return
        }
        position = pos
        val gen = ++moveGeneration
        val planner = plannerProvider()
        val v = view
        val lp = layoutParams
        if (planner == null || v == null || lp == null || !attached) {
            moveAwaiter.complete(false)
            return
        }
        val rect = planner.rectFor(pos)
        val fromX = lp.x
        val fromY = lp.y
        val toX = rect.left.toInt()
        val toY = rect.top.toInt()
        // 이전 애니메이션 취소는 세대를 올린 뒤에 한다 → 그 onAnimationEnd 는 gen 불일치로 무시된다.
        animator?.cancel()
        v.alpha = 0.6f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = animateMs.toLong().coerceAtLeast(1L)
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (gen != moveGeneration) return@addUpdateListener
                val t = anim.animatedValue as Float
                lp.x = fromX + ((toX - fromX) * t).toInt()
                lp.y = fromY + ((toY - fromY) * t).toInt()
                v.alpha = 0.6f + 0.4f * t
                runCatching { windowManager.updateViewLayout(v, lp) }
                    .onFailure { Log.w(TAG, "moveTo updateViewLayout failed", it) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (gen != moveGeneration) return
                    v.alpha = 1f
                    moveAwaiter.complete(true)
                }
            })
            start()
        }
    }

    fun scheduleReturnToDefault() {
        val v = view ?: return
        v.removeCallbacks(returnRunnable)
        v.postDelayed(returnRunnable, Guardrails.STOP_RETURN_DEFAULT_MS)
    }

    fun cancelReturnToDefault() {
        view?.removeCallbacks(returnRunnable)
    }

    companion object {
        private const val TAG = "StopWindow"
    }
}
