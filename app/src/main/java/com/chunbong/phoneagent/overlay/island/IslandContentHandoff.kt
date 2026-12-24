package com.chunbong.phoneagent.overlay.island

/**
 * 알약 ↔ 카드 공유·가역 크로스페이드 — compact 와 expanded 가 항상 합이 1 이 되게 한다.
 * 220ms 크로스페이드, compact 쪽은 380ms 까지 이어서 정리.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/ContentHandoff.java @ 4fbf47f
 */
class IslandContentHandoff(
    previous: IslandContentHandoff?,
    val expanding: Boolean,
    now: Long,
) {
    val fromExpanded: Float = previous?.expanded(now) ?: if (expanding) 0f else 1f
    private val fromCompactBlur: Float = previous?.compactBlur(now) ?: if (expanding) 0f else 1f
    private val start: Long = now
    private val duration: Long
    private val focusDuration: Long

    init {
        val crossfadeMs = Spring.paced(CROSSFADE_MS)
        val focusMs = Spring.paced(COMPACT_FOCUS_MS)
        duration = maxOf(1L, kotlin.math.round(crossfadeMs * kotlin.math.abs((if (expanding) 1f else 0f) - fromExpanded)).toLong())
        focusDuration = if (expanding) duration else maxOf(1L, kotlin.math.round(focusMs * fromCompactBlur).toLong())
    }

    fun expanded(now: Long): Float {
        val progress = Easing.easeInOut(Easing.clamp01((now - start) / duration.toFloat()))
        return Easing.lerp(fromExpanded, if (expanding) 1f else 0f, progress)
    }

    fun compact(now: Long): Float = 1f - expanded(now)

    fun compactBlur(now: Long): Float {
        val progress = Easing.easeInOut(Easing.clamp01((now - start) / focusDuration.toFloat()))
        return Easing.lerp(fromCompactBlur, if (expanding) 1f else 0f, progress)
    }

    fun finished(now: Long): Boolean = now - start >= maxOf(duration, focusDuration)

    companion object {
        const val CROSSFADE_MS = 220L
        const val COMPACT_FOCUS_MS = 380L
    }
}
