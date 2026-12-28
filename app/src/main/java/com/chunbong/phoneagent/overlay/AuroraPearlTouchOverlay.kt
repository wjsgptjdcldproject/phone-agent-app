package com.chunbong.phoneagent.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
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
import com.chunbong.phoneagent.core.TouchTracePolicy
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * v0.2.3 — 「C · 펄 글래스 오로라」 **터치 코어 bounding 창(232dp)**.
 *
 *  · 터치점을 중심으로 **232dp 정사각** `TYPE_ACCESSIBILITY_OVERLAY` 창만 띄워 그 안에서만 그린다(GPU 비용 최소).
 *    화면 전체 창([GlassOverlayView])은 빛 테두리·이동 커서·배너만 맡고, 터치 점·리플은 이 창이 전담한다
 *    (v0.2.1 의 글래스 점·글로우 링 그리기는 [GlassOverlayView.pearlActive] 로 끈다 — 2중 그리기 금지).
 *  · **API 33+**: AGSL `RuntimeShader` 1 프로그램 · 3패스(`AuroraPearlShaders.TOUCH`).
 *    `uPass 0` 진주빛 블룸+플래시(PLUS) → `uPass 1` 진주 광원 렌즈 오브(SRC_OVER) → `uPass 2` 1.5px 콘익 오로라 림+글린트+2겹 리플(PLUS).
 *  · **API < 33(또는 셰이더 컴파일 실패)**: 같은 셰이더에서 구운 **스프라이트 폴백**(`pearl_bloom·orb·rim·ripple.png`) + Canvas 원호.
 *  · **타임라인 불변** — 유니폼은 전부 [TouchTracePolicy] 결과([AuroraPearlPolicy.frame])다.
 *    첫 프레임 커밋 시각(=글래스 유리판 커밋 시각)을 그대로 넘겨받아 유리판과 같은 시계로 움직인다.
 */
class AuroraPearlTouchView(context: Context) : View(context) {

    private val density: Float = context.resources.displayMetrics.density
    private val k: Float = AuroraPearlPolicy.pxScale(density)
    private var centerX = 0f
    private var centerY = 0f
    private var plan: TouchTracePolicy.Plan = TouchTracePolicy.plan(80L, AuroraPearlPolicy.RIPPLE_SPEED_MS.toLong())
    private var ringCount: Int = AuroraPearlPolicy.RIPPLE_RINGS
    /** 첫 프레임 기준 시각(단조 uptime ms — 유리판 커밋 시각과 같다). 0 = 아직 시작 전. */
    private var startedAt = 0L
    private var finished = false
    private var frameToken = 0
    private var frameScheduled = false

    /**
     * v0.2.7 — AGSL 사용 스위치(**기본 false**).
     *  실기기(SM_S928N · Android 17 · AdrenoVK)은 RuntimeShader 생성은 통과하지만 GPU 파이프라인 생성이 실패해
     *  (`AdrenoVK-0: Shader compilation failed for shaderType: 0` · `Pipeline create failed`) 셰이더 창이 **투명**해진다.
     *  → v0.2.7 부터 스프라이트(Canvas) 렌더러를 기본으로 쓴다(어느 GPU 에서도 보인다).
     */
    private val agslEnabled: Boolean = false

    /** API 33+ AGSL 렌더러 — agslEnabled 이고 컴파일 실패·미지원이면 null → 스프라이트 폴백. */
    private val agsl: PearlAgslRenderer? =
        if (ShaderRenderPolicy.useAgsl(agslEnabled, Build.VERSION.SDK_INT) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PearlAgslRenderer.create()
        } else null

    /** v0.2.7 — 스프라이트(Canvas) 렌더러는 항상 만든다(AGSL 여부와 무관 — 셰이더 실패 시에도 그릴 수 있게). */
    private val sprites: PearlSpriteRenderer = PearlSpriteRenderer(context)

    var onFinished: (() -> Unit)? = null

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        Log.i(TAG, "renderer=${ShaderRenderPolicy.rendererName(agslEnabled, Build.VERSION.SDK_INT)} (agSL=${agsl != null})")
    }

    fun start(
        centerX: Float,
        centerY: Float,
        leadMs: Long,
        startedAtMs: Long,
        rippleStyle: String,
        rippleRings: Int,
    ) {
        this.centerX = centerX
        this.centerY = centerY
        this.plan = TouchTracePolicy.plan(leadMs, AuroraPearlPolicy.RIPPLE_SPEED_MS.toLong())
        this.ringCount = AuroraPearlPolicy.ringCountFor(rippleStyle, rippleRings)
        this.startedAt = if (startedAtMs > 0L) startedAtMs else SystemClock.uptimeMillis()
        this.finished = false
        frameToken++            // 이전 표시의 예약 콜백 무효화
        frameScheduled = false
        invalidate()
        scheduleFrame()
    }

    /** 정지 — 예약된 프레임 콜백을 무효화한다(유리판 v0.2.1 F1 과 같은 토큰 규칙). */
    fun stop() {
        frameToken++
        frameScheduled = false
        startedAt = 0L
        finished = true
        onFinished = null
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
        if (TouchTracePolicy.isActive(elapsed, plan)) {
            scheduleFrame()
        } else if (!finished) {
            finished = true
            onFinished?.invoke()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (startedAt == 0L) return
        val elapsed = SystemClock.uptimeMillis() - startedAt
        val f = AuroraPearlPolicy.frame(elapsed, plan, ringCount, density)
        if (!f.visible) return
        val windowHalf = width / 2f
        val a = agsl
        if (a != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            a.draw(canvas, f, centerX, centerY, k, windowHalf, width, height)
        } else {
            sprites.draw(canvas, f, centerX, centerY, k, width, height)
        }
    }

    /** 지금 이 뷰가 AGSL 로 그리는가(진단용 — v0.2.7 기본은 false = 스프라이트). */
    val usesAgsl: Boolean get() = agsl != null

    /** v0.2.3 — 이 뷰가 지금 화면에 붙일 수 있는 상태인가(진단·테스트용). */
    companion object {
        private const val TAG = "AuroraPearlView"

        /** API 33+ 이면 AGSL, 아니면 스프라이트 폴백 — 어느 쪽이든 펄 코어는 그려진다. */
        fun supports(): Boolean = true
    }
}

/**
 * API 33+ — AGSL `RuntimeShader` 렌더러(터치 코어 1 프로그램 · 3패스).
 *  · Paint 3개(가산 PLUS · 오브 SRC_OVER · 가산 PLUS)가 같은 RuntimeShader 를 공유하고 `uPass` 만 바꿔 그린다.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class PearlAgslRenderer private constructor(private val shader: RuntimeShader) {

    private val additive = Paint().apply { blendMode = BlendMode.PLUS }
    private val over = Paint().apply { blendMode = BlendMode.SRC_OVER }
    private val rect = Rect()

    init {
        // 같은 RuntimeShader 를 세 페인트가 공유한다 — uPass 유니폼만 바꿔 3패스.
        additive.shader = shader
        over.shader = shader
    }

    fun draw(
        canvas: Canvas,
        f: AuroraPearlPolicy.Frame,
        cx: Float,
        cy: Float,
        k: Float,
        windowHalf: Float,
        width: Int,
        height: Int,
    ) {
        shader.setFloatUniform("uCenter", cx, cy)
        shader.setFloatUniform("uK", k)
        shader.setFloatUniform("uScale", f.scale)
        shader.setFloatUniform("uAlpha", f.alpha)
        shader.setFloatUniform("uFlash", f.flash)
        shader.setFloatUniform("uRot", f.rot)
        shader.setFloatUniform("uWindowHalf", windowHalf)
        shader.setFloatUniform("uRing1T", f.ring1T)
        shader.setFloatUniform("uRing1R", f.ring1R)
        shader.setFloatUniform("uRing1A", f.ring1A)
        shader.setFloatUniform("uRing2T", f.ring2T)
        shader.setFloatUniform("uRing2R", f.ring2R)
        shader.setFloatUniform("uRing2A", f.ring2A)
        rect.set(0, 0, width, height)
        // ① 진주빛 블룸 + 탭 순간 플래시(가산)
        shader.setFloatUniform("uPass", 0f)
        canvas.drawRect(rect, additive)
        // ② 진주 광원 렌즈 오브(source-over)
        shader.setFloatUniform("uPass", 1f)
        canvas.drawRect(rect, over)
        // ③ 1.5px 콘익 오로라 림 + 글린트 + 2겹 리플(가산)
        shader.setFloatUniform("uPass", 2f)
        canvas.drawRect(rect, additive)
    }

    companion object {
        private const val TAG = "PearlAgslRenderer"

        /** RuntimeShader 컴파일 — AGSL 문법 오류·미지원이면 null(스프라이트 폴백). */
        fun create(): PearlAgslRenderer? = try {
            val shader = RuntimeShader(AuroraPearlShaders.TOUCH)
            val probe = Paint().apply { this.shader = shader }
            if (probe.shader == null) {
                Log.w(TAG, "RuntimeShader 미부착 — 스프라이트 폴백")
                null
            } else {
                PearlAgslRenderer(shader)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "AGSL 터치 셰이더 컴파일 실패 — 스프라이트 폴백", t)
            null
        }
    }
}

/**
 * API < 33(또는 AGSL 실패) — **스프라이트 폴백**.
 * 같은 AGSL 셰이더에서 구운 PNG(`drawable-nodpi/pearl_bloom·orb·rim·ripple.png`)에
 * Canvas 원호·글린트·플래시만 더한다 — 룩 차이 최소.
 */
internal class PearlSpriteRenderer(context: Context) {
    private val res = context.resources
    private val bloom: Bitmap? = decode(R.drawable.pearl_bloom)
    private val orb: Bitmap? = decode(R.drawable.pearl_orb)
    private val rim: Bitmap? = decode(R.drawable.pearl_rim)
    private val ripple: Bitmap? = decode(R.drawable.pearl_ripple)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val matrix = Matrix()
    private val oval = RectF()

    private fun decode(id: Int): Bitmap? = runCatching { BitmapFactory.decodeResource(res, id) }.getOrNull()

    fun draw(canvas: Canvas, f: AuroraPearlPolicy.Frame, cx: Float, cy: Float, k: Float, width: Int, height: Int) {
        val s = f.scale
        val a = f.alpha
        val R = AuroraPearlPolicy.CORE_RADIUS_PX * k * s
        // ① 블룸(반경 400 시안px) — pivot rot
        sprite(canvas, bloom, cx, cy, 400f * k * s, f.rot, a, plus = true)
        // ② 플래시(가산)
        if (f.flash > 0.01f) drawFlash(canvas, cx, cy, k, s, f.flash, a)
        // ③ 진주 광원 오브(반경 100 시안px)
        sprite(canvas, orb, cx, cy, 100f * k * s, f.rot, a, plus = false)
        // ④ 콘익 림(반경 128 시안px) + 흰 호(고정 각 −2.55..−1.25 rad)
        sprite(canvas, rim, cx, cy, 128f * k * s, f.rot, a, plus = true)
        val rRim = R * 0.985f
        oval.set(cx - rRim, cy - rRim, cx + rRim, cy + rRim)
        stroke.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), a * 0.90f)
        stroke.strokeWidth = max(1f, 3.2f * s * k)
        stroke.blendMode = BlendMode.PLUS
        canvas.drawArc(oval, Math.toDegrees(-2.55).toFloat(), Math.toDegrees(1.30).toFloat(), false, stroke)
        // ⑤ 글린트
        if (f.flash > 0.01f) drawGlint(canvas, cx + (-0.12f) * R, cy + (-0.14f) * R, 100f * s * k, 3.4f * s * k, f.flash * 0.72f * a)
        // ⑥ 리플 2겹
        if (f.ring1T >= 0f) drawRipple(canvas, cx, cy, f.ring1T, f.ring1R, f.ring1A, 0f, f.rot * 0.5f, k)
        if (f.ring2T >= 0f) drawRipple(canvas, cx, cy, f.ring2T, f.ring2R, f.ring2A, 1f, 1f * 0.25f + f.rot * 0.5f, k)
    }

    private fun sprite(canvas: Canvas, bmp: Bitmap?, cx: Float, cy: Float, halfPx: Float, rotRad: Float, alpha: Float, plus: Boolean) {
        if (bmp == null || alpha <= 0.003f || halfPx <= 0f) return
        matrix.reset()
        matrix.postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        matrix.postScale(halfPx * 2f / bmp.width, halfPx * 2f / bmp.height)
        matrix.postRotate(Math.toDegrees(rotRad.toDouble()).toFloat())
        matrix.postTranslate(cx, cy)
        bmpPaint.alpha = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        bmpPaint.blendMode = if (plus) BlendMode.PLUS else BlendMode.SRC_OVER
        canvas.drawBitmap(bmp, matrix, bmpPaint)
    }

    private fun drawFlash(canvas: Canvas, cx: Float, cy: Float, k: Float, s: Float, flash: Float, a: Float) {
        val fr = 220f * k * s
        fill.blendMode = BlendMode.PLUS
        fill.shader = RadialGradient(
            cx, cy, max(1f, fr),
            intArrayOf(
                CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), a * flash * 0.27f),
                CursorRenderer.withAlpha(AuroraPearlPolicy.COLOR_PEARL, a * flash * 0.17f),
                CursorRenderer.withAlpha(AuroraPearlPolicy.COLOR_PINK, a * flash * 0.12f),
                CursorRenderer.withAlpha(AuroraPearlPolicy.COLOR_PINK, 0f),
            ),
            floatArrayOf(0f, 0.30f, 0.60f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, fr, fill)
        fill.shader = null
        val fp = 1f - flash
        val ringR = (48f * s + 104f * fp) * k
        val w = 5f * (1f - 0.5f * fp) * k
        stroke.blendMode = BlendMode.PLUS
        stroke.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), a * flash * 0.62f * 0.45f)
        stroke.strokeWidth = w * 2.4f
        canvas.drawCircle(cx, cy, ringR, stroke)
        stroke.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), a * flash * 0.62f)
        stroke.strokeWidth = w
        canvas.drawCircle(cx, cy, ringR, stroke)
    }

    private fun drawGlint(canvas: Canvas, x: Float, y: Float, len: Float, thick: Float, alpha: Float) {
        if (alpha <= 0.003f) return
        val rot = 0.3f
        val c = cos(rot)
        val sn = sin(rot)
        fun px(px: Float, py: Float): Float = x + px * c - py * sn
        fun py(px: Float, py: Float): Float = y + px * sn + py * c
        val path = android.graphics.Path()
        val t2 = thick * 2f
        path.moveTo(px(-t2, 0f), py(-t2, 0f)); path.lineTo(px(0f, -len), py(0f, -len))
        path.lineTo(px(t2, 0f), py(t2, 0f)); path.lineTo(px(0f, len), py(0f, len)); path.close()
        path.moveTo(px(-len, 0f), py(-len, 0f)); path.lineTo(px(0f, -t2), py(0f, -t2))
        path.lineTo(px(len, 0f), py(len, 0f)); path.lineTo(px(0f, t2), py(0f, t2)); path.close()
        fill.blendMode = BlendMode.PLUS
        fill.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), alpha)
        canvas.drawPath(path, fill)
    }

    private fun drawRipple(canvas: Canvas, cx: Float, cy: Float, t: Float, r: Float, ra: Float, idx: Float, st: Float, k: Float) {
        if (ra <= 0.003f) return
        val lw = max(2f, (3.4f - idx * 0.5f) * (1f - 0.32f * t)) * k
        // 콘익 링 + 핑크·라벤더 헤일로 스프라이트(링 반지름 100 시안px → 1.3·r 반지름)
        sprite(canvas, ripple, cx, cy, 1.3f * r, st, ra, plus = true)
        // 고정 각 흰 호 2줄
        val rr = max(1f, r - lw * 3.8f)
        oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
        stroke.blendMode = BlendMode.PLUS
        stroke.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), (ra * 0.78f).coerceIn(0f, 1f))
        stroke.strokeWidth = max(1f, lw * 0.9f)
        canvas.drawArc(oval, Math.toDegrees(-Math.PI * 0.88).toFloat(), Math.toDegrees(Math.PI * 0.42).toFloat(), false, stroke)
        stroke.color = CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), (ra * 0.35f).coerceIn(0f, 1f))
        stroke.strokeWidth = max(1f, lw * 0.7f)
        canvas.drawArc(oval, Math.toDegrees(Math.PI * 0.12).toFloat(), Math.toDegrees(Math.PI * 0.24).toFloat(), false, stroke)
        // 글린트 점 (각도 −1.15 rad)
        val dx = cx + cos(-1.15).toFloat() * r
        val dy = cy + sin(-1.15).toFloat() * r
        val gr = max(1f, lw * 7f)
        fill.blendMode = BlendMode.PLUS
        fill.shader = RadialGradient(
            dx, dy, gr,
            intArrayOf(
                CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), (ra * 0.85f).coerceIn(0f, 1f)),
                CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), (ra * 0.85f * 0.55f).coerceIn(0f, 1f)),
                CursorRenderer.withAlpha(0xFFFFFFFF.toInt(), 0f),
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(dx, dy, gr, fill)
        fill.shader = null
    }
}

/**
 * 232dp bounding 창 수명 관리 — [GlassOverlayController] 가 소유한다.
 *  · `show(...)` — 터치점 중심 232dp 창을 붙이고(또는 위치만 옮겨 다시 시작) 같은 시계(커밋 시각)로 애니메이션.
 *  · `hide()` — 창 즉시 제거(STOP·취소·화면 꺼짐·오류·유리판 자동 제거와 같은 시점).
 */
class AuroraPearlTouchOverlay(private val service: AccessibilityService) {
    private val windowManager: WindowManager = service.getSystemService(WindowManager::class.java)
    private var view: AuroraPearlTouchView? = null
    private var attached = false
    private var winX = 0
    private var winY = 0
    private var winSize = 0

    val isShowing: Boolean get() = attached

    private fun ensureView(): AuroraPearlTouchView = view ?: AuroraPearlTouchView(service).also { view = it }

    /**
     * @return 창이 붙었는지 — false 면 [GlassOverlayView] 가 v0.2.1 글래스 포인터를 그대로 그린다(폴백).
     */
    fun show(
        tapX: Int,
        tapY: Int,
        leadMs: Long,
        startedAtMs: Long,
        theme: ThemeModel,
    ): Boolean {
        if ((service as? com.chunbong.phoneagent.service.AgentAccessibilityService)?.isUsable() == false) {
            Log.i(TAG, "pearl core skipped — accessibility service unbinding")
            return false
        }
        val dm = service.resources.displayMetrics
        val density = dm.density
        val size = AuroraPearlPolicy.windowSizePx(density)
        val bounds = runCatching { windowManager.currentWindowMetrics.bounds }.getOrNull()
        val screenW = bounds?.width() ?: dm.widthPixels
        val screenH = bounds?.height() ?: dm.heightPixels
        val origin = AuroraPearlPolicy.windowOrigin(tapX, tapY, screenW, screenH, size)
        val v = ensureView()
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = origin[0]
        lp.y = origin[1]
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        if (!attached) {
            try {
                windowManager.addView(v, lp)
            } catch (t: Throwable) {
                Log.w(TAG, "pearl core addView failed — glass pointer fallback", t)
                v.stop()
                attached = false
                return false
            }
            attached = true
        } else {
            runCatching { windowManager.updateViewLayout(v, lp) }.onFailure { Log.w(TAG, "pearl core updateViewLayout failed", it) }
        }
        winX = origin[0]
        winY = origin[1]
        winSize = size
        v.start(
            centerX = (tapX - winX).toFloat(),
            centerY = (tapY - winY).toFloat(),
            leadMs = leadMs,
            startedAtMs = startedAtMs,
            rippleStyle = theme.rippleStyle,
            rippleRings = theme.rippleRings,
        )
        return true
    }

    /** 창 즉시 제거(애니메이션 토큰 무효화 포함). */
    fun hide() {
        val v = view
        v?.stop()
        if (attached && v != null) {
            runCatching { windowManager.removeViewImmediate(v) }.onFailure { Log.w(TAG, "pearl core removeView failed", it) }
        }
        attached = false
    }

    fun release() {
        hide()
        view = null
    }

    companion object {
        private const val TAG = "AuroraPearlCore"
    }
}
