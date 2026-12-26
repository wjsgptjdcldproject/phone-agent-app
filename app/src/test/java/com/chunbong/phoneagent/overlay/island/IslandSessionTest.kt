package com.chunbong.phoneagent.overlay.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.13 — 세션 상시 아일랜드(IslandDirector 지속 표시) 검증.
 *  · 세션 시작 → 등장 + 지속(persistent) → 결과 유지 뒤에도 숨지 않고 대기 문구로 복귀(창 유지 · 프레임 정지)
 *  · 명령 한 줄 → 표시 · 오류 한 줄(3초) → 대기 복귀
 *  · session_end(hideSession) → 접힘 뒤 HIDDEN · 창 제거
 *  · 자동 카드가 펼쳐졌다 접혀도 대기로 복귀 · STOP(플래그 해제) 뒤에는 기존처럼 내려간다
 */
class IslandSessionTest {

    private val density = 2.625f // 1080px / 411dp 급

    private class Rig(
        val director: IslandDirector,
        val scene: IslandScene,
        val added: IntArray = intArrayOf(0),
        val removed: IntArray = intArrayOf(0),
    )

    private fun newRig(): Rig {
        Spring.resetPace()
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val scene = IslandScene()
        val director = IslandDirector(scene, m, density, { it.length * 5f }, { 120f * density })
        val rig = Rig(director, scene)
        director.onNeedsWindowAdd = { rig.added[0]++ }
        director.onNeedsWindowRemove = { rig.removed[0]++ }
        director.configure(IslandConfig(resultHoldMs = 1500, cardAutoExpandMs = 1500))
        return rig
    }

    private fun advance(rig: Rig, now: Long, ms: Long, dt: Long = 16L): Long {
        var t = now
        var elapsed = 0L
        while (elapsed < ms) {
            t += dt
            elapsed += dt
            rig.director.step(t, dt / 1000f)
        }
        return t
    }

    private fun settle(rig: Rig, now: Long, dt: Long = 16L, maxSteps: Int = 800): Long {
        var t = now
        var steps = 0
        while (rig.director.isActive(t) && steps++ < maxSteps) {
            t += dt
            rig.director.step(t, dt / 1000f)
        }
        return t
    }

    @Test
    fun sessionPersistsAfterResultHoldAndReturnsToWaitingText() {
        val rig = newRig()
        val d = rig.director
        var now = 0L

        // 세션 시작 → 창 등장 · 지속 표시
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        assertEquals(1, rig.added[0])
        assertEquals(IslandDirector.Stage.SHOWING, d.stage)
        assertTrue(d.isPersistent)
        assertEquals("춘봉 작업 중 · 0초", rig.scene.content.text)
        now = settle(rig, now)
        assertFalse("대기 상태에서는 프레임 루프가 멈춘다(0fps)", d.isActive(now))

        // 명령 한 줄 → 문구 즉시 교체 · 여전히 지속
        d.showSessionCommand("앱 열기 · 당근", AgentMember.DEFAULT, now)
        assertEquals("앱 열기 · 당근", rig.scene.content.text)
        assertTrue(d.isPersistent)
        now = settle(rig, now)

        // 결과 → 유지시간(1.5초) 뒤에도 숨지 않고 대기 문구로 복귀(창 유지)
        d.showResult(
            "완료! · 2.1초", AgentMember.DEFAULT, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = 1500,
        )
        assertEquals(IslandDirector.Stage.RESULT, d.stage)
        now = advance(rig, now, 1000)
        assertEquals("아직 결과 유지 중", "완료! · 2.1초", rig.scene.content.text)
        now = settle(rig, now)
        assertEquals("대기 문구로 복귀", "춘봉 작업 중 · 0초", rig.scene.content.text)
        assertNotEquals(IslandDirector.Stage.HIDDEN, d.stage)
        assertNotEquals(IslandDirector.Stage.HIDING, d.stage)
        assertTrue(d.isPersistent)
        assertEquals("창 제거 0", 0, rig.removed[0])
        assertEquals("창 추가는 1회뿐", 1, rig.added[0])

        // 경과 초 갱신(1초 타이머) → 문구만 조용히 교체 · 여전히 지속
        d.refreshWaiting("춘봉 작업 중 · 1초", AgentMember.DEFAULT, now)
        assertEquals("춘봉 작업 중 · 1초", rig.scene.content.text)
        now = settle(rig, now)
        assertTrue(d.isPersistent)
        assertEquals(0, rig.removed[0])
    }

    @Test
    fun errorLineStaysThreeSecondsThenReturnsToWaiting() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        now = settle(rig, now)

        d.showSessionError("오류 · 민감 화면", AgentMember.DEFAULT, now, 3000)
        assertEquals("오류 · 민감 화면", rig.scene.content.text)
        assertEquals(IslandDirector.Stage.RESULT, d.stage)
        // 1.6초 뒤에도 아직 오류 표시(일반 결과 1.5초보다 길다)
        now = advance(rig, now, 1600)
        assertEquals("오류 · 민감 화면", rig.scene.content.text)
        assertNotEquals(IslandDirector.Stage.HIDING, d.stage)
        // 3초 + 접힘 뒤 → 대기로 복귀(창 유지)
        now = settle(rig, now)
        assertEquals("춘봉 작업 중 · 0초", rig.scene.content.text)
        assertTrue(d.isPersistent)
        assertEquals(0, rig.removed[0])
    }

    @Test
    fun hideSessionCollapsesAndRemovesWindow() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        // 세션 밖 첫 명령(자동 시작) — 바로 지속 표시로 등장
        d.showSessionCommand("앱 열기 · 당근", AgentMember.DEFAULT, now)
        assertEquals(1, rig.added[0])
        assertTrue(d.isPersistent)
        assertEquals(IslandDirector.Stage.SHOWING, d.stage)
        now = settle(rig, now)

        d.hideSession(now)
        assertFalse(d.isPersistent)
        assertEquals(IslandDirector.Stage.HIDING, d.stage)
        now = settle(rig, now)
        assertEquals(IslandDirector.Stage.HIDDEN, d.stage)
        assertEquals(1, rig.removed[0])
        assertFalse(d.isActive(now))
        // 대기 문구 갱신은 세션이 없으면 아무 일도 하지 않는다
        d.refreshWaiting("춘봉 작업 중 · 5초", AgentMember.DEFAULT, now)
        assertEquals(IslandDirector.Stage.HIDDEN, d.stage)
    }

    @Test
    fun autoExpandedCardCollapsesBackToWaitingDuringSession() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        now = settle(rig, now)
        val data = IslandCardData(
            AgentMember.DEFAULT, "춘봉", "당근을(를) 여는 중", "대상 · 당근",
            listOf(IslandCardRow(RowGlyph.DONE, "커서 옮김"), IslandCardRow(RowGlyph.DONE, "당근 동작 실행")),
            IslandCardData.FOOTER_NORMAL,
        )
        d.showResult(
            "완료! · 2.1초", AgentMember.DEFAULT, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = now, autoExpandCard = true, cardData = data, resultHoldMs = 1500,
        )
        assertEquals(IslandDirector.Stage.CARD, d.stage)
        // 카드가 펼쳐졌다 접혀 대기로 돌아올 때까지
        now = settle(rig, now, maxSteps = 1500)
        assertEquals("창 유지", 0, rig.removed[0])
        assertEquals("대기 문구 복귀", "춘봉 작업 중 · 0초", rig.scene.content.text)
        assertTrue(d.isPersistent)
        assertNotEquals(IslandDirector.Stage.HIDDEN, d.stage)
        assertEquals(0, rig.scene.cards.size)
    }

    @Test
    fun stopAfterClearingPersistentFlagStillHidesLikeBefore() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        now = settle(rig, now)
        // STOP 경로: 세션 유지 플래그만 해제하고 STOP 결과를 보여 준다(2초 뒤 자동 하강)
        d.clearPersistentFlag()
        assertFalse(d.isPersistent)
        d.showResult(
            "멈춤 — STOP", AgentMember.DEFAULT, ResultGlyph.STOPPED, IslandColors.WHITE,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = 2000, stopHoldMs = 2000,
        )
        now = settle(rig, now)
        assertEquals(IslandDirector.Stage.HIDDEN, d.stage)
        assertEquals(1, rig.removed[0])
        assertFalse(d.isPersistent)
    }

    @Test
    fun disconnectedLineEndsSessionAndHidesOnItsOwn() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        now = settle(rig, now)
        d.showSessionEnded("연결 끊김 · 응답 시간 초과", AgentMember.DEFAULT, now, 3000)
        assertEquals("연결 끊김 · 응답 시간 초과", rig.scene.content.text)
        assertFalse(d.isPersistent)
        now = advance(rig, now, 1600)
        assertEquals("연결 끊김 · 응답 시간 초과", rig.scene.content.text)
        now = settle(rig, now)
        assertEquals(IslandDirector.Stage.HIDDEN, d.stage)
        assertEquals(1, rig.removed[0])
    }

    @Test
    fun newCommandDuringResultCancelsHoldAndCard() {
        val rig = newRig()
        val d = rig.director
        var now = 0L
        d.showPersistent("춘봉 작업 중 · 0초", AgentMember.DEFAULT, now)
        now = settle(rig, now)
        d.showResult(
            "완료! · 2.1초", AgentMember.DEFAULT, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = 1500,
        )
        // 결과 유지 중 새 명령이 들어오면 결과 유지 예약을 취소하고 새 문구를 계속 보여 준다
        now = advance(rig, now, 300)
        d.showActionPhrase("당근 누르는 중…", AgentMember.DEFAULT, now)
        assertEquals("당근 누르는 중…", rig.scene.content.text)
        now = advance(rig, now, 2500)
        assertEquals("결과 예약이 새 동작 문구를 덮어쓰지 않는다", "당근 누르는 중…", rig.scene.content.text)
        assertNotEquals(IslandDirector.Stage.HIDING, d.stage)
        assertEquals(0, rig.removed[0])
        // 완료 결과 → 대기 복귀
        d.showResult(
            "완료! · 0.9초", AgentMember.DEFAULT, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = 1500,
        )
        now = settle(rig, now)
        assertEquals("춘봉 작업 중 · 0초", rig.scene.content.text)
        assertTrue(d.isPersistent)
    }
}
