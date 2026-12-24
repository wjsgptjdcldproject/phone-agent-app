package com.chunbong.phoneagent.overlay.island

/**
 * 알약·버블·카드 스택 전체를 움직이는 씬 스프링 13종(카드는 각자 소유).
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §2-3`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/view/Springs.java @ 4fbf47f
 */
class IslandSprings {
    val width = Spring(0.0f, 0.4f, 0.8f).setValueThreshold(0.4f)
    val height = Spring(0.0f, 0.4f, 0.8f).setValueThreshold(0.4f)
    val visibility = Spring(0.0f, 0.2f, 1.0f).setValueThreshold(0.002f)

    /** 1 = 표시, 0 = 억제(전체 화면 앱 등). */
    val suppress = Spring(1.0f, 0.25f, 1.0f).setValueThreshold(0.002f)

    /** 누르는 동안 스케일(터치 없음 — 참고값). */
    val press = Spring(1.0f, 0.2f, 0.9f).setValueThreshold(5.0E-4f)

    /** 알약 작은 바운스 — 내용 갱신 시 `impulse(1.6)`, 카드를 삼킬 때 `impulse(0.8)`. */
    val pulse = Spring(0.0f, 0.3f, 0.55f).setValueThreshold(5.0E-4f)
    val offsetX = Spring(0.0f, 0.35f, 0.7f).setValueThreshold(0.3f)

    /** 0 = 버블 합쳐짐, 1 = 완전히 분리. */
    val split = Spring(0.0f, 0.42f, 0.62f).setValueThreshold(0.002f)

    /** 카드가 쏟아질 때 알약 검정 불투명도. */
    val pillBlob = Spring(1.0f, 0.2f, 1.0f).setValueThreshold(0.002f)

    /** 알약 얇은 외곽선 알파(카드가 나가면 0 → 이음새 숨김). */
    val outlineFade = Spring(1.0f, 0.3f, 1.0f).setValueThreshold(0.002f)

    /** 스택 좌우·상하 드래그(우리 v1.2 는 스택 1장·드래그 없음 — 값은 0 유지). */
    val stackDx = Spring(0.0f, 0.45f, 0.55f).setValueThreshold(0.3f)
    val stackDy = Spring(0.0f, 0.45f, 0.55f).setValueThreshold(0.3f)

    /** 1 = 있음, 0 = 알림창이 내려와 점으로 줄어 사라짐(참고값 — 셰이드 처리 없음). */
    val shadeGate = Spring(1.0f, 0.3f, 0.9f).setValueThreshold(0.002f)

    private val all: Array<Spring> = arrayOf(
        width, height, visibility, suppress, press, pulse, offsetX, split,
        pillBlob, outlineFade, stackDx, stackDy, shadeGate,
    )

    val springCount: Int get() = all.size

    fun animating(): Boolean = all.any { !it.isAtRest }

    /** 모든 스프링을 dt(초)만큼 진행(short-circuit 없음). 하나라도 아직 움직이면 true. */
    fun step(dt: Float): Boolean {
        var moving = false
        for (s in all) {
            moving = s.step(dt) or moving
        }
        return moving
    }

    fun snapAllToRest() {
        for (s in all) s.snapTo(s.target())
    }
}
