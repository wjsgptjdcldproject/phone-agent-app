package com.chunbong.phoneagent.overlay.island

/**
 * 알약·버블 안에서 들어오고 나가는 내용 한 겹 — 시작 시각·지연·가로 슬라이드.
 * 들어옴: 알파·스케일(0.8→1 easeOutBack)·슬라이드 / 나감: 축소·빠른 페이드(OUT 110ms).
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §5-4`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Layer.java @ 4fbf47f
 */
class IslandLayer(
    val text: String,
    val start: Long,
    val delay: Long = 0L,
    val outgoing: Boolean = false,
    val fromAlpha: Float = 1f,
) {
    /** -1 / +1: 왼쪽/오른쪽에서 슬라이드, 0: 슬라이드 없음. */
    var slideDir: Int = 0
        private set

    var handoff: IslandContentHandoff? = null
        private set

    fun slide(dir: Int): IslandLayer {
        slideDir = dir
        return this
    }

    /** 지금 알파에서 시작하는 나가는 복사본. */
    fun toOutgoing(now: Long, dir: Int): IslandLayer {
        val layer = IslandLayer(text, now, 0L, outgoing = true, fromAlpha = alpha(now))
        layer.slideDir = dir
        layer.handoff = handoff
        return layer
    }

    fun handoff(transition: IslandContentHandoff): IslandLayer {
        handoff = transition
        return this
    }

    /** 선형 진행도 0..1 (pace 반영). */
    fun progress(now: Long): Float {
        val p = if (outgoing) {
            (now - start) * Spring.pace() / OUT_DURATION_MS
        } else {
            ((now - start) - delay) * Spring.pace() / IN_DURATION_MS
        }
        return Easing.clamp01(p)
    }

    fun alpha(now: Long): Float {
        handoff?.let { h -> return Easing.clamp01(h.compact(now)) }
        val p = progress(now)
        return if (outgoing) fromAlpha * (1f - p) else 1f - (1f - p) * (1f - p)
    }

    fun scale(now: Long): Float {
        handoff?.let { h -> return 0.9f + 0.1f * h.compact(now) }
        val p = progress(now)
        if (outgoing) return 1f - SCALE_RANGE * p
        return IN_SCALE_FROM + (1f - IN_SCALE_FROM) * Easing.easeOutBack(p)
    }

    /** 슬라이드 거리(px)에 곱할 -1..1 비율. */
    fun offset(now: Long): Float {
        if (slideDir == 0) return 0f
        val p = progress(now)
        return if (outgoing) {
            slideDir * p
        } else {
            val eased = 1f - (1f - p) * (1f - p)
            slideDir * (1f - eased)
        }
    }

    fun finished(now: Long): Boolean =
        outgoing && (handoff?.finished(now) ?: (progress(now) >= 1f))

    fun settled(now: Long): Boolean =
        !outgoing && (handoff?.finished(now) ?: ((now - start) - delay > Spring.paced(SETTLE_MS)))

    companion object {
        const val OUT_DURATION_MS = 110f
        const val IN_DURATION_MS = 260f
        const val SETTLE_MS = 320L
        const val SCALE_RANGE = 0.12f
        const val IN_SCALE_FROM = 0.8f

        /** 문구 슬라이드 거리(dp). */
        const val SLIDE_DP = 18f
    }
}
