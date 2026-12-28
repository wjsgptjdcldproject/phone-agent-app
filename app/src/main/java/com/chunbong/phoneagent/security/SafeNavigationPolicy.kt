package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.ActionKind

/**
 * v0.1.13 — **비파괴 탈출 내비게이션 화이트리스트**(순수 로직 · 단위 테스트 대상).
 *
 * 실전 P0(2026-12-26 17:00~17:01 KST): 당근 검색 결과 산문에 민감 키워드가 하나 걸리자
 *  · `key back` 까지 `4005 keyword_guard` 로 막혀 에이전트가 화면에 갇혔고(데드엔드),
 *  · Pickle 채팅 화면에서 `"보안"`·`"금융"` 이야기를 나눈 상태였더니 `open_app com.towneers.www`(일반 앱 열기)까지
 *    `4005 keyword_guard` 로 차단됐다.
 *
 * 해석: 아래 동작은 **입력·전송·결제·확인을 전혀 할 수 없는** 안전한 이동뿐이므로 키워드 일치와 무관하게 통과시킨다.
 *  1) `back` (KEYCODE_BACK / GLOBAL_ACTION_BACK)
 *  2) `home` (KEYCODE_HOME / GLOBAL_ACTION_HOME)
 *  3) `open_app` — **단, 대상 패키지가 허용 목록 안이고 차단·하드 차단 목록에 없는 일반 앱일 때만**
 *     (그 검증은 [AllowlistGuard] 가 키워드 검사보다 먼저 마친다 — 차단 앱·하드 차단·허용 밖 대상은 여기 도달하기 전에 거부된다)
 *
 * 보안선은 그대로다: 차단/하드 차단 패키지(금융·결제·인증 앱) 화면에서는 back·home 도 계속 거부되고
 * (`AllowlistGuard.checkOriginWindow` 가 먼저 거부), 비밀번호 필드(`PASSWORD_FIELD`) · CONFIRM 대기(`CONFIRM_ACTIVE`) ·
 * 잠금(`LOCKED`) · 화면 꺼짐(`SCREEN_OFF`) · 허용 목록 밖 앱(`NOT_ALLOWLISTED`)도 키워드 규칙보다 먼저 거부된다.
 * 화이트리스트에 없는 동작(탭·롱프레스·스와이프·입력·recents)은 v0.1.12 그대로 `4005 keyword_guard`.
 */
object SafeNavigationPolicy {
    /** 입력·전송·결제·확인 불가한 탈출 키 이름(소문자). `recents` 는 화이트리스트가 아니다. */
    val ESCAPE_KEYS: Set<String> = setOf("back", "home")

    /** `key` 메서드의 key 파라미터가 탈출 화이트리스트인가. */
    fun isEscapeKeyName(keyName: String?): Boolean = keyName?.trim()?.lowercase() in ESCAPE_KEYS

    /** 동작 종류(ActionKind)가 탈출 키(back·home)인가 — 컨트롤러가 GuardContext.escapeKey 로 넘긴다. */
    fun isEscapeKind(kind: ActionKind?): Boolean = kind == ActionKind.KEY_BACK || kind == ActionKind.KEY_HOME

    /**
     * v0.2.5 — 내비게이션 키(back·home·recents)인가. 컨트롤러가 GuardContext.navigationKey 로 넘긴다.
     * 키워드 탈출 화이트리스트([ESCAPE_KEYS] — back·home)와 별개다: 런처·SystemUI 표면에서의 비파괴 이동 예외([V025NavGuardPolicy])에만 쓴다.
     */
    fun isNavigationKind(kind: ActionKind?): Boolean =
        kind == ActionKind.KEY_BACK || kind == ActionKind.KEY_HOME || kind == ActionKind.KEY_RECENTS

    /**
     * 키워드 일치 화면에서도 이 동작을 허용하는가.
     * @param action 검사 동작
     * @param escapeKey KEY 동작일 때 key 파라미터가 back/home 인지
     * @return true = 키워드 차단을 건너뛴다. (패키지·비밀번호 필드·CONFIRM·잠금 등 앞선 거부는 그대로 적용된다)
     */
    fun allowsKeywordBypass(action: GuardedAction, escapeKey: Boolean): Boolean = when (action) {
        GuardedAction.KEY -> escapeKey
        GuardedAction.OPEN_APP -> true
        else -> false
    }
}
