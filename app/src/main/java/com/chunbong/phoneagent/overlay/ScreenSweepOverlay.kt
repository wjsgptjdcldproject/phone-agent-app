package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.chunbong.phoneagent.R
import com.chunbong.phoneagent.core.AuroraPearlPolicy
import com.chunbong.phoneagent.core.ShaderRenderPolicy
import kotlin.math.max
import kotlin.math.sin

/**
 * v0.2.3 — 「C · 펄 글래스 오로라」 **좌→우 앱 전환 스윕(720ms)** 오버레이.
 *
 * `open_app` 이 실제로 앱을 띄우는 순간(ACTING) 띄운다.
 *  · 경계 **오른쪽 = 옛 화면 스크린샷 1장**(`recheck` 의 `probeSecureSnapshot()` — open_app 직전 1장 · +58px 패럴랙스)
 *  · 경계 **왼쪽 = 투명** — 뒤에서 실제 새 앱 화면이 드러난다(접근성 오버레이는 다른 앱 창을 움직일 수 없다).
 *  · 그 사이로 **투명 굴절 유리광 밴드**(−280 → +160 시안 px) · 흰 물결 4줄 · 오로라 스트릭 5줄 · 유리 테두리 · 진주 글린트 12점.
 *  · **API 33+**: AGSL `RuntimeShader` 한 패스(`AuroraPearlShaders.SWEEP`, `uOld` = 옛 화면 BitmapShader).
 *  · **API < 33(또는 셰이더 실패)**: 같은 셰이더에서 구운 밴드 스프라이트(`pearl_sweep_band.png`) + Canvas 경로 클립 폴백.
 *  · **보안 화면·스로틀 창(옛 화면 없음)**: `uHasOld=0` — **밴드만** 그린다(밴드 온리 폴백).
 *  · 새 명령·STOP·화면 꺼짐·잠금·세션 종료·오류에서 즉시 취소(창 제거 · 비트맵 recycle).
 */
class ScreenSweepView(context: Context) : View(context) {

    private var startedAt = 0L
    private var oldScreen: Bitmap? = null
    private var finished = false
    private var frameToken = 0
    private var frameScheduled = false

    /**
     * v0.2.7 — AGSL 사용 스위치(**기본 false**) — AdrenoVK(Vulkan)에서 RuntimeShader 파이프라인 생성이 실패해
     * 셰이더 창이 투명해진다(터치 코어와 같은 원인). → 같은 셰이더에서 구운 밴드 스프라이트(Canvas) 렌더가 기본.
     */
    private val agslEnabled: Boolean = false
    private val agsl: SweepAgslRenderer? =
        if (ShaderRenderPolicy.useAgsl(agslEnabled, Build.VERSION.SDK_INT) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SweepAgslRenderer.create()
        } else null
    /** v0.2.7 — Canvas 폴백은 항상 만든다(AGSL 여부 무관). */
    private val fallback: SweepCanvasRenderer = SweepCanvasRenderer(context)

    var onFinished: (() -> Unit)? = null

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val usesAgsl: Boolean get() = agsl != null

    /** 스윕 컨트롤러가 창을 내릴 때 옛 화면 비트맵을 회수(recycle)하기 위한 참조. */
    fun oldScreenRef(): Bitmap? = oldScreen

    fun start(oldScreen: Bitmap?, startedAtMs: Long = SystemClock.uptimeMillis()) {
        this.oldScreen = oldScreen
        this.startedAt = startedAtMs
        this.finished = false
        frameToken++
        frameScheduled = false
        invalidate()
        scheduleFrame()
    }

    fun stop() {
        frameToken++
        frameScheduled = false
        startedAt = 0L
        finished = true
        oldScreen = null
    }

    private fun scheduleFrame() {
        if (frameScheduled) return
        frameScheduled = true
        val token = ++frameToken
        Choreographer.getInstance().postFrameCallback { _ ->
            if (token != frameToken) return@postFrameCallback
            frameScheduled = false
            onFrame()
        }
    }

    private fun onFrame() {
        if (startedAt == 0L) return
        val elapsed = SystemClock.uptimeMillis() - startedAt
        invalidate()
        if (AuroraPearlPolicy.sweepActive(elapsed)) {
            scheduleFrame()
        } else if (!finished) {
            finished = true
            onFinished?.invoke()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (startedAt == 0L) return
        val elapsed = SystemClock.uptimeMillis() - startedAt
        if (!AuroraPearlPolicy.sweepActive(elapsed)) return
        val progress = AuroraPearlPolicy.sweepProgress(elapsed)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val a = agsl
        if (a != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            a.draw(canvas, progress, oldScreen, w, h)
        } else {
            fallback.draw(canvas, progress, oldScreen, w, h)
        }
    }
}

/** API 33+ — 스윕 AGSL 렌더러(한 패스 · 옛 화면 자식 셰이더 `uOld`). */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class SweepAgslRenderer private constructor(private val shader: RuntimeShader) {
    private val paint = Paint().apply { this.shader = shader }
    private var cachedBitmap: Bitmap? = null
    private var cachedShader: BitmapShader? = null

    fun draw(canvas: Canvas, progress: Float, oldScreen: Bitmap?, w: Int, h: Int) {
        shader.setFloatUniform("uSize", w.toFloat(), h.toFloat())
        shader.setFloatUniform("uP", progress)
        shader.setFloatUniform("uSx", w / AuroraPearlPolicy.REF_WIDTH_PX)
        val bmp = oldScreen?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (bmp != null) {
            if (cachedBitmap !== bmp) {
                val bs = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val m = Matrix()
                m.setScale(w.toFloat() / bmp.width.toFloat(), h.toFloat() / bmp.height.toFloat())
                bs.setLocalMatrix(m)
                cachedShader = bs
                cachedBitmap = bmp
            }
            val child = cachedShader
            if (child != null) {
                shader.setInputShader(AuroraPearlShaders.SWEEP_OLD_CHILD, child)
                shader.setFloatUniform("uHasOld", 1f)
            } else {
                shader.setFloatUniform("uHasOld", 0f)
            }
        } else {
            shader.setFloatUniform("uHasOld", 0f)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    }

    companion object {
        private const val TAG = "SweepAgslRenderer"

        fun create(): SweepAgslRenderer? = try {
            val shader = RuntimeShader(AuroraPearlShaders.SWEEP)
            val probe = Paint().apply { this.shader = shader }
            if (probe.shader == null) {
                Log.w(TAG, "RuntimeShader 미부착 — 스윕 스프라이트 폴백")
                null
            } else {
                SweepAgslRenderer(shader)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "AGSL 스윕 셰이더 컴파일 실패 — 스윕 스프라이트 폴백", t)
            null
        }
    }
}

/**
 * API < 33(또는 AGSL 실패) — Canvas 폴백.
 * 같은 셰이더에서 구운 밴드 스프라이트 + 경계 곡선 Path 클립 + 옛 화면 비트맵 + 테두리 선 + 글린트 점.
 */
internal class SweepCanvasRenderer(context: Context) {
    private val res = context.resources
    private val band: Bitmap? = runCatching { BitmapFactory.decodeResource(res, R.drawable.pearl_sweep_band) }.getOrNull()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        blendMode = BlendMode.PLUS
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.PLUS }
    private val dst = RectF()
    private val src = Rect()
    private val bandPath = Path()
    private val clipPath = Path()
    private val linePath = Path()

    fun draw(canvas: Canvas, progress: Float, oldScreen: Bitmap?, w: Int, h: Int) {
        val sx = w / AuroraPearlPolicy.REF_WIDTH_PX
        val front = AuroraPearlPolicy.sweepFrontPx(progress) * sx
        val oldOff = AuroraPearlPolicy.sweepOldOffsetPx(progress) * sx
        val back = AuroraPearlPolicy.SWEEP_BAND_BACK_PX * sx
        val fwd = AuroraPearlPolicy.SWEEP_BAND_FRONT_PX * sx

        // ① 옛 화면 (경계 오른쪽 · +58px 패럴랙스)
        if (oldScreen != null && !oldScreen.isRecycled) {
            clipPath.reset()
            clipPath.moveTo(w.toFloat() + 8f, -8f)
            var y = -8f
            while (y <= h + 8f) {
                clipPath.lineTo(boundaryAt(y, h, front, sx), y)
                y += 12f
            }
            clipPath.lineTo(w.toFloat() + 8f, h + 8f)
            clipPath.close()
            val save = canvas.save()
            canvas.clipPath(clipPath)
            canvas.translate(oldOff, 0f)
            dst.set(0f, 0f, w.toFloat(), h.toFloat())
            bmpPaint.alpha = 255
            bmpPaint.blendMode = BlendMode.SRC_OVER
            canvas.drawBitmap(oldScreen, null, dst, bmpPaint)
            canvas.restoreToCount(save)
        }

        // ② 밴드 스프라이트 (경계 곡선 클립)
        val bmp = band
        if (bmp != null) {
            bandPath.reset()
            var y = -8f
            bandPath.moveTo(boundaryAt(y, h, front, sx) - back, y)
            while (y <= h + 8f) {
                bandPath.lineTo(boundaryAt(y, h, front, sx) - back, y)
                y += 12f
            }
            var y2 = h + 8f
            while (y2 >= -8f) {
                bandPath.lineTo(boundaryAt(y2, h, front, sx) + fwd, y2)
                y2 -= 12f
            }
            bandPath.close()
            val save = canvas.save()
            canvas.clipPath(bandPath)
            dst.set(front - back, 0f, front + fwd, h.toFloat())
            src.set(0, 0, bmp.width, bmp.height)
            bmpPaint.alpha = 255
            bmpPaint.blendMode = BlendMode.PLUS
            canvas.drawBitmap(bmp, src, dst, bmpPaint)
            canvas.restoreToCount(save)
        }

        // ③ 유리 테두리 선 (경계 곡선 위 · 고정 오프셋)
        line(canvas, front, h, sx, 0f, 4.6f * sx, 0xFFFFFFFF.toInt(), 1f)
        line(canvas, front, h, sx, 4f * sx, 2f * sx, AuroraPearlPolicy.COLOR_AQUA, 0.9f)
        line(canvas, front, h, sx, -4f * sx, 2f * sx, AuroraPearlPolicy.COLOR_PINK, 0.9f)
        line(canvas, front, h, sx, -9f * sx, 1.6f * sx, AuroraPearlPolicy.COLOR_AQUA, 0.85f)
        line(canvas, front, h, sx, -224f * sx, 2f * sx, 0xFFFFFFFF.toInt(), 0.85f)

        // ④ 진주 글린트 12점
        for (s in 0 until AuroraPearlPolicy.SWEEP_SPARKLE_COUNT) {
            val yyC = AuroraPearlPolicy.sweepSparkleYConcept(s, progress)
            val yDev = yyC * sx
            if (yDev < -40f || yDev > h + 40f) continue
            val bnd = boundaryAt(yDev, h, front, sx)
            val xx = bnd + (-76f - (s % 3) * 50f) * sx
            val sz = (2.4f + (s % 3) * 1.3f) * sx
            val r = sz * 3.8f
            val ga = 0.62f + 0.3f * sin(s * 1.7f + progress * 5f)
            val white = s % 2 == 0
            dot.shader = RadialGradient(
                xx, yDev, max(1f, r),
                intArrayOf(
                    CursorRenderer.withAlpha(if (white) 0xFFFFFFFF.toInt() else AuroraPearlPolicy.COLOR_PEARL, ga),
                    CursorRenderer.withAlpha(if (white) 0xFFFFFFFF.toInt() else AuroraPearlPolicy.COLOR_PEARL, ga * 0.55f),
                    CursorRenderer.withAlpha(AuroraPearlPolicy.COLOR_PEARL, 0f),
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(xx, yDev, r, dot)
        }
        dot.shader = null
    }

    private fun boundaryAt(y: Float, h: Int, front: Float, sx: Float): Float {
        val yn = (y / h.toFloat()).coerceIn(-0.02f, 1.02f)
        return front + AuroraPearlPolicy.sweepBoundaryOffsetPx(yn) * sx
    }

    private fun line(canvas: Canvas, front: Float, h: Int, sx: Float, offsetPx: Float, widthPx: Float, color: Int, alpha: Float) {
        linePath.reset()
        var y = -8f
        var first = true
        while (y <= h + 8f) {
            val x = boundaryAt(y, h, front, sx) + offsetPx
            if (first) {
                linePath.moveTo(x, y); first = false
            } else linePath.lineTo(x, y)
            y += 12f
        }
        stroke.color = CursorRenderer.withAlpha(color, alpha)
        stroke.strokeWidth = max(1f, widthPx)
        canvas.drawPath(linePath, stroke)
    }
}

/**
 * 전면(MATCH_PARENT) 스윕 창 수명 관리 — [com.chunbong.phoneagent.service.AgentController] 가 소유한다.
 * 유휴 시 창 0개 · 720ms 끝나면 onFinished → 스스로 제거.
 */
class ScreenSweepOverlay(private val service: AccessibilityService) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: ScreenSweepView? = null
    private var attached = false

    val isShowing: Boolean get() = attached

    private fun ensureView(): ScreenSweepView = view ?: ScreenSweepView(service).also {
        it.onFinished = { removeWindow("finished") }
        view = it
    }

    private fun addWindow(): Boolean {
        if (attached) return true
        if ((service as? com.chunbong.phoneagent.service.AgentAccessibilityService)?.isUsable() == false) {
            Log.i(TAG, "sweep addWindow skipped — accessibility service unbinding")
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
        return try {
            windowManager.addView(v, lp)
            attached = true
            true
        } catch (t: Throwable) {
            Log.w(TAG, "sweep addView failed — suppressed", t)
            v.stop()
            attached = false
            false
        }
    }

    /**
     * 스윕 시작 — 이미 떠 있으면 새 전환으로 갈아 끼운다.
     * @param oldScreen `open_app` 직전 옛 화면 스크린샷(없으면 null → 밴드 온리 폴백)
     */
    fun show(oldScreen: Bitmap?, startedAtMs: Long = SystemClock.uptimeMillis()): Boolean {
        val v = ensureView()
        if (!addWindow()) {
            oldScreen?.let { if (!it.isRecycled) it.recycle() }
            return false
        }
        val prev = v.oldScreenRef()
        if (prev != null && prev !== oldScreen && !prev.isRecycled) prev.recycle()
        v.start(oldScreen, startedAtMs)
        Log.i(TAG, "sweep show hasOld=${oldScreen != null}")
        return true
    }

    /** 즉시 취소(새 명령 · STOP · 화면 꺼짐 · 잠금 · 세션 종료 · 오류). */
    fun cancel(reason: String) = removeWindow(reason)

    private fun removeWindow(reason: String) {
        val v = view
        if (v != null) {
            val bmp = v.oldScreenRef()
            v.stop()
            if (bmp != null && !bmp.isRecycled) runCatching { bmp.recycle() }
        }
        if (attached && v != null) {
            runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "sweep removeView failed", it) }
        }
        if (attached) Log.i(TAG, "sweep removed reason=$reason")
        attached = false
    }

    fun releaseAll() {
        removeWindow("release")
        view = null
    }

    companion object {
        private const val TAG = "ScreenSweep"
    }
}
