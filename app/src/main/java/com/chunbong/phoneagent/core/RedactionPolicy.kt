package com.chunbong.phoneagent.core

/**
 * v0.1.12 — 키워드 가드 `PROSE` 마스킹용 스크린샷 가리기 계산(순수 로직 · 단위 테스트 대상).
 *
 * 키워드 가드가 산문 일치만 있는 일반 앱 화면에서 `screenshot` 를 허용할 때, 일치 노드의 사각형을
 * 축소 비트맵(최대 폭 720px) 위 좌표로 변환해 그 영역을 검게 덮는다. 화면 내용의 그 부분만 가려지고
 * 나머지 영역은 그대로 보인다.
 */
object RedactionPolicy {
    /** 사각형 바깥으로 더 가리는 여유(dp) — 글자 안티앨리어싱·라운딩 여유. */
    const val PAD_DP = 4f

    /** 비트맵 픽셀 사각형(left, top, right, bottom · right/bottom 은 배타). */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /**
     * 화면 px 사각형 [bounds] → 축소 비트맵 px 사각형. 화면·비트맵 크기가 0 이하이거나 사각형이 비면 null.
     * 화면 밖으로 나가는 부분은 비트맵 경계로 자른다(경계에 붙는 1px 여유 포함).
     */
    fun toBitmapBox(
        bounds: RectX,
        screenW: Int,
        screenH: Int,
        bitmapW: Int,
        bitmapH: Int,
        density: Float,
        padDp: Float = PAD_DP,
    ): Box? {
        if (screenW <= 0 || screenH <= 0 || bitmapW <= 0 || bitmapH <= 0) return null
        if (bounds.width <= 0f || bounds.height <= 0f) return null
        val pad = padDp.coerceAtLeast(0f) * (if (density > 0f) density else 1f)
        val sx = bitmapW.toFloat() / screenW.toFloat()
        val sy = bitmapH.toFloat() / screenH.toFloat()
        val l = ((bounds.left - pad) * sx).toInt().coerceIn(0, bitmapW)
        val t = ((bounds.top - pad) * sy).toInt().coerceIn(0, bitmapH)
        val r = ((bounds.right + pad) * sx).toInt().coerceIn(0, bitmapW)
        val b = ((bounds.bottom + pad) * sy).toInt().coerceIn(0, bitmapH)
        if (r <= l || b <= t) return null
        return Box(l, t, r, b)
    }

    /** 여러 노드 사각형 → 비트맵 사각형 목록(유효한 것만). */
    fun toBitmapBoxes(
        boundsList: List<RectX>,
        screenW: Int,
        screenH: Int,
        bitmapW: Int,
        bitmapH: Int,
        density: Float,
        padDp: Float = PAD_DP,
    ): List<Box> = boundsList.mapNotNull { toBitmapBox(it, screenW, screenH, bitmapW, bitmapH, density, padDp) }
}
