package com.chunbong.phoneagent.core

import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sin

/**
 * v0.2.3 — **「C · 펄 글래스 오로라」 순수 정책**(단위 테스트 대상).
 *
 * 혜성 님 확정(2026-12-27 11:29 카드 선택 + `"ㅇ아니 3"`): 터치 코어·리플·앱 전환 스윕을
 * **C · 펄 글래스 오로라** 한 가지로 적용한다(A 실크 오로라 · B 비비드 오로라 사용 안 함).
 * 시각 정본: `work/phone-agent-v022-aurora-concepts-2026-12-27/src/aurora.js`
 *  - `CONCEPTS.C` 팔레트 · `drawPearlTouch()` · `drawPearlSwipe()`
 *  - 시안 좌표계: 1080px 폭 · density 3(360dp) — 시안 픽셀 × [pxScale](density/3) = 기기 픽셀.
 *
 * **타임라인 불변**: 터치 코어·리플의 시간 계산은 전부 [TouchTracePolicy] 하나를 그대로 쓴다
 * (고속 리드 80ms · 등장 90ms · 총 950ms · 페이드 650→950ms · 탭 플래시 240ms).
 * 이 정책은 **모양(치수·팔레트·스윕 곡선)** 만 정하고, 실행 타임라인은 1ms도 바꾸지 않는다.
 * 리플 속도만 C 시안 정본 **420ms · 2겹**([RIPPLE_SPEED_MS] · [RIPPLE_RINGS])을 쓴다.
 */
object AuroraPearlPolicy {

    const val CONCEPT_ID = "C"
    const val CONCEPT_NAME = "펄 글래스 오로라"

    // ── 팔레트 (정본 aurora.js CONCEPTS.C.colors) ─────────────────────────────
    const val COLOR_PEARL = 0xFFFFF9F4.toInt()
    const val COLOR_PINK = 0xFFFFA6CE.toInt()
    const val COLOR_AQUA = 0xFF68E4DA.toInt()
    const val COLOR_LAV = 0xFFB79EFF.toInt()
    const val COLOR_GOLD = 0xFFFFD084.toInt()
    const val COLOR_MINT = 0xFF98ECC0.toInt()

    // ── 시안 좌표계 ───────────────────────────────────────────────────────────
    /** 시안 렌더 기준 밀도(1080px / 360dp). */
    const val REF_DENSITY = 3f
    const val REF_WIDTH_PX = 1080f
    const val REF_HEIGHT_PX = 2340f

    // ── 터치 코어 (진주빛 광원 렌즈) ──────────────────────────────────────────
    /** 렌즈 코어 반지름(시안 px) — Ø172px ≈ 57dp. */
    const val CORE_RADIUS_PX = 86f
    /** Ø172px → dp (57.3dp). */
    const val CORE_DIAMETER_DP = 172f / REF_DENSITY
    /** 1.5px 콘익 오로라 림 두께(시안 px) ≈ 0.5dp. */
    const val RIM_THICKNESS_PX = 1.5f
    /** 리플 2겹 · 420ms (C 시안 정본 — TouchTracePolicy.plan 의 preferredRippleMs). */
    const val RIPPLE_RINGS = 2
    const val RIPPLE_SPEED_MS = 420
    /** AGSL bounding 창 — 232dp 정사각(최대 링 82dp + 글로우 여유). */
    const val WINDOW_DP = 232f
    /** 시안 회전 위상(rad) — `rot = elapsed × 0.0012 + 0.35`. */
    const val ROT_RAD_PER_MS = 0.0012f
    const val ROT_PHASE_RAD = 0.35f

    // ── 좌→우 앱 전환 스윕 ────────────────────────────────────────────────────
    const val SWEEP_MS = 720L
    /** 전진 경계 `front(p) = 20 + 1100·p^0.92` (시안 px). */
    const val SWEEP_FRONT_BASE_PX = 20f
    const val SWEEP_FRONT_TRAVEL_PX = 1100f
    const val SWEEP_FRONT_EXP = 0.92f
    /** 새 화면 슬라이드 `−76 → 0` (시안 px) · 옛 화면 패럴랙스 `0 → +58px`. */
    const val SWEEP_NEW_SLIDE_PX = 76f
    const val SWEEP_OLD_PARALLAX_PX = 58f
    /** 경계 곡선 `58·(0.5−y/H) + 13·sin(2.2π·y/H + 0.4)` (시안 px). */
    const val SWEEP_CURVE_TILT_PX = 58f
    const val SWEEP_CURVE_WAVE_PX = 13f
    const val SWEEP_CURVE_FREQ = 2.2f
    const val SWEEP_CURVE_PHASE = 0.4f
    /** 투명 굴절 유리광 밴드 — 경계 뒤 −280px ~ 앞 +160px. */
    const val SWEEP_BAND_BACK_PX = 280f
    const val SWEEP_BAND_FRONT_PX = 160f
    const val SWEEP_SPARKLE_COUNT = 12

    /** 시안 픽셀 → 기기 픽셀 배율 (= density / 3). */
    fun pxScale(density: Float): Float = density / REF_DENSITY

    /** 232dp bounding 창의 한 변(px). */
    fun windowSizePx(density: Float): Int = ceil(WINDOW_DP * density).toInt()

    /**
     * 232dp 창의 원점(좌상단) — 터치점이 창 한가운데 오도록 두고, 화면 밖으로 나가지 않게 자른다.
     * (창 안에서의 터치 좌표 = tap − 원점 → 셰이더 `uCenter`.)
     */
    fun windowOrigin(tapX: Int, tapY: Int, screenW: Int, screenH: Int, windowPx: Int): IntArray {
        val maxX = (screenW - windowPx).coerceAtLeast(0)
        val maxY = (screenH - windowPx).coerceAtLeast(0)
        val x = (tapX - windowPx / 2).coerceIn(0, maxX)
        val y = (tapY - windowPx / 2).coerceIn(0, maxY)
        return intArrayOf(x, y)
    }

    /**
     * 한 프레임의 유니폼 값 — 전부 [TouchTracePolicy] 의 함수 결과다(시간 계산은 정책 하나).
     *  · `ring*T` < 0 = 비활성 · `ring*R` = 반지름(px) · `ring*A` = 불투명도(전역 alpha 포함).
     */
    data class Frame(
        val visible: Boolean,
        val alpha: Float,
        val scale: Float,
        val flash: Float,
        val rot: Float,
        val ring1T: Float,
        val ring1R: Float,
        val ring1A: Float,
        val ring2T: Float,
        val ring2R: Float,
        val ring2A: Float,
    )

    fun rotationRad(elapsedMs: Long): Float = elapsedMs * ROT_RAD_PER_MS + ROT_PHASE_RAD

    /**
     * @param elapsedMs 첫 프레임 커밋(시안 기준 시각) 이후 경과
     * @param ringCount 그릴 리플 링 수(0 = 링 없음 · 1~2 = C 정본 2겹 이내)
     */
    fun frame(
        elapsedMs: Long,
        plan: TouchTracePolicy.Plan,
        ringCount: Int = RIPPLE_RINGS,
        density: Float = REF_DENSITY,
    ): Frame {
        val alpha = TouchTracePolicy.globalAlpha(elapsedMs, plan)
        val visible = alpha > 0.003f && TouchTracePolicy.isActive(elapsedMs, plan)
        val scale = TouchTracePolicy.appearScale(elapsedMs, plan.appearMs)
        val flash = TouchTracePolicy.tapFlash(elapsedMs, plan)
        val rot = rotationRad(elapsedMs)
        var r1T = -1f
        var r1R = 0f
        var r1A = 0f
        var r2T = -1f
        var r2R = 0f
        var r2A = 0f
        if (ringCount > 0) {
            val rings = TouchTracePolicy.rings(plan, ringCount.coerceIn(1, RIPPLE_RINGS))
            for ((i, ring) in rings.withIndex()) {
                if (!TouchTracePolicy.ringActive(elapsedMs, ring.startMs, ring.durationMs)) continue
                val prog = TouchTracePolicy.ringProgress(elapsedMs, ring.startMs, ring.durationMs)
                val eased = 1f - (1f - prog) * (1f - prog)      // ease-out — 빠르게 퍼지고 천천히 멈춘다
                val radius = (ring.fromDp + (ring.toDp - ring.fromDp) * eased) * density
                val ra = alpha * ring.alpha * (1f - prog)
                if (i == 0) {
                    r1T = prog; r1R = radius; r1A = ra
                } else {
                    r2T = prog; r2R = radius; r2A = ra
                }
            }
        }
        return Frame(visible, alpha, scale, flash, rot, r1T, r1R, r1A, r2T, r2R, r2A)
    }

    /** 테마의 리플 설정 → 그릴 링 수(0 = `rippleStyle == "none"`, 최대 C 정본 2겹). */
    fun ringCountFor(rippleStyle: String, rippleRings: Int): Int =
        if (rippleStyle == "none") 0 else rippleRings.coerceIn(1, RIPPLE_RINGS)

    // ── 스윕 수식 (시안 px · yNorm = y / H) ───────────────────────────────────
    fun sweepProgress(elapsedMs: Long): Float = (elapsedMs.toFloat() / SWEEP_MS.toFloat()).coerceIn(0f, 1f)

    fun sweepActive(elapsedMs: Long): Boolean = elapsedMs < SWEEP_MS

    /** 전진 경계(시안 px) — 20 + 1100·p^0.92. */
    fun sweepFrontPx(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return SWEEP_FRONT_BASE_PX + SWEEP_FRONT_TRAVEL_PX * p.pow(SWEEP_FRONT_EXP)
    }

    /** 새 화면 진입 이징 — easeOutCubic. */
    fun sweepEnterEase(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return 1f - (1f - p).pow(3)
    }

    /** 옛 화면 패럴랙스 이동(시안 px) — 0 → +58px. */
    fun sweepOldOffsetPx(progress: Float): Float = sweepEnterEase(progress) * SWEEP_OLD_PARALLAX_PX

    /** 새 화면 슬라이드 오프셋(시안 px) — −76 → 0. */
    fun sweepNewOffsetPx(progress: Float): Float = -(1f - sweepEnterEase(progress)) * SWEEP_NEW_SLIDE_PX

    /** 경계 곡선의 가로 오프셋(시안 px) — 58·(0.5−y/H) + 13·sin(2.2π·y/H + 0.4). */
    fun sweepBoundaryOffsetPx(yNorm: Float): Float =
        SWEEP_CURVE_TILT_PX * (0.5f - yNorm) + SWEEP_CURVE_WAVE_PX * sin(yNorm * 3.14159265f * SWEEP_CURVE_FREQ + SWEEP_CURVE_PHASE)

    /** 경계선 x(기기 px) — y 위치(0..1 정규화)와 전진 경계(px). */
    fun sweepBoundaryX(yNorm: Float, frontPx: Float): Float = frontPx + sweepBoundaryOffsetPx(yNorm)

    /** 스윕 글린트 12점의 y(시안 px) — p 와 함께 아래로 흐른다(결정론적). */
    fun sweepSparkleYConcept(s: Int, progress: Float): Float {
        val base = s * 220f + progress * 700f + (s % 4) * 31f
        val wrapped = base - 2400f * kotlin.math.floor(base / 2400f)
        return wrapped - 30f
    }

    /** 스윕 글린트 12점의 x(시안 px) — 경계에서 왼쪽으로 76 + (s%3)·50. */
    fun sweepSparkleXConcept(s: Int, boundaryAtYConcept: Float): Float =
        boundaryAtYConcept - 76f - (s % 3) * 50f
}
