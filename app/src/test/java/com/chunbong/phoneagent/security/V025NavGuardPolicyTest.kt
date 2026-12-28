package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.5 — 앞단 4005 / recents 가드 개선 검증.
 *
 * 실측 결함(2026-12-28 14:08): Pickle 앱에서 `key recents` 뒤 `screenshot`·`tree` 가 `4005 hard_blocked`.
 *  · 런처(홈) 표면 → 관찰(tree·screenshot) · 내비게이션 키(back·home·recents) 허용 · 조작은 계속 하드 차단
 *  · SystemUI → 내비게이션 키 탈출만 허용 · 관찰·조작은 계속 하드 차단
 *  · 보안·금융(차단·하드 차단) 패키지는 **언제나 먼저 거부** — 분할 화면 창 목록에 하나라도 있으면 예외보다 거부가 우선
 */
class V025NavGuardPolicyTest {

    private val jsonText: String = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private val config: BlockedConfigFile = BlockedConfigLoader.parse(jsonText).getOrThrow()

    private val launcher = "com.sec.android.app.launcher"
    private val systemUi = "com.android.systemui"
    private val pickle = "com.pickle.client"
    private val toss = "viva.republica.toss"
    private val kakao = "com.kakao.talk"
    private val settings = "com.android.settings"
    private val own = AllowlistGuard.OWN_APP_PACKAGE

    private fun guard(allow: Set<String> = setOf(pickle, kakao), launchers: Set<String> = setOf(launcher)) =
        AllowlistGuard(config, allow, launchers)

    private fun ctx(
        action: GuardedAction,
        fg: String?,
        windows: List<String>,
        navigationKey: Boolean = false,
        openAppTarget: String? = null,
    ) = GuardContext(
        action = action,
        foregroundPackage = fg,
        appWindowPackages = windows,
        openAppTargetPackage = openAppTarget,
        navigationKey = navigationKey,
    )

    // ── 1. 런처(홈) 표면 — 관찰·내비게이션 허용 ─────────────────────────

    @Test
    fun launcherAllowsObservationAndNavigationOnly() {
        val g = guard()
        // 실측 재현: recents/home 뒤 전경이 런처 → tree · screenshot 가 4005 hard_blocked 였다 → 이제 허용
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, launcher, listOf(launcher))))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.SCREENSHOT, launcher, listOf(launcher))))
        // 내비게이션 키(back·home·recents) — navigationKey=true 일 때만
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.KEY, launcher, listOf(launcher), navigationKey = true)))
        // 그 밖의 키(key enter 등) · 조작은 계속 하드 차단
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), g.decide(ctx(GuardedAction.KEY, launcher, listOf(launcher), navigationKey = false)))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), g.decide(ctx(GuardedAction.TAP, launcher, listOf(launcher))))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), g.decide(ctx(GuardedAction.SWIPE, launcher, listOf(launcher))))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), g.decide(ctx(GuardedAction.TYPE_TEXT, launcher, listOf(launcher))))
        // open_app 출처는 기존 규칙 그대로
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.OPEN_APP, launcher, listOf(launcher), openAppTarget = pickle)))
    }

    @Test
    fun launcherNotResolvedKeepsDefaultDeny() {
        // launcherPackages 가 비면(런처를 해석 못 하면) 종전처럼 NOT_ALLOWLISTED — 예외 없음
        val g = guard(launchers = emptySet())
        assertEquals(
            GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, launcher),
            g.decide(ctx(GuardedAction.TREE, launcher, listOf(launcher))),
        )
    }

    @Test
    fun legacyGuardContextWithoutNavigationKeyDoesNotGetKeyException() {
        // 기본값 navigationKey=false 인 기존 호출자 — KEY 예외는 켜지지 않는다(하위 호환 · 기본 닫힘)
        val g = guard()
        assertFalse(GuardContext(GuardedAction.KEY, launcher, listOf(launcher)).navigationKey)
        assertEquals(
            GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher),
            g.decide(GuardContext(GuardedAction.KEY, launcher, listOf(launcher))),
        )
    }

    // ── 2. SystemUI 표면 — 내비게이션 키 탈출만 ─────────────────────────

    @Test
    fun systemUiAllowsNavigationEscapeOnly() {
        val g = guard()
        // 알림창·최근 앱(SystemUI) 에서 빠져나오는 back/home/recents 만 허용
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.KEY, systemUi, listOf(pickle, systemUi), navigationKey = true)))
        // 관찰(screenshot·tree)은 알림·최근 앱 미리보기 노출 위험 → 계속 하드 차단
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, systemUi), g.decide(ctx(GuardedAction.TREE, systemUi, listOf(pickle, systemUi))))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, systemUi), g.decide(ctx(GuardedAction.SCREENSHOT, systemUi, listOf(pickle, systemUi))))
        // 조작 · key enter 는 계속 하드 차단
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, systemUi), g.decide(ctx(GuardedAction.TAP, systemUi, listOf(pickle, systemUi))))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, systemUi), g.decide(ctx(GuardedAction.KEY, systemUi, listOf(pickle, systemUi), navigationKey = false)))
    }

    // ── 3. 보안·금융 차단은 절대 유지 ──────────────────────────────────

    @Test
    fun blockedFinancialAppsAreAlwaysDeniedEvenWithNavigationKey() {
        val g = guard(allow = setOf(pickle, kakao, toss))
        // 차단 앱(toss) — 허용 목록에 넣어도 차단 · 내비게이션 키도 거부
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), g.decide(ctx(GuardedAction.KEY, toss, listOf(toss), navigationKey = true)))
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), g.decide(ctx(GuardedAction.TREE, toss, listOf(toss))))
        // 하드 차단(설정 · 자기 앱) — 내비게이션 키도 거부
        val g2 = guard(allow = setOf(pickle, kakao, settings, own))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, settings), g2.decide(ctx(GuardedAction.KEY, settings, listOf(settings), navigationKey = true)))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, own), g2.decide(ctx(GuardedAction.TREE, own, listOf(own))))
    }

    @Test
    fun financialAppWindowInSplitScreenBeatsLauncherAndSystemUiExceptions() {
        val g = guard()
        // 분할 화면: 런처 + 금융 차단 앱 창 → 관찰이라도 금융 창 검사에서 먼저 거부(BLOCKED_APP)
        assertEquals(
            GuardDecision.Denied(StopReason.BLOCKED_APP, toss),
            g.decide(ctx(GuardedAction.TREE, launcher, listOf(launcher, toss))),
        )
        // SystemUI + 금융 차단 앱 창 → 내비게이션 키 예외도 금융 창 거부가 먼저
        assertEquals(
            GuardDecision.Denied(StopReason.BLOCKED_APP, toss),
            g.decide(ctx(GuardedAction.KEY, systemUi, listOf(toss, systemUi), navigationKey = true)),
        )
    }

    // ── 4. 정책 헬퍼 ──────────────────────────────────────────────────

    @Test
    fun helperVerdictsMatchContract() {
        assertTrue(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.TREE, navigationKey = false))
        assertTrue(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.SCREENSHOT, navigationKey = false))
        assertTrue(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.KEY, navigationKey = true))
        assertFalse(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.KEY, navigationKey = false))
        assertFalse(V025NavGuardPolicy.launcherAllowsObservation(GuardedAction.TAP, navigationKey = false))
        assertTrue(V025NavGuardPolicy.systemUiAllowsNavigation("com.android.systemui", GuardedAction.KEY, navigationKey = true))
        assertFalse(V025NavGuardPolicy.systemUiAllowsNavigation("com.android.systemui", GuardedAction.TREE, navigationKey = true))
        assertFalse(V025NavGuardPolicy.systemUiAllowsNavigation("com.other", GuardedAction.KEY, navigationKey = true))
        assertEquals("launcher_observe", V025NavGuardPolicy.exceptionKind(launcher, setOf(launcher), GuardedAction.TREE, false))
        assertEquals("systemui_nav", V025NavGuardPolicy.exceptionKind(systemUi, setOf(launcher), GuardedAction.KEY, true))
        assertNull(V025NavGuardPolicy.exceptionKind(toss, setOf(launcher), GuardedAction.KEY, true))
        assertNull(V025NavGuardPolicy.exceptionKind(null, setOf(launcher), GuardedAction.TREE, false))
        // SafeNavigationPolicy — 키워드 탈출 화이트리스트(back·home)와 내비게이션 키(recents 포함)는 별개다
        assertFalse(SafeNavigationPolicy.isEscapeKeyName("recents"))
        assertTrue(SafeNavigationPolicy.isNavigationKind(com.chunbong.phoneagent.core.ActionKind.KEY_RECENTS))
        assertTrue(SafeNavigationPolicy.isNavigationKind(com.chunbong.phoneagent.core.ActionKind.KEY_BACK))
        assertTrue(SafeNavigationPolicy.isNavigationKind(com.chunbong.phoneagent.core.ActionKind.KEY_HOME))
        assertFalse(SafeNavigationPolicy.isNavigationKind(com.chunbong.phoneagent.core.ActionKind.KEY_ENTER))
        assertFalse(SafeNavigationPolicy.isNavigationKind(com.chunbong.phoneagent.core.ActionKind.TAP))
    }
}
