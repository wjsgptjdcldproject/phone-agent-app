package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.Guardrails

/**
 * 화면 액션 레이트리밋(기본 30회/분) — 슬라이딩 윈도. 순수 Kotlin.
 */
class RateLimiter(
    private val maxActions: Int = Guardrails.RATE_LIMIT_ACTIONS,
    private val windowMs: Long = Guardrails.RATE_LIMIT_WINDOW_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(now: Long = clock()): Boolean {
        evict(now)
        if (timestamps.size >= maxActions) return false
        timestamps.addLast(now)
        return true
    }

    @Synchronized
    fun remaining(now: Long = clock()): Int {
        evict(now)
        return (maxActions - timestamps.size).coerceAtLeast(0)
    }

    @Synchronized
    fun reset() = timestamps.clear()

    private fun evict(now: Long) {
        while (timestamps.isNotEmpty() && now - timestamps.first() >= windowMs) {
            timestamps.removeFirst()
        }
    }
}
