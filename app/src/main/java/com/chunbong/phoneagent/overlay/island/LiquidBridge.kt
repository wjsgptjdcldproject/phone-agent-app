package com.chunbong.phoneagent.overlay.island

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow

/**
 * 세로로 쌓인 두 도형(위=알약, 아래=카드) 사이의 액체 연결.
 *  · 연결 중: 두 도형 끝에서 접선 방향으로 퍼지고 허리는 간격이 벌어질수록 가늘어지는 모래시계(머리카락 선 금지).
 *  · `breakDistance` 에서 허리가 끊기고 남은 스텁이 짧은 감쇠 흔들림으로 도형 안으로 빨려 들어간다.
 *  · 서로 다가올 때는 거의 닿아야(`mergeDistance` < `breakDistance` — 표면장력) 합쳐지고 빠르게 부풀어 오른다.
 * 각 프레임 `update` → `bridge`(위→아래 그라디언트), `topStub`(위 색), `bottomStub`(아래 색)을 그린다.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/LiquidBridge.java @ 4fbf47f
 */
class LiquidBridge(
    val bridge: BridgePath,
    val topStub: BridgePath,
    val bottomStub: BridgePath,
) {
    var hasBridge: Boolean = false
        private set
    var hasTopStub: Boolean = false
        private set
    var hasBottomStub: Boolean = false
        private set

    /** 이 다리가 끊기는 간격(px)과, 분리된 두 도형이 다시 합쳐지는 간격(px). */
    var breakDistance: Float = 0f
    var mergeDistance: Float = 0f

    var connected: Boolean = false
        private set
    var lastWaist: Float = 0f
        private set
    var lastEvent: Int = NONE
        private set

    private var started = false
    private var connectedAt = 0L
    private var brokeAt = 0L
    private var brokeGap = 0f
    private var brokeTopHalf = 0f
    private var brokeBottomHalf = 0f

    /**
     * 다리를 한 스텝 진행하고 경로를 다시 만든다.
     *
     * @param topX 위 도형 아래 모서리의 중심 x
     * @param topY 다리가 위 도형을 떠나는 y(아래 모서리 안쪽)
     * @param topHalf 위 도형에서 다리가 쓸 수 있는 반폭
     * @param bottomX 아래 도형 위 모서리의 중심 x
     * @param bottomY 아래 도형 위 모서리의 y
     * @param bottomHalf 아래 도형에서 다리가 쓸 수 있는 반폭
     * @return [NONE] · [BROKE] · [MERGED]
     */
    fun update(
        now: Long,
        topX: Float,
        topY: Float,
        topHalf: Float,
        bottomX: Float,
        bottomY: Float,
        bottomHalf: Float,
    ): Int {
        val gap = bottomY - topY
        var event = NONE
        if (!started) {
            // 처음부터 겹쳐 있는 도형(알약에서 카드가 쏟아지는 순간)은 연결된 채로 시작
            started = true
            connected = gap < breakDistance
            connectedAt = now - MERGE_MS.toLong()
        } else if (connected && gap > breakDistance) {
            connected = false
            brokeAt = now
            brokeGap = gap
            brokeTopHalf = topHalf
            brokeBottomHalf = bottomHalf
            event = BROKE
        } else if (!connected && gap < mergeDistance) {
            connected = true
            connectedAt = now
            brokeAt = 0L
            event = MERGED
        }
        bridge.rewind()
        topStub.rewind()
        bottomStub.rewind()
        hasBridge = false
        hasTopStub = false
        hasBottomStub = false
        lastWaist = 0f
        if (connected) {
            if (gap > 0.5f && topHalf > 0.5f && bottomHalf > 0.5f) {
                buildBridge(now, topX, topY, topHalf, bottomX, bottomY, bottomHalf, gap)
            }
        } else if (brokeAt != 0L && now - brokeAt < RECOIL_MS) {
            buildStubs(now - brokeAt, topX, topY, bottomX, bottomY)
        }
        lastEvent = event
        return event
    }

    /** 다리가 부풀어 오르거나 스텁이 아직 흔들리면 true → 호출자가 프레임을 계속 그린다. */
    fun animating(now: Long): Boolean =
        (connected && now - connectedAt < MERGE_MS) || (!connected && brokeAt != 0L && now - brokeAt < RECOIL_MS)

    /** 아래 도형이 사라졌을 때 등 상태 초기화. */
    fun reset() {
        started = false
        connected = false
        brokeAt = 0L
        hasBridge = false
        hasTopStub = false
        hasBottomStub = false
        lastWaist = 0f
    }

    private fun buildBridge(
        now: Long,
        topX: Float,
        topY: Float,
        topHalf: Float,
        bottomX: Float,
        bottomY: Float,
        bottomHalf: Float,
        gap: Float,
    ) {
        val stretch = Easing.clamp01(1f - gap / breakDistance) // 1 = 맞닿음, 0 = 끊기 직전
        val grow = Easing.easeOutCubic((now - connectedAt) / MERGE_MS)
        val base = BASE_STRETCHED + (1f - BASE_STRETCHED) * stretch
        val a = topHalf * base * grow
        val b = bottomHalf * base * grow
        // 허리는 늘어날수록 가늘어지고 끊김 근처에서 더 빠르게 — 물방울이 흐르는 실처럼
        val waist = min(a, b) * stretch.toDouble().pow(1.35).toFloat()
        lastWaist = waist
        if (a < 0.5f || b < 0.5f) return
        val midX = (topX + bottomX) / 2f
        val midY = (topY + bottomY) / 2f
        val handle = gap * WAIST_HANDLE
        val p = bridge
        p.moveTo(topX - a, topY)
        p.cubicTo(topX - a + (a - waist) * FLARE, topY, midX - waist, midY - handle, midX - waist, midY)
        p.cubicTo(midX - waist, midY + handle, bottomX - b + (b - waist) * FLARE, bottomY, bottomX - b, bottomY)
        p.lineTo(bottomX + b, bottomY)
        p.cubicTo(bottomX + b - (b - waist) * FLARE, bottomY, midX + waist, midY + handle, midX + waist, midY)
        p.cubicTo(midX + waist, midY - handle, topX + a - (a - waist) * FLARE, topY, topX + a, topY)
        p.close()
        hasBridge = true
    }

    private fun buildStubs(sinceBreak: Long, topX: Float, topY: Float, bottomX: Float, bottomY: Float) {
        val wobble = (exp(-sinceBreak / RECOIL_DECAY_MS) * cos(sinceBreak / RECOIL_PERIOD_MS * 2.0 * Math.PI)).toFloat()
        if (wobble <= 0f) return // 이 구간에서는 스텁이 도형 안으로 빨려 들어가 있다
        val topLength = brokeGap * TOP_STUB_REACH * wobble
        val bottomLength = brokeGap * BOTTOM_STUB_REACH * wobble
        val topBase = brokeTopHalf * BASE_STRETCHED
        val bottomBase = min(brokeBottomHalf, brokeTopHalf) * BASE_STRETCHED
        hasTopStub = drop(topStub, topX, topY, topBase, topLength)
        hasBottomStub = drop(bottomStub, bottomX, bottomY, bottomBase, -bottomLength)
    }

    /** (x, y) 에 매달린 둥근 방울. length > 0 아래로, < 0 위로. */
    private fun drop(p: BridgePath, x: Float, y: Float, half: Float, length: Float): Boolean {
        if (abs(length) < 0.5f || half < 0.5f) return false
        val tipY = y + length
        p.moveTo(x - half, y)
        p.cubicTo(x - half * 0.45f, y, x - half * 0.38f, tipY, x, tipY)
        p.cubicTo(x + half * 0.38f, tipY, x + half * 0.45f, y, x + half, y)
        p.close()
        return true
    }

    companion object {
        const val NONE = 0
        const val BROKE = 1
        const val MERGED = 2

        /** 새 연결이 부풀어 열리는 시간(ms). */
        const val MERGE_MS = 110f

        /** 끊긴 뒤 스텁 흔들림: 감쇠 시간·주기(ms). */
        const val RECOIL_DECAY_MS = 75f
        const val RECOIL_PERIOD_MS = 190f
        const val RECOIL_MS = 420L

        /** 끊긴 직후 스텁 길이(끊긴 순간 간격 대비). */
        const val TOP_STUB_REACH = 0.7f
        const val BOTTOM_STUB_REACH = 0.5f

        /** 늘어날수록 기저가 줄어드는 비율. */
        const val BASE_STRETCHED = 0.55f

        /** 베지어 핸들: 도형 가장자리로 퍼지는 비율 · 허리를 곧게 두는 길이 비율. */
        const val FLARE = 0.62f
        const val WAIST_HANDLE = 0.28f
    }
}
