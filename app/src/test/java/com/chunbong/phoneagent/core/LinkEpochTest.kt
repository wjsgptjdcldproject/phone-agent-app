package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A09 — 연결 세대(epoch): 재연결 전후의 응답·상태 콜백이 섞이지 않는다.
 */
class LinkEpochPolicyTest {

    @Test
    fun frameIsCurrentOnlyForTheCurrentEpoch() {
        assertTrue(ConnectionEpochPolicy.isCurrent(3L, 3L))
        assertFalse(ConnectionEpochPolicy.isCurrent(2L, 3L))
        assertFalse(ConnectionEpochPolicy.isCurrent(4L, 3L))
        assertFalse(ConnectionEpochPolicy.isCurrent(3L, null))
    }

    @Test
    fun staleStateEventsAreDroppedInOrder() {
        assertFalse(ConnectionEpochPolicy.shouldApplyState(eventEpoch = 2L, lastAppliedEpoch = 3L))
        assertTrue(ConnectionEpochPolicy.shouldApplyState(eventEpoch = 3L, lastAppliedEpoch = 3L))
        assertTrue(ConnectionEpochPolicy.shouldApplyState(eventEpoch = 4L, lastAppliedEpoch = 3L))
        assertTrue(ConnectionEpochPolicy.shouldApplyState(eventEpoch = 1L, lastAppliedEpoch = -1L))
    }

    @Test
    fun sendIsAllowedOnlyForAuthedCurrentEpoch() {
        assertTrue(ConnectionEpochPolicy.maySend(requestEpoch = 3L, authedEpoch = 3L, currentEpoch = 3L))
        assertFalse(ConnectionEpochPolicy.maySend(requestEpoch = 2L, authedEpoch = 3L, currentEpoch = 3L))
        assertFalse(ConnectionEpochPolicy.maySend(requestEpoch = 3L, authedEpoch = 3L, currentEpoch = 4L))
        assertFalse(ConnectionEpochPolicy.maySend(requestEpoch = -1L, authedEpoch = -1L, currentEpoch = -1L))
    }
}

class LinkEpochTrackerTest {

    @Test
    fun reconnectingInvalidatesThePreviousEpochsAuthedAndSendRights() {
        val t = LinkEpochTracker()
        val a = t.openNew()
        assertEquals(1L, a)
        assertTrue(t.markAuthed(a))
        assertTrue(t.maySend(a))

        // 재연결 — 새 세대. 옛 세대의 인증·전송 권한은 즉시 무효가 된다.
        val b = t.openNew()
        assertEquals(2L, b)
        assertFalse(t.isAuthed(a))
        assertFalse(t.maySend(a))
        assertFalse(t.isAuthed(b))
        assertFalse(t.maySend(b))

        // 옛 세대의 늦은 인증·종료 콜백은 아무것도 바꾸지 못한다.
        assertFalse(t.markAuthed(a))
        assertFalse(t.markClosed(a))
        assertFalse(t.maySend(a))

        assertTrue(t.markAuthed(b))
        assertTrue(t.maySend(b))
        assertEquals(2L, t.current)
        assertEquals(2L, t.authed)
    }

    @Test
    fun closingTheCurrentEpochClearsAuth() {
        val t = LinkEpochTracker()
        val e = t.openNew()
        assertTrue(t.markAuthed(e))
        assertTrue(t.markClosed(e))
        assertFalse(t.maySend(e))
        assertFalse(t.isAuthed(e))
    }

    @Test
    fun epochsAreMonotonicAcrossManyReconnects() {
        val t = LinkEpochTracker()
        val seen = (1..5).map { t.openNew() }
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), seen)
        // 마지막 세대만 인증 가능
        assertTrue(t.markAuthed(5L))
        assertFalse(t.markAuthed(4L))
        assertTrue(t.maySend(5L))
    }
}
