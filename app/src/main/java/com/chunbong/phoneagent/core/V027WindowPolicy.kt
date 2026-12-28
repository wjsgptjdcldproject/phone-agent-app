package com.chunbong.phoneagent.core

/**
 * v0.2.7 — **X21 창 결합 완화 정책**(순수 Kotlin · JVM 단위 테스트 대상).
 *
 * 실기기 제보(2026-12-29 02:04, SM_S928N · 인스타그램 계정 전환 바텀시트):
 * ```
 * AgentController: window binding ambiguous — windows=1 bound=(5255, 0) → 동작 차단
 * ```
 *  · v0.2.4 PR-2 의 X21 은 「앱 창이 정확히 1개일 때 첫 관찰에서 결합, 결합 창이 바뀌면 ambiguous_window」였다.
 *    그런데 같은 앱이 **서브 창(다이얼로그·바텀시트·팝업)** 을 띄우면(예: 인스타 계정 전환 시트)
 *    창 id 가 새로 생기거나 앱 창이 2개가 되어, 같은 앱 안의 정상 화면 전환인데도 `ambiguous_window` 로 멈춰 섰다.
 *
 * v0.2.7 판정(안전성 유지 + 같은 앱 서브 창 허용):
 *  · 앱 창 0개 → 차단하지 않는다(기존 가드가 처리). 결합 유지.
 *  · **모든 앱 창이 같은 패키지** → 모호성이 아니다. **활성 창**(rootInActiveWindow 의 window_id → focused → 첫 창)으로
 *    결합을 갱신하고 허용한다. 결합 창이 사라지거나 새 창 id 로 바뀌어도 같은 패키지면 재결합한다.
 *  · **서로 다른 패키지가 섞임**(분할 화면·다른 앱 창) → 기존 X21 규칙 그대로. 결합 창과 **정확히 1개** 일치할 때만 허용,
 *    아니면 `ambiguous_window`.
 *
 * v0.2.4 `V024GuardPolicy.windowBindingVerdict` 는 그대로 둔다(하위 호환 · 기존 회귀 테스트 보존).
 */
object V027WindowPolicy {

    const val CODE_AMBIGUOUS_WINDOW = V024GuardPolicy.CODE_AMBIGUOUS_WINDOW

    /** v0.2.7 판정 결과 — `code == null` 이면 허용. `bindTo` 는 이번 관찰에서 결합(재결합)할 창. */
    data class Verdict(val code: String?, val bindTo: Pair<Int, Int>?)

    /** 앱 창 후보의 패키지 종류 수(서브 창 포함). */
    fun packageCount(windows: List<V024GuardPolicy.WindowMeta>): Int =
        V024GuardPolicy.appWindows(windows).map { it.packageName }.distinct().size

    /** 같은 앱(단일 패키지)의 서브 창이 2개 이상 함께 떠 있는가 — 다이얼로그·바텀시트·팝업. */
    fun isSameAppSubWindows(windows: List<V024GuardPolicy.WindowMeta>): Boolean {
        val apps = V024GuardPolicy.appWindows(windows)
        if (apps.size < 2) return false
        val first = apps[0].packageName
        return apps.all { it.packageName == first }
    }

    /**
     * 지금 "활성" 창 — ① rootInActiveWindow 의 window_id(activeWindowId) 와 일치하는 앱 창,
     * ② 없으면 focused 앱 창, ③ 그래도 없으면 첫 앱 창. 앱 창이 없으면 null.
     */
    fun activeWindow(
        windows: List<V024GuardPolicy.WindowMeta>,
        activeWindowId: Int? = null,
    ): V024GuardPolicy.WindowMeta? {
        val apps = V024GuardPolicy.appWindows(windows)
        if (apps.isEmpty()) return null
        if (activeWindowId != null) {
            apps.firstOrNull { it.windowId == activeWindowId }?.let { return it }
        }
        return apps.firstOrNull { it.focused } ?: apps.first()
    }

    /**
     * v0.2.7 창 결합 판정.
     * @param boundWindow 세션에서 이미 결합한 창(없으면 null)
     * @param activeWindowId `rootInActiveWindow.windowId`(없으면 null — focused 로 폴백)
     */
    fun evaluate(
        windows: List<V024GuardPolicy.WindowMeta>,
        boundWindow: Pair<Int, Int>? = null,
        activeWindowId: Int? = null,
    ): Verdict {
        val apps = V024GuardPolicy.appWindows(windows)
        if (apps.isEmpty()) return Verdict(null, boundWindow)
        val singlePackage = apps.all { it.packageName == apps[0].packageName }
        if (singlePackage) {
            // 같은 앱의 서브 창(다이얼로그·바텀시트·팝업) — 모호성이 아니다. 활성 창으로 결합/재결합.
            val active = activeWindow(windows, activeWindowId)!!.windowRef
            return Verdict(null, active)
        }
        // 서로 다른 패키지(분할 화면 등) — 기존 X21 규칙: 결합 창과 정확히 1개 일치할 때만 허용.
        if (boundWindow != null && apps.count { it.windowRef == boundWindow } == 1) return Verdict(null, boundWindow)
        return Verdict(CODE_AMBIGUOUS_WINDOW, boundWindow)
    }
}
