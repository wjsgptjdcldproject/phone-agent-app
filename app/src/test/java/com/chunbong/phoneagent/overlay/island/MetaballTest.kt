package com.chunbong.phoneagent.overlay.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Metaball.java 이식 검증 — 목(neck) 기하·허리 조건·neckAlpha. */
class MetaballTest {

    @Test
    fun neckBetweenTwoSeparateCirclesHasPositiveWaist() {
        val path = FakeBridgePath()
        val waist = Metaball.neck(0f, 0f, 15f, 50f, 0f, 15f, 0.55f, path)
        assertTrue("waist should be > 0: $waist", waist > 0f)
        assertTrue("waist should stay below diameter: $waist", waist < 30f)
        assertEquals(2, path.cubics)
        assertEquals(1, path.moves)
        assertEquals(1, path.lines)
        assertEquals(1, path.closes)
    }

    @Test
    fun zeroSpreadTouchesNothing() {
        val path = FakeBridgePath()
        assertEquals(0f, Metaball.neck(0f, 0f, 15f, 50f, 0f, 15f, 0f, path), 0f)
        assertEquals(0, path.moves)
        assertEquals(0, path.cubics)
    }

    @Test
    fun circleInsideOtherHasNoNeck() {
        val path = FakeBridgePath()
        assertEquals(0f, Metaball.neck(0f, 0f, 40f, 10f, 0f, 10f, 0.55f, path), 0f)
        assertEquals(0, path.moves)
    }

    @Test
    fun zeroRadiusHasNoNeck() {
        val path = FakeBridgePath()
        assertEquals(0f, Metaball.neck(0f, 0f, 0f, 50f, 0f, 15f, 0.55f, path), 0f)
        assertEquals(0f, Metaball.neck(0f, 0f, 15f, 50f, 0f, 0f, 0.55f, path), 0f)
    }

    @Test
    fun neckAlphaFadesThinWaists() {
        val density = 2.5f
        assertEquals(0f, Metaball.neckAlpha(4f * density - 1f, density), 0f)
        assertEquals(1f, Metaball.neckAlpha(10f * density, density), 0f)
        assertEquals(1f, Metaball.neckAlpha(12f * density, density), 0f)
        val mid = Metaball.neckAlpha(7f * density, density)
        assertTrue(mid > 0f && mid < 1f)
    }

    @Test
    fun neckSpreadShrinksWithDistance() {
        assertEquals(0.55f, Metaball.MAX_NECK_SPREAD, 0f)
        assertEquals(0.55f, Metaball.neckSpread(25f, 25f, 40f, 1f), 0f)
        val far = Metaball.neckSpread(40f, 25f, 40f, 1f)
        assertTrue(far in 0f..0.55f)
        val mid = Metaball.neckSpread(32f, 25f, 40f, 1f)
        assertTrue(mid > far)
        assertEquals(2.4f, Metaball.HANDLE_SIZE, 0f)
    }
}
