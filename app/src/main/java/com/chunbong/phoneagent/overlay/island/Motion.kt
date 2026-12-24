package com.chunbong.phoneagent.overlay.island

/**
 * 아일랜드 모션 언어 — 움직임의 종류마다 이름 붙은 스프링 하나(전부 같은 느낌을 공유한다).
 * `response` = 스프링 주기(초, 작을수록 빠름) · `damping` = 감쇠비(1 미만이면 오버슈트).
 * 수치 정본: `DYNAMIC_ISLAND_DEEP_DIVE.md §2-2`.
 *
 * Ported from sampple-korea/dynamicisland (MIT) — island/graphics/Motion.java @ 4fbf47f
 */
class Motion(val response: Float, val damping: Float) {
    /** 같은 스프링을 factor 배 빠르게. */
    fun faster(factor: Float): Motion = Motion(response / factor, damping)

    companion object {
        /** 카메라 홀에서 알약이 자라남(생동감 있는 오버슈트). */
        val PILL_GROW = Motion(0.42f, 0.6f)

        /** 알약 높이가 자라며 나타남(떨어져 한 번 튕김). */
        val PILL_DROP = Motion(0.36f, 0.55f)

        /** 새 내용에 맞춰 알약 폭 변경. */
        val PILL_RESIZE = Motion(0.34f, 0.72f)

        /** 숨을 때 카메라 홀로 수축. */
        val PILL_SHRINK = Motion(0.32f, 0.78f)

        /** 카드를 열며 알약이 카드로 쏟아져 들어감. */
        val PILL_GATHER = Motion(0.36f, 0.7f)

        /** 카드를 삼킨 뒤 알약이 다시 부풀어 오름. */
        val PILL_REGROW = Motion(0.4f, 0.58f)

        /** 카드가 알약에서 제자리로 떨어짐. */
        val CARD_DROP = Motion(0.5f, 0.66f)

        /** 카드가 전체 폭으로 넓어짐. */
        val CARD_WIDEN = Motion(0.44f, 0.68f)

        /** 카드가 전체 높이로 자라남. */
        val CARD_GROW = Motion(0.5f, 0.64f)

        /** 카드가 알약으로 다시 빨려 들어감. */
        val CARD_RETURN = Motion(0.3f, 0.9f)

        /** 카드가 좁아지며 납작해짐. */
        val CARD_FOLD = Motion(0.3f, 0.9f)

        /** 알약에서 버블이 떨어져 나옴. */
        val BUBBLE_SPLIT = Motion(0.46f, 0.56f)

        /** 버블이 알약으로 녹아 들어감. */
        val BUBBLE_MERGE = Motion(0.32f, 0.82f)

        /** 고무줄처럼 복귀(스택 드래그 — 우리 v1.2 미사용 참고값). */
        val RUBBER_RELEASE = Motion(0.44f, 0.5f)

        /** 누름(터치 없음 — 참고값). */
        val PRESS_DOWN = Motion(0.18f, 0.9f)
        val PRESS_UP = Motion(0.34f, 0.5f)

        /** 이름 있는 16종 목록(테스트·문서 대조용). */
        val ALL: List<Motion> = listOf(
            PILL_GROW, PILL_DROP, PILL_RESIZE, PILL_SHRINK, PILL_GATHER, PILL_REGROW,
            CARD_DROP, CARD_WIDEN, CARD_GROW, CARD_RETURN, CARD_FOLD,
            BUBBLE_SPLIT, BUBBLE_MERGE, RUBBER_RELEASE, PRESS_DOWN, PRESS_UP,
        )
    }
}
