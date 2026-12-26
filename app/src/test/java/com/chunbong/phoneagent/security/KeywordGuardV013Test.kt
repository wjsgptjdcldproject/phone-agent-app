package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.13 — `keyword_guard` 안전 탈출 내비게이션 화이트리스트 회귀 테스트.
 *
 * 실전 P0(2026-12-26 17:00~17:01 KST):
 *  ① 당근 검색 결과 산문에 민감 키워드 1건 → `key back` 까지 4005 로 막혀 영구 데드엔드.
 *  ② Pickle 채팅 화면(`com.pickle.client`)에서 "보안"·"금융" 이야기 중 → `open_app com.towneers.www` 까지 4005 로 차단.
 *
 * 규칙:
 *  · 키워드 일치(prose·actionable 모두) 화면에서도 **안전한 이동**은 허용한다 —
 *    `key back` · `key home` · 허용 목록 안의 일반 앱(비차단·비하드차단)으로의 `open_app`.
 *  · 보안선 유지: 차단/하드 차단 패키지(금융·결제·인증) · 허용 목록 밖 · 비밀번호 필드 ·
 *    CONFIRM 대기 · 잠금 · 화면 꺼짐은 종전처럼 먼저 거부된다.
 *  · 화이트리스트 밖(탭·스와이프·입력·recents)은 v0.1.12 그대로 `KEYWORD_GUARD`.
 */
class KeywordGuardV013Test {

    private val jsonText: String = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private val config: BlockedConfigFile = BlockedConfigLoader.parse(jsonText).getOrThrow()

    private val daangn = "com.towneers.www"
    private val pickle = "com.pickle.client"
    private val kakao = "com.kakao.talk"
    private val chrome = "com.android.chrome"
    private val toss = "viva.republica.toss"
    private val launcher = "com.sec.android.app.launcher"

    private val prose = listOf(KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"))
    private val actionable = listOf(KeywordNode(1, text = "송금", clickable = true))

    private fun ctx(
        action: GuardedAction,
        fg: String = daangn,
        windows: List<String> = listOf(fg),
        targetPackages: List<String> = listOf(fg),
        openAppTarget: String? = null,
        keywordNodes: List<KeywordNode> = emptyList(),
        escapeKey: Boolean = false,
        passwordField: Boolean = false,
        confirmActive: Boolean = false,
        keyguard: Boolean = false,
        interactive: Boolean = true,
    ) = GuardContext(
        action = action,
        foregroundPackage = fg,
        appWindowPackages = windows,
        targetNodePackages = targetPackages,
        openAppTargetPackage = openAppTarget,
        isKeyguard = keyguard,
        screenInteractive = interactive,
        confirmActive = confirmActive,
        keywordNodes = keywordNodes,
        passwordField = passwordField,
        escapeKey = escapeKey,
    )

    private fun guard(allow: Set<String> = setOf(daangn, pickle, kakao), launchers: Set<String> = emptySet()) =
        AllowlistGuard(config, allow, launchers)

    // ------------------------------------------------------------ ① back · home 탈출

    @Test
    fun backAndHomeAreAllowedUnderProseAndActionableKeywordGuard() {
        val g = guard()
        for (nodes in listOf(prose, actionable)) {
            for (a in listOf(GuardedAction.KEY)) {
                assertEquals("back · $nodes", GuardDecision.Allowed, g.decide(ctx(a, keywordNodes = nodes, escapeKey = true)))
            }
        }
        // SafeNavigationPolicy 화이트리스트: back · home 만 탈출 키
        assertTrue(SafeNavigationPolicy.isEscapeKeyName("back"))
        assertTrue(SafeNavigationPolicy.isEscapeKeyName("HOME"))
        assertTrue(SafeNavigationPolicy.isEscapeKeyName(" home "))
        assertFalse(SafeNavigationPolicy.isEscapeKeyName("recents"))
        assertFalse(SafeNavigationPolicy.isEscapeKeyName(null))
        assertTrue(SafeNavigationPolicy.isEscapeKind(com.chunbong.phoneagent.core.ActionKind.KEY_BACK))
        assertTrue(SafeNavigationPolicy.isEscapeKind(com.chunbong.phoneagent.core.ActionKind.KEY_HOME))
        assertFalse(SafeNavigationPolicy.isEscapeKind(com.chunbong.phoneagent.core.ActionKind.KEY_RECENTS))
        assertFalse(SafeNavigationPolicy.isEscapeKind(com.chunbong.phoneagent.core.ActionKind.TAP))
    }

    @Test
    fun nonEscapeKeyAndWriteActionsStayBlockedUnderKeywordGuard() {
        val g = guard()
        // v0.2.0 — 산문(prose)의 민감 단어는 L1 마스킹·라벨이다 — 탭·스와이프·입력·키 모두 허용(과차단 해소).
        for (a in listOf(GuardedAction.KEY, GuardedAction.TAP, GuardedAction.LONG_PRESS, GuardedAction.SWIPE, GuardedAction.TYPE_TEXT)) {
            assertEquals("prose · $a → L1 허용", GuardDecision.Allowed, g.decide(ctx(a, keywordNodes = prose, escapeKey = false)))
        }
        // recents(escapeKey=false) 도 L0 키 — v0.2.0 부터 항상 허용.
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = false)))
        // 짧은 위험 버튼 라벨(「송금」)을 향하지 않은 탭(대상 라벨 있음)은 actionable 민감어가 있어도 L1 허용.
        val tapOther = g.decide(
            ctx(GuardedAction.TAP, keywordNodes = actionable, escapeKey = true).copy(tapTargetText = "커뮤니티", tapTarget = FieldSignal(isClickable = true, label = "커뮤니티"))
        )
        assertEquals("대상이 위험 라벨이 아니면 허용: $tapOther", GuardDecision.Allowed, tapOther)
        // 실제 위험 라벨(「송금」) 탭은 L2 CONFIRM.
        val tapRisk = g.decide(
            ctx(GuardedAction.TAP, keywordNodes = actionable, escapeKey = true).copy(tapTargetText = "송금", tapTarget = FieldSignal(isClickable = true, label = "송금"))
        )
        assertTrue(tapRisk is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_ACTION_BUTTON, (tapRisk as GuardDecision.NeedsConfirm).rule)
    }

    // ------------------------------------------------------------ ② open_app 안전 탈출

    @Test
    fun openAppToAllowlistedNonFinancialAppIsAllowedWhileTalkingAboutMoneyInAnotherApp() {
        // 실전 재현: Pickle 채팅 화면에서 "보안"·"금융" 이야기 중 → open_app com.towneers.www
        val g = guard(allow = setOf(pickle, daangn))
        val mixedProse = listOf(
            KeywordNode(3, text = "보안 때문에 금융 앱 결제 이체 조심해"),
            KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"),
        )
        for (nodes in listOf(prose, actionable, mixedProse)) {
            val d = g.decide(
                ctx(
                    GuardedAction.OPEN_APP, fg = pickle, windows = listOf(pickle), targetPackages = listOf(pickle),
                    openAppTarget = daangn, keywordNodes = nodes,
                ),
            )
            assertEquals("open_app → $d", GuardDecision.Allowed, d)
        }
        // 자기 앱(스템)에서도 같은 규칙
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.OPEN_APP, fg = AllowlistGuard.OWN_APP_PACKAGE, windows = listOf(AllowlistGuard.OWN_APP_PACKAGE), targetPackages = emptyList(), openAppTarget = daangn, keywordNodes = prose)),
        )
    }

    @Test
    fun openAppToBlockedOrNotAllowlistedTargetIsStillDeniedWithKeyword() {
        val g = guard(allow = setOf(pickle, daangn, toss, chrome))
        // 금융(차단 목록) 대상 → BLOCKED_APP — 키워드 완화 경로에 도달하지 않는다
        val toToss = g.decide(ctx(GuardedAction.OPEN_APP, fg = pickle, windows = listOf(pickle), targetPackages = listOf(pickle), openAppTarget = toss, keywordNodes = prose))
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), toToss)
        // 허용 목록 밖 대상 → TARGET_NOT_ALLOWED
        val other = guard(allow = setOf(pickle, daangn))
        val toChrome = other.decide(ctx(GuardedAction.OPEN_APP, fg = pickle, windows = listOf(pickle), targetPackages = listOf(pickle), openAppTarget = chrome, keywordNodes = prose))
        assertEquals(GuardDecision.Denied(StopReason.TARGET_NOT_ALLOWED, chrome), toChrome)
        // 대상 누락 → UNKNOWN_PACKAGE
        val missing = other.decide(ctx(GuardedAction.OPEN_APP, fg = pickle, windows = listOf(pickle), targetPackages = listOf(pickle), openAppTarget = null, keywordNodes = prose))
        assertEquals(GuardDecision.Denied(StopReason.UNKNOWN_PACKAGE), missing)
    }

    // ------------------------------------------------------------ ③ 보안선 유지 — 금융·인증 화면 등

    @Test
    fun blockedOrHardBlockedForegroundStillDeniesEscapeAndOpenApp() {
        // 허용 목록에 일부러 넣어도 차단 목록(금융)은 패키지 단계에서 먼저 거부된다
        val g = guard(allow = setOf(toss, daangn, pickle, AllowlistGuard.OWN_APP_PACKAGE))
        for (nodes in listOf(prose, actionable)) {
            // 금융 앱 화면에서는 back/home 도 거부
            val back = g.decide(ctx(GuardedAction.KEY, fg = toss, windows = listOf(toss), targetPackages = listOf(toss), keywordNodes = nodes, escapeKey = true))
            assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), back)
            // 금융 앱 화면에서 다른 앱 열기도 거부
            val open = g.decide(ctx(GuardedAction.OPEN_APP, fg = toss, windows = listOf(toss), targetPackages = listOf(toss), openAppTarget = daangn, keywordNodes = nodes))
            assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), open)
        }
        // 하드 차단(자기 앱 등) — back 도 HARD_BLOCKED
        val own = AllowlistGuard.OWN_APP_PACKAGE
        val hard = g.decide(ctx(GuardedAction.KEY, fg = own, windows = listOf(own), targetPackages = listOf(own), keywordNodes = prose, escapeKey = true))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, own), hard)
    }

    @Test
    fun passwordFieldConfirmLockScreenOffAndNotAllowlistedStillWinOverEscapeWhitelist() {
        val g = guard(allow = setOf(daangn))
        // v0.2.0 — 비밀번호 필드는 필드 단위. back·home·읽기는 허용되고, 비밀번호 필드 탭/입력만 거부한다.
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = true, passwordField = true)),
        )
        assertEquals(
            GuardDecision.Denied(StopReason.PASSWORD_FIELD),
            g.decide(ctx(GuardedAction.TAP, keywordNodes = prose, passwordField = true).copy(tapTarget = FieldSignal(isPassword = true))),
        )
        // CONFIRM 대기 중 → CONFIRM_ACTIVE
        assertEquals(
            GuardDecision.Denied(StopReason.CONFIRM_ACTIVE),
            g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = true, confirmActive = true)),
        )
        // 잠금 · 화면 꺼짐
        assertEquals(
            GuardDecision.Denied(StopReason.LOCKED),
            g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = true, keyguard = true)),
        )
        assertEquals(
            GuardDecision.Denied(StopReason.SCREEN_OFF),
            g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = true, interactive = false)),
        )
        // 허용 목록 밖 앱 화면 → NOT_ALLOWLISTED (back 이어도)
        assertEquals(
            GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, chrome),
            g.decide(ctx(GuardedAction.KEY, fg = chrome, windows = listOf(chrome), targetPackages = listOf(chrome), keywordNodes = prose, escapeKey = true)),
        )
    }

    // ------------------------------------------------------------ ④ 런처(홈) 출발점

    @Test
    fun homeLauncherPackageIsAllowedAsOpenAppOriginEvenIfNotInAllowlist() {
        // 실전 제보: 홈 화면에서 "허용되지 않은 앱" 이라며 open_app 이 막혔다 → 런처 패키지를 launcherPackages 로 해석해 넘긴다.
        val g = guard(allow = setOf(daangn), launchers = setOf(launcher))
        val fromLauncher = g.decide(
            ctx(GuardedAction.OPEN_APP, fg = launcher, windows = listOf(launcher), targetPackages = emptyList(), openAppTarget = daangn, keywordNodes = prose),
        )
        assertEquals(GuardDecision.Allowed, fromLauncher)
        // 런처에서 허용 목록 밖 대상은 여전히 거부
        val toChrome = g.decide(
            ctx(GuardedAction.OPEN_APP, fg = launcher, windows = listOf(launcher), targetPackages = emptyList(), openAppTarget = chrome, keywordNodes = emptyList()),
        )
        assertEquals(GuardDecision.Denied(StopReason.TARGET_NOT_ALLOWED, chrome), toChrome)
        // 런처에서 open_app 외 동작(탭 등)은 하드 차단 유지
        val tap = g.decide(ctx(GuardedAction.TAP, fg = launcher, windows = listOf(launcher), targetPackages = listOf(launcher), keywordNodes = emptyList()))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), tap)
        // 런처를 해석하지 못해 launcherPackages 가 비면 종전처럼 NOT_ALLOWLISTED (컨트롤러가 CATEGORY_HOME 으로 채워야 한다)
        val noLauncher = guard(allow = setOf(daangn), launchers = emptySet())
        assertEquals(
            GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, launcher),
            noLauncher.decide(ctx(GuardedAction.OPEN_APP, fg = launcher, windows = listOf(launcher), targetPackages = emptyList(), openAppTarget = daangn)),
        )
    }
}
