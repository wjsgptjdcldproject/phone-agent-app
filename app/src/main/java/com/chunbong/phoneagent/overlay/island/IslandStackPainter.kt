package com.chunbong.phoneagent.overlay.island

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import com.chunbong.phoneagent.core.RectX
import kotlin.math.max
import kotlin.math.min

/**
 * 카드 표면·내용 그리기(자동 펼침 카드 1장).
 * · 표면: `CARD_SOLID 0xFF141416` (AGSL 프로스트 유리는 API 33+ 보류 — v1.2 미채택)
 * · 림: `RIM_TOP 0x38FFFFFF → RIM_BOTTOM 0x0FFFFFFF` 세로 그라디언트, 열리는 동안 `MORPH_OUTLINE 0x70FFFFFF`
 * · 내용 알파: 열림 `opening / 0.25`, 접힘 38% 안에 소멸 · 행 페이드 200ms · 행 간격 30ms
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/StackPainter.java @ 4fbf47f (적응 이식)
 */
class IslandStackPainter(
    private val m: IslandMetrics,
    private val paints: IslandPaints,
    private val avatars: AvatarBitmaps,
) {
    private val rectF = RectF()

    /** 카드 표면 색: opening 0.35→1 에서 검정 → CARD_SOLID. */
    fun fillColor(opening: Float): Int {
        val material = Easing.easeInOut(Easing.clamp01((opening - 0.35f) / 0.65f))
        return lerpColor(IslandColors.BLACK, IslandColors.CARD_SOLID, material)
    }

    fun drawCard(canvas: Canvas, card: IslandCard, rect: RectX, opening: Float, alpha: Float) {
        if (alpha <= IslandPillPainter.MIN_VISIBLE_ALPHA) return
        if (rect.width <= IslandPillPainter.MIN_VISIBLE_SIZE || rect.height <= IslandPillPainter.MIN_VISIBLE_SIZE) return
        val radius = min(m.cardRadius, rect.height / 2f)
        rectF.set(rect.left, rect.top, rect.right, rect.bottom)

        val surface = fillColor(opening)
        val glassIn = Easing.easeInOut(Easing.clamp01((opening - 0.1f) / 0.9f))
        val surfaceAlpha = Easing.lerp(1f, 0.9f, glassIn) * Easing.clamp01(alpha)
        paints.fill.color = IslandColors.withAlpha(surface, surfaceAlpha)
        canvas.drawRoundRect(rectF, radius, radius, paints.fill)

        val strokeW = max(1f, m.dp(0.7f))
        paints.stroke.strokeWidth = strokeW
        if (opening < MORPH_OUTLINE_END) {
            // 열리는 동안 모프 외곽선
            paints.stroke.shader = null
            paints.stroke.color = IslandColors.withAlpha(IslandColors.MORPH_OUTLINE, alpha)
            canvas.drawRoundRect(rectF, radius, radius, paints.stroke)
        } else {
            // 자리 잡으면 림 그라디언트
            paints.stroke.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                IslandColors.withAlpha(IslandColors.RIM_TOP, alpha),
                IslandColors.withAlpha(IslandColors.RIM_BOTTOM, alpha),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rectF, radius, radius, paints.stroke)
            paints.stroke.shader = null
        }
    }

    /**
     * 카드 내용 고정 레이아웃: 헤더 `[아바타 36dp] 춘봉 · 폰-에이전트` + 우상단 경과 `1.2초` /
     * 제목 18sp 700 / 부제 14.5sp `0xD9FFFFFF` / 최근 액션 3줄(200ms 페이드 · 30ms 스태거) / 하단 안내 1줄.
     */
    fun drawCardContent(
        canvas: Canvas,
        card: IslandCard,
        rect: RectX,
        now: Long,
        elapsedMs: Long,
        contentAlpha: Float,
        avatarRing: Boolean,
    ) {
        if (contentAlpha <= IslandPillPainter.MIN_VISIBLE_ALPHA) return
        val data = card.data
        val pad = m.dp(CARD_PAD_DP)
        val avatarSize = m.dp(AVATAR_DP)
        val left = rect.left + pad
        val right = rect.right - pad
        val maxTextW = (right - left).coerceAtLeast(1f)

        // 헤더: 아바타 + 이름 (우상단 경과 몫을 먼저 빼고 말줄임 — 겹침 방지 v0.1.4)
        val headerTop = rect.top + pad
        val painter = IslandPillPainter(m, paints, avatars)
        painter.drawAvatar(canvas, data.actor, left, headerTop, avatarSize, contentAlpha, avatarRing)

        paints.body.textSize = paints.sp(14.5f)
        val nameX = left + avatarSize + m.dp(10f)
        val headerText = "${data.actor.cardName()}$SEP${IslandCardData.HEADER_SUFFIX}"
        val elapsedText = "${ActionPhrases.formatElapsed(elapsedMs)}$ELAPSED_UNIT"
        val fmSmall = paints.small.fontMetrics
        val elapsedW = paints.small.measureText(elapsedText)
        val headerAvail = headerTextMaxWidth(maxTextW, nameX - left, elapsedW, m.dp(HEADER_ELAPSED_GAP_DP))
        paints.trail.textSize = paints.sp(14.5f)
        paints.trail.color = IslandColors.withAlpha(IslandColors.WHITE, contentAlpha * 0.95f)
        val nameBaseline = headerTop + avatarSize / 2f - (paints.trail.fontMetrics.ascent + paints.trail.fontMetrics.descent) / 2f
        if (headerAvail > 1f) {
            canvas.drawText(TextUtils.ellipsize(headerText, paints.trail, headerAvail, TextUtils.TruncateAt.END).toString(), nameX, nameBaseline, paints.trail)
        }

        // 우상단 경과
        paints.small.color = IslandColors.withAlpha(IslandColors.TEXT_SECONDARY, contentAlpha)
        canvas.drawText(elapsedText, right - elapsedW, headerTop + 4f - fmSmall.ascent * 0.55f, paints.small)

        // 제목 18sp 700
        var y = headerTop + avatarSize + m.dp(14f)
        paints.title.color = IslandColors.withAlpha(IslandColors.WHITE, contentAlpha)
        val fmTitle = paints.title.fontMetrics
        val titleEllipsized = TextUtils.ellipsize(data.title, paints.title, maxTextW, TextUtils.TruncateAt.END).toString()
        y += -fmTitle.ascent
        canvas.drawText(titleEllipsized, left, y, paints.title)
        y += fmTitle.descent + m.dp(4f)

        // 부제 14.5sp 0xD9FFFFFF
        paints.body.color = IslandColors.withAlpha(IslandColors.TEXT_BODY, contentAlpha)
        val fmBody = paints.body.fontMetrics
        y += -fmBody.ascent
        val subtitle = TextUtils.ellipsize(data.subtitle, paints.body, maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(subtitle, left, y, paints.body)
        y += fmBody.descent + m.dp(12f)

        // 최근 액션 3줄(행 200ms 페이드 · 30ms 스태거)
        val rows = data.rows.take(MAX_ROWS)
        for ((i, row) in rows.withIndex()) {
            val since = now - card.contentStart - i * ROW_STAGGER_MS
            val rowAlpha = Easing.clamp01(since.toFloat() / ROW_FADE_MS.toFloat()) * contentAlpha
            if (rowAlpha <= IslandPillPainter.MIN_VISIBLE_ALPHA) continue
            val color = if (row.glyph == RowGlyph.ACTIVE) IslandColors.WHITE else IslandColors.TEXT_BODY
            paints.body.textSize = paints.sp(14.5f)
            paints.body.color = IslandColors.withAlpha(color, rowAlpha)
            y += -fmBody.ascent
            val line = "${row.glyph.glyph}  ${row.text}"
            canvas.drawText(TextUtils.ellipsize(line, paints.body, maxTextW, TextUtils.TruncateAt.END).toString(), left, y, paints.body)
            y += fmBody.descent + m.dp(4f)
        }

        // 하단 안내 1줄
        val footerBaseline = rect.bottom - pad
        paints.small.textSize = paints.sp(12.0f)
        paints.small.color = IslandColors.withAlpha(IslandColors.TEXT_SECONDARY, contentAlpha)
        val footer = TextUtils.ellipsize(data.footer, paints.small, maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(footer, left, footerBaseline, paints.small)
    }

    companion object {
        /** 열림 시 내용 페이드 완료 구간. */
        const val OPEN_FADE_TO = 0.25f

        /** 접힘 38% 안에 내용이 먼저 사라진다. */
        const val FOLD_FADE_TO = 0.38f

        /** 이 진행도부터 모프 외곽선 → 림 전환. */
        const val MORPH_OUTLINE_END = 0.82f

        const val ROW_STAGGER_MS = 30L
        const val ROW_FADE_MS = 200L
        const val MAX_ROWS = 3
        const val AVATAR_DP = 36f
        const val CARD_PAD_DP = 16f
        /** 헤더 말줄임 폭에서 경과 글자 옆에 남기는 간격(v0.1.4). */
        const val HEADER_ELAPSED_GAP_DP = 8f
        const val ELAPSED_UNIT = "초"
        const val SEP = " · "

        /**
         * 헤더 텍스트(`춘봉 · 폰-에이전트`) 가 쓸 수 있는 최대 폭(px) — 우상단 경과(`1.2초`) 몫과 간격을 먼저 뺀다(v0.1.4).
         * v0.1.3 은 경과 폭을 빼지 않아 TOP_RIGHT 좁은 카드(165dp)에서 헤더 말줄임이 경과 글자와 겹쳤다.
         */
        fun headerTextMaxWidth(maxTextW: Float, nameOffset: Float, elapsedWidth: Float, gapPx: Float): Float =
            (maxTextW - nameOffset - elapsedWidth - gapPx).coerceAtLeast(0f)

        /**
         * 카드 높이(px) — 패드 16 + 아바타 36 + 간격 14 + 제목 24 + 부제 20 + 간격 12 + 행 22×rows + 간격 + 하단 18.
         */
        fun cardBodyHeightPx(rows: Int, density: Float): Float {
            val r = rows.coerceIn(0, MAX_ROWS)
            val dp = CARD_PAD_DP * 2 + AVATAR_DP + 14 + 24 + 20 + 12 + r * 22 + 12 + 18
            return dp * density
        }

        fun lerpColor(from: Int, to: Int, t: Float): Int {
            val a = Easing.clamp01(t)
            val fa = (from ushr 24) and 0xFF
            val fr = (from ushr 16) and 0xFF
            val fg = (from ushr 8) and 0xFF
            val fb = from and 0xFF
            val ta = (to ushr 24) and 0xFF
            val tr = (to ushr 16) and 0xFF
            val tg = (to ushr 8) and 0xFF
            val tb = to and 0xFF
            val ca = (fa + (ta - fa) * a).toInt()
            val cr = (fr + (tr - fr) * a).toInt()
            val cg = (fg + (tg - fg) * a).toInt()
            val cb = (fb + (tb - fb) * a).toInt()
            return (ca shl 24) or (cr shl 16) or (cg shl 8) or cb
        }
    }
}
