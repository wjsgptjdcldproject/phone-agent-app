package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.2.0 — 세션 토글 고속 모드(session_start.fast_mode) · stream_* 메서드의 세션 규칙 · UI 스냅샷 표시. */
class SessionFastModeTest {

    @Test
    fun sessionFastModeToggleLivesOnlyForThatSession() {
        val s = ActivitySession()
        assertNull(s.fastMode)
        // 세션 시작 + fast_mode=true
        s.start(now = 1_000L, label = "당근 UI 탐색", idleTimeoutMs = 60_000L, fastMode = true)
        assertTrue(s.active)
        assertEquals(true, s.fastMode)
        assertEquals(true, s.snapshot().fastMode)
        // 명령이 세션을 연장해도 세션 토글 유지(touch 는 fastMode 를 건드리지 않는다)
        s.touch(2_000L)
        assertEquals(true, s.fastMode)
        // 명시적으로 false 로 끌 수 있다
        s.start(now = 3_000L, fastMode = false)
        assertEquals(false, s.fastMode)
        // 세션 종료 → 토글 사라짐(설정 값으로 복귀)
        s.end()
        assertNull(s.fastMode)
        assertNull(s.snapshot().fastMode)
        // 새 세션은 토글 없이 시작(null)
        s.start(now = 5_000L, label = null, idleTimeoutMs = null, fastMode = null)
        assertNull(s.fastMode)
    }

    @Test
    fun streamStateAndStopDoNotStartSessionsButStreamStartDoes() {
        for (m in listOf("stream_state", "stream_stop", "session_status", "session_end", "hello", "status", "stop")) {
            assertFalse(m, ActivitySessionPolicy.isSessionCommand(m))
        }
        assertTrue(ActivitySessionPolicy.isSessionCommand("stream_start"))
        assertTrue(ActivitySessionPolicy.isSessionCommand("tap_node"))
        assertTrue(ActivitySessionPolicy.isSessionCommand("tree"))
    }

    @Test
    fun uiSnapshotFastModeLabels() {
        assertFalse(UiSnapshot().fastMode)
        assertFalse(UiSnapshot().streamActive)
        assertEquals("꺼짐 · 리드 250ms", UiSnapshotPolicy.fastModeLabel(UiSnapshot(fastMode = false)))
        assertEquals("켜짐 · 리드 80ms", UiSnapshotPolicy.fastModeLabel(UiSnapshot(fastMode = true)))
        assertEquals("꺼짐", UiSnapshotPolicy.streamLabel(UiSnapshot(streamActive = false)))
        assertEquals("구독 중 · 변화 diff 푸시", UiSnapshotPolicy.streamLabel(UiSnapshot(streamActive = true)))
    }

    @Test
    fun streamMethodsAreInProtocolAndLabelsExist() {
        assertTrue("stream_start" in Protocol.METHODS)
        assertTrue("stream_stop" in Protocol.METHODS)
        assertTrue("stream_state" in Protocol.METHODS)
        assertEquals("화면 변화 감시 시작", CommandLabelPolicy.commandLabel("stream_start"))
        assertEquals("화면 변화 감시 중지", CommandLabelPolicy.commandLabel("stream_stop"))
        assertEquals("화면 변화 감시 상태", CommandLabelPolicy.commandLabel("stream_state"))
    }
}
