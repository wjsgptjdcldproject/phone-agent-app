package com.chunbong.phoneagent.core

/**
 * v0.1.12 → v0.1.13 — 키워드 가드 `PROSE` 마스킹용 스크린샷 가리기 계산(순수 로직 · 단위 테스트 대상).
 *
 * 키워드 가드가 산문 일치만 있는 일반 앱 화면에서 `screenshot` 를 허용할 때, 일치 노드의 사각형을
 * 축소 비트맵(최대 폭 720px) 위 좌표로 변환해 그 영역을 검게 덮는다. 화면 내용의 그 부분만 가려지고
 * 나머지 영역은 그대로 보인다.
 *
 * v0.1.13 — 실전 P0(2026-12-26 17:00 KST): 당근 검색 결과의 일치 노드(bounds 0크기 또는 화면 밖)가
 *  덮을 사각형 0개를 만들자 **보이지도 않는 노드 때문에 캡처 전체를 `redaction_unavailable` 로 폐기**했다.
 *  → 노드 하나하나를 "지금 뷰포트 안에 실제로 보이는가"로 나눠 판정한다([classify] · [plan]).
 *   · `INVISIBLE` — 0크기(width==0 또는 height==0) 또는 뷰포트와 교차 면적 0(완전히 화면 밖): 캡처에 보이지 않으므로
 *     가리지 않고 **건너뛴다**(캡처를 버리지 않는다).
 *   · `MASKED` — 뷰포트 안에 보임: 반드시 검은 사각형을 만든다(경계 클램프 · 4dp 여유).
 *   · `UNCOVERED` — 보이는/손상된 노드인데 가릴 수 없다(NaN·Inf 좌표 · 뒤집힌 음수 크기 · 기하/비트맵 없음) → **fail-closed**.
 */
object RedactionPolicy {
    /** 사각형 바깥으로 더 가리는 여유(dp) — 글자 안티앨리어싱·라운딩 여유. */
    const val PAD_DP = 4f

    /** 비트맵 픽셀 사각형(left, top, right, bottom · right/bottom 은 배타). */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
    }

    /** 노드 하나의 가리기 판정 결과. */
    enum class Outcome { MASKED, INVISIBLE, UNCOVERED }

    /** 여러 flagged 노드의 가리기 계획 — boxes 만 실제로 검게 덮는다. */
    data class RedactionPlan(
        val boxes: List<Box>,
        val invisible: Int,
        val uncovered: Int,
    ) {
        /** 덮은 사각형 수(= masked_regions). */
        val maskedRegions: Int get() = boxes.size
        /** fail-closed 해야 하는가 — 보이는 노드인데 가리지 못한 것이 하나라도 있으면 false. */
        val safe: Boolean get() = uncovered == 0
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
        if (!isFinite(bounds)) return null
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

    /** 여러 노드 사각형 → 비트맵 사각형 목록(유효한 것만 · v0.1.12 호환). */
    fun toBitmapBoxes(
        boundsList: List<RectX>,
        screenW: Int,
        screenH: Int,
        bitmapW: Int,
        bitmapH: Int,
        density: Float,
        padDp: Float = PAD_DP,
    ): List<Box> = boundsList.mapNotNull { toBitmapBox(it, screenW, screenH, bitmapW, bitmapH, density, padDp) }

    /**
     * v0.1.13 — 노드 하나 판정.
     *  · 기하/비트맵 없음 · NaN/Inf · 뒤집힌 음수 크기 → `UNCOVERED`(fail-closed)
     *  · 0크기(너비 또는 높이 0) → `INVISIBLE`(화면에 그려지지 않는다)
     *  · 뷰포트(0..screenW × 0..screenH)와 교차 면적 0 → `INVISIBLE`(완전히 화면 밖)
     *  · 그 밖(보임) → box 를 만들 수 있으면 `MASKED`, 못 만들면 `UNCOVERED`
     */
    fun classify(
        bounds: RectX,
        screenW: Int,
        screenH: Int,
        bitmapW: Int,
        bitmapH: Int,
        density: Float,
        padDp: Float = PAD_DP,
    ): Pair<Outcome, Box?> {
        if (screenW <= 0 || screenH <= 0 || bitmapW <= 0 || bitmapH <= 0) return Outcome.UNCOVERED to null
        if (!isFinite(bounds)) return Outcome.UNCOVERED to null
        if (bounds.width < 0f || bounds.height < 0f) return Outcome.UNCOVERED to null // 손상(뒤집힘) → fail-closed
        if (bounds.width == 0f || bounds.height == 0f) return Outcome.INVISIBLE to null   // 0크기 → 안 보임
        val ix1 = maxOf(bounds.left, 0f)
        val iy1 = maxOf(bounds.top, 0f)
        val ix2 = minOf(bounds.right, screenW.toFloat())
        val iy2 = minOf(bounds.bottom, screenH.toFloat())
        if (ix2 - ix1 <= 0f || iy2 - iy1 <= 0f) return Outcome.INVISIBLE to null          // 화면 완전히 밖
        val box = toBitmapBox(bounds, screenW, screenH, bitmapW, bitmapH, density, padDp)
            ?: return Outcome.UNCOVERED to null
        return Outcome.MASKED to box
    }

    /** v0.1.13 — flagged 노드 전체의 가리기 계획(보이는 것만 덮고, 안 보이는 것은 건너뛴다 · 보였는데 못 덮으면 uncovered). */
    fun plan(
        boundsList: List<RectX>,
        screenW: Int,
        screenH: Int,
        bitmapW: Int,
        bitmapH: Int,
        density: Float,
        padDp: Float = PAD_DP,
    ): RedactionPlan {
        val boxes = ArrayList<Box>(boundsList.size)
        var invisible = 0
        var uncovered = 0
        for (b in boundsList) {
            val (outcome, box) = classify(b, screenW, screenH, bitmapW, bitmapH, density, padDp)
            when (outcome) {
                Outcome.MASKED -> if (box != null) boxes.add(box) else uncovered++
                Outcome.INVISIBLE -> invisible++
                Outcome.UNCOVERED -> uncovered++
            }
        }
        return RedactionPlan(boxes = boxes, invisible = invisible, uncovered = uncovered)
    }

    private fun isFinite(b: RectX): Boolean =
        b.left.isFinite() && b.top.isFinite() && b.right.isFinite() && b.bottom.isFinite()
}
