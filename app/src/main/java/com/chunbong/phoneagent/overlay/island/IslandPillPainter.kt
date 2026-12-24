package com.chunbong.phoneagent.overlay.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.chunbong.phoneagent.core.RectX
import kotlin.math.hypot
import kotlin.math.min

/** 글자 무게별 서체(시스템 산스 계열) — 700 볼드 · 500/600 미디엄 · 400 레귤러. */
internal fun phoneAgentTypeface(weight: Int): Typeface = when {
    weight >= 700 -> Typeface.create("sans-serif", Typeface.BOLD)
    weight >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
    else -> Typeface.create("sans-serif", Typeface.NORMAL)
}

/** Android `Path` 를 [BridgePath] 로 감싼다(그리기 전용). */
class AndroidBridgePath(val path: Path = Path()) : BridgePath {
    override fun rewind() = path.rewind()
    override fun moveTo(x: Float, y: Float) = path.moveTo(x, y)
    override fun lineTo(x: Float, y: Float) = path.lineTo(x, y)
    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
        path.cubicTo(x1, y1, x2, y2, x3, y3)

    override fun close() = path.close()
}

/**
 * 글자·도형 페인트 규격 — `DYNAMIC_ISLAND_DEEP_DIVE.md §4-4`(원본 `Paints.java`).
 * trail 14.5sp(동적 숫자 `tnum`, semibold 600) · small 12.0sp medium · title 18.0sp bold · body 14.5sp regular 0xD9FFFFFF.
 */
class IslandPaints(private val density: Float) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    val shape = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val avatar = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    val trail = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(14.5f)
        typeface = phoneAgentTypeface(600)
        fontFeatureSettings = "tnum"
        letterSpacing = -0.01f
    }

    val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12.0f)
        typeface = phoneAgentTypeface(500)
        fontFeatureSettings = "tnum"
    }

    val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(18.0f)
        typeface = phoneAgentTypeface(700)
    }

    val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(14.5f)
        typeface = phoneAgentTypeface(400)
    }

    val glyph = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = phoneAgentTypeface(700)
    }

    fun dp(v: Float): Float = v * density
    fun sp(v: Float): Float = v * density

    fun textWidth(paint: Paint, text: String): Float = paint.measureText(text)

    /** 페인트 알파를 곱해 색을 칠한다. */
    fun colorWithAlpha(color: Int, alpha: Float): Int = IslandColors.withAlpha(color, alpha)
}

/** 공식 AI 아바타 7종(`res/drawable/avatar_*_still.png`) 비트맵 캐시. 동작 중에만 쓰고 정지 시 참조를 놓는다. */
class AvatarBitmaps(private val context: Context) {
    private val cache = HashMap<AgentMember, Bitmap?>()

    fun get(member: AgentMember): Bitmap? {
        if (cache.containsKey(member)) return cache[member]
        // R.drawable 직접 참조 — getIdentifier(문자열)는 리소스 축소(shrinkResources)에서 제거될 수 있다.
        val bmp = runCatching {
            android.graphics.BitmapFactory.decodeResource(context.resources, member.avatarResId)
        }.getOrNull()
        cache[member] = bmp
        return bmp
    }

    fun clear() = cache.clear()
}

/**
 * 알약·버블·메타볼 목·아바타 링 그리기.
 * AGSL 프로스트 유리·글로우·미디어 파형은 채택하지 않는다(v1.2).
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/PillPainter.java @ 4fbf47f (적응 이식)
 */
class IslandPillPainter(
    private val m: IslandMetrics,
    private val paints: IslandPaints,
    private val avatars: AvatarBitmaps,
) {
    private val rectF = RectF()
    private val compact = IslandCompactContent(m)

    private fun toRectF(r: RectX): RectF {
        rectF.set(r.left, r.top, r.right, r.bottom)
        return rectF
    }

    /** 알약 몸체(검정) + 외곽선 `0x47FFFFFF`(바깥쪽 인셋 없이 그린 뒤 안쪽을 clipOut — 회색 알약 방지). */
    fun drawPill(canvas: Canvas, pill: RectX, alpha: Float, blobAlpha: Float, outlineAlpha: Float) {
        if (alpha <= MIN_VISIBLE_ALPHA || pill.width <= MIN_VISIBLE_SIZE || pill.height <= MIN_VISIBLE_SIZE) return
        val radius = pill.height / 2f
        val a = Easing.clamp01(alpha)
        // 발광 링(Aurora Glass) — 몸체 바깥으로 퍼플 글로우 2겹
        val glow = a * Easing.clamp01(blobAlpha)
        if (glow > MIN_VISIBLE_ALPHA) {
            paints.fill.color = IslandColors.withAlpha(IslandColors.AURORA_PURPLE, glow * 0.16f)
            canvas.drawRoundRect(RectF(pill.left - 5f * m.density, pill.top - 5f * m.density, pill.right + 5f * m.density, pill.bottom + 5f * m.density), radius + 5f * m.density, radius + 5f * m.density, paints.fill)
            paints.fill.color = IslandColors.withAlpha(IslandColors.AURORA_CYAN, glow * 0.20f)
            canvas.drawRoundRect(RectF(pill.left - 2f * m.density, pill.top - 2f * m.density, pill.right + 2f * m.density, pill.bottom + 2f * m.density), radius + 2f * m.density, radius + 2f * m.density, paints.fill)
        }
        // 몸체(어두운 반투명 인디고 글라스)
        paints.fill.color = IslandColors.withAlpha(IslandColors.BLACK, a * Easing.clamp01(blobAlpha) * 0.92f)
        canvas.drawRoundRect(toRectF(pill), radius, radius, paints.fill)
        // 외곽선: 바깥 테두리 전체를 흰색으로 채운 뒤, 안쪽을 clipOut 해서 검정 위에 회색으로 겹치지 않게
        val oa = Easing.clamp01(outlineAlpha) * a
        if (oa > MIN_VISIBLE_ALPHA) {
            val w = m.outlineW
            val outer = RectX(pill.left - w, pill.top - w, pill.right + w, pill.bottom + w)
            val inner = RectX(pill.left, pill.top, pill.right, pill.bottom)
            val path = Path().apply {
                addRoundRect(RectF(outer.left, outer.top, outer.right, outer.bottom), radius + w, radius + w, Path.Direction.CW)
                addRoundRect(RectF(inner.left, inner.top, inner.right, inner.bottom), radius, radius, Path.Direction.CCW)
            }
            paints.fill.color = IslandColors.withAlpha(IslandColors.PILL_OUTLINE, oa)
            canvas.drawPath(path, paints.fill)
        }
    }

    /**
     * 알약 내용 — 홀 좌측 아바타(20dp 원형 크롭 + 컬러 링 2dp) / 홀 우측 문구(14.5sp semibold, 말줄임).
     * layer 가 있으면 알파·스케일·슬라이드(18dp)를 적용한다.
     */
    fun drawPillContent(
        canvas: Canvas,
        pill: RectX,
        layer: IslandLayer?,
        text: String,
        avatar: AgentMember,
        now: Long,
        avatarRing: Boolean,
        alphaMul: Float = 1f,
    ) {
        if (pill.width <= 1f || pill.height <= 1f || text.isEmpty()) return
        val layerAlpha = layer?.alpha(now) ?: 1f
        val alpha = Easing.clamp01(layerAlpha * alphaMul)
        if (alpha <= MIN_VISIBLE_ALPHA) return

        val lead = min(m.leadSize, pill.height * 0.8f)
        val leadLeft = pill.left + m.padding
        val trailRight = pill.right - m.padding
        val maxTrail = compact.maxTrailingWidth(lead)
        val scale = layer?.scale(now) ?: 1f
        val slidePx = (layer?.offset(now) ?: 0f) * paints.dp(IslandLayer.SLIDE_DP)

        val save = canvas.save()
        canvas.translate(pill.centerX + slidePx, pill.centerY)
        canvas.scale(scale, scale)
        canvas.translate(-pill.centerX, -pill.centerY)

        // 앞: 아바타 미니 칩(누가는 아바타 링 색이 말한다)
        drawAvatar(canvas, avatar, leadLeft, pill.centerY - lead / 2f, lead, alpha, avatarRing)

        // 뒤: 문구
        paints.trail.color = IslandColors.withAlpha(IslandColors.WHITE, alpha)
        val available = (trailRight - (leadLeft + lead + m.innerGap)).coerceAtLeast(0f).coerceAtMost(maxTrail)
        if (available > 1f) {
            val ellipsized = TextUtils.ellipsize(text, paints.trail, available, TextUtils.TruncateAt.END).toString()
            val fm = paints.trail.fontMetrics
            val baseline = pill.centerY - (fm.ascent + fm.descent) / 2f
            canvas.drawText(ellipsized, trailRight - paints.trail.measureText(ellipsized), baseline, paints.trail)
        }
        canvas.restoreToCount(save)
    }

    /** 원형 크롭 아바타 + 멤버 컬러 링(2dp). */
    fun drawAvatar(canvas: Canvas, member: AgentMember, left: Float, top: Float, size: Float, alpha: Float, showRing: Boolean) {
        val bmp = avatars.get(member)
        val radius = size / 2f
        val cx = left + radius
        val cy = top + radius
        val save = canvas.save()
        val clip = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        if (bmp != null) {
            paints.avatar.alpha = (Easing.clamp01(alpha) * 255f).toInt()
            canvas.drawBitmap(bmp, null, RectF(left, top, left + size, top + size), paints.avatar)
        } else {
            paints.fill.color = IslandColors.withAlpha(member.baseColor.toInt(), alpha)
            canvas.drawCircle(cx, cy, radius, paints.fill)
        }
        canvas.restoreToCount(save)
        if (showRing) {
            paints.stroke.color = IslandColors.withAlpha(member.ringColor.toInt(), alpha)
            paints.stroke.strokeWidth = paints.dp(RING_WIDTH_DP)
            canvas.drawCircle(cx, cy, radius - paints.dp(RING_WIDTH_DP) / 2f, paints.stroke)
        }
    }

    /** 결과 버블 — 원형 검정 + 외곽선 + 결과 링(2.5dp) + 글리프(✓ / ! / ✕). */
    fun drawBubble(
        canvas: Canvas,
        bubble: RectX,
        glyph: ResultGlyph?,
        alpha: Float,
        contentAlpha: Float,
        ringColor: Int,
    ) {
        if (alpha <= MIN_VISIBLE_ALPHA || bubble.width <= MIN_VISIBLE_SIZE) return
        val radius = bubble.width / 2f
        val a = Easing.clamp01(alpha)
        paints.fill.color = IslandColors.withAlpha(IslandColors.BLACK, a)
        canvas.drawCircle(bubble.centerX, bubble.centerY, radius, paints.fill)

        paints.stroke.color = IslandColors.withAlpha(IslandColors.PILL_OUTLINE, a)
        paints.stroke.strokeWidth = m.outlineW
        canvas.drawCircle(bubble.centerX, bubble.centerY, radius - m.outlineW / 2f, paints.stroke)

        if (glyph != null && contentAlpha > MIN_VISIBLE_ALPHA) {
            val ca = Easing.clamp01(contentAlpha) * a
            paints.stroke.color = IslandColors.withAlpha(ringColor, ca * 0.9f)
            paints.stroke.strokeWidth = paints.dp(IslandBubbleContent.RING_WIDTH_DP)
            canvas.drawCircle(bubble.centerX, bubble.centerY, radius - paints.dp(3.5f), paints.stroke)

            paints.glyph.textSize = bubble.height * IslandBubbleContent.ICON_RATIO * 0.82f
            paints.glyph.color = IslandColors.withAlpha(IslandColors.WHITE, ca)
            val fm = paints.glyph.fontMetrics
            val baseline = bubble.centerY - (fm.ascent + fm.descent) / 2f
            canvas.drawText(IslandBubbleContent.glyphText(glyph), bubble.centerX, baseline, paints.glyph)
        }
    }

    /** 알약 오른쪽 끝 원 ↔ 버블 원 사이의 액체 목(고전 메타볼). */
    fun drawNeck(canvas: Canvas, pill: RectX, bubble: RectX, split: Float, alpha: Float, path: Path) {
        if (alpha <= MIN_VISIBLE_ALPHA || split <= 0.02f) return
        val pillRadius = pill.height / 2f
        val bubbleRadius = bubble.width / 2f
        if (pillRadius <= 0f || bubbleRadius <= 0f) return
        val c1x = pill.right - pillRadius
        val c1y = pill.centerY
        val c2x = bubble.centerX
        val c2y = bubble.centerY
        val distance = hypot(c2x - c1x, c2y - c1y)
        val touching = pillRadius + bubbleRadius
        val restDistance = m.bubbleGap + pillRadius + m.bubbleR
        val spread = Metaball.neckSpread(distance, touching, restDistance, m.density)
        path.rewind()
        val sink = AndroidBridgePath(path)
        val waist = Metaball.neck(c1x, c1y, pillRadius, c2x, c2y, bubbleRadius, spread, sink)
        if (waist <= 0f) return
        val neckAlpha = Metaball.neckAlpha(waist, m.density) * alpha
        if (neckAlpha <= MIN_VISIBLE_ALPHA) return
        paints.fill.color = IslandColors.withAlpha(IslandColors.BLACK, neckAlpha)
        canvas.drawPath(path, paints.fill)
    }

    companion object {
        const val MIN_VISIBLE_ALPHA = 0.003f
        const val MIN_VISIBLE_SIZE = 0.5f
        const val RING_WIDTH_DP = 2f
    }
}
