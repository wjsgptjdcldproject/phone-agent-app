package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.Guardrails
import kotlin.math.roundToInt

/**
 * 좌표·리드타임·스크린샷 크기 계산(순수 Kotlin).
 * 리드타임 200~300ms(기본 250ms)은 **폰이 강제** — 원격 요청으로 줄이거나 표시를 생략할 수 없다.
 */
object DisplayScale {

    /** 원격이 어떤 값을 보내든 폰은 항상 [Guardrails.LEAD_TIME_MS] 를 쓴다. */
    fun effectiveLeadTimeMs(requestedMs: Long?): Long = Guardrails.LEAD_TIME_MS

    /** 폰 로컬 설정용 범위 클램프(200~300). */
    fun clampLeadTimeRange(ms: Long): Long = ms.coerceIn(Guardrails.LEAD_TIME_MIN_MS, Guardrails.LEAD_TIME_MAX_MS)

    /**
     * 스크린샷 축소 크기(폭 ≤ maxWidth, 비율 유지).
     * 최대 폭 720px 초과면 비율대로 줄이고, 그 이하면 원본 크기.
     */
    fun scaledSize(origW: Int, origH: Int, maxWidth: Int = Guardrails.SCREENSHOT_MAX_WIDTH_PX): Pair<Int, Int> {
        if (origW <= 0 || origH <= 0) return 0 to 0
        if (origW <= maxWidth) return origW to origH
        val ratio = maxWidth.toFloat() / origW.toFloat()
        return maxWidth to (origH * ratio).roundToInt().coerceAtLeast(1)
    }

    /** 화면 밖을 찍지 않도록 좌표를 [0, width−1]×[0, height−1] 로 클램프. */
    fun clampToScreen(x: Int, y: Int, width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        return x.coerceIn(0, width - 1) to y.coerceIn(0, height - 1)
    }

    fun pxToDp(px: Float, density: Float): Float = if (density > 0f) px / density else 0f
    fun dpToPx(dp: Float, density: Float): Float = dp * density

    /** 화면 회전·분할 화면에서 뷰 좌표 → 화면 좌표 보정. */
    fun toScreen(x: Float, y: Float, offsetX: Float, offsetY: Float, scaleX: Float = 1f, scaleY: Float = 1f): Pair<Float, Float> =
        (offsetX + x * scaleX) to (offsetY + y * scaleY)

    fun recheckAtMs(): Long = Guardrails.RECONFIRM_AT_MS
    fun postVerifyAtMs(): Long = Guardrails.POST_VERIFY_AT_MS

    /** 허용 목록 앱 라벨을 못 얻었을 때 센터 좌표 계산 보조. */
    fun centerOf(left: Int, top: Int, right: Int, bottom: Int): Pair<Int, Int> =
        ((left + right) / 2) to ((top + bottom) / 2)
}
