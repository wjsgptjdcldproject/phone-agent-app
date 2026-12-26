package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.13 — 작업 세션(Activity Session) 수명 정책 검증.
 *  · 세션 시작(명시 session_start / 첫 명령 자동 시작) → 다중 명령 → 유휴(60초) 중 유지 → 만료·session_end·STOP 시 종료
 *  · 세션 라벨·대기 문구·오류 한 줄·끊김 사유 문구(원문·비밀값 0)
 */
class ActivitySessionPolicyTest {

    @Test
    fun idleTimeoutDefaultsToSixtySecondsAndClampsToRange() {
        assertEquals(60_000L, ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS)
        assertTrue(ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS in ActivitySessionPolicy.MIN_IDLE_TIMEOUT_MS..ActivitySessionPolicy.MAX_IDLE_TIMEOUT_MS)
        assertEquals(60_000L, ActivitySessionPolicy.clampIdleTimeout(null))
        assertEquals(60_000L, ActivitySessionPolicy.clampIdleTimeout(0L))
        assertEquals(60_000L, ActivitySessionPolicy.clampIdleTimeout(-5L))
        assertEquals(10_000L, ActivitySessionPolicy.clampIdleTimeout(1L))
        assertEquals(90_000L, ActivitySessionPolicy.clampIdleTimeout(90_000L))
        assertEquals(300_000L, ActivitySessionPolicy.clampIdleTimeout(9_999_999L))
    }

    @Test
    fun onlyRealCommandsStartOrExtendSession() {
        for (m in listOf("open_app", "tree", "screenshot", "tap", "tap_node", "swipe", "key", "type_text", "long_press", "session_start")) {
            assertTrue(m, ActivitySessionPolicy.isSessionCommand(m))
        }
        for (m in listOf("hello", "status", "stop", "session_status", "session_end")) {
            assertFalse(m, ActivitySessionPolicy.isSessionCommand(m))
        }
    }

    @Test
    fun labelsAreSanitizedAndTextsAreOneLine() {
        assertEquals("당근 UI 탐색", ActivitySessionPolicy.sanitizeLabel("  당근 \n UI\t탐색 "))
        assertEquals("", ActivitySessionPolicy.sanitizeLabel("   "))
        assertEquals("", ActivitySessionPolicy.sanitizeLabel(null))
        assertEquals(ActivitySessionPolicy.MAX_LABEL_LENGTH, ActivitySessionPolicy.sanitizeLabel("가".repeat(40)).length)
        assertFalse(ActivitySessionPolicy.sanitizeLabel("a{b}c").contains('{'))
        assertFalse(ActivitySessionPolicy.sanitizeLabel("줄\n바꿈").contains('\n'))

        // 대기 문구 — 라벨 없으면 `춘봉 작업 중 · 12초`, 있으면 라벨 + 경과 초
        assertEquals("춘봉 작업 중 · 12초", ActivitySessionPolicy.waitingText("", 12))
        assertEquals("춘봉 작업 중 · 0초", ActivitySessionPolicy.waitingText("", 0))
        assertEquals("당근 UI 탐색 · 12초", ActivitySessionPolicy.waitingText("당근 UI 탐색", 12))
        val longLabel = ActivitySessionPolicy.waitingText("가나다라마바사아자차카타파하", 5)
        assertTrue(longLabel.endsWith("… · 5초"))
        assertTrue(longLabel.length < "가나다라마바사아자차카타파하".length + 6)

        assertEquals("작업 시작 · 당근 UI 탐색", ActivitySessionPolicy.startText("당근 UI 탐색"))
        assertEquals("작업 시작", ActivitySessionPolicy.startText(null))
        assertEquals("작업 시작", ActivitySessionPolicy.startText("   "))

        // 오류 한 줄
        assertEquals("오류 · 민감 화면", ActivitySessionPolicy.errorText("민감 화면"))
        assertEquals("오류 · 다시 시도", ActivitySessionPolicy.errorText(""))
        assertEquals("오류 · 다시 시도", ActivitySessionPolicy.errorText(null))
        assertFalse(ActivitySessionPolicy.errorText("민감 화면").contains('\n'))
    }

    @Test
    fun disconnectReasonIsHonestlyDistinguished() {
        assertEquals("응답 시간 초과", ActivitySessionPolicy.disconnectReasonText("pong_timeout"))
        assertEquals("다른 연결로 교체", ActivitySessionPolicy.disconnectReasonText("replaced"))
        assertEquals("인증 실패", ActivitySessionPolicy.disconnectReasonText("auth_failed"))
        assertEquals("네트워크 없음", ActivitySessionPolicy.disconnectReasonText("socketexception"))
        assertEquals("네트워크 없음", ActivitySessionPolicy.disconnectReasonText("unknownhostexception"))
        assertEquals("연결 시간 초과", ActivitySessionPolicy.disconnectReasonText("timeout"))
        assertEquals("연결 종료", ActivitySessionPolicy.disconnectReasonText("client_closed"))
        assertEquals("브리지 종료", ActivitySessionPolicy.disconnectReasonText("server_stop"))
        assertEquals("연결 유실", ActivitySessionPolicy.disconnectReasonText("weird_unknown"))
        assertEquals("연결 유실", ActivitySessionPolicy.disconnectReasonText(null))
        assertEquals("연결 끊김 · 응답 시간 초과", ActivitySessionPolicy.disconnectedText("pong_timeout"))
        assertEquals("연결 끊김 · 다른 연결로 교체", ActivitySessionPolicy.disconnectedText("replaced"))
    }

    @Test
    fun firstCommandAutoStartsSessionAndCommandsExtendIdleWindow() {
        val s = ActivitySession()
        assertFalse(s.active)
        val t0 = 1_000_000L

        // 첫 명령 → 자동 시작(라벨 없음 · 기본 60초)
        assertTrue("첫 명령은 세션을 새로 시작한다", s.touch(t0))
        assertTrue(s.active)
        assertEquals("", s.label)
        assertEquals(t0, s.startedAtMs)
        assertEquals(t0 + 60_000L, s.idleUntilMs)
        assertEquals(1, s.commandCount)

        // 유휴 중 유지 — 60초 직전까지는 살아 있다
        assertFalse(s.isExpired(t0 + 59_999L))
        assertEquals(60_000L, s.remainingMs(t0))
        assertEquals(45_000L, s.remainingMs(t0 + 15_000L))
        assertEquals(0L, s.elapsedSeconds(t0 + 999L))

        // 50초 뒤 두 번째 명령 → 시작 시각 유지 · 유휴 마감 연장
        assertFalse("이미 활성이면 새로 시작하지 않는다", s.touch(t0 + 50_000L))
        assertEquals(t0, s.startedAtMs)
        assertEquals(t0 + 110_000L, s.idleUntilMs)
        assertEquals(2, s.commandCount)
        assertFalse(s.isExpired(t0 + 109_999L))
        assertTrue(s.isExpired(t0 + 110_000L))
        assertEquals(12L, s.elapsedSeconds(t0 + 62_000L))
        assertEquals("춘봉 작업 중 · 12초", s.waitingText(t0 + 62_000L))

        // 종료 → 대기 상태 0
        assertTrue(s.end())
        assertFalse(s.active)
        assertEquals(0L, s.idleUntilMs)
        assertEquals(0L, s.remainingMs(t0 + 62_000L))
        assertEquals(0L, s.elapsedSeconds(t0 + 62_000L))
        assertFalse(s.isExpired(t0 + 9_999_999L))
        assertFalse("이미 끝난 세션은 다시 끝나지 않는다", s.end())

        // 종료 뒤 첫 명령 → 새 세션
        assertTrue(s.touch(t0 + 200_000L))
        assertEquals(t0 + 200_000L, s.startedAtMs)
        assertEquals(1, s.commandCount)
    }

    @Test
    fun explicitStartSetsLabelAndIdleTimeoutAndRestartKeepsStart() {
        val s = ActivitySession()
        val t0 = 0L
        assertTrue(s.start(t0, label = "  당근 UI 탐색 ", idleTimeoutMs = 90_000L))
        assertEquals("당근 UI 탐색", s.label)
        assertEquals(90_000L, s.idleTimeoutMs)
        assertEquals(t0 + 90_000L, s.idleUntilMs)
        assertEquals(1, s.commandCount)

        // 다시 session_start — 라벨·시작 시각 유지, 유휴만 연장
        assertFalse(s.start(t0 + 30_000L, label = null, idleTimeoutMs = null))
        assertEquals("당근 UI 탐색", s.label)
        assertEquals(t0, s.startedAtMs)
        assertEquals(t0 + 30_000L + 90_000L, s.idleUntilMs)
        assertEquals(2, s.commandCount)

        // 라벨·유휴 시간 변경
        s.start(t0 + 40_000L, label = "당근 채팅 확인", idleTimeoutMs = 20_000L)
        assertEquals("당근 채팅 확인", s.label)
        assertEquals(20_000L, s.idleTimeoutMs)
        assertEquals(t0 + 60_000L, s.idleUntilMs)

        // 자동 시작은 기본 60초 · 이전 라벨을 물려받지 않는다
        s.end()
        assertTrue(s.touch(t0 + 100_000L))
        assertEquals("", s.label)
        assertEquals(60_000L, s.idleTimeoutMs)
    }

    @Test
    fun snapshotReflectsActiveAndInactiveState() {
        val s = ActivitySession()
        val t0 = 5_000L
        val idle = s.snapshot()
        assertFalse(idle.active)
        assertEquals(0L, idle.idleUntilMs)
        assertEquals(ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS, idle.idleTimeoutMs)
        s.start(t0, label = "당근", idleTimeoutMs = 30_000L)
        val snap = s.snapshot()
        assertTrue(snap.active)
        assertEquals("당근", snap.label)
        assertEquals(t0, snap.startedAtMs)
        assertEquals(t0 + 30_000L, snap.idleUntilMs)
        assertEquals(30_000L, snap.idleTimeoutMs)
        assertEquals(1, snap.commandCount)
        s.end()
        val ended = s.snapshot()
        assertFalse(ended.active)
        assertEquals(0L, ended.idleUntilMs)
    }
}
