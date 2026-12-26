package com.chunbong.phoneagent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.9 A27 — FLAG_KEEP_SCREEN_ON desired/applied 분리 추적 검증.
 * updateViewLayout 실패 뒤 같은 값으로 다시 불러도 재시도되어야 한다.
 */
class KeepScreenOnTrackerTest {

    @Test
    fun desiredChangeNeedsApplyAndOnlySuccessCommits() {
        val t = KeepScreenOnTracker()
        assertFalse(t.needsApply())

        t.setDesired(true)
        assertTrue(t.needsApply())

        // updateViewLayout 실패 — applied 는 그대로 → 같은 값으로 다시 불러도 재시도 대상
        t.onApplied(success = false)
        assertFalse(t.applied)
        assertTrue(t.needsApply())
        t.setDesired(true)
        assertTrue(t.needsApply())

        // 재시도 성공 → applied = desired
        t.onApplied(success = true)
        assertTrue(t.applied)
        assertFalse(t.needsApply())
    }

    @Test
    fun desiredOffAlsoNeedsApplyAndCommitsOnSuccess() {
        val t = KeepScreenOnTracker()
        t.setDesired(true)
        t.onApplied(true)

        t.setDesired(false)
        assertTrue(t.needsApply())
        t.onApplied(success = false)
        assertTrue(t.applied) // 실패하면 해제도 확정하지 않는다
        assertTrue(t.needsApply())
        t.onApplied(success = true)
        assertFalse(t.applied)
        assertFalse(t.needsApply())
    }

    @Test
    fun windowRemovalResetsAppliedAndKeepsDesired() {
        val t = KeepScreenOnTracker()
        t.setDesired(true)
        t.onApplied(true)
        assertFalse(t.needsApply())

        // 창 제거(또는 addView 실패) — 플래그는 사라졌지만 원하는 값은 유지
        t.onWindowRemoved()
        assertFalse(t.applied)
        assertTrue(t.desired)
        assertTrue(t.needsApply())

        // 다시 붙은 창에 반영 성공
        t.onApplied(true)
        assertTrue(t.applied)
        assertFalse(t.needsApply())
    }

    @Test
    fun repeatWithSameValueAfterFailureStillRetries() {
        val t = KeepScreenOnTracker()
        t.setDesired(true)
        t.onApplied(false)
        // v0.1.8 은 여기서 조기 반환해 영원히 재시도하지 않았다
        repeat(3) {
            assertTrue(t.needsApply())
            t.onApplied(false)
        }
        assertTrue(t.needsApply())
        t.onApplied(true)
        assertFalse(t.needsApply())
    }
}
