package com.chunbong.phoneagent.overlay.island

import kotlin.math.max
import kotlin.math.min

/**
 * 아일랜드 상태 전이·타이밍(§13-3 · §13-6 · §13-7).
 * 원본 `Director.java`(961행)에서 iMode·peek·미디어·카드 스택·스와이프를 걷어내고
 * **알약 등장 → 문구 → 결과(버블) → 자동 카드 1장 → 접힘 → 창 제거** 만 남겼다.
 * 순수 Kotlin(Android import 없음) — 문구 폭 측정과 카드 높이는 콜백으로 받는다.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Director.java @ 4fbf47f (적응 이식)
 */
class IslandDirector(
    val scene: IslandScene,
    val metrics: IslandMetrics,
    private val density: Float,
    private val measureTextWidth: (String) -> Float,
    private val cardHeightPx: (rows: Int) -> Float,
) {
    enum class Stage { HIDDEN, SHOWING, RESULT, CARD, HIDING }

    var stage: Stage = Stage.HIDDEN
        private set

    var config: IslandConfig = IslandConfig()
        private set

    /** 창을 붙이기 전/제거 직전/높이 변경 시점을 컨트롤러에 알린다. */
    var onNeedsWindowAdd: (() -> Unit)? = null
    var onNeedsWindowRemove: (() -> Unit)? = null
    var onNeedsWindowHeight: ((Int) -> Unit)? = null

    private var bubbleSplitAt: Long = 0L
    private var pillBlobFadeAt: Long = 0L
    private var cardExpandAt: Long = 0L
    private var pendingCardData: IslandCardData? = null
    private var cardContentAt: Long = 0L
    private var collapseAt: Long = 0L
    private var cardRemoveAt: Long = 0L
    private var hideStartedAt: Long = 0L
    private var collapsePending: Boolean = false

    // ---------------------------------------------------------------- v0.1.13 세션 상시 표시
    /** 세션 유지 중인가 — 결과 유지시간이 끝나도 숨지 않고 대기 문구로 돌아간다. */
    var isPersistent: Boolean = false
        private set

    /** 지금 대기 문구를 표시 중인가(false = 동작·결과 표시 중). */
    private var waitingMode: Boolean = false

    /** v0.2.0 (B-3) — 지금 세션 명령 한 줄(대기 아님)을 보여 주고 있는가. 이때는 옛 ActionPhrases 진행 문구로 덮지 않는다. */
    fun isShowingSessionCommand(): Boolean = isPersistent && !waitingMode
    private var persistentText: String = ""

    fun configure(config: IslandConfig) {
        this.config = config.clamped()
        IslandColors.applyLook(
            glassStrong = this.config.glassStrong,
            accent = this.config.accent,
            accent2 = this.config.accent2,
            down = this.config.down,
            up = this.config.up,
            ink = this.config.ink,
        )
        Spring.setPace(this.config.motionSpeedPercent / 100f)
        metrics.applyPlacement(this.config.placement)
        metrics.applySize(this.config.heightPercent, this.config.maxWidthDp)
        scene.avatarRing = this.config.avatarRing
    }

    /** 문구 폭 → 알약 목표 폭(px). */
    fun pillWidthFor(text: String): Float {
        val trailW = measureTextWidth(text).coerceAtLeast(0f)
        return IslandCompactContent(metrics).desiredWidth(metrics.leadSize, trailW)
    }

    /** 알약 높이(px) — HANGING(행잉) 폴백이면 상태바 아래로 내려 앉힌다(§13-4 B). */
    fun pillCenterY(): Float = metrics.pillCenterY()

    // ---------------------------------------------------------------- 등장·문구
    private fun appear(text: String, avatar: AgentMember, now: Long) {
        if (stage == Stage.HIDDEN) onNeedsWindowAdd?.invoke()
        scene.mode = IslandMode.COMPACT
        scene.appearedAt = now
        scene.cards.clear()
        scene.bubbleGlyph = null
        scene.mainOut = null
        scene.mainIn = IslandLayer(text, now, Spring.paced(APPEAR_IN_MS), outgoing = false).slide(0)
        scene.bubbleOut = null
        scene.bubbleIn = null
        scene.content = IslandContent(text, avatar)

        scene.springs.width.snapTo(metrics.restWidth() * APPEAR_WIDTH_FROM)
        scene.springs.height.snapTo(min(metrics.restWidth(), metrics.pillH) * APPEAR_HEIGHT_FROM)
        scene.springs.visibility.snapTo(if (metrics.holeD > 0f) 1f else 0f)
        scene.springs.split.snapTo(0f)
        scene.springs.pillBlob.snapTo(1f)
        scene.springs.outlineFade.snapTo(1f)
        scene.springs.pulse.snapTo(0f)
        scene.springs.offsetX.snapTo(0f)

        scene.springs.width.animateTo(pillWidthFor(text), Motion.PILL_GROW)
        scene.springs.height.animateTo(metrics.pillH, Motion.PILL_DROP)
        if (metrics.holeD <= 0f) scene.springs.visibility.animateTo(1f, 0.22f, 1.0f)

        bubbleSplitAt = 0L
        pillBlobFadeAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        collapseAt = 0L
        cardRemoveAt = 0L
        collapsePending = false
        stage = Stage.SHOWING
        scene.needsWindowHeightUpdate = true
    }

    /** 새 동작 문구(같은 동작이면 pulse 1.6 만). 다른 문구면 OUT 110 / IN 260 + 18dp 슬라이드. */
    private fun replaceText(text: String, avatar: AgentMember, now: Long) {
        if (stage == Stage.HIDDEN) {
            appear(text, avatar, now)
            return
        }
        scene.mainOut = scene.mainIn?.toOutgoing(now, +1)
        scene.mainIn = IslandLayer(text, now, Spring.paced(IN_DELAY_MS), outgoing = false).slide(+1)
        scene.content = IslandContent(text, avatar)
        scene.springs.width.animateTo(pillWidthFor(text), Motion.PILL_RESIZE)
        scene.springs.height.animateTo(metrics.pillH, Motion.PILL_RESIZE)
        scene.springs.pulse.impulse(1.6f)
        scene.needsWindowHeightUpdate = true
    }

    /** 진행 중 동작의 실시간 문구 갱신(ACTING·VERIFYING). */
    fun showActionPhrase(text: String, avatar: AgentMember, now: Long) {
        if (isPersistent) {
            // v0.1.13 — 세션 중 새 동작: 이전 결과 유지 예약을 취소하고 펼쳐진 카드는 접는다.
            waitingMode = false
            collapseAt = 0L
            cardExpandAt = 0L
            pendingCardData = null
            val oldCard = scene.cards.firstOrNull()
            if (oldCard != null && !oldCard.leaving) collapseCard(now)
        }
        if (stage == Stage.HIDDEN || stage == Stage.HIDING) {
            appear(text, avatar, now)
            return
        }
        if (text == scene.content.text) {
            scene.content = IslandContent(text, avatar)
            return
        }
        replaceText(text, avatar, now)
    }

    // ---------------------------------------------------------------- v0.1.13 세션 상시 표시
    /**
     * 세션 시작 — 아일랜드를 지속 표시로 올린다(없으면 등장, 있으면 문구 교체).
     * 결과 유지시간이 끝나도 숨지 않고 [persistentText] 대기 문구로 돌아간다.
     */
    fun showPersistent(text: String, avatar: AgentMember, now: Long) {
        isPersistent = true
        waitingMode = true
        persistentText = text
        if (stage == Stage.HIDDEN || stage == Stage.HIDING) {
            appear(text, avatar, now)
        } else if (text != scene.content.text) {
            replaceText(text, avatar, now)
        } else {
            scene.content = IslandContent(text, avatar)
        }
        collapseAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        scene.needsWindowHeightUpdate = true
    }

    /**
     * 세션 명령 한 줄 표시(세션 자동 시작 포함) — persistent=true · 대기 아님.
     * 이전 결과의 유지 예약은 취소하고 펼쳐진 카드는 접는다.
     */
    fun showSessionCommand(text: String, avatar: AgentMember, now: Long) {
        isPersistent = true
        waitingMode = false
        collapseAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        if (stage == Stage.HIDDEN || stage == Stage.HIDING) {
            appear(text, avatar, now)
        } else {
            if (text != scene.content.text) replaceText(text, avatar, now) else scene.content = IslandContent(text, avatar)
            val card = scene.cards.firstOrNull()
            if (card != null && !card.leaving) collapseCard(now)
        }
        scene.needsWindowHeightUpdate = true
    }

    /**
     * 대기 문구 갱신(경과 초) — 대기 중일 때만 조용히 바꾼다.
     * 동작·결과 표시 중이면 [persistentText] 만 갱신해 두고, 결과가 끝나면 그 문구로 돌아간다.
     */
    fun refreshWaiting(text: String, avatar: AgentMember, now: Long) {
        if (!isPersistent) return
        persistentText = text
        if (!waitingMode) return
        if (stage == Stage.HIDDEN) {
            appear(text, avatar, now)
            return
        }
        if (stage == Stage.HIDING) return
        if (text == scene.content.text) return
        // 슬라이드 없이 폭만 부드럽게 — 1초마다 바뀌는 경과 초에 슬라이드 애니메이션을 붙이지 않는다.
        scene.mainOut = null
        scene.mainIn = IslandLayer(text, now, Spring.paced(IN_DELAY_MS), outgoing = false).slide(0)
        scene.content = IslandContent(text, avatar)
        scene.springs.width.animateTo(pillWidthFor(text), Motion.PILL_RESIZE)
        scene.springs.height.animateTo(metrics.pillH, Motion.PILL_RESIZE)
        scene.needsWindowHeightUpdate = true
    }

    /** 오류 한 줄(holdMs) 표시 후 세션 대기로 복귀한다. */
    fun showSessionError(text: String, avatar: AgentMember, now: Long, holdMs: Long) {
        isPersistent = true
        waitingMode = false
        showResult(
            text = text, avatar = avatar, glyph = ResultGlyph.FAILED, ringColor = IslandColors.DESTRUCTIVE_RED,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = holdMs, stopHoldMs = null,
        )
    }

    /** 연결 끊김 등으로 세션 종료 — 한 줄을 holdMs 동안 보여 주고 스스로 내려간다(persistent=false). */
    fun showSessionEnded(text: String, avatar: AgentMember, now: Long, holdMs: Long) {
        isPersistent = false
        waitingMode = false
        persistentText = ""
        showResult(
            text = text, avatar = avatar, glyph = ResultGlyph.FAILED, ringColor = IslandColors.DESTRUCTIVE_RED,
            now = now, autoExpandCard = false, cardData = null, resultHoldMs = holdMs, stopHoldMs = null,
        )
    }

    /** 세션 종료 — 대기 알약을 접고 창을 내린다(애니메이션 뒤 제거 · 정지 시 0프레임). */
    fun hideSession(now: Long) {
        isPersistent = false
        waitingMode = false
        persistentText = ""
        collapseAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        collapsePending = false
        cardRemoveAt = 0L
        scene.cards.clear()
        if (stage == Stage.HIDDEN || stage == Stage.HIDING) return
        beginHide(now)
    }

    /** STOP 표시처럼 결과 하나만 보여 주고 내려가게 — 세션 유지 플래그만 해제한다. */
    fun clearPersistentFlag() {
        isPersistent = false
        waitingMode = false
        persistentText = ""
    }

    private fun returnToPersistent(now: Long) {
        if (!isPersistent) {
            beginHide(now)
            return
        }
        waitingMode = true
        collapsePending = false
        scene.cards.clear()
        scene.bubbleGlyph = null
        scene.bubbleOut = scene.bubbleIn?.toOutgoing(now, 0)
        scene.bubbleIn = null
        scene.springs.split.animateTo(0f, Motion.BUBBLE_MERGE)
        scene.springs.pillBlob.animateTo(1f, 0.2f, 1.0f)
        scene.springs.outlineFade.animateTo(1f, 0.3f, 1.0f)
        scene.springs.height.animateTo(metrics.pillH, Motion.PILL_REGROW)
        val text = persistentText.ifEmpty { scene.content.text }
        if (text != scene.content.text) {
            scene.mainOut = null
            scene.mainIn = IslandLayer(text, now, Spring.paced(IN_DELAY_MS), outgoing = false).slide(0)
            scene.content = IslandContent(text, AgentMember.DEFAULT)
        } else {
            scene.content = IslandContent(scene.content.text, AgentMember.DEFAULT)
        }
        scene.springs.width.animateTo(pillWidthFor(text), Motion.PILL_RESIZE)
        stage = Stage.SHOWING
        scene.needsWindowHeightUpdate = true
    }

    /** 카드 접힘이 끝났을 때 — 세션이면 대기 문구로 복귀(동작 중이면 그 문구 유지), 아니면 숨김. */
    private fun finishCardCollapse(now: Long) {
        scene.cards.clear()
        collapsePending = false
        cardRemoveAt = 0L
        when {
            !isPersistent -> beginHide(now)
            waitingMode -> returnToPersistent(now)
            else -> {
                stage = Stage.SHOWING
                scene.needsWindowHeightUpdate = true
            }
        }
    }

    /**
     * 결과 표시(성공 `완료! · 2.1초` + 버블 ✓ / 미확인 / 차단 / CONFIRM / STOP 등).
     * @param resultHoldMs 결과 유지시간(기본 1.5초)
     * @param autoExpandCard true 면 [cardData] 로 카드 1장을 자동 펼침(§13-3 조건)
     */
    fun showResult(
        text: String,
        avatar: AgentMember,
        glyph: ResultGlyph,
        ringColor: Int,
        now: Long,
        autoExpandCard: Boolean,
        cardData: IslandCardData?,
        resultHoldMs: Long = config.resultHoldMs.toLong(),
        stopHoldMs: Long? = null,
    ) {
        waitingMode = false
        if (stage == Stage.HIDDEN || stage == Stage.HIDING) {
            appear(text, avatar, now)
        } else if (text != scene.content.text) {
            replaceText(text, avatar, now)
        } else {
            scene.content = IslandContent(text, avatar)
        }

        scene.bubbleGlyph = glyph
        scene.bubbleRingColor = ringColor

        // 등장 220ms 뒤 첫 버블 분리(알약 낙하와 겹치지 않게)
        val sinceAppear = now - scene.appearedAt
        val splitDelay = max(0L, SPLIT_AFTER_APPEAR_MS - sinceAppear)
        bubbleSplitAt = now + splitDelay
        if (splitDelay == 0L) scene.springs.split.animateTo(1f, Motion.BUBBLE_SPLIT)

        collapsePending = false
        if (autoExpandCard && cardData != null) {
            pendingCardData = cardData
            cardExpandAt = now + max(splitDelay, 1L) // 결과 등장 뒤 자동 펼침
            stage = Stage.CARD
        } else {
            pendingCardData = null
            cardExpandAt = 0L
            stage = Stage.RESULT
        }
        val hold = stopHoldMs ?: resultHoldMs
        collapseAt = now + max(hold, splitDelay + BUBBLE_FIRST_IN_MS)
    }

    /** 결과 유지 연장(CONFIRM 은 확인/만료까지). */
    fun extendHold(until: Long) {
        if (until > collapseAt) collapseAt = until
    }

    // ---------------------------------------------------------------- 카드 펼침·접힘
    private fun expandCard(data: IslandCardData, now: Long) {
        val bodyW = metrics.cardWidth()
        val bodyH = cardHeightPx(data.rows.size)
        val card = IslandCard(data, bodyW, bodyH, metrics.cardRadius)
        card.order = 0
        card.startAt = now
        val top = metrics.stackTop()
        card.targetCy = top + bodyH / 2f
        card.targetW = bodyW
        card.targetH = bodyH

        // 알약 사각형에서 morph 되어 쏟아진다
        val pillW = max(scene.springs.width.value(), metrics.pillH * 1.8f)
        card.cy.snapTo(pillCenterY())
        card.w.snapTo(pillW)
        card.h.snapTo(metrics.pillH)
        card.cy.animateTo(card.targetCy, Motion.CARD_DROP)
        card.w.animateTo(card.targetW, Motion.CARD_WIDEN)
        card.h.animateTo(card.targetH, Motion.CARD_GROW)
        card.contentStart = Long.MAX_VALUE // cardContentAt 에서 설정
        scene.cards.clear()
        scene.cards.add(card)
        cardContentAt = now + CARD_CONTENT_DELAY_MS

        scene.mode = IslandMode.EXPANDED
        scene.springs.width.animateTo(metrics.restWidth(), Motion.PILL_GATHER)
        scene.springs.height.animateTo(min(metrics.restWidth(), metrics.pillH), Motion.PILL_GATHER)
        scene.springs.split.animateTo(0f, Motion.BUBBLE_MERGE)
        scene.springs.outlineFade.animateTo(0f, 0.3f, 1.0f)
        pillBlobFadeAt = now + FADE_PILL_BLOB_DELAY_MS

        // 카드가 다 열리기 전에 결과 유지가 끝나지 않게
        collapseAt = max(collapseAt, now + CARD_MIN_HOLD_MS + config.resultHoldMs)
        stage = Stage.CARD
        scene.needsWindowHeightUpdate = true
    }

    private fun collapseCard(now: Long) {
        val card = scene.cards.firstOrNull() ?: return
        if (card.leaving) return
        card.leaving = true
        card.leaveAt = now
        card.leaveFromH = card.h.value()
        card.leaveFromW = card.w.value()
        card.leaveContentAlpha = 1f
        val targetW = max(metrics.pillH, pillWidthFor(scene.content.text))
        card.cy.animateTo(pillCenterY(), Motion.CARD_RETURN)
        card.w.animateTo(targetW, Motion.CARD_FOLD)
        card.h.animateTo(metrics.pillH, Motion.CARD_FOLD)

        scene.springs.width.animateTo(pillWidthFor(scene.content.text), Motion.PILL_REGROW)
        scene.springs.height.animateTo(metrics.pillH, Motion.PILL_REGROW)
        scene.springs.pulse.impulse(0.8f)
        scene.springs.pillBlob.animateTo(1f, 0.2f, 1.0f)
        scene.springs.outlineFade.animateTo(1f, 0.3f, 1.0f)
        cardRemoveAt = now + PILL_SETTLE_TIMEOUT_MS
        collapsePending = true
        scene.needsWindowHeightUpdate = true
    }

    private fun finishCollapseAndHide(now: Long) {
        scene.cards.clear()
        collapsePending = false
        beginHide(now)
    }

    // ---------------------------------------------------------------- 숨김
    private fun beginHide(now: Long) {
        stage = Stage.HIDING
        hideStartedAt = now
        scene.mode = IslandMode.COMPACT
        scene.mainOut = scene.mainIn?.toOutgoing(now, 0)
        scene.mainIn = null
        scene.bubbleOut = scene.bubbleIn?.toOutgoing(now, 0)
        scene.bubbleIn = null
        scene.springs.width.animateTo(metrics.restWidth(), Motion.PILL_SHRINK)
        scene.springs.height.animateTo(min(metrics.restWidth(), metrics.pillH), Motion.PILL_SHRINK)
        scene.springs.split.animateTo(0f, Motion.BUBBLE_MERGE)
        if (metrics.holeD > 0f) {
            scene.springs.visibility.animateTo(0f, 0.22f, 1.0f)
        } else {
            scene.springs.visibility.animateTo(0f, 0.12f, 1.0f)
        }
        scene.needsWindowHeightUpdate = true
    }

    private fun finishHide() {
        stage = Stage.HIDDEN
        scene.mode = IslandMode.HIDDEN
        scene.clearLayers()
        scene.cards.clear()
        scene.bubbleGlyph = null
        bubbleSplitAt = 0L
        pillBlobFadeAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        cardContentAt = 0L
        collapseAt = 0L
        cardRemoveAt = 0L
        collapsePending = false
        hideStartedAt = 0L
        isPersistent = false
        waitingMode = false
        persistentText = ""
        onNeedsWindowRemove?.invoke()
    }

    /** 즉시 정지(OFF·화면 꺼짐·잠금·STOP 전환) — 예약 전부 폐기하고 창을 바로 뺀다. 창 0 · 프레임 0. */
    fun hideImmediately() {
        scene.clearLayers()
        scene.cards.clear()
        scene.bubbleGlyph = null
        bubbleSplitAt = 0L
        pillBlobFadeAt = 0L
        cardExpandAt = 0L
        pendingCardData = null
        cardContentAt = 0L
        collapseAt = 0L
        cardRemoveAt = 0L
        collapsePending = false
        stage = Stage.HIDDEN
        scene.mode = IslandMode.HIDDEN
        scene.springs.visibility.snapTo(0f)
        scene.springs.split.snapTo(0f)
        isPersistent = false
        waitingMode = false
        persistentText = ""
        onNeedsWindowRemove?.invoke()
    }

    /** CONFIRM 확인/만료처럼 외부에서 끝낼 때 — 남은 유지시간을 짧게 만들어 곧 숨긴다. */
    fun finishNow(now: Long) {
        collapseAt = now
    }

    // ---------------------------------------------------------------- 프레임
    /**
     * 한 프레임 진행. 아직 움직이거나 예약이 남아 있으면 true(프레임 재예약), 아니면 false(정지 시 0).
     */
    fun step(now: Long, dtSeconds: Float): Boolean {
        if (stage == Stage.HIDDEN) return false

        scene.springs.step(dtSeconds)
        for (card in scene.cards) card.step(dtSeconds)

        // 예약 시각 처리
        if (bubbleSplitAt > 0L && now >= bubbleSplitAt) {
            bubbleSplitAt = 0L
            scene.springs.split.animateTo(1f, Motion.BUBBLE_SPLIT)
        }
        if (pillBlobFadeAt > 0L && now >= pillBlobFadeAt) {
            pillBlobFadeAt = 0L
            scene.springs.pillBlob.animateTo(0f, 0.2f, 1.0f)
        }
        if (cardExpandAt > 0L && now >= cardExpandAt) {
            cardExpandAt = 0L
            pendingCardData?.let { expandCard(it, now) }
            pendingCardData = null
        }
        if (cardContentAt > 0L && now >= cardContentAt) {
            cardContentAt = 0L
            scene.cards.firstOrNull()?.let { it.contentStart = now }
        }
        if (cardRemoveAt > 0L && now >= cardRemoveAt) {
            cardRemoveAt = 0L
            if (collapsePending) finishCardCollapse(now)
        }
        if (collapseAt > 0L && now >= collapseAt && stage != Stage.HIDING) {
            collapseAt = 0L
            val card = scene.cards.firstOrNull()
            if (card != null && !card.leaving) {
                // 결과 유지가 끝나 카드를 접는다 — 다 접히면 대기 문구로 돌아간다(도중 새 동작이 오면 waitingMode=false 로 덮인다).
                if (isPersistent) waitingMode = true
                collapseCard(now)
            } else if (card == null) {
                if (isPersistent) returnToPersistent(now) else beginHide(now)
            }
        }

        // 레이어 정리
        scene.mainOut?.let { if (it.finished(now)) scene.mainOut = null }
        scene.bubbleOut?.let { if (it.finished(now)) scene.bubbleOut = null }

        if (stage == Stage.HIDING) {
            val hidden = scene.springs.visibility.value() <= HIDE_DONE_ALPHA && !scene.springs.animating()
            val timedOut = now - hideStartedAt >= HIDE_TIMEOUT_MS
            if (hidden || timedOut) {
                finishHide()
                return false
            }
        }

        if (scene.needsWindowHeightUpdate) {
            scene.needsWindowHeightUpdate = false
            onNeedsWindowHeight?.invoke(currentWindowHeight())
        }

        return isActive(now)
    }

    /** 창 높이(px) — 알약만이면 compact, 카드가 있으면 카드 하단 + 40dp. */
    fun currentWindowHeight(): Int {
        val card = scene.cards.firstOrNull()
        if (card != null && stage != Stage.HIDING) {
            val bottom = max(card.cy.value() + card.h.value() / 2f, metrics.stackTop() + card.bodyH)
            return metrics.windowHeightFor(bottom)
        }
        return metrics.compactWindowHeight()
    }

    fun isActive(now: Long): Boolean {
        if (stage == Stage.HIDDEN) return false
        if (scene.springs.animating()) return true
        if (scene.cards.any { it.animating() }) return true
        if (scene.mainOut != null || scene.bubbleOut != null) return true
        if (bubbleSplitAt > now || pillBlobFadeAt > now || cardExpandAt > now || cardContentAt > now) return true
        if (cardRemoveAt > now) return true
        if (collapseAt > 0L) return true
        return false
    }

    /**
     * 자동 카드 펼침 조건(§13-3): ① 액션(또는 연속 체인)이 임계(기본 1.5초) 초과 ② 다단계 체인(2개 이상)
     * ③ CONFIRM 대기 ④ ScreenGuard 차단 ⑤ STOP·실패. 그 외 단발 동작은 알약 + 버블만.
     */
    fun shouldAutoExpand(
        elapsedMs: Long,
        chainLength: Int = 1,
        isConfirm: Boolean = false,
        isBlocked: Boolean = false,
        isStopOrFail: Boolean = false,
    ): Boolean = shouldAutoExpandFor(config, elapsedMs, chainLength, isConfirm, isBlocked, isStopOrFail)

    companion object {
        /** 순수 판정(§13-3) — 컨트롤러가 표시 전 STOP 스냅을 위해 먼저 묻는다(v0.1.4). */
        fun shouldAutoExpandFor(
            config: IslandConfig,
            elapsedMs: Long,
            chainLength: Int = 1,
            isConfirm: Boolean = false,
            isBlocked: Boolean = false,
            isStopOrFail: Boolean = false,
        ): Boolean = elapsedMs > config.cardAutoExpandMs || chainLength >= 2 || isConfirm || isBlocked || isStopOrFail

        // ---- Director.java 정본 수치(축소 이식) ----
        const val CARD_CONTENT_DELAY_MS = 230L
        const val IN_DELAY_MS = 60L
        const val FIRST_CONTENT_IN_MS = 60L
        const val APPEAR_IN_MS = 90L
        const val SPLIT_AFTER_APPEAR_MS = 220L
        const val BUBBLE_FIRST_IN_MS = 180L
        const val PILL_SETTLE_TIMEOUT_MS = 1200L
        const val FADE_PILL_BLOB_DELAY_MS = 260L

        /** 등장 시 알약 높이 = min(rest, pillH)×0.55 — 납작한 방울로 떨어져 바운스. */
        const val APPEAR_HEIGHT_FROM = 0.55f
        const val APPEAR_WIDTH_FROM = 0.92f

        /** 카드를 펼친 뒤 최소 유지(내용이 읽힐 시간). */
        const val CARD_MIN_HOLD_MS = 800L

        const val HIDE_DONE_ALPHA = 0.003f
        const val HIDE_TIMEOUT_MS = 520L
    }
}
