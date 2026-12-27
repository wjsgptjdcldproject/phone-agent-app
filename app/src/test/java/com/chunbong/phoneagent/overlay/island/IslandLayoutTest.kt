package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.min

/** IslandMetrics · IslandGeometry · IslandCompactContent · IslandShapes · IslandLayer · IslandContentHandoff · Director 검증. */
class IslandLayoutTest {

    private val density = 2.625f // 1080px / 411dp 급

    @Test
    fun holeDiameterMatchesPlacementFormula() {
        // 중앙 컷아웃: 중심이 화면 중앙 ±10dp → 컷아웃 사각형 min(w,h)×0.78 (화면 폭·높이가 아니다)
        val hole = IslandGeometry.holeDiameter(1080, 490f, 30f, 590f, 130f, density)
        assertEquals(100f * 0.78f, hole, 0.01f)
        // SM_S928N 실측 컷아웃 Rect(686,0-754,128) · 1440×3120 · density 3.75 → 68×0.78 = 53.04px
        assertEquals(68f * 0.78f, IslandGeometry.holeDiameter(1440, 686f, 0f, 754f, 128f, 3.75f), 0.01f)
        // 비대칭 컷아웃(중심 490 → 50px 벗어남 > 10dp=26.25px) → 0
        assertEquals(0f, IslandGeometry.holeDiameter(1080, 450f, 30f, 530f, 110f, density), 0f)
        // 컷아웃 없음 → 0
        assertEquals(0f, IslandGeometry.holeDiameter(1080, null, null, null, null, density), 0f)
        assertEquals(0f, IslandGeometry.holeDiameter(1080, 500f, 30f, 500f, 30f, density), 0f)
    }

    @Test
    fun topRightPlacementAnchorsAtCameraHoleRightEdgeAndGrowsRight() {
        // SM_S928N: 1440×3120 · density 3.75 · 상태바 131px · 컷아웃 Rect(686,0-754,128)
        val d = 3.75f
        val m = IslandMetrics(d)
        val hole = IslandGeometry.holeDiameter(1440, 686f, 0f, 754f, 128f, d)
        val cy = IslandGeometry.centerY(131f, d)
        m.update(1440, 720f, cy, hole, false)
        assertTrue(m.applyPlacement(IslandPlacement.TOP_RIGHT))
        // 왼쪽 기준선 = 홀 오른쪽 모서리(754) + holeGap(6dp=22.5px) = 776.5
        assertEquals(776.5f, m.anchorLeft, 0.01f)
        // 최대 폭 = 오른쪽 마진(12dp=45px)까지 = 618.5px
        assertEquals(618.5f, m.maxPillW, 0.01f)
        assertEquals(618.5f, m.cardWidth(), 0.01f)
        assertEquals(776.5f, m.centredLeft(300f), 0.01f)
        assertEquals(776.5f, m.centredLeft(m.cardWidth()), 0.01f)
        // 알약은 왼쪽 끝 고정 — 폭이 늘어도 왼쪽이 안 움직인다
        val shapes = IslandShapes(m)
        val springs = IslandSprings()
        springs.width.snapTo(300f)
        springs.height.snapTo(m.pillH)
        val narrow = shapes.pill(springs)
        assertEquals(776.5f, narrow.left, 0.01f)
        springs.width.snapTo(500f)
        val wide = shapes.pill(springs)
        assertEquals(776.5f, wide.left, 0.01f)
        assertEquals(1276.5f, wide.right, 0.01f)
        // 최상단 — 알약 위 끝은 상태바 안(0보다 위로 안 나감)
        assertTrue(wide.top >= 0f)
        assertTrue(wide.centerY < 131f)
        // 알약 가운데 홀이 없으므로 일반 알약 폭 공식(padding×2 + lead + innerGap + trail)
        val c = IslandCompactContent(m)
        val lead = m.leadSize
        assertEquals((m.padding * 2f + lead + m.innerGap + 100f).coerceIn(m.minPillW, m.maxPillW), c.desiredWidth(lead, 100f), 0.01f)
        assertEquals(0f, c.holeClearance(lead), 0f)
        assertEquals(m.maxPillW, c.desiredWidth(lead, 10_000f), 0.01f)
        // 결과 버블은 오른쪽 끝 아래로 떨어진다(오른쪽엔 여유가 없으니)
        val split = shapes.bubble(wide, 1f)
        assertEquals(wide.right - wide.height / 2f, split.centerX, 0.01f)
        assertEquals(wide.centerY + (m.bubbleGap + wide.height / 2f + m.bubbleR), split.centerY, 0.01f)
        // 창 높이가 버블 아래 끝까지 덮는다
        assertTrue(m.compactWindowHeight() >= split.bottom)
        // 기본 IslandConfig 는 TOP_RIGHT
        assertEquals(IslandPlacement.TOP_RIGHT, IslandConfig().placement)
    }

    @Test
    fun centerYAndCenterXFormulas() {
        assertEquals(0.53f * 120f, IslandGeometry.centerY(120f, density), 0.001f)
        assertEquals(0.53f * 30f * density, IslandGeometry.centerY(null, density), 0.001f)
        assertEquals(0.53f * 30f * density, IslandGeometry.centerY(0f, density), 0.001f)
        assertEquals(540f, IslandGeometry.centerX(1080, 540f, density), 0f)
        assertEquals(520f, IslandGeometry.centerX(1080, 520f, density), 0f) // ±10dp(26.25px) 안이면 컷아웃 중심
        assertEquals(540f, IslandGeometry.centerX(1080, 400f, density), 0f) // 벗어나면 화면 중앙
        assertEquals(540f, IslandGeometry.centerX(1080, null, density), 0f)
    }

    @Test
    fun metricsDimensionsMatchDeepDiveDefaults() {
        val m = IslandMetrics(density)
        assertEquals(30f * density, m.pillH, 0.001f)
        assertEquals(9f * density, m.padding, 0.001f)
        assertEquals(6f * density, m.holeGap, 0.001f)
        assertEquals(8f * density, m.innerGap, 0.001f)
        assertEquals(20f * density, m.leadSize, 0.001f)
        assertEquals(15f * density, m.bubbleR, 0.001f)
        assertEquals(64f * density, m.minPillW, 0.001f)
        assertEquals(maxOf(1.5f, 0.7f * density), m.outlineW, 0.001f)
        assertEquals(28f * density, m.cardRadius, 0.001f)
        assertEquals(8f * density, m.cardGap, 0.001f)
        assertEquals(12f * density, m.cardMargin, 0.001f)
        assertEquals(420f * density, m.cardMaxW, 0.001f)
    }

    @Test
    fun metricsScreenGeometryAndDerivedWidths() {
        val m = IslandMetrics(density)
        val hole = IslandGeometry.holeDiameter(1080, 490f, 30f, 590f, 130f, density)
        val cy = IslandGeometry.centerY(80f, density)
        assertTrue(m.update(1080, 540f, cy, hole, false))
        assertFalse(m.update(1080, 540f, cy, hole, false)) // 같은 값은 변경 없음
        assertEquals(hole * 0.92f, m.restWidth(), 0.01f)
        assertEquals(maxOf(64f * density, hole + 16f * density), m.idleWidth(), 0.01f)
        assertEquals(min(1080f - 24f * density, 420f * density), m.cardWidth(), 0.01f)
        assertEquals(cy + 15f * density + 8f * density, m.stackTop(), 0.01f)
        assertEquals(Math.round(cy + 15f * density + 40f * density), m.compactWindowHeight())
        assertEquals(Math.round(40f * density + 500f), m.windowHeightFor(500f))
        // 자동 최대 폭 = min(0.56·화면폭, 232dp) 와 홀 중심 좌우 여유 중 작은 값
        val expectedCap = minOf(1080f * 0.56f, 232f * density, 2f * min(540f, 540f) - 16f * density)
        assertEquals(expectedCap, m.maxPillW, 0.5f)
        // centredLeft 는 마진 안으로 클램프(단, w < screenW 일 때만)
        assertEquals(12f * density, m.centredLeft(1050f), 0.01f)
        assertEquals(540f - 100f, m.centredLeft(200f), 0.01f)
        assertEquals(40f, m.centredLeft(1000f), 0.01f)
    }

    @Test
    fun applySizeScalesPillAvatarAndBubble() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 300f, false)
        assertTrue(m.applySize(110, 0))
        assertEquals(33f * density, m.pillH, 0.001f)
        assertEquals(22f * density, m.leadSize, 0.001f)
        assertEquals(16.5f * density, m.bubbleR, 0.001f)
        assertFalse(m.applySize(110, 0))
        assertTrue(m.applySize(100, 120))
        assertEquals(120f * density, m.maxPillW, 0.5f)
        // 최대 폭은 64~232dp 로 클램프
        assertTrue(m.applySize(100, 999))
        assertTrue(m.maxPillW <= 232f * density + 0.5f)
    }

    @Test
    fun compactContentSymmetricAroundHole() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val c = IslandCompactContent(m)
        val lead = m.leadSize
        // 문구가 짧으면: holeD + (holeGap + extra + max(lead, trail) + padding) × 2
        val trailShort = 30f
        val w = c.desiredWidth(lead, trailShort)
        val clearance = c.holeClearance(lead)
        val expected = m.holeD + (m.holeGap + clearance + lead + m.padding) * 2f
        assertEquals(expected.coerceIn(m.minPillW, m.maxPillW), w, 0.01f)
        // 문구가 길면 maxPillW 상한
        assertEquals(m.maxPillW, c.desiredWidth(lead, 10_000f), 0.01f)
        // 문구 0이면 홀 대칭 최소 폭(holeD + (holeGap + lead + padding)×2)
        val noTrail = (m.holeD + (m.holeGap + lead + m.padding) * 2f).coerceIn(m.minPillW, m.maxPillW)
        assertEquals(noTrail, c.desiredWidth(lead, 0f), 0.01f)
        assertTrue(c.desiredWidth(lead, 0f) >= m.holeD)
        // 홀 없음: padding×2 + leading + innerGap + trail
        val noHole = IslandMetrics(density)
        noHole.update(1080, 540f, 16f, 0f, false)
        val c2 = IslandCompactContent(noHole)
        val w2 = c2.desiredWidth(lead, 100f)
        assertEquals((m.padding * 2f + lead + m.innerGap + 100f).coerceIn(m.minPillW, m.maxPillW), w2, 0.01f)
        assertEquals(0f, c2.holeClearance(lead), 0f)
    }

    @Test
    fun shapesPillSquashAndStretchAndBubble() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 0f, false)
        val shapes = IslandShapes(m)
        val springs = IslandSprings()
        springs.width.snapTo(300f)
        springs.height.snapTo(60f)
        val rest = shapes.pill(springs)
        assertEquals(300f, rest.width, 0.01f)
        assertEquals(60f, rest.height, 0.01f)
        assertEquals(540f, rest.centerX, 0.01f)
        assertEquals(16f, rest.centerY, 0.01f)

        // 빠르게 넓어지면 납작해진다(squash ≤ 12%)
        springs.width.animateTo(600f)
        springs.width.impulse(900f * density * 2f)
        springs.step(0.016f)
        val squashed = shapes.pill(springs)
        assertTrue(squashed.height < 60f)
        assertTrue(squashed.height >= 60f * (1f - 0.12f) - 1f)

        // 버블: split 0 → 합쳐짐(0.72×반지름), split 1 → bubbleR, 알약 오른쪽 끝에서
        val main = RectX(440f, 0f, 640f, 60f)
        val merged = shapes.bubble(main, 0f)
        assertEquals(2f * 0.72f * 30f, merged.width, 0.01f)
        assertEquals(main.right - 30f, merged.centerX, 0.01f)
        val split = shapes.bubble(main, 1f)
        assertEquals(2f * m.bubbleR, split.width, 0.01f)
        assertEquals(main.right - 30f + (m.bubbleGap + 30f + m.bubbleR), split.centerX, 0.01f)
    }

    @Test
    fun shapesCardAndExpansionAndTopmost() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 0f, false)
        val shapes = IslandShapes(m)
        val springs = IslandSprings()
        val data = IslandCardData(AgentMember.CHUNBONG, "춘봉", "t", "s", emptyList(), "f")
        val card = IslandCard(data, m.cardWidth(), 400f * density, m.cardRadius)
        card.cy.snapTo(m.stackTop() + 200f * density)
        card.w.snapTo(m.cardWidth())
        card.h.snapTo(400f * density)
        val rect = shapes.card(card, springs)
        assertEquals(m.cardWidth(), rect.width, 0.01f)
        assertEquals(400f * density, rect.height, 0.01f)
        assertEquals(1f, shapes.expansion(card), 0.001f)
        card.h.snapTo(m.pillH)
        assertEquals(0f, shapes.expansion(card), 0.001f)
        // 카드 여럿이면 cy 최소가 맨 위
        val top = IslandCard(data, m.cardWidth(), 200f, m.cardRadius).apply { cy.snapTo(100f); h.snapTo(100f); w.snapTo(100f) }
        val bottom = IslandCard(data, m.cardWidth(), 200f, m.cardRadius).apply { cy.snapTo(300f); h.snapTo(100f); w.snapTo(100f) }
        assertEquals(top, shapes.topmostCard(listOf(bottom, top)))
        assertEquals(null, shapes.topmostCard(emptyList()))
    }

    @Test
    fun layerCrossfadeSlideAndScaleTiming() {
        Spring.resetPace()
        val layer = IslandLayer("커서 옮기는 중…", start = 1_000L, delay = 0L, outgoing = false).slide(+1)
        assertEquals(0f, layer.alpha(1_000L), 0.0001f)
        assertEquals(0.8f, layer.scale(1_000L), 0.001f)
        assertEquals(1f, layer.offset(1_000L), 0.0001f) // +1 방향에서 아직 멀리
        assertEquals(1f, layer.alpha(1_260L), 0.001f)
        assertEquals(1f, layer.scale(1_260L), 0.05f)
        assertEquals(0f, layer.offset(1_260L), 0.001f)
        assertTrue(layer.settled(1_350L))
        assertFalse(layer.finished(1_350L))

        val outgoing = layer.toOutgoing(1_200L, 0)
        assertTrue(outgoing.outgoing)
        assertEquals(outgoing.fromAlpha * (1f - 0f), outgoing.alpha(1_200L), 0.001f)
        assertEquals(0f, outgoing.alpha(1_200L + 110L), 0.001f)
        assertTrue(outgoing.finished(1_200L + 110L))
    }

    @Test
    fun contentHandoffIsComplementaryAndFinishes() {
        Spring.resetPace()
        val handoff = IslandContentHandoff(null, expanding = true, now = 0L)
        assertEquals(0f, handoff.expanded(0L), 0.001f)
        assertEquals(1f, handoff.compact(0L), 0.001f)
        val mid = handoff.expanded(110L)
        assertTrue(mid > 0f && mid < 1f)
        assertEquals(1f, handoff.compact(110L) + handoff.expanded(110L), 0.0001f)
        assertEquals(1f, handoff.expanded(220L), 0.001f)
        assertEquals(0f, handoff.compact(220L), 0.001f)
        assertFalse(handoff.finished(219L))
        assertTrue(handoff.finished(220L))
        // 역방향
        val back = IslandContentHandoff(handoff, expanding = false, now = 300L)
        assertEquals(1f, back.expanded(300L), 0.001f)
        assertEquals(0f, back.expanded(520L), 0.001f)
        assertTrue(back.finished(300L + 380L))
    }

    @Test
    fun cardBridgeGeometryFollowsTuckAndSpreadConstants() {
        val pill = RectX(440f, 0f, 640f, 60f)
        val card = RectX(44f, 100f, 1036f, 700f)
        val g = IslandCardBridge.geometry(pill, card, density, 28f * density)
        assertEquals(540f, g.topX, 0.01f)
        val pillRadius = 30f
        val flatHalf = 100f - pillRadius
        val expectedTopHalf = flatHalf + pillRadius * IslandCardBridge.ROUND_END
        assertEquals(expectedTopHalf, g.topHalf, 0.01f)
        val inset = expectedTopHalf - flatHalf
        val expectedTopY = pill.centerY + kotlin.math.sqrt(pillRadius * pillRadius - inset * inset) - 0.75f * density
        assertEquals(expectedTopY, g.topY, 0.01f)
        assertEquals(card.centerX, g.bottomX, 0.01f)
        assertEquals(card.top + 0.75f * density, g.bottomY, 0.01f)
        assertEquals(6.5f * density, g.breakDistance, 0.01f)
        assertEquals(2.0f * density, g.mergeDistance, 0.01f)
        assertTrue(g.bottomHalf >= 14f * density)
        val maxBottomHalf = (card.width / 2f) - 28f * density
        assertTrue(g.bottomHalf <= maxBottomHalf + 0.01f)
    }

    @Test
    fun directorAutoExpandConditionsMatchSpec() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val scene = IslandScene()
        val director = IslandDirector(scene, m, density, { it.length * 10f }, { 100f * density })
        director.configure(IslandConfig())
        // 1.5초 초과 · 다단계(2개 이상) · CONFIRM · 차단 · STOP/실패
        assertFalse(director.shouldAutoExpand(elapsedMs = 400))
        assertTrue(director.shouldAutoExpand(elapsedMs = 1600))
        assertTrue(director.shouldAutoExpand(elapsedMs = 400, chainLength = 2))
        assertTrue(director.shouldAutoExpand(elapsedMs = 400, isConfirm = true))
        assertTrue(director.shouldAutoExpand(elapsedMs = 400, isBlocked = true))
        assertTrue(director.shouldAutoExpand(elapsedMs = 400, isStopOrFail = true))
    }

    @Test
    fun directorAppearResultAndHideLifecycle() {
        Spring.resetPace()
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val scene = IslandScene()
        var added = 0
        var removed = 0
        var height = 0
        val director = IslandDirector(scene, m, density, { it.length * 5f }, { 120f * density })
        director.onNeedsWindowAdd = { added++ }
        director.onNeedsWindowRemove = { removed++ }
        director.onNeedsWindowHeight = { height = it }
        director.configure(IslandConfig(resultHoldMs = 1500, cardAutoExpandMs = 1500))

        // 동작 시작 → 창 add 1회 · 알약 등장
        director.showActionPhrase("커서 옮기는 중…", AgentMember.CHUNBONG, now = 0L)
        assertEquals(1, added)
        assertEquals(IslandDirector.Stage.SHOWING, director.stage)
        assertEquals(IslandMode.COMPACT, scene.mode)
        assertTrue(scene.springs.width.target() >= m.minPillW)

        var now = 0L
        var guard = 0
        while (director.isActive(now) && guard++ < 400) {
            now += 16
            director.step(now, 0.016f)
        }

        // 문구 교체 → pulse 킥
        director.showActionPhrase("카카오톡 누르는 중…", AgentMember.CHUNBONG, now = now)
        assertEquals("카카오톡 누르는 중…", scene.content.text)
        assertFalse(scene.springs.pulse.isAtRest)

        // 결과(단발, 0.6초) → 카드 자동 펼침 없음(알약+버블만)
        director.showResult(
            "완료! · 0.6초", AgentMember.CHUNBONG, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = 1500,
        )
        assertEquals(IslandDirector.Stage.RESULT, director.stage)
        guard = 0
        while (director.step(now, 0.016f) && guard++ < 800) {
            now += 16
        }
        assertEquals(IslandDirector.Stage.HIDDEN, director.stage)
        assertEquals(1, removed)
        assertEquals(0, scene.cards.size)
        assertEquals(IslandMode.HIDDEN, scene.mode)
        // 숨김 뒤에는 프레임이 없고 창 높이 예약도 더 이상 없다
        assertTrue(height > 0)
        assertFalse(director.isActive(now))
    }

    @Test
    fun directorAutoExpandsSingleCardAndCollapses() {
        Spring.resetPace()
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val scene = IslandScene()
        var added = 0
        var removed = 0
        val director = IslandDirector(scene, m, density, { it.length * 5f }, { 180f * density })
        director.onNeedsWindowAdd = { added++ }
        director.onNeedsWindowRemove = { removed++ }
        director.configure(IslandConfig(resultHoldMs = 1500, cardAutoExpandMs = 1500))
        val data = IslandCardData(
            AgentMember.CHUNBONG, "춘봉", "카카오톡을(를) 누르는 중", "대상 · 카카오톡",
            listOf(IslandCardRow(RowGlyph.DONE, "커서 옮김"), IslandCardRow(RowGlyph.DONE, "카카오톡 동작 실행")),
            IslandCardData.FOOTER_NORMAL,
        )
        director.showResult(
            "완료! · 2.1초", AgentMember.CHUNBONG, ResultGlyph.SUCCESS, IslandColors.CALL_GREEN,
            now = 0L, autoExpandCard = true, cardData = data, resultHoldMs = 1500,
        )
        assertEquals(IslandDirector.Stage.CARD, director.stage)
        var now = 0L
        var guard = 0
        var maxCards = 0
        while (director.step(now, 0.016f) && guard++ < 1500) {
            now += 16
            maxCards = maxOf(maxCards, scene.cards.size)
        }
        assertEquals("최대 1장만", 1, maxCards)
        assertEquals(IslandDirector.Stage.HIDDEN, director.stage)
        assertEquals(1, added)
        assertEquals(1, removed)
        assertEquals(0, scene.cards.size)
        assertTrue("card should have been expanded at some point", guard > 50)
    }

    @Test
    fun directorHideImmediatelyRemovesWindowWithZeroFrames() {
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val scene = IslandScene()
        var removed = 0
        val director = IslandDirector(scene, m, density, { 10f }, { 100f })
        director.onNeedsWindowRemove = { removed++ }
        director.configure(IslandConfig())
        director.showActionPhrase("커서 옮기는 중…", AgentMember.CHUNBONG, 0L)
        assertTrue(director.isActive(0L))
        director.hideImmediately()
        assertEquals(1, removed)
        assertEquals(IslandDirector.Stage.HIDDEN, director.stage)
        assertFalse(director.isActive(0L))
        assertFalse(director.step(16L, 0.016f))
        assertEquals(0f, scene.visibleAlpha, 0f)
    }

    // ------------------------------------------------------------ v0.1.4 배치·컷아웃·오버플로우
    @Test
    fun landscapeIsDetectedAndSideCutoutIsNotUsedAsCameraHole() {
        val d = 3.75f
        // SM_S928N 세로 1440×3120 → 세로, 가로 3120×1440 → 가로(아일랜드 숨김 기본)
        assertFalse(IslandGeometry.isLandscape(1440, 3120))
        assertTrue(IslandGeometry.isLandscape(3120, 1440))
        assertFalse(IslandGeometry.isLandscape(1440, 0)) // 기하 미확인은 세로 취급
        // 분할 화면처럼 반듯한 정사각형도 가로로 보지 않는다
        assertFalse(IslandGeometry.isLandscape(1440, 1440))

        // 컷아웃 여러 개: 가로 모드 왼쪽 가장자리 컷아웃(0,600-128,668)은 중심에서 멀어 버린다
        val leftEdge = IslandGeometry.CutoutRect(0f, 600f, 128f, 668f)
        assertNull(IslandGeometry.pickTopCutout(listOf(leftEdge), 3120, d))
        // 세로: 위쪽 가운데 컷아웃 Rect(686,0-754,128) 하나 → 그대로 선택
        val topCenter = IslandGeometry.CutoutRect(686f, 0f, 754f, 128f)
        val picked = IslandGeometry.pickTopCutout(listOf(leftEdge, topCenter), 1440, d)
        assertEquals(topCenter, picked)
        // 빈 목록·0 크기 → null
        assertNull(IslandGeometry.pickTopCutout(emptyList(), 1440, d))
        assertNull(IslandGeometry.pickTopCutout(listOf(IslandGeometry.CutoutRect(700f, 0f, 700f, 128f)), 1440, d))
        // 선택된 컷아웃으로 홀 지름·중심 계산이 그대로 맞는다
        val hole = IslandGeometry.holeDiameter(1440, picked!!.left, picked.top, picked.right, picked.bottom, d)
        assertEquals(68f * 0.78f, hole, 0.01f)
    }

    @Test
    fun hangingPlacementDropsPillAndCardBelowStatusBar() {
        val d = 3.75f
        val m = IslandMetrics(d)
        val hole = IslandGeometry.holeDiameter(1440, 686f, 0f, 754f, 128f, d)
        val cy = IslandGeometry.centerY(131f, d) // 69.43
        m.update(1440, 720f, cy, hole, false)
        assertTrue(m.applyPlacement(IslandPlacement.HANGING))
        val statusBarBottom = 131f
        val expectedCy = statusBarBottom + 2f * d + m.pillH / 2f
        assertEquals(expectedCy, m.pillCenterY(), 0.01f)
        assertEquals(cy, IslandGeometry.centerY(131f, d), 0.01f)
        // v0.1.3 회귀: shapes.pill 은 placement 와 무관하게 cy(상태바)에 그렸다
        val shapes = IslandShapes(m)
        val springs = IslandSprings()
        springs.width.snapTo(400f)
        springs.height.snapTo(m.pillH)
        val pill = shapes.pill(springs)
        assertEquals(expectedCy, pill.centerY, 0.01f)
        assertEquals(statusBarBottom + 2f * d, pill.top, 0.01f)
        // 카드 top·창 높이도 내려간 알약 기준
        assertEquals(expectedCy + m.pillH / 2f + 8f * d, m.stackTop(), 0.01f)
        assertEquals(Math.round(expectedCy + m.pillH / 2f + 40f * d), m.compactWindowHeight())
        // 기본 HOLE_CENTER·TOP_RIGHT 는 종전과 같다(cy 그대로)
        m.applyPlacement(IslandPlacement.TOP_RIGHT)
        assertEquals(cy, m.pillCenterY(), 0.01f)
        m.applyPlacement(IslandPlacement.HOLE_CENTER)
        assertEquals(cy, m.pillCenterY(), 0.01f)
    }

    @Test
    fun topRightLongTextIsClippedAndCardHeaderLeavesRoomForElapsed() {
        val d = 3.75f
        val m = IslandMetrics(d)
        val hole = IslandGeometry.holeDiameter(1440, 686f, 0f, 754f, 128f, d)
        m.update(1440, 720f, IslandGeometry.centerY(131f, d), hole, false)
        m.applyPlacement(IslandPlacement.TOP_RIGHT)
        val c = IslandCompactContent(m)
        val lead = m.leadSize
        // 아주 긴 문구(10000px)도 최대 폭(maxPillW 618.5px)으로 캡 — 알약이 오른쪽 마진을 넘지 않는다
        val w = c.desiredWidth(lead, 10_000f)
        assertEquals(618.5f, w, 0.01f)
        assertEquals(618.5f, m.maxPillW, 0.01f)
        // 알약 안 문구 가용 폭 ≥ 0 이고, 가용 폭을 넘는 문구는 말줄임 전제(maxTrailing)와 일치
        val avail = c.maxTrailingWidth(lead)
        assertTrue(avail > 0f)
        assertEquals(618.5f - m.padding * 2f - lead - m.innerGap, avail, 0.01f)
        // 알약 왼쪽 끝 고정 → 오른쪽 끝은 화면 오른쪽 마진(12dp=45px) 안
        assertEquals(776.5f, m.pillLeft(w), 0.01f)
        assertTrue(m.pillLeft(w) + w <= 1440f - 45f + 0.01f)

        // 카드 헤더: 우상단 경과 글자 몫을 뺀 폭만 헤더에 쓴다(165dp 좁은 카드에서 겹침 방지)
        val maxTextW = m.cardWidth() - 2f * 16f * d // 618.5 - 120 = 498.5px
        val nameOffset = (36f + 10f) * d // 아바타 36dp + 간격 10dp = 172.5px
        val elapsedW = 60f
        val gap = 8f * d
        val headerAvail = IslandStackPainter.headerTextMaxWidth(maxTextW, nameOffset, elapsedW, gap)
        assertEquals(maxTextW - nameOffset - elapsedW - gap, headerAvail, 0.01f)
        assertTrue(headerAvail > 0f)
        // 헤더 끝(nameX + headerAvail) + 간격 ≤ 경과 시작(right - elapsedW)
        val nameX = 32f * d + nameOffset
        val elapsedLeft = 32f * d + maxTextW - elapsedW
        assertTrue(nameX + headerAvail + gap <= elapsedLeft + 0.01f)
        // 공간이 모자라면 0 이하로 내려가지 않는다
        assertEquals(0f, IslandStackPainter.headerTextMaxWidth(100f, 90f, 60f, 8f), 0f)
    }

    @Test
    fun autoExpandDecisionAppliesToElapsedNormalResultForStopSnap() {
        val cfg = IslandConfig(cardAutoExpandMs = 1500)
        val okFast = ActionEvent(ActionPhase.FINISHED_OK, kind = ActionKind.TAP, elapsedMs = 500)
        val okSlow = ActionEvent(ActionPhase.FINISHED_OK, kind = ActionKind.TAP, elapsedMs = 2100)
        assertFalse(IslandAutoExpand.decide(cfg, okFast))
        // 경과 초과(①) — v0.1.4 에서도 컨트롤러가 미리 알아야 STOP 을 먼저 옮긴다
        assertTrue(IslandAutoExpand.decide(cfg, okSlow))
        // 강제 펌침(차단·CONFIRM·실패·STOP)은 경과와 무관
        assertTrue(IslandAutoExpand.isForced(ActionEvent(ActionPhase.CONFIRM_REQUIRED, elapsedMs = 0)))
        assertTrue(IslandAutoExpand.isForced(ActionEvent(ActionPhase.BLOCKED_SECURITY, elapsedMs = 0)))
        assertTrue(IslandAutoExpand.isForced(ActionEvent(ActionPhase.NOT_ALLOWED, elapsedMs = 0)))
        assertTrue(IslandAutoExpand.isForced(ActionEvent(ActionPhase.FINISHED_UNVERIFIED, elapsedMs = 0)))
        assertFalse(IslandAutoExpand.isForced(okFast))
        assertTrue(IslandAutoExpand.decide(cfg, ActionEvent(ActionPhase.STOPPED, elapsedMs = 0)))
        // STOP 충돌로 카드만 접기로 하면 펼치지 않는다
        assertFalse(IslandAutoExpand.decide(cfg, okSlow, allowCard = false))
        // 진행 중(ACTING)·시작(STARTED)은 카드 없음
        assertFalse(IslandAutoExpand.decide(cfg, ActionEvent(ActionPhase.ACTING, kind = ActionKind.TAP, elapsedMs = 5000)))
        assertFalse(IslandAutoExpand.decide(cfg, ActionEvent(ActionPhase.STARTED, kind = ActionKind.TAP, elapsedMs = 5000)))
        val m = IslandMetrics(density)
        m.update(1080, 540f, 16f, 200f, false)
        val director = IslandDirector(IslandScene(), m, density, { 0f }, { 0f })
        director.configure(cfg)
        assertEquals(director.shouldAutoExpand(elapsedMs = 2100), IslandAutoExpand.decide(cfg, okSlow))
        assertEquals(director.shouldAutoExpand(elapsedMs = 500), IslandAutoExpand.decide(cfg, okFast))
    }

    @Test
    fun v022_noChangeTapNeverAutoExpandsWarningCard() {
        // v0.2.2 (N-4) — 이미 선택된 탭 재탭 같은 no-op 은 「확인하지 못했어요」 경고 카드를 펼치지 않는다
        val cfg = IslandConfig(cardAutoExpandMs = 1500)
        val noChange = ActionEvent(
            ActionPhase.FINISHED_UNVERIFIED, kind = ActionKind.TAP, elapsedMs = 650,
            reason = StopReason.FAILED_UNVERIFIED, commandId = "c9", evidence = "gesture_completed+postverify:no_change",
        )
        assertFalse(IslandAutoExpand.isForced(noChange))
        assertFalse(IslandAutoExpand.decide(cfg, noChange))
        assertTrue(IslandAutoExpand.isQuietNoChange(noChange))
        // 경과가 임계를 넘어도 no-op 은 카드를 펼치지 않는다(조용한 한 줄 확인)
        assertFalse(IslandAutoExpand.decide(cfg, noChange.copy(elapsedMs = 5000)))
        // 같은 단계라도 진짜 미확인 실패는 그대로 강제 펼침
        val realFail = noChange.copy(evidence = "gesture_completed+postverify:foreground_mismatch")
        assertTrue(IslandAutoExpand.isForced(realFail))
        assertTrue(IslandAutoExpand.decide(cfg, realFail))
        assertFalse(IslandAutoExpand.isQuietNoChange(realFail))
        // 증거 없는 기존 이벤트도 종전대로 강제
        assertTrue(IslandAutoExpand.isForced(ActionEvent(ActionPhase.FINISHED_UNVERIFIED, elapsedMs = 0)))
    }
}
