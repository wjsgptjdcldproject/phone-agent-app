package com.chunbong.phoneagent.overlay

import com.chunbong.phoneagent.core.RectX

/**
 * STOP 버튼 고정 3위치(v1.1-final §7-3) — 자유 이동·드래그 없음.
 * ① 우하단(기본 · 시스템 내비 인셋 위 16dp, ≥48dp 터치 영역) → ② 좌하단 → ③ 우상단.
 * 다음 동작의 대상 좌표(+터치 반경 + 리플 반경 + 8dp 버퍼)가 STOP 사각형과 겹치면
 * 고정 순서의 **다음 위치**로 스냅(≤120ms)한다. 셋 다 겹치면 동작을 취소한다(fail-closed).
 * 동작 종료 후 1.5초 무동작이면 기본 위치(우하단)로 복귀한다.
 *
 * v0.1.11 — STOP 이 **우측 상단 엣지 숨김형 핸들**(`StopRevealPolicy` · 접힘 ↔ 펼침)로 바뀌어
 *  런타임 스냅 이동은 더 이상 쓰지 않는다. 이 파일의 3위치 순수 로직과 회귀 테스트(StopSnapIslandTest ·
 *  ThemeModelTest)는 v0.1.10 이전 동작 기록·수치 검증용으로 보존한다.
 */
enum class StopPosition {
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    TOP_RIGHT;

    /** 고정 순서상 다음 위치. 마지막(우상단) 다음은 다시 우하단. */
    fun nextInOrder(): StopPosition = entries[(ordinal + 1) % entries.size]

    companion object {
        val DEFAULT: StopPosition = BOTTOM_RIGHT
        val FIXED_ORDER: List<StopPosition> = listOf(BOTTOM_RIGHT, BOTTOM_LEFT, TOP_RIGHT)
    }
}

class StopSnapPlanner(
    private val screenW: Float,
    private val screenH: Float,
    private val navInsetBottom: Float,
    private val statusBarInset: Float,
    private val stopSize: Float,
    private val margin: Float,
) {
    init {
        require(screenW > 0f && screenH > 0f) { "screen size must be positive" }
        require(stopSize > 0f) { "stop size must be positive" }
    }

    fun rectFor(pos: StopPosition): RectX = when (pos) {
        StopPosition.BOTTOM_RIGHT -> RectX(
            screenW - margin - stopSize,
            screenH - navInsetBottom - margin - stopSize,
            screenW - margin,
            screenH - navInsetBottom - margin,
        )

        StopPosition.BOTTOM_LEFT -> RectX(
            margin,
            screenH - navInsetBottom - margin - stopSize,
            margin + stopSize,
            screenH - navInsetBottom - margin,
        )

        StopPosition.TOP_RIGHT -> RectX(
            screenW - margin - stopSize,
            statusBarInset + margin,
            screenW - margin,
            statusBarInset + margin + stopSize,
        )
    }

    /** 대상 원(반지름 radius + buffer)이 이 위치의 STOP 사각형과 겹치는가. */
    fun circleOverlaps(pos: StopPosition, x: Float, y: Float, radius: Float, buffer: Float): Boolean =
        rectFor(pos).intersectsCircle(x, y, radius + buffer)

    /**
     * 현재 위치가 막혔을 때 고정 순서를 따라 다음으로 비어 있는 위치(겹침 없음 + 아일랜드 점유 영역과도 겹침 없음).
     * @param occupiedRects 이미 8dp 버퍼가 더해진 점유 사각형들(없으면 빈 목록)
     * @return 비어 있는 다음 위치, 없으면 null → 3곳 모두 겹침 · 동작 취소
     */
    fun nextFree(
        current: StopPosition,
        x: Float,
        y: Float,
        radius: Float,
        buffer: Float,
        occupiedRects: List<RectX> = emptyList(),
    ): StopPosition? {
        var candidate = current.nextInOrder()
        repeat(StopPosition.entries.size - 1) {
            if (candidate != current) {
                val targetFree = !circleOverlaps(candidate, x, y, radius, buffer)
                val islandFree = occupiedRects.none { rectFor(candidate).intersects(it) }
                if (targetFree && islandFree) return candidate
            }
            candidate = candidate.nextInOrder()
        }
        return null
    }
}
