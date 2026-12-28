package com.chunbong.phoneagent.security

/**
 * v0.2.5 — **앞단 4005 / recents 가드 개선** 정책 (순수 Kotlin · JVM 단위 테스트 대상).
 *
 * 실측 결함(2026-12-28 14:08, `SM_S928N`):
 *  · Pickle 앱(`com.pickle.client`) 화면에서 `key recents` 를 보낸 뒤 `screenshot` · `tree` 가
 *    `4005 hard_blocked` 로 막혔다 — 최근 앱(또는 홈) 화면의 전경/창이 **런처(홈)** 또는 **SystemUI** 로 바뀌었는데
 *    `AllowlistGuard.checkOriginWindow` 가 이를 "차단 앱 화면" 과 똑같이 하드 차단한 것이 원인이다.
 *
 * 안전한 예외 범위 — **읽기(관찰)와 비파괴 이동만**, 그리고 아래 두 표면에만:
 *  1) **홈(런처)** `launcherPackages` (기기 기본 HOME 패키지 — v0.1.13 의 open_app 출발점과 같은 신뢰 경계):
 *      · `tree` · `screenshot` 관찰 허용(키워드 L1 마스킹은 그대로 — 노드 `redacted` · 픽셀 영역 덮기)
 *      · 내비게이션 키(`key back` · `key home` · `key recents`) 허용
 *      · `open_app` 은 기존 규칙대로 허용(종전 동작)
 *      · `tap` · `long_press` · `swipe` · `type_text` · `key enter` 는 **계속 하드 차단**
 *  2) **SystemUI** (`com.android.systemui` — 차단 목록 하드 차단 유지):
 *      · 내비게이션 키(back/home/recents) **탈출만** 허용(알림창·최근 앱·볼륨 같은 시스템 표면에서 빠져나오는 비파괴 이동)
 *      · 관찰(tree·screenshot) · 조작 · 기타 키는 **계속 하드 차단** — 알림/최근 앱 화면에는 민감 내용(OTP 알림·은행 앱 미리보기)이 보일 수 있다
 *
 * 절대 유지되는 보안선:
 *  · 금융·결제·인증 등 **차단(blocked)·하드 차단 패키지**는 창 목록 검사(1단계)에서 먼저 거부된다 —
 *    분할 화면에 금융 앱 창이 하나라도 있으면 런처·SystemUI 예외보다 그 거부가 우선한다.
 *  · 차단·하드 차단 패키지의 출처에서는 back·home·recents 도 계속 거부(예외는 런처·SystemUI 에만).
 *  · 비밀번호 필드·CONFIRM 대기·잠금·화면 꺼짐은 예외보다 먼저 거부된다.
 */
object V025NavGuardPolicy {

    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    fun isObservation(action: GuardedAction): Boolean =
        action == GuardedAction.TREE || action == GuardedAction.SCREENSHOT

    /** 내비게이션 키(back·home·recents)인가 — [SafeNavigationPolicy.isNavigationKind] 로 컨트롤러가 넘긴 값. */
    fun isNavigationKey(action: GuardedAction, navigationKey: Boolean): Boolean =
        action == GuardedAction.KEY && navigationKey

    /** 런처(홈) 표면 예외 — 관찰(tree·screenshot) 또는 내비게이션 키만 허용. */
    fun launcherAllowsObservation(action: GuardedAction, navigationKey: Boolean): Boolean =
        isObservation(action) || isNavigationKey(action, navigationKey)

    fun isSystemUi(pkg: String?): Boolean = pkg?.trim() == SYSTEM_UI_PACKAGE

    /** SystemUI 표면 예외 — 내비게이션 키 탈출만 허용(관찰·조작·그 밖의 키는 계속 하드 차단). */
    fun systemUiAllowsNavigation(pkg: String?, action: GuardedAction, navigationKey: Boolean): Boolean =
        isSystemUi(pkg) && isNavigationKey(action, navigationKey)

    /** 예외가 적용되는 패키지(로깅·진단용): "launcher_observe" | "systemui_nav" | null */
    fun exceptionKind(pkg: String?, launcherPackages: Set<String>, action: GuardedAction, navigationKey: Boolean): String? = when {
        pkg == null || pkg.isBlank() -> null
        pkg in launcherPackages && launcherAllowsObservation(action, navigationKey) -> "launcher_observe"
        systemUiAllowsNavigation(pkg, action, navigationKey) -> "systemui_nav"
        else -> null
    }
}
