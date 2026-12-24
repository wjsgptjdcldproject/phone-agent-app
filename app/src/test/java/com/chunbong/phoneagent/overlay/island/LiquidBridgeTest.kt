package com.chunbong.phoneagent.overlay.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 기록용 가짜 경로 — 정점·명령을 세어 다리·스텁 생성을 검증한다. */
class FakeBridgePath : BridgePath {
    var moves = 0
    var lines = 0
    var cubics = 0
    var closes = 0
    var rewinds = 0
    val xs = ArrayList<Float>()

    override fun rewind() {
        rewinds++
        moves = 0; lines = 0; cubics = 0; closes = 0; xs.clear()
    }

    override fun moveTo(x: Float, y: Float) {
        moves++; xs.add(x)
    }

    override fun lineTo(x: Float, y: Float) {
        lines++; xs.add(x)
    }

    override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        cubics++; xs.add(x3)
    }

    override fun close() {
        closes++
    }
}

/** LiquidBridge.java 이식 검증 — BROKE → MERGED 히스테리시스·스텁·허리. */
class LiquidBridgeTest {

    private fun newBridge(): Triple<LiquidBridge, FakeBridgePath, FakeBridgePath> {
        val b = FakeBridgePath()
        val t = FakeBridgePath()
        val bt = FakeBridgePath()
        return Triple(LiquidBridge(b, t, bt), t, bt)
    }

    @Test
    fun overlappingShapesStartConnectedAndDrawBridge() {
        val (bridge, _, _) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        val event = bridge.update(now = 0L, topX = 500f, topY = 100f, topHalf = 40f, bottomX = 500f, bottomY = 110f, bottomHalf = 60f)
        assertEquals(LiquidBridge.NONE, event)
        assertTrue(bridge.connected)
        assertTrue(bridge.hasBridge)
        assertTrue(bridge.lastWaist > 0f)
    }

    @Test
    fun breaksBeyondBreakDistanceAndLeavesStubs() {
        val (bridge, topStub, bottomStub) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        bridge.update(0L, 500f, 100f, 40f, 500f, 110f, 60f)
        val event = bridge.update(100L, 500f, 100f, 40f, 500f, 180f, 60f) // gap 80 > 65
        assertEquals(LiquidBridge.BROKE, event)
        assertFalse(bridge.connected)
        assertFalse(bridge.hasBridge)
        assertTrue(bridge.animating(100L))
        // 끊긴 직후 스텁(wobble=1) → top/bottom drop 그려짐
        assertTrue(bridge.hasTopStub)
        assertTrue(bridge.hasBottomStub)
        assertTrue(topStub.moves == 1)
        assertTrue(bottomStub.moves == 1)
    }

    @Test
    fun stubsDisappearAfterRecoilWindow() {
        val (bridge, _, _) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        bridge.update(0L, 500f, 100f, 40f, 500f, 110f, 60f)
        bridge.update(100L, 500f, 100f, 40f, 500f, 180f, 60f)
        val late = 100L + LiquidBridge.RECOIL_MS + 1
        bridge.update(late, 500f, 100f, 40f, 500f, 180f, 60f)
        assertFalse(bridge.hasTopStub)
        assertFalse(bridge.hasBottomStub)
        assertFalse(bridge.animating(late))
    }

    @Test
    fun hysteresisMergesOnlyBelowMergeDistance() {
        val (bridge, _, _) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        bridge.update(0L, 500f, 100f, 40f, 500f, 110f, 60f)
        bridge.update(100L, 500f, 100f, 40f, 500f, 180f, 60f) // break
        // 40 (merge < 40 < break) → 여전히 끊김, 이벤트 없음
        assertEquals(LiquidBridge.NONE, bridge.update(200L, 500f, 100f, 40f, 500f, 140f, 60f))
        assertFalse(bridge.connected)
        // 15 < 20 → MERGED
        assertEquals(LiquidBridge.MERGED, bridge.update(300L, 500f, 100f, 40f, 500f, 115f, 60f))
        assertTrue(bridge.connected)
        assertTrue(bridge.animating(300L))
        // 110ms 뒤 부풀어 열림 → 다리 그려짐
        bridge.update(300L + 110L, 500f, 100f, 40f, 500f, 115f, 60f)
        assertTrue(bridge.hasBridge)
        assertFalse(bridge.animating(300L + 110L))
    }

    @Test
    fun waistThinsAsGapGrows() {
        val (bridge, _, _) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        bridge.update(0L, 500f, 100f, 40f, 500f, 120f, 60f)
        bridge.update(200L, 500f, 100f, 40f, 500f, 120f, 60f)
        val narrow = bridge.lastWaist
        bridge.update(300L, 500f, 100f, 40f, 500f, 160f, 60f)
        val wide = bridge.lastWaist
        assertTrue("waist at gap 60 ($wide) should be thinner than gap 20 ($narrow)", wide < narrow)
        assertTrue(wide > 0f)
    }

    @Test
    fun resetClearsState() {
        val (bridge, _, _) = newBridge()
        bridge.breakDistance = 65f
        bridge.mergeDistance = 20f
        bridge.update(0L, 500f, 100f, 40f, 500f, 110f, 60f)
        bridge.reset()
        assertFalse(bridge.connected)
        assertFalse(bridge.hasBridge)
        assertEquals(0f, bridge.lastWaist, 0f)
    }

    @Test
    fun constantsMatchDeepDive() {
        assertEquals(110f, LiquidBridge.MERGE_MS, 0f)
        assertEquals(75f, LiquidBridge.RECOIL_DECAY_MS, 0f)
        assertEquals(190f, LiquidBridge.RECOIL_PERIOD_MS, 0f)
        assertEquals(420L, LiquidBridge.RECOIL_MS)
        assertEquals(0.7f, LiquidBridge.TOP_STUB_REACH, 0f)
        assertEquals(0.5f, LiquidBridge.BOTTOM_STUB_REACH, 0f)
        assertEquals(0.55f, LiquidBridge.BASE_STRETCHED, 0f)
        assertEquals(0.62f, LiquidBridge.FLARE, 0f)
        assertEquals(0.28f, LiquidBridge.WAIST_HANDLE, 0f)
    }
}
