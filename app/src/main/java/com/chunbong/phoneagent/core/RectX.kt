package com.chunbong.phoneagent.core

import kotlin.math.hypot

/**
 * 순수 JVM 기하 사각형(px). Android `android.graphics.RectF` 와 무관하게 단위 테스트에서 그대로 쓴다.
 * left ≤ right, top ≤ bottom.
 */
data class RectX(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun expandedBy(d: Float): RectX = RectX(left - d, top - d, right + d, bottom + d)

    fun intersects(other: RectX): Boolean =
        left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun union(other: RectX): RectX = RectX(
        minOf(left, other.left),
        minOf(top, other.top),
        maxOf(right, other.right),
        maxOf(bottom, other.bottom),
    )

    /** 점 (x, y) 에서 이 사각형까지의 최단 거리(안쪽이면 0). */
    fun distanceToPoint(x: Float, y: Float): Float {
        val dx = maxOf(left - x, 0f, x - right)
        val dy = maxOf(top - y, 0f, y - bottom)
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    /** 원(중심 x,y · 반지름 radius)이 사각형과 겹치는가. */
    fun intersectsCircle(x: Float, y: Float, radius: Float): Boolean = distanceToPoint(x, y) <= radius

    companion object {
        val EMPTY = RectX(0f, 0f, 0f, 0f)
    }
}
