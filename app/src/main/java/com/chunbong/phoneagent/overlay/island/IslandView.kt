package com.chunbong.phoneagent.overlay.island

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.Log
import android.view.Choreographer
import android.view.View
import com.chunbong.phoneagent.core.RectX
import kotlin.math.max

/**
 * 아일랜드 오버레이 View — `TYPE_ACCESSIBILITY_OVERLAY` 유리판(창) 위에 그린다.
 * · 프레임 루프: `Choreographer` 자기 예약 — **정지 시 0프레임**(다시 예약하지 않음)
 * · dt 상한 64ms(Spring 내부) · 그리기 예외 3회까지 재예약
 * · 터치 0(`FLAG_NOT_TOUCHABLE` 는 창 레이아웃 파라미터에서 설정)
 * · 유휴·OFF·화면 꺼짐·잠금에서는 이 View 가 창에 붙어 있지 않다(창 0).
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/IslandView.java @ 4fbf47f (골격 재작성)
 */
class IslandView(context: Context) : View(context) {

    val density: Float = context.resources.displayMetrics.density
    val metrics = IslandMetrics(density)
    val paints = IslandPaints(density)
    val avatars = AvatarBitmaps(context)
    val shapes = IslandShapes(metrics)
    val scene = IslandScene()
    val director: IslandDirector
    private val pillPainter: IslandPillPainter
    private val stackPainter: IslandStackPainter
    private val neckPath = Path()

    private var scheduled = false
    private var lastFrameNanos = 0L
    private var failedFrames = 0
    private var reducedMotion = false

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        scheduled = false
        val now = frameTimeNanos / 1_000_000L
        val dt = if (lastFrameNanos == 0L) DEFAULT_FRAME_DT else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000.0).toFloat()
        lastFrameNanos = frameTimeNanos
        val active = try {
            director.step(now, dt)
        } catch (t: Throwable) {
            failedFrames++
            Log.w(TAG, "frame failed (${failedFrames})", t)
            if (failedFrames <= MAX_FAILED_FRAMES) scheduleFrame()
            false
        }
        invalidate()
        if (active) scheduleFrame() else lastFrameNanos = 0L
    }

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        pillPainter = IslandPillPainter(metrics, paints, avatars)
        stackPainter = IslandStackPainter(metrics, paints, avatars)
        director = IslandDirector(
            scene = scene,
            metrics = metrics,
            density = density,
            measureTextWidth = { text -> paints.trail.measureText(text) },
            cardHeightPx = { rows -> IslandStackPainter.cardBodyHeightPx(rows, density) },
        )
    }

    /** 모션 최소화(디자인 탭) — 컨트롤러가 pace 를 낮춰 전환을 짧게 만든다. */
    fun applyReducedMotion(enabled: Boolean) {
        reducedMotion = enabled
        if (reducedMotion) Spring.setPace(Spring.MIN_PACE)
    }

    private fun BridgePath.androidPath(): Path = (this as AndroidBridgePath).path

    fun scheduleFrame() {
        if (scheduled) return
        scheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    /** 창이 제거될 때 프레임·비트맵 참조를 놓는다(OFF·화면 꺼짐·잠금 → 창 0·프레임 0). */
    fun release() {
        scheduled = false
        lastFrameNanos = 0L
        failedFrames = 0
        avatars.clear()
        invalidate()
    }

    /** 지금 아일랜드가 차지하는 영역(STOP 무충돌 판정용). HIDDEN 이면 null. */
    fun footprint(): IslandFootprint? {
        if (director.stage == IslandDirector.Stage.HIDDEN) return null
        val pill = shapes.pill(scene.springs)
        val split = scene.split
        val bubble = if (split > 0.05f) shapes.bubble(pill, split) else null
        val card = scene.cards.firstOrNull()?.let { shapes.card(it, scene.springs) }
        return IslandFootprint(pill = pill, bubble = bubble, card = card, bufferPx = density * IslandFootprintBuffer.DP)
    }

    /** 카드를 펼치기 전 예상 영역(§13-5 규칙 2 판정용). */
    fun predictedCardRect(rows: Int): RectX {
        val h = IslandStackPainter.cardBodyHeightPx(rows, density)
        val w = metrics.cardWidth()
        val top = metrics.stackTop()
        val left = metrics.centredLeft(w)
        return RectX(left, top, left + w, top + h)
    }

    override fun onDraw(canvas: Canvas) {
        if (director.stage == IslandDirector.Stage.HIDDEN) return
        val now = android.os.SystemClock.uptimeMillis()
        val alpha = scene.visibleAlpha
        if (alpha <= IslandPillPainter.MIN_VISIBLE_ALPHA) return

        val pill = shapes.pill(scene.springs)
        val card = scene.cards.firstOrNull()
        val cardRect = card?.let { shapes.card(it, scene.springs) }
        val opening = card?.let { shapes.expansion(it) } ?: 0f

        // 1) 카드 표면
        if (card != null && cardRect != null) {
            stackPainter.drawCard(canvas, card, cardRect, opening, alpha)
        }

        // 2) 알약 ↔ 카드 액체 다리
        if (card != null && cardRect != null && pill.width > 1f) {
            val bridge = card.bridge ?: LiquidBridge(
                AndroidBridgePath(), AndroidBridgePath(), AndroidBridgePath(),
            ).also { card.bridge = it }
            val geo = IslandCardBridge.geometry(pill, cardRect, density, card.cornerRadius)
            val event = IslandCardBridge.update(bridge, geo, now)
            if (event == LiquidBridge.BROKE) {
                scene.springs.height.impulse(density * IslandCardBridge.BREAK_KICK_DP)
                scheduleFrame()
            } else if (event == LiquidBridge.MERGED) {
                scene.springs.height.impulse(density * IslandCardBridge.MERGE_KICK_DP)
                scheduleFrame()
            }
            drawCardBridge(canvas, bridge, cardRect, stackPainter.fillColor(opening), alpha)
        }

        // 3) 알약
        pillPainter.drawPill(canvas, pill, alpha, scene.pillBlob, scene.outlineAlpha)

        // 4) 결과 버블 + 메타볼 목
        val split = scene.split
        if (split > 0.01f) {
            val bubble = shapes.bubble(pill, split)
            pillPainter.drawNeck(canvas, pill, bubble, split, alpha, neckPath)
            pillPainter.drawBubble(
                canvas = canvas,
                bubble = bubble,
                glyph = scene.bubbleGlyph,
                alpha = alpha,
                contentAlpha = IslandBubbleContent.contentAlpha(split) * alpha,
                ringColor = scene.bubbleRingColor,
            )
        }

        // 5) 알약 내용(나가는 레이어 + 들어오는 레이어)
        val pillContentMul = alpha * (1f - Easing.clamp01(opening * 2f))
        if (pillContentMul > IslandPillPainter.MIN_VISIBLE_ALPHA) {
            scene.mainOut?.let { layer ->
                pillPainter.drawPillContent(canvas, pill, layer, layer.text, scene.content.avatar, now, scene.avatarRing, pillContentMul)
            }
            scene.mainIn?.let { layer ->
                pillPainter.drawPillContent(canvas, pill, layer, layer.text, scene.content.avatar, now, scene.avatarRing, pillContentMul)
            }
        }

        // 6) 카드 내용
        if (card != null && cardRect != null && card.contentStart != Long.MAX_VALUE && now >= card.contentStart) {
            val contentAlpha = card.contentAlpha(opening) * alpha
            stackPainter.drawCardContent(
                canvas = canvas,
                card = card,
                rect = cardRect,
                now = now,
                elapsedMs = max(0L, now - card.startAt),
                contentAlpha = contentAlpha,
                avatarRing = scene.avatarRing,
            )
        }
    }

    private fun drawCardBridge(canvas: Canvas, bridge: LiquidBridge, cardRect: RectX, cardColor: Int, alpha: Float) {
        if (bridge.hasBridge) {
            val top = max(0f, cardRect.top - density * 40f)
            paints.shape.shader = LinearGradient(
                0f, top, 0f, cardRect.top,
                IslandColors.withAlpha(IslandColors.BLACK, alpha),
                IslandColors.withAlpha(cardColor, alpha),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(bridge.bridge.androidPath(), paints.shape)
            paints.shape.shader = null
        }
        if (bridge.hasTopStub) {
            paints.shape.color = IslandColors.withAlpha(IslandColors.BLACK, alpha)
            canvas.drawPath(bridge.topStub.androidPath(), paints.shape)
        }
        if (bridge.hasBottomStub) {
            paints.shape.color = IslandColors.withAlpha(cardColor, alpha)
            canvas.drawPath(bridge.bottomStub.androidPath(), paints.shape)
        }
    }

    companion object {
        private const val TAG = "IslandView"
        const val DEFAULT_FRAME_DT = 0.008333f
        const val MAX_FAILED_FRAMES = 3
    }
}

/** 아일랜드 점유 영역 버퍼(dp) — §13-5 의 8dp. */
object IslandFootprintBuffer { const val DP = 8f }
