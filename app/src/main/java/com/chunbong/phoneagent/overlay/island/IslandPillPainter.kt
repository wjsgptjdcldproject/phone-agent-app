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
        // v0.2.7 — 미니멀 캡슐 타이포: 14.5sp 세미볼드 → 13.5sp 미디엄 · 넓은 자간.
        textSize = sp(IslandCapsuleStyle.TEXT_SP)
        typeface = phoneAgentTypeface(500)
        fontFeatureSettings = "tnum"
        letterSpacing = 0.01f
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

    /**
     * 알약 몸체(다크 유리 캡슐) + 해어라인 림.
     * v0.2.7 — 발광 2겹(퍼플·시안 글로우)을 없앴다: 단색 캡슐 + 1px 림만 남긴 미니멀 스타일.
     */
    fun drawPill(canvas: Canvas, pill: RectX, alpha: Float, blobAlpha: Float, outlineAlpha: Float) {
        if (alpha <= MIN_VISIBLE_ALPHA || pill.width <= MIN_VISIBLE_SIZE || pill.height <= MIN_VISIBLE_SIZE) return
        val radius = pill.height / 2f
        val a = Easing.clamp01(alpha)
        // 몸체(어두운 유리 캡슐 — 단색)
        paints.fill.color = IslandColors.withAlpha(IslandColors.BLACK, a * Easing.clamp01(blobAlpha) * IslandCapsuleStyle.FILL_ALPHA)
        canvas.drawRoundRect(toRectF(pill), radius, radius, paints.fill)
        // 해어라인 림(안쪽 0.5px 인셋 스트로크 — 반듯하게 닫힌 테두리)
        val oa = Easing.clamp01(outlineAlpha) * a * IslandCapsuleStyle.RIM_ALPHA
        if (oa > MIN_VISIBLE_ALPHA) {
            val w = m.outlineW * IslandCapsuleStyle.RIM_WIDTH_SCALE
            paints.stroke.color = IslandColors.withAlpha(IslandColors.PILL_OUTLINE, oa)
            paints.stroke.strokeWidth = w
            rectF.set(pill.left + w / 2f, pill.top + w / 2f, pill.right - w / 2f, pill.bottom - w / 2f)
            canvas.drawRoundRect(rectF, radius - w / 2f, radius - w / 2f, paints.stroke)
        }
    }

    /**
     * 알약 내용 — 앞자리 **상탰 점/결과 배지** + 문구(13.5sp 미디엄 · 말줌임 · 좌상도 정렬).
     * v0.2.7 — 아바타 원본 이미지·컬러 링을 없앴다. layer 가 있으면 알파·스케일·슬라이드(18dp)를 적용한다.
     */
    fun drawPillContent(
        canvas: Canvas,
        pill: RectX,
        layer: IslandLayer?,
        text: String,
        now: Long,
        alphaMul: Float = 1f,
        status: IslandStatus = IslandStatus.IDLE,
        glyph: ResultGlyph? = null,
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

        // 앞: 상탰 점 / 결과 글리프 배지
        drawStatusMark(canvas, leadLeft + lead / 2f, pill.centerY, lead, status, glyph, alpha)

        // 뒤: 문구 — 앞자리 오른쪽부터 좌상도 정렬
        paints.trail.color = IslandColors.withAlpha(IslandColors.WHITE, alpha * IslandCapsuleStyle.TEXT_ALPHA)
        val textLeft = leadLeft + lead + m.innerGap
        val available = (trailRight - textLeft).coerceAtLeast(0f).coerceAtMost(maxTrail)
        if (available > 1f) {
            val ellipsized = TextUtils.ellipsize(text, paints.trail, available, TextUtils.TruncateAt.END).toString()
            val fm = paints.trail.fontMetrics
            val baseline = pill.centerY - (fm.ascent + fm.descent) / 2f
            canvas.drawText(ellipsized, textLeft, baseline, paints.trail)
        }
        canvas.restoreToCount(save)
    }

    /**
     * v0.2.7 — 상탰 점 / 결과 배지.
     *  · 결과 글리프(✓/!/✕)가 있으면: 옅은 원 + 1.4dp 링 + 글리프(배지).
     *  · 아니면: 작은 점 + 부드러운 광홀(상탰 색: 동작 중 악센트 · 대기 흰 점).
     */
    private fun drawStatusMark(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        lead: Float,
        status: IslandStatus,
        glyph: ResultGlyph?,
        alpha: Float,
    ) {
        val color = IslandCapsuleStyle.colorOf(status)
        if (glyph != null) {
            val r = lead * IslandCapsuleStyle.BADGE_RADIUS_RATIO
            paints.fill.color = IslandColors.withAlpha(color, alpha * 0.20f)
            canvas.drawCircle(cx, cy, r, paints.fill)
            val sw = maxOf(paints.dp(IslandCapsuleStyle.BADGE_STROKE_DP), 1.2f)
            paints.stroke.color = IslandColors.withAlpha(color, alpha * 0.95f)
            paints.stroke.strokeWidth = sw
            canvas.drawCircle(cx, cy, r - sw / 2f, paints.stroke)
            paints.glyph.textSize = r * IslandCapsuleStyle.BADGE_GLYPH_SCALE
            paints.glyph.color = IslandColors.withAlpha(IslandColors.WHITE, alpha)
            val fm = paints.glyph.fontMetrics
            canvas.drawText(glyph.glyph, cx, cy - (fm.ascent + fm.descent) / 2f, paints.glyph)
            return
        }
        val dotR = lead * IslandCapsuleStyle.DOT_RADIUS_RATIO
        val haloR = lead * IslandCapsuleStyle.DOT_HALO_RATIO
        paints.fill.shader = android.graphics.RadialGradient(
            cx, cy, maxOf(1f, haloR),
            intArrayOf(
                IslandColors.withAlpha(color, alpha * 0.36f),
                IslandColors.withAlpha(color, alpha * 0.12f),
                IslandColors.withAlpha(color, 0f),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, haloR, paints.fill)
        paints.fill.shader = null
        paints.fill.color = IslandColors.withAlpha(color, alpha)
        canvas.drawCircle(cx, cy, dotR, paints.fill)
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
