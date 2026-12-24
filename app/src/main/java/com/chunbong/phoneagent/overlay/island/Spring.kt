package com.chunbong.phoneagent.overlay.island

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1차원 감쇠 스프링 — 아일랜드의 모든 움직임(크기·위치·알파·스케일…)을 구동한다.
 *
 * `x = value - target` 으로 두면 `x'' = -2·ζ·ω·x' − ω²·x`
 *  · `ω = 2π / response` (response = 비감쇠 진동 주기(초), 작을수록 빠름)
 *  · `ζ` = 감쇠비 (<1 오버슈트·링잉, 1 임계감쇠, >1 오버슈트 없음)
 *
 * 수치 적분이 아니라 세 영역의 **닫힌 해**로 계산하므로 어떤 프레임 간격에서도 안정적이다(dt 상한 64ms).
 * 변위·속도가 모두 임계 아래로 떨어지면 target 으로 스냅하고 `isAtRest` 를 세운다 → 프레임 루프 종료(배터리 절약).
 * 메인 스레드 전용.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Spring.java @ 4fbf47f
 */
class Spring(initial: Float, response: Float, dampingRatio: Float) {
    private var omega: Double = 0.0
    private var zeta: Double = 0.0
    private var target: Float = initial
    private var value: Float = initial
    private var velocity: Float = 0f
    private var valueThreshold: Float = DEFAULT_VALUE_THRESHOLD
    var isAtRest: Boolean = true
        private set
    private var pacedSpring: Boolean = true

    private var nextOffset: Double = 0.0
    private var nextSpeed: Double = 0.0

    init {
        setParams(response, dampingRatio)
    }

    /** 현재 값·속도를 유지한 채 강성·감쇠만 바꾼다. */
    fun setParams(response: Float, dampingRatio: Float): Spring {
        omega = 2.0 * Math.PI / max(MIN_RESPONSE, response.toDouble())
        zeta = max(MIN_DAMPING_RATIO, dampingRatio.toDouble())
        return this
    }

    /** 전역 애니메이션 속도(pace)를 따르지 않고 자기 속도로 둔다. */
    fun steady(): Spring {
        pacedSpring = false
        return this
    }

    fun setValueThreshold(threshold: Float): Spring {
        valueThreshold = threshold
        return this
    }

    fun value(): Float = value
    fun velocity(): Float = velocity
    fun target(): Float = target

    /** 새 target 으로 깨운다. 이미 그 target 에서 쉬고 있으면 아무 일도 없다. */
    fun animateTo(newTarget: Float) {
        if (isAtRest && newTarget == target) return
        target = newTarget
        isAtRest = false
    }

    fun animateTo(newTarget: Float, response: Float, dampingRatio: Float) {
        setParams(response, dampingRatio)
        animateTo(newTarget)
    }

    fun animateTo(newTarget: Float, motion: Motion) {
        animateTo(newTarget, motion.response, motion.damping)
    }

    /** 속도 킥(값 단위/초). 바운스에 쓴다. */
    fun impulse(addVelocity: Float) {
        velocity += addVelocity
        isAtRest = false
    }

    /** 즉시 v 로 점프하고 멈춘다. */
    fun snapTo(v: Float) {
        value = v
        target = v
        velocity = 0f
        isAtRest = true
    }

    /**
     * 시뮬레이션 한 스텝.
     * @param dtSeconds 이전 스텝 이후 경과(초). 음수는 0, 긴 프레임은 64ms 로 자른다.
     * @return 아직 움직이면 true, 쉬면 false
     */
    fun step(dtSeconds: Float): Boolean {
        if (isAtRest) return false
        val dt = min(max(dtSeconds.toDouble(), 0.0), MAX_STEP_SECONDS) * (if (pacedSpring) pace().toDouble() else 1.0)
        val offset = (value - target).toDouble()
        val v0 = velocity.toDouble()
        when {
            zeta > 1.0 -> evolveOverdamped(offset, v0, dt)
            zeta < 1.0 -> evolveUnderdamped(offset, v0, dt)
            else -> evolveCritical(offset, v0, dt)
        }
        value = (target + nextOffset).toFloat()
        velocity = nextSpeed.toFloat()
        val moving = abs(nextOffset) >= valueThreshold || abs(nextSpeed) >= valueThreshold * FRAMES_PER_SECOND
        if (!moving) snapTo(target)
        return moving
    }

    private fun evolveOverdamped(x0: Double, v0: Double, dt: Double) {
        val spread = omega * sqrt(zeta * zeta - 1.0)
        val slow = -zeta * omega + spread
        val fast = -zeta * omega - spread
        val slowWeight = (fast * x0 - v0) / (fast - slow)
        val fastWeight = x0 - slowWeight
        val slowDecay = exp(slow * dt)
        val fastDecay = exp(fast * dt)
        nextOffset = fastWeight * fastDecay + slowWeight * slowDecay
        nextSpeed = fastWeight * fast * fastDecay + slowWeight * slow * slowDecay
    }

    private fun evolveUnderdamped(x0: Double, v0: Double, dt: Double) {
        val damped = omega * sqrt(1.0 - zeta * zeta)
        val rate = zeta * omega
        val sinWeight = (rate * x0 + v0) / damped
        val envelope = exp(-rate * dt)
        val c = cos(damped * dt)
        val s = sin(damped * dt)
        nextOffset = envelope * (x0 * c + sinWeight * s)
        nextSpeed = -rate * nextOffset + envelope * (damped * sinWeight * c - damped * x0 * s)
    }

    private fun evolveCritical(x0: Double, v0: Double, dt: Double) {
        val slope = omega * x0 + v0
        val decay = exp(-omega * dt)
        val line = x0 + slope * dt
        nextOffset = line * decay
        nextSpeed = slope * decay - omega * nextOffset
    }

    companion object {
        private const val DEFAULT_VALUE_THRESHOLD = 0.5f
        private const val MIN_RESPONSE = 0.016
        private const val MIN_DAMPING_RATIO = 0.05
        private const val MAX_STEP_SECONDS = 0.064
        private const val FRAMES_PER_SECOND = 60.0f
        const val MIN_PACE = 0.5f
        const val MAX_PACE = 2.0f

        @Volatile
        private var paceValue: Float = 1.0f

        /** 전역 모션 속도(디자인 탭 「모션 속도 50~200%」). */
        fun setPace(speed: Float) {
            paceValue = speed.coerceIn(MIN_PACE, MAX_PACE)
        }

        fun pace(): Float = paceValue

        /** 스프링과 같은 시계로 도는 지연(ms)을 pace 에 맞춰 줄인다. */
        fun paced(ms: Long): Long = Math.round(ms / paceValue.toDouble())

        /** 테스트 격리용 — pace 를 기본 1.0 으로 되돌린다. */
        fun resetPace() {
            paceValue = 1.0f
        }
    }
}
