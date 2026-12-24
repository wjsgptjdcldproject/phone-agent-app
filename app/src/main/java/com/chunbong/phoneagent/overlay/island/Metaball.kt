package com.chunbong.phoneagent.overlay.island

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 두 원 사이의 「액체 목」(고전 메타볼)을 베지어 경로로 만든다.
 * 알약 오른쪽 끝 원(반지름 = 알약 높이/2) ↔ 결과 버블 원이 갈라지고 합쳐질 때 쓴다.
 * 반환값 = 목의 허리 폭. 반지름·spread 가 ~0 이거나 한 원이 다른 원 안에 있으면 0(그리지 않음) → 머리카락 선 방지.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Metaball.java @ 4fbf47f
 */
object Metaball {
    private const val QUARTER_TURN = 1.5707964f
    private const val HALF_TURN = 3.1415927f

    /** 원 반지름 대비 베지어 핸들 길이 — 클수록 목이 두툼하고 둥글다. */
    const val HANDLE_SIZE = 2.4f

    /** 버블 목 spread 최대(원본 PillPainter `MAX_NECK_SPREAD`). */
    const val MAX_NECK_SPREAD = 0.55f

    /** 허리 폭이 이 값보다 가늘면 그리지 않고(0), 10dp 에서 완전 불투명(StackPainter `neckAlpha`). */
    const val NECK_FADE_START_DP = 4f
    const val NECK_FULL_DP = 10f

    /**
     * 원 1(c1x,c1y,r1) ↔ 원 2(c2x,c2y,r2) 사이에 닫힌 목을 `out` 에 추가.
     * @param spread 0 = 가는 목, 1 = 원이 허락하는 최대 폭
     * @return 목의 허리 폭(px), 목이 없으면 0 (`out` 변화 없음)
     */
    fun neck(
        c1x: Float, c1y: Float, r1: Float,
        c2x: Float, c2y: Float, r2: Float,
        spread: Float,
        out: BridgePath,
    ): Float {
        val dx = c2x - c1x
        val dy = c2y - c1y
        val dist = hypot(dx, dy)
        if (r1 <= 0f || r2 <= 0f || spread <= 0.01f || dist <= abs(r1 - r2) + 0.5f) return 0f

        // 두 원이 겹칠 때 각 중심에서 본 겹침 반각. 떨어져 있으면 0.
        var overlap1 = 0f
        var overlap2 = 0f
        if (dist < r1 + r2) {
            overlap1 = overlapAngle(r1, r2, dist)
            overlap2 = overlapAngle(r2, r1, dist)
        }
        val axis = atan2(dy, dx)
        // 두 원의 공통 접선이 축에서 벗어나는 각
        val tangent = acos(clampUnit((r1 - r2) / dist))
        val open1 = (tangent - overlap1) * spread
        val open2 = ((HALF_TURN - overlap2) - tangent) * spread
        // 접촉 각: 원1 위/아래, 원2 위/아래
        val angle1 = axis + overlap1 + open1
        val angle2 = axis - overlap1 - open1
        val angle3 = axis + HALF_TURN - overlap2 - open2
        val angle4 = axis - HALF_TURN + overlap2 + open2

        val p1x = onCircle(c1x, r1, angle1, true)
        val p1y = onCircle(c1y, r1, angle1, false)
        val p2x = onCircle(c1x, r1, angle2, true)
        val p2y = onCircle(c1y, r1, angle2, false)
        val p3x = onCircle(c2x, r2, angle3, true)
        val p3y = onCircle(c2y, r2, angle3, false)
        val p4x = onCircle(c2x, r2, angle4, true)
        val p4y = onCircle(c2y, r2, angle4, false)

        val radii = r1 + r2
        val baseHandle = min(spread * HANDLE_SIZE, hypot(p3x - p1x, p3y - p1y) / radii)
        val handle = baseHandle * min(1f, dist * 2f / radii)
        val len1 = r1 * handle
        val len2 = r2 * handle
        // 제어점은 각 접촉점의 접선 위(반지름에 수직)
        val q1x = p1x + cos(angle1 - QUARTER_TURN) * len1
        val q1y = p1y + sin(angle1 - QUARTER_TURN) * len1
        val q2x = p2x + cos(angle2 + QUARTER_TURN) * len1
        val q2y = p2y + sin(angle2 + QUARTER_TURN) * len1
        val q3x = p3x + cos(angle3 + QUARTER_TURN) * len2
        val q3y = p3y + sin(angle3 + QUARTER_TURN) * len2
        val q4x = p4x + cos(angle4 - QUARTER_TURN) * len2
        val q4y = p4y + sin(angle4 - QUARTER_TURN) * len2

        out.moveTo(p1x, p1y)
        out.cubicTo(q1x, q1y, q3x, q3y, p3x, p3y)
        out.lineTo(p4x, p4y)
        out.cubicTo(q4x, q4y, q2x, q2y, p2x, p2y)
        out.close()

        // 허리 = 두 곡선의 t = 0.5 지점 거리
        val upperX = cubicMiddle(p1x, q1x, q3x, p3x)
        val upperY = cubicMiddle(p1y, q1y, q3y, p3y)
        val lowerX = cubicMiddle(p4x, q4x, q2x, p2x)
        val lowerY = cubicMiddle(p4y, q4y, q2y, p2y)
        return max(0.001f, hypot(upperX - lowerX, upperY - lowerY))
    }

    /** 알약↔버블 목 spread: 닿아 있으면 최대 0.55, 멀어질수록 줄어든다. */
    fun neckSpread(distance: Float, touching: Float, restDistance: Float, density: Float): Float {
        if (distance <= touching) return MAX_NECK_SPREAD
        val t = Easing.clamp01((distance - touching) / (restDistance - touching - 0.5f * density).coerceAtLeast(0.001f))
        return (1f - t) * MAX_NECK_SPREAD
    }

    /** 허리 폭 → 알파(4dp 미만 0, 10dp 이상 1). */
    fun neckAlpha(waistPx: Float, density: Float): Float =
        Easing.clamp01((waistPx - NECK_FADE_START_DP * density) / ((NECK_FULL_DP - NECK_FADE_START_DP) * density))

    private fun overlapAngle(ra: Float, rb: Float, d: Float): Float =
        acos(clampUnit((ra * ra + d * d - rb * rb) / (ra * 2f * d)))

    private fun cubicMiddle(a: Float, b: Float, c: Float, d: Float): Float = (a + 3f * b + 3f * c + d) / 8f

    private fun onCircle(centre: Float, radius: Float, angle: Float, horizontal: Boolean): Float =
        centre + (if (horizontal) cos(angle) else sin(angle)) * radius

    private fun clampUnit(v: Float): Float = max(-1f, min(1f, v))
}
