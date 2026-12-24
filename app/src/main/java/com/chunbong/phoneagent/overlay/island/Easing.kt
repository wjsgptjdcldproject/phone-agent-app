package com.chunbong.phoneagent.overlay.island

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sign

/**
 * 아일랜드 애니메이션이 함께 쓰는 순수 float 수학.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Easing.java @ 4fbf47f
 */
object Easing {
    fun clamp01(v: Float): Float = when {
        v < 0f -> 0f
        v > 1f -> 1f
        else -> v
    }

    fun lerp(from: Float, to: Float, t: Float): Float = (to - from) * t + from

    /** 부드러운 시작과 끝(3차 in-out). */
    fun easeInOut(t: Float): Float {
        val x = clamp01(t)
        return if (x < 0.5f) 4f * x * x * x else 1f - ((-2f * x + 2f).toDouble().pow(3.0) / 2.0).toFloat()
    }

    /** 빠르게 시작해 끝에서 느려짐(3차 ease-out). */
    fun easeOutCubic(t: Float): Float {
        val inv = 1f - clamp01(t)
        return 1f - inv * inv * inv
    }

    /** 살짝 오버슈트(1.25) 후 1 에 안착. */
    fun easeOutBack(t: Float): Float {
        val overshoot = 1.25f
        val c3 = overshoot + 1f
        val u = clamp01(t) - 1f
        return c3 * u * u * u + 1f + overshoot * u * u
    }

    /** 고무줄 저항 — 처음엔 손가락을 따라가다 limit 에 수렴. */
    fun rubber(distance: Float, limit: Float): Float {
        val magnitude = abs(distance)
        val stretched = (1f - 1f / (0.55f * magnitude / limit + 1f)) * limit
        return sign(distance) * stretched
    }

    /** 글로우 블롭 감쇠(가운데 1, 반지름 55%에서 ≈0.41, 림에서 0). r ∈ 0..1. */
    fun blobFalloff(r: Float): Float {
        val q = 1f - r * r
        return exp(-0.565f * r * r) * q * q
    }
}
