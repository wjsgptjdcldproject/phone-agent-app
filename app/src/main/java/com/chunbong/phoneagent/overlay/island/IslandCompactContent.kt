package com.chunbong.phoneagent.overlay.island

import kotlin.math.max
import kotlin.math.min

/**
 * 알약 내용 배치 계산(순수) — 카메라 홀을 가운데 두고 **홀 좌측 = 아바타 / 홀 우측 = 문구**.
 * 홀 대칭 폭 공식: `holeD + (holeGap + extra + max(leading, trail) + padding) × 2`
 * (양쪽에 더 넓은 쪽 폭을 똑같이 줘서 홀 중심 대칭 유지), `minPillW ≤ width ≤ maxPillW`.
 * 홀이 없으면 `padding×2 + leading + innerGap + trailing`.
 * 실측할 값: 상태바 아이콘 실제 x(시계 왼쪽 경계 여유)는 `[미확인 17]`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/CompactContent.java @ 4fbf47f (적응 이식)
 */
class IslandCompactContent(private val m: IslandMetrics) {

    /** 문구(뒤쪽)에 허용되는 최대 폭. */
    fun maxTrailingWidth(leadingWidth: Float = m.leadSize): Float {
        val minWidth = m.dp(MIN_TRAILING_DP)
        return if (m.holeD > 0f) {
            max(minWidth, ((m.maxPillW - m.holeD) / 2f - m.holeGap) - m.padding - holeClearance(leadingWidth))
        } else {
            max(minWidth, (m.maxPillW - m.padding * 2f) - leadingWidth - m.innerGap)
        }
    }

    /** 홀 여백 보정(0~16dp). */
    fun holeClearance(leadingWidth: Float = m.leadSize): Float {
        if (m.holeD <= 0f) return 0f
        val spare = (m.maxPillW - m.holeD) / 2f - m.holeGap - m.padding - max(leadingWidth, m.dp(MIN_TRAILING_DP))
        return max(0f, min(m.holeTextPadding, spare))
    }

    /** 문구 폭 trailW(px)를 가진 내용의 알약 원하는 폭(px). */
    fun desiredWidth(leadingWidth: Float, trailW: Float): Float {
        val width: Float = if (m.holeD > 0f) {
            // 양쪽에 더 넓은 쪽 폭을 똑같이 → 홀 중심 대칭
            val side = max(leadingWidth, trailW)
            val extra = if (trailW > 0f) holeClearance(leadingWidth) else 0f
            m.holeD + (m.holeGap + extra + side + m.padding) * 2f
        } else {
            (if (trailW > 0f) m.innerGap + trailW else 0f) + m.padding * 2f + leadingWidth
        }
        return max(m.minPillW, min(width, m.maxPillW))
    }

    companion object {
        /** 문구가 찌그러질 수 있는 최소 폭. */
        const val MIN_TRAILING_DP = 20f
    }
}
