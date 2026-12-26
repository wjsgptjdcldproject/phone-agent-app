package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.2.0 — 스크린샷 해시 스킵(64×64 격자 FNV 64bit) · `if_none_match` 판정 정책 검증. */
class FrameHashPolicyTest {

    @Test
    fun sameImageGivesSameHashAndDifferentImageDiffers() {
        val a = FrameHashPolicy.hashOf(100, 100) { x, y -> (x + y) and 0xFF }
        val a2 = FrameHashPolicy.hashOf(100, 100) { x, y -> (x + y) and 0xFF }
        val b = FrameHashPolicy.hashOf(100, 100) { x, y -> (x * 3 + y) and 0xFF }
        assertEquals(a, a2)
        assertNotEquals(a, b)
        assertEquals(16, FrameHashPolicy.hexOf(a).length)
        assertEquals(0L, FrameHashPolicy.hashOf(0, 100) { _, _ -> 1 })
        assertEquals(0L, FrameHashPolicy.hashOf(100, 0) { _, _ -> 1 })
    }

    @Test
    fun luminanceWeightsGreenMost() {
        assertEquals(255, FrameHashPolicy.luminance(0xFFFFFFFF.toInt()))
        assertEquals(0, FrameHashPolicy.luminance(0xFF000000.toInt()))
        // 순수 초록(150/256) > 순수 빨강(77/256)
        assertTrue(FrameHashPolicy.luminance(0xFF00FF00.toInt()) > FrameHashPolicy.luminance(0xFFFF0000.toInt()))
    }

    @Test
    fun matchesIfNoneMatchAcceptsRevOrHashHexOnly() {
        val hash = FrameHashPolicy.hashOf(16, 16) { x, y -> (x * y) and 0xFF }
        val hex = FrameHashPolicy.hexOf(hash)
        assertTrue(FrameHashPolicy.matchesIfNoneMatch("7", rev = 7L, frameHash = hash))
        assertTrue(FrameHashPolicy.matchesIfNoneMatch(" $hex ", rev = 7L, frameHash = hash))
        assertTrue(FrameHashPolicy.matchesIfNoneMatch(hex.uppercase(), rev = 7L, frameHash = hash))
        assertFalse(FrameHashPolicy.matchesIfNoneMatch("8", rev = 7L, frameHash = hash))
        assertFalse(FrameHashPolicy.matchesIfNoneMatch(null, rev = 7L, frameHash = hash))
        assertFalse(FrameHashPolicy.matchesIfNoneMatch("", rev = 7L, frameHash = hash))
        assertFalse(FrameHashPolicy.matchesIfNoneMatch("deadbeef", rev = 7L, frameHash = hash))
    }

    @Test
    fun v021_revAndHashMatchersAreSeparateAndZeroHashNeverMatches() {
        val hash = FrameHashPolicy.hashOf(16, 16) { x, y -> (x * y) and 0xFF }
        assertTrue(FrameHashPolicy.matchesRev("273", 273L))
        assertTrue(FrameHashPolicy.matchesRev(" 273 ", 273L))
        assertFalse(FrameHashPolicy.matchesRev("272", 273L))
        assertFalse(FrameHashPolicy.matchesRev("", 273L))
        assertFalse(FrameHashPolicy.matchesRev(null, 273L))
        assertTrue(FrameHashPolicy.matchesHash(FrameHashPolicy.hexOf(hash), hash))
        assertTrue(FrameHashPolicy.matchesHash(FrameHashPolicy.hexOf(hash).uppercase(), hash))
        assertFalse(FrameHashPolicy.matchesHash("0000000000000000", 0L))
        assertFalse(FrameHashPolicy.matchesHash(FrameHashPolicy.hexOf(hash), 0L))
        assertFalse(FrameHashPolicy.matchesRev("273", 273L) && FrameHashPolicy.matchesHash("273", hash))
    }
}
