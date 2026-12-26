package com.chunbong.phoneagent.core

import kotlin.math.abs

/**
 * v0.1.11 — 우측 상단 엣지 숨김형 STOP 오버레이 정책(순수 로직 · 단위 테스트 대상).
 *
 * 기본(DOCKED): 화면 **오른쪽 엣지 · 상태바·아일랜드 아래**에 얇은 빨간 핸들(18dp × 56dp)만 붙어 있다.
 * 펼침(EXPANDED): 핸들을 1회 탭하거나 왼쪽으로 스와이프하면 빨간 STOP 원(56dp)이 왼쪽으로 슬라이드되어 나오고
 *  (창 폭 82dp = STOP 56 + 간격 8 + 핸들 띠 18), STOP 원 탭 → 즉시 전체 중단, 접기 띠 탭 · 바깥 터치 ·
 *  4초 무조작 → 다시 오른쪽 엣지 핸들로 접힌다.
 *
 * y 위치: 상단 아일랜드(TOP_RIGHT)의 결과 버블·최대 알약(115%)까지의 아래 끝(알약 중심 + 65.75dp)보다
 *  12dp 더 아래. 알약 중심은 `IslandGeometry.STATUS_BAR_CENTER_RATIO(0.53) × 상태바 높이` 이므로
 *  S24U(상태바 120px · density 3.75): 63.6 + (65.75 + 12) × 3.75 = 355.2px → 핸들 y 355..565px
 *  (아일랜드 최대 아래 끝 310.2px 보다 45px=12dp 아래 · 상태바 120px 보다 235px 아래).
 */
enum class StopRevealState { DOCKED, EXPANDED }

/** STOP 핸들/버튼에 일어나는 사용자 이벤트. */
enum class StopRevealEvent { HANDLE_TAP, HANDLE_SWIPE_LEFT, COLLAPSE_TAP, STOP_TAP, OUTSIDE_TOUCH }

/** 펼친 STOP 창 안의 탭 영역 — 왼쪽 STOP 원 vs 오른쪽 접기 띠. */
enum class StopHitArea { STOP, COLLAPSE }

/** STOP 엣지 배치에 필요한 최소 화면 기하(px · density). */
data class StopEdgeGeometry(
    val screenW: Float,
    val screenH: Float,
    val statusBarInset: Float,
    val density: Float,
)

object StopRevealPolicy {
    /** 접힘 핸들 폭(dp) — 화면 오른쪽 엣지에 붙는 얇은 띠. */
    const val HANDLE_WIDTH_DP = 18f
    /** 핸들·STOP 창 높이(dp) — STOP 원 한 변과 같다. */
    const val HANDLE_HEIGHT_DP = 56f
    /** STOP 원 지름(dp) — v0.1.10 STOP 버튼과 동일. */
    const val STOP_SIZE_DP = 56f
    /** STOP 원과 접기 띠 사이 간격(dp). */
    const val STOP_GAP_DP = 8f
    /** 펼친 창 폭(dp) = STOP 56 + 간격 8 + 핸들 띠 18 = 82dp. */
    const val EXPANDED_WIDTH_DP = STOP_SIZE_DP + STOP_GAP_DP + HANDLE_WIDTH_DP
    /** 펼친 뒤 무조작 자동 접힘(ms). */
    const val AUTO_COLLAPSE_MS = 4_000L
    /** 핸들에서 왼쪽 스와이프로 인정하는 최소 가로 이동(dp). */
    const val SWIPE_LEFT_DP = 24f
    /** 탭으로 인정하는 최대 손가락 이동(dp). */
    const val TAP_SLOP_DP = 8f

    /** 아일랜드 알약 중심 y = 0.53 × 상태바(IslandGeometry.STATUS_BAR_CENTER_RATIO). */
    const val ISLAND_CENTER_RATIO = 0.53f

    /**
     * 아일랜드 알약 중심에서 아래로 가장 길게 뻗는 거리(dp·px 아님).
     * 115% 알약 높이(34.5dp) 기준: 알약 반 17.25 + 버블 간격 6 + 버블 지름 34.5 + 8dp 여유 = 65.75dp.
     * (`IslandMetrics.compactWindowHeight()` 의 TOP_RIGHT 결과 버블 포함 높이와 같은 값)
     */
    const val ISLAND_BELOW_CENTER_DP = 65.75f
    /** 아일랜드 아래로 더 두는 안전 간격(dp). */
    const val ISLAND_CLEAR_GAP_DP = 12f

    /** 상태 전이 — 순수 함수. */
    fun next(state: StopRevealState, event: StopRevealEvent): StopRevealState = when (event) {
        StopRevealEvent.HANDLE_TAP ->
            if (state == StopRevealState.DOCKED) StopRevealState.EXPANDED else StopRevealState.DOCKED
        StopRevealEvent.HANDLE_SWIPE_LEFT -> StopRevealState.EXPANDED
        StopRevealEvent.COLLAPSE_TAP,
        StopRevealEvent.STOP_TAP,
        StopRevealEvent.OUTSIDE_TOUCH,
        -> StopRevealState.DOCKED
    }

    /** 펼친 상태에서 idleMs 가 자동 접힘 시간(4초)을 넘었는가. */
    fun shouldAutoCollapse(state: StopRevealState, idleMs: Long): Boolean =
        state == StopRevealState.EXPANDED && idleMs >= AUTO_COLLAPSE_MS

    /** 핸들·STOP 창의 위쪽 y(px) — 상태바 아래 · 아일랜드(TOP_RIGHT) 아래 + 12dp. */
    fun dockedTopPx(g: StopEdgeGeometry): Float {
        val belowIsland = ISLAND_CENTER_RATIO * g.statusBarInset +
            (ISLAND_BELOW_CENTER_DP + ISLAND_CLEAR_GAP_DP) * g.density
        // 아주 작은 화면에서도 하단 8dp 위로는 넘지 않게 한다.
        val maxTop = g.screenH - (HANDLE_HEIGHT_DP + 8f) * g.density
        return belowIsland.coerceIn(0f, maxOf(0f, maxTop))
    }

    /** 접힘 핸들 사각형(px) — 화면 오른쪽 엣지에 붙는다(right = screenW). */
    fun dockedRect(g: StopEdgeGeometry): RectX {
        val w = HANDLE_WIDTH_DP * g.density
        val h = HANDLE_HEIGHT_DP * g.density
        val top = dockedTopPx(g)
        return RectX(g.screenW - w, top, g.screenW, top + h)
    }

    /** 펼친 STOP 캡슐 사각형(px) — 오른쪽 끝은 그대로 화면 엣지, 왼쪽으로 82dp 만큼 자란다. */
    fun expandedRect(g: StopEdgeGeometry): RectX {
        val w = EXPANDED_WIDTH_DP * g.density
        val h = HANDLE_HEIGHT_DP * g.density
        val top = dockedTopPx(g)
        return RectX(g.screenW - w, top, g.screenW, top + h)
    }

    fun rectFor(state: StopRevealState, g: StopEdgeGeometry): RectX =
        if (state == StopRevealState.EXPANDED) expandedRect(g) else dockedRect(g)

    /** 펼친 창 안에서 로컬 x 가 STOP 원 영역인가 — 오른쪽 18dp 띠는 접기 영역. */
    fun hitTestExpanded(localX: Float, windowWidthPx: Float, density: Float): StopHitArea {
        val boundary = windowWidthPx - HANDLE_WIDTH_DP * density
        return if (localX < boundary) StopHitArea.STOP else StopHitArea.COLLAPSE
    }

    /** 핸들에서 왼쪽으로 스와이프했는가 — 가로 이동 ≥ 24dp 이고 세로보다 가로가 커야 한다. */
    fun isSwipeLeft(dxPx: Float, dyPx: Float, density: Float): Boolean =
        dxPx <= -SWIPE_LEFT_DP * density && abs(dxPx) > abs(dyPx)

    /** 손가락 이동이 8dp 안이면 탭으로 본다. */
    fun isTap(dxPx: Float, dyPx: Float, density: Float): Boolean {
        val slop = TAP_SLOP_DP * density
        return abs(dxPx) <= slop && abs(dyPx) <= slop
    }

    /** 펼침 애니메이션 진행도(0 = 접힘 폭, 1 = 펼친 폭) → 창 폭(px). */
    fun widthForFraction(fraction: Float, density: Float): Float {
        val f = fraction.coerceIn(0f, 1f)
        val docked = HANDLE_WIDTH_DP * density
        val expanded = EXPANDED_WIDTH_DP * density
        return docked + (expanded - docked) * f
    }

    /** 창 폭(px) → 펼침 진행도(0..1) — STOP 글자 투명도에 쓴다. */
    fun fractionForWidth(widthPx: Float, density: Float): Float {
        val docked = HANDLE_WIDTH_DP * density
        val expanded = EXPANDED_WIDTH_DP * density
        if (expanded <= docked) return 0f
        return ((widthPx - docked) / (expanded - docked)).coerceIn(0f, 1f)
    }
}

/**
 * v0.1.11 — STOP 핸들 접힘/펼침 상태 머신(순수 로직 · 단위 테스트 대상).
 *  · 기본 DOCKED → 핸들 탭 · 좌측 스와이프 → EXPANDED
 *  · EXPANDED → STOP 탭 · 접기 띠 탭 · 바깥 터치 → DOCKED
 *  · EXPANDED 에서 마지막 조작(펼침 포함) 뒤 [autoCollapseMs](기본 4초) 무조작 → DOCKED ([onTick])
 */
class StopRevealStateMachine(
    private val autoCollapseMs: Long = StopRevealPolicy.AUTO_COLLAPSE_MS,
) {
    var state: StopRevealState = StopRevealState.DOCKED
        private set
    private var lastActivityMs: Long? = null

    val isExpanded: Boolean get() = state == StopRevealState.EXPANDED

    /** 이벤트를 적용하고 새 상태를 돌려준다. 펼침으로 바뀌면 그 시각을 「마지막 조작」으로 기록한다. */
    fun dispatch(event: StopRevealEvent, nowMs: Long): StopRevealState {
        state = StopRevealPolicy.next(state, event)
        lastActivityMs = if (state == StopRevealState.EXPANDED) nowMs else null
        return state
    }

    /** 펼친 상태에서 창 안을 만지는 동안 자동 접힘 시계를 다시 시작한다. */
    fun onTouchActivity(nowMs: Long) {
        if (state == StopRevealState.EXPANDED) lastActivityMs = nowMs
    }

    /** 자동 접힘 타이머 확인 — 마지막 조작 뒤 autoCollapseMs 가 지났으면 DOCKED 로 내린다. */
    fun onTick(nowMs: Long): StopRevealState {
        val since = lastActivityMs ?: return state
        if (state == StopRevealState.EXPANDED && nowMs - since >= autoCollapseMs) {
            state = StopRevealState.DOCKED
            lastActivityMs = null
        }
        return state
    }

    /** 창 제거·hide 시 초기화. */
    fun reset() {
        state = StopRevealState.DOCKED
        lastActivityMs = null
    }
}
