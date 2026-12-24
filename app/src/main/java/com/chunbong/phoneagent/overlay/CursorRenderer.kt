package com.chunbong.phoneagent.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.chunbong.phoneagent.overlay.island.AgentMember

/**
 * 커서·리플·빛 테두리 그리기 — 공식 AI 아바타 커서(`*_still.png`) 7종 + 점·링·십자.
 * 리플은 1회 재생 후 정지(무한 반복 금지), 링 1~3개, 속도 ≤ 0.6초.
 */
class CursorRenderer(private val context: Context) {
    private val density: Float = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cache = HashMap<String, Bitmap?>()

    fun clear() = cache.clear()

    private fun avatarBitmap(style: String): Bitmap? {
        if (!style.startsWith("avatar:")) return null
        if (cache.containsKey(style)) return cache[style]
        val member = runCatching { AgentMember.valueOf(style.removePrefix("avatar:")) }.getOrNull()
        // R.drawable 직접 참조 — 릴리스 리소스 축소에서도 공식 아바타 7종이 남는다.
        val bmp = member?.let { runCatching { BitmapFactory.decodeResource(context.resources, it.avatarResId) }.getOrNull() }
        cache[style] = bmp
        return bmp
    }

    /** 공식 아바타 멤버 컬러 링(8명 체제 · 클로드 1호·2호는 같은 테라코타). */
    private fun memberRing(style: String): Int {
        val member = runCatching { AgentMember.valueOf(style.removePrefix("avatar:")) }.getOrNull() ?: return AgentMember.DEFAULT.ringColor.toInt()
        return member.ringColor.toInt()
    }

    fun drawCursor(canvas: Canvas, style: String, sizePx: Float, cx: Float, cy: Float, alpha: Float) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.003f) return
        val bmp = avatarBitmap(style)
        if (bmp != null) {
            val r = sizePx / 2f
            val save = canvas.save()
            canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
            avatarPaint.alpha = (a * 255f).toInt()
            canvas.drawBitmap(bmp, null, RectF(cx - r, cy - r, cx + r, cy + r), avatarPaint)
            canvas.restoreToCount(save)
            // 멤버 컬러 링 + Aurora 발광 헤일로
            val ringColor = memberRing(style)
            fill.color = withAlpha(ringColor, a * 0.22f)
            canvas.drawCircle(cx, cy, r + 2.5f * density, fill)
            stroke.color = withAlpha(ringColor, a)
            stroke.strokeWidth = 2f * density
            canvas.drawCircle(cx, cy, r - density, stroke)
            return
        }
        when (style) {
            "ring" -> {
                stroke.color = withAlpha(0xFFFFFFFF.toInt(), a)
                stroke.strokeWidth = 3f * density
                canvas.drawCircle(cx, cy, sizePx / 2f, stroke)
            }

            "cross" -> {
                stroke.color = withAlpha(0xFFFFFFFF.toInt(), a)
                stroke.strokeWidth = 2.5f * density
                val r = sizePx / 2.5f
                canvas.drawLine(cx - r, cy, cx + r, cy, stroke)
                canvas.drawLine(cx, cy - r, cx, cy + r, stroke)
            }

            else -> {
                fill.color = withAlpha(0xFFFFFFFF.toInt(), a)
                canvas.drawCircle(cx, cy, sizePx / 3f, fill)
            }
        }
    }

    /**
     * 리플 — progress 0..1. pulse: 링 1~3개가 퍼짐 · ripple: 가는 링 여러 개 · comet: 꼬리 있는 링 · none: 안 그림.
     * 반짝임은 1회(p가 1이 되면 그리지 않는다).
     */
    fun drawRipple(
        canvas: Canvas,
        style: String,
        rings: Int,
        progress: Float,
        cx: Float,
        cy: Float,
        startRadiusPx: Float,
        maxRadiusPx: Float,
        color: Int,
        thicknessPx: Float,
        alpha: Float,
    ) {
        if (style == "none" || progress >= 1f || progress < 0f) return
        val count = rings.coerceIn(1, 3)
        for (i in 0 until count) {
            val offset = i * 0.18f
            val local = ((progress - offset) / (1f - offset)).coerceIn(0f, 1f)
            if (progress < offset) continue
            val eased = 1f - (1f - local) * (1f - local)
            val r = startRadiusPx + (maxRadiusPx - startRadiusPx) * eased
            val fade = (1f - local) * alpha.coerceIn(0f, 1f)
            stroke.color = withAlpha(color, fade * 0.85f)
            stroke.strokeWidth = thicknessPx
            when (style) {
                "comet" -> {
                    stroke.color = withAlpha(color, fade * 0.9f)
                    canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 300f - local * 220f, false, stroke)
                }

                else -> canvas.drawCircle(cx, cy, r, stroke)
            }
        }
    }

    /** 빛 테두리 — 대상 노드 사각형 둘레, 두께 2~8dp, 맥동 1회. */
    fun drawLightBorder(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        color: Int,
        thicknessPx: Float,
        alpha: Float,
    ) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.003f) return
        stroke.color = withAlpha(color, a)
        stroke.strokeWidth = thicknessPx
        val inset = thicknessPx / 2f
        canvas.drawRoundRect(RectF(left + inset, top + inset, right - inset, bottom - inset), 12f * density, 12f * density, stroke)
    }

    companion object {
        fun withAlpha(color: Int, alpha: Float): Int {
            val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (a shl 24) or (color and 0x00FFFFFF)
        }
    }
}
