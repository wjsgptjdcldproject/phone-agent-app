package com.chunbong.phoneagent.overlay.island

import kotlin.math.abs
import kotlin.math.min

/**
 * 카메라 홀 측정식(v1.1-final 원본 `IslandPlacement` 부분 이식) — 접근성 서비스 컨텍스트에서 얻은
 * `displayCutout.boundingRectsTop`·`statusBars().top` 값을 그대로 넣어 쓴다.
 * 실기기 값(펀치홀 중심·상태바 높이와의 일치)은 `[미확인 18]`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/IslandPlacement.java @ 4fbf47f (부분 이식)
 */
object IslandGeometry {
    const val CUTOUT_CENTER_TOLERANCE_DP = 10f
    const val CUTOUT_VISIBLE_RATIO = 0.78f
    const val STATUS_BAR_CENTER_RATIO = 0.53f
    const val FALLBACK_STATUS_BAR_DP = 30f

    /** 컷아웃 사각형(px) — Android `Rect` 를 순수 Kotlin 으로 옮긴 값(단위 테스트용). */
    data class CutoutRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) / 2f
    }

    /**
     * 세로/가로 판정(v0.1.4) — 가로 모드·넓은 분할 화면은 아일랜드 숨김 기본(마스터 플랜 [미확인 22]).
     * STOP 버튼은 가로에서도 기하를 다시 읽어 계속 동작한다.
     */
    fun isLandscape(screenW: Int, screenH: Int): Boolean = screenW > screenH && screenH > 0

    /**
     * 컷아웃 사각형 여러 개(가로 모드의 가장자리 컷아웃 등) 중 **위쪽 가운데** 컷아웃 하나를 고른다(v0.1.4).
     * 중심이 화면 중앙 ±10dp 안인 것만 후보이고, 그중 중앙에 가장 가까운 것. 없으면 null(=홀 없음 취급).
     */
    fun pickTopCutout(rects: List<CutoutRect>, screenW: Int, density: Float): CutoutRect? {
        val middle = screenW / 2f
        val tolerance = CUTOUT_CENTER_TOLERANCE_DP * density
        return rects
            .filter { it.width > 0f && it.height > 0f && abs(it.centerX - middle) <= tolerance }
            .minByOrNull { abs(it.centerX - middle) }
    }

    /**
     * 카메라 홀 지름: 컷아웃 사각형이 있고 중심이 화면 중앙 ±10dp 이면 **컷아웃 사각형의** min(w,h)×0.78, 아니면 0.
     * (원본 `cameraHoleDiameter` 는 `getBoundingRectTop()` 의 폭·높이를 쓴다 — 화면 폭·높이가 아니다.
     *  실기기 SM_S928N: 컷아웃 Rect(686,0-754,128) → 68×0.78 = 53.04px.)
     */
    fun holeDiameter(
        screenW: Int,
        cutoutLeft: Float?,
        cutoutTop: Float?,
        cutoutRight: Float?,
        cutoutBottom: Float?,
        density: Float,
    ): Float {
        if (cutoutLeft == null || cutoutTop == null || cutoutRight == null || cutoutBottom == null) return 0f
        if (cutoutRight <= cutoutLeft || cutoutBottom <= cutoutTop) return 0f
        val cutoutCenterX = (cutoutLeft + cutoutRight) / 2f
        val centerX = screenW / 2f
        if (abs(cutoutCenterX - centerX) > CUTOUT_CENTER_TOLERANCE_DP * density) return 0f
        return min(cutoutRight - cutoutLeft, cutoutBottom - cutoutTop) * CUTOUT_VISIBLE_RATIO
    }

    /** 상태바 중심 y = 0.53 × 상태바 높이(없으면 30dp 높이로 폴백). */
    fun centerY(statusBarHeightPx: Float?, density: Float): Float {
        val h = statusBarHeightPx?.takeIf { it > 0f } ?: (FALLBACK_STATUS_BAR_DP * density)
        return STATUS_BAR_CENTER_RATIO * h
    }

    /** 카메라 홀 중심 x(중앙 ±10dp 안이면 컷아웃 중심, 아니면 화면 중앙). */
    fun centerX(screenW: Int, cutoutCenterX: Float?, density: Float): Float {
        val middle = screenW / 2f
        if (cutoutCenterX == null) return middle
        return if (abs(cutoutCenterX - middle) <= CUTOUT_CENTER_TOLERANCE_DP * density) cutoutCenterX else middle
    }
}

/**
 * 아일랜드 치수(px) + 카메라 홀 위치. 밀도에서 한 번 파생하고, 화면에 따라 달라지는 값은 `update` 로 갱신.
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §4-1`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Metrics.java @ 4fbf47f
 */
class IslandMetrics(val density: Float) {
    var pillH: Float = dp(30f)
        private set
    val padding: Float = dp(9f)
    val holeGap: Float = dp(6f)
    val innerGap: Float = dp(8f)
    var leadSize: Float = dp(20f)
        private set
    var ringSize: Float = dp(17f)
        private set
    var bubbleR: Float = dp(15f)
        private set
    val bubbleGap: Float = dp(6f)
    var minPillW: Float = dp(64f)
        private set
    val outlineW: Float = maxOf(1.5f, dp(0.7f))
    val cardRadius: Float = dp(28f)
    val cardGap: Float = dp(8f)
    val holeTextPadding: Float = dp(16f)
    val windowMargin: Float = dp(WINDOW_MARGIN_DP)

    var cardMargin: Float = dp(12f)
        private set
    var cardMaxW: Float = dp(420f)
        private set
    var maxPillW: Float = dp(232f)
        private set
    private var userMaxW: Float = 0f

    var screenW: Int = 0
        private set
    var cx: Float = 0f
        private set
    var cy: Float = 0f
        private set
    var holeD: Float = 0f
        private set
    var tablet: Boolean = false
        private set

    /** 표시 위치 — 기본 `HOLE_CENTER`(원본). 앱 기본값은 `IslandConfig.placement = TOP_RIGHT`.
     *  `TOP_RIGHT` = 「휴대폰 기준 가장 최상단, 중앙에서 우측」(혜성 님 2026-12-25 00:35):
     *  왼쪽 끝을 카메라 홀 오른쪽 모서리(+holeGap)에 고정하고 **오른쪽으로만** 자란다. */
    var placement: IslandPlacement = IslandPlacement.HOLE_CENTER
        private set

    fun dp(v: Float): Float = density * v

    /** 배치 변경. 바뀐 게 있으면 true. */
    fun applyPlacement(p: IslandPlacement): Boolean {
        if (placement == p) return false
        placement = p
        recomputeMaxWidth()
        return true
    }

    /** 컷아웃 사각형 폭(px) — holeD = cutout min(w,h)×0.78 이므로 폭 = holeD / 0.78 (홀이 없으면 0). */
    val holeRectW: Float get() = if (holeD > 0f) holeD / IslandGeometry.CUTOUT_VISIBLE_RATIO else 0f

    /** TOP_RIGHT 배치의 왼쪽 기준선(px) = 카메라 홀 오른쪽 모서리 + holeGap (홀이 없으면 화면 중앙 + 8dp). */
    val anchorLeft: Float
        get() = if (holeD > 0f) cx + holeRectW / 2f + holeGap else cx + dp(8f)

    /** 상태바 아래 끝(px) — HANGING(홀 아래) 폴백이 이 아래에서 시작한다. */
    val statusBarBottom: Float get() = cy / IslandGeometry.STATUS_BAR_CENTER_RATIO

    /**
     * 알약 중심 y(px) — `HANGING`(홀 아래 폴백)이면 상태바 아래 끝 + 2dp + 알약 반높이, 아니면 상태바 중심 `cy`.
     * v0.1.4: 이전에는 Director 만 이 값을 써서 카드 위치만 내려가고 정작 알약은 `cy`(상태바)에 그려졌다.
     */
    fun pillCenterY(): Float =
        if (placement == IslandPlacement.HANGING && holeD > 0f) statusBarBottom + dp(2f) + pillH / 2f else cy

    /** TOP_RIGHT 에서 알약이 오른쪽으로 쓸 수 있는 폭(px) — 오른쪽 마진까지. */
    fun rightRoom(): Float = (screenW - cardMargin - anchorLeft).coerceAtLeast(minPillW)

    /**
     * 디자인 탭 「알약 높이(85~115%)」·「최대 폭(자동/64~232dp)」. 바뀐 게 있으면 true.
     */
    fun applySize(heightPercent: Int, maxWidthDp: Int): Boolean {
        val p = heightPercent.coerceIn(85, 115)
        val scale = p / 100f
        val newH = dp(30f) * scale
        val newMax = if (maxWidthDp <= 0) 0f else dp(maxWidthDp.coerceIn(64, 232).toFloat())
        if (abs(pillH - newH) < 0.5f && abs(userMaxW - newMax) < 0.5f) return false
        pillH = newH
        leadSize = dp(20f) * scale
        ringSize = dp(17f) * scale
        bubbleR = dp(15f) * scale
        userMaxW = newMax
        recomputeMaxWidth()
        return true
    }

    /**
     * 화면 기하 갱신. 같으면 false.
     * @param holeDiameter [IslandGeometry.holeDiameter] 결과(없으면 0)
     */
    fun update(screenWidth: Int, centerX: Float, centerY: Float, holeDiameter: Float, isTablet: Boolean): Boolean {
        val same = screenW == screenWidth && abs(cx - centerX) <= 1.5f && abs(cy - centerY) <= 1.5f &&
            abs(holeD - holeDiameter) <= 1.5f && tablet == isTablet
        if (same) return false
        screenW = screenWidth
        cx = centerX
        cy = centerY
        holeD = holeDiameter
        tablet = isTablet
        cardMargin = dp(if (isTablet) 16f else 12f)
        cardMaxW = dp(if (isTablet) 380f else 420f)
        recomputeMaxWidth()
        return true
    }

    private fun recomputeMaxWidth() {
        val automatic = if (tablet) {
            min(screenW * AUTO_MAX_TABLET_SHARE, dp(AUTO_MAX_TABLET_DP))
        } else {
            min(screenW * AUTO_MAX_SCREEN_SHARE, dp(AUTO_MAX_PHONE_DP))
        }
        val base = if (userMaxW > 0f) min(userMaxW, screenW * 0.96f) else automatic
        val cap = if (placement == IslandPlacement.TOP_RIGHT) {
            // 중앙(홀 오른쪽 모서리)에서 오른쪽 마진까지의 여유
            if (screenW > 0) screenW - cardMargin - anchorLeft else base
        } else {
            // 홀 중심 좌우 여유(가장자리 16dp) — 상태바 아이콘과의 실제 여유는 [미확인 17]
            val room = 2f * min(cx, screenW - cx) - dp(16f)
            if (room > 0f) room else automatic
        }
        maxPillW = maxOf(minPillW, min(base, cap))
    }

    /** 폭 상한 적용 후 다시 계산(자동 최대 폭 문구가 넘지 않게). */
    fun applyMaxWidthCap(capPx: Float) {
        if (capPx > 0f) maxPillW = maxOf(minPillW, min(maxPillW, capPx))
    }

    /** 쉬는(빈) 알약 폭: 카메라 홀 안에 쏙, 홀이 없으면 작은 방울. */
    fun restWidth(): Float = if (holeD > 0f) holeD * 0.92f else pillH * 0.45f

    /** 「항상 표시」 빈 알약 폭(우리 v1.2 는 동작 중에만 표시 — 참고). */
    fun idleWidth(): Float = maxOf(minPillW, holeD + dp(IDLE_MARGIN_DP))

    fun cardWidth(): Float = if (placement == IslandPlacement.TOP_RIGHT) {
        // 중앙-우측 기준선에서 오른쪽 마진까지
        min(screenW - cardMargin - anchorLeft, cardMaxW).coerceAtLeast(minPillW)
    } else {
        min(screenW - cardMargin * 2f, cardMaxW)
    }

    /** 첫 카드의 top. */
    fun stackTop(): Float = pillCenterY() + pillH / 2f + dp(8f)

    /** 알약 + 바운스 여유를 담는 창 높이. TOP_RIGHT 는 알약 오른쪽 아래로 떨어지는 결과 버블까지 포함. */
    fun compactWindowHeight(): Int {
        val pillCy = pillCenterY()
        val base = pillCy + pillH / 2f + windowMargin
        if (placement == IslandPlacement.TOP_RIGHT) {
            val bubbleBottom = pillCy + pillH / 2f + bubbleGap + 2f * bubbleR + dp(8f)
            return Math.round(maxOf(base, bubbleBottom))
        }
        return Math.round(base)
    }

    /** bottom 까지 내용이 있을 때의 창 높이. */
    fun windowHeightFor(bottom: Float): Int = Math.round(windowMargin + bottom)

    /**
     * 도형 왼쪽 끝. 기본은 홀 중심 정렬 후 좌우 마진 안으로 클램프.
     * TOP_RIGHT 는 **왼쪽 끝을 anchorLeft 에 고정**하고 폭이 늘면 오른쪽으로만 자란다(오른쪽 마진 초과 시 왼쪽으로 당김).
     */
    fun centredLeft(w: Float): Float {
        if (placement == IslandPlacement.TOP_RIGHT) {
            val rightLimit = screenW - cardMargin
            return if (anchorLeft + w <= rightLimit) anchorLeft else maxOf(cardMargin, rightLimit - w)
        }
        var left = cx - w / 2f
        if (w < screenW) {
            left = maxOf(min(left, (screenW - cardMargin) - w), cardMargin)
        }
        return left
    }

    /** 알약 왼쪽 끝(px). TOP_RIGHT 는 anchorLeft 고정, 그 외는 cx 중심. */
    fun pillLeft(w: Float): Float = if (placement == IslandPlacement.TOP_RIGHT) {
        val rightLimit = screenW - cardMargin
        if (anchorLeft + w <= rightLimit) anchorLeft else maxOf(cardMargin, rightLimit - w)
    } else {
        cx - w / 2f
    }

    /** 넓은 팝업 폭(우리 v1.2 미사용 — 참고). */
    fun fullPillW(): Float {
        val wide = pillH * FULL_WIDTH_ASPECT
        val room = 2f * min(cx, screenW - cx) - 2f * dp(FULL_WIDTH_MARGIN_DP)
        return maxOf(maxPillW, min(wide, room))
    }

    companion object {
        const val WINDOW_MARGIN_DP = 40f
        const val IDLE_MARGIN_DP = 16f
        const val AUTO_MAX_SCREEN_SHARE = 0.56f
        const val AUTO_MAX_PHONE_DP = 232f
        const val AUTO_MAX_TABLET_DP = 300f
        const val AUTO_MAX_TABLET_SHARE = 0.40f
        const val FULL_WIDTH_ASPECT = 8.8f
        const val FULL_WIDTH_MARGIN_DP = 8f
    }
}
