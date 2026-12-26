package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** default-deny 허용 목록 우선 가드 검증 — 실제 `blocked_packages_kr.json` 초안(42 + 하드 차단 8)을 그대로 쓴다. */
class AllowlistGuardTest {

    private val jsonText: String = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private val config: BlockedConfigFile = BlockedConfigLoader.parse(jsonText).getOrThrow()

    private val kakao = "com.kakao.talk"
    private val chrome = "com.android.chrome"
    private val toss = "viva.republica.toss"
    private val settings = "com.android.settings"
    private val own = AllowlistGuard.OWN_APP_PACKAGE
    private val launcher = "com.samsung.android.app.launcher"

    private fun guard(allowlist: Set<String> = setOf(kakao), launcherPackages: Set<String> = setOf(launcher)) =
        AllowlistGuard(config, allowlist, launcherPackages)

    private fun ctx(
        action: GuardedAction = GuardedAction.TAP,
        fg: String? = kakao,
        windows: List<String> = listOf(kakao),
        nodes: List<String> = listOf(kakao),
        openAppTarget: String? = null,
        keyguard: Boolean = false,
        interactive: Boolean = true,
        confirmActive: Boolean = false,
        rateLimited: Boolean = false,
        text: String? = null,
        password: Boolean = false,
        keywordNodes: List<KeywordNode> = emptyList(),
    ) = GuardContext(action, fg, windows, nodes, openAppTarget, keyguard, interactive, confirmActive, rateLimited, text, password, keywordNodes = keywordNodes)

    @Test
    fun jsonDraftLoadsWithFortyTwoBlockedAndEightHardBlocked() {
        assertEquals("blocked_packages_kr", config.id)
        assertEquals(42, config.packages.size)
        assertEquals(8, config.systemHardBlock.size)
        assertEquals(14, config.sensitiveKeywords.size)
        assertTrue(config.packages.all { !it.verified })
        assertTrue(toss in config.blockedPackages)
        assertTrue(own in config.hardBlockedPackages)
        assertTrue("com.android.systemui" in config.hardBlockedPackages)
        assertTrue("com.samsung.android.settings" in config.hardBlockedPackages)
        assertTrue(KeywordGuard.from(config).size == 14)
    }

    @Test
    fun v013BlockedListAddsSevenDeviceFinancialAuthApps() {
        // v0.1.3 — 2026-12-25 SM_S928N 실기기 QA 대조에서 누락을 확인한 금융·인증 앱 +7
        val added = setOf(
            "com.samsung.android.samsungpass",
            "com.samsung.android.samsungpassautofill",
            "com.samsung.android.authfw",
            "com.azure.authenticator",
            "com.paypal.android.p2pmobile",
            "com.komsco.kpay",
            "com.sktelecom.smartcard.SmartcardService",
        )
        assertTrue("추가 7개가 차단 목록에 모두 있어야 한다", config.blockedPackages.containsAll(added))
        assertTrue(added.none { it in config.hardBlockedPackages })
        // 전경이 이 앱이면 허용 목록에 넣어도 모든 동작이 거부된다.
        added.forEach { pkg ->
            val decision = AllowlistGuard(config, allowlist = setOf(pkg), launcherPackages = emptySet())
                .decide(ctx(fg = pkg, windows = listOf(pkg), nodes = listOf(pkg)))
            assertFalse("$pkg 는 허용 목록에 있어도 차단", decision is GuardDecision.Allowed)
            assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, pkg), decision)
        }
    }

    @Test
    fun configEntriesAreWellFormedUniqueAndStreamLoadMatchesAsset() {
        val all = config.packages.map { it.packageName } + config.systemHardBlock.map { it.packageName }
        assertTrue(all.all { it.isNotBlank() && it.contains('.') })
        assertEquals("패키지명 중복 0", all.size, all.toSet().size)
        assertTrue(config.sensitiveKeywords.all { it.isNotBlank() })
        assertTrue(config.packages.none { it.packageName in config.hardBlockedPackages })
        // InputStream 로더 경로(앱 시작시 assets.open)도 같은 결과를 낸다
        val viaStream = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
            .use { BlockedConfigLoader.load(it).getOrThrow() }
        assertEquals(config.packages.size, viaStream.packages.size)
        assertEquals(config.blockedPackages, viaStream.blockedPackages)
        assertEquals(config.hardBlockedPackages, viaStream.hardBlockedPackages)
    }

    @Test
    fun brokenOrMissingConfigFailsClosed() {
        assertTrue(BlockedConfigLoader.parse("{ not json").isFailure)
        assertTrue(BlockedConfigLoader.parse("{}").isFailure)
        val broken = AllowlistGuard(null, setOf(kakao))
        assertEquals(GuardDecision.Denied(StopReason.CONFIG_LOAD_ERROR), broken.decide(ctx()))
        val fromBrokenJson = AllowlistGuard.fromJson("{ broken", setOf(kakao))
        assertEquals(GuardDecision.Denied(StopReason.CONFIG_LOAD_ERROR), fromBrokenJson.decide(ctx()))
        // allowlist 0개(기본) → 전부 거부
        val emptyAllowlist = guard(allowlist = emptySet())
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, kakao), emptyAllowlist.decide(ctx()))
    }

    @Test
    fun allowlistedForegroundWindowAndNodeAreAllowed() {
        assertEquals(GuardDecision.Allowed, guard().decide(ctx()))
    }

    @Test
    fun blockedPackageOverridesAllowlist() {
        val g = guard(allowlist = setOf(kakao, toss))
        val d = g.decide(ctx(fg = toss, windows = listOf(toss), nodes = listOf(toss)))
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), d)
        assertFalse(g.isAllowed(ctx(fg = toss, windows = listOf(toss), nodes = listOf(toss))))
    }

    @Test
    fun systemHardBlockOverridesAllowlist() {
        val g = guard(allowlist = setOf(kakao, settings, own))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, settings), g.decide(ctx(fg = settings, windows = listOf(settings), nodes = listOf(settings))))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, own), g.decide(ctx(fg = own, windows = listOf(own), nodes = listOf(own))))
    }

    @Test
    fun splitScreenWithNonAllowlistedWindowIsDenied() {
        val g = guard(allowlist = setOf(kakao))
        val d = g.decide(ctx(fg = kakao, windows = listOf(kakao, chrome), nodes = listOf(kakao)))
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, chrome), d)
    }

    @Test
    fun unknownPackageOrEmptyWindowsDenied() {
        assertEquals(GuardDecision.Denied(StopReason.UNKNOWN_PACKAGE), guard().decide(ctx(fg = null)))
        assertEquals(GuardDecision.Denied(StopReason.UNKNOWN_PACKAGE), guard().decide(ctx(fg = "  ")))
        assertEquals(GuardDecision.Denied(StopReason.EMPTY_WINDOWS), guard().decide(ctx(windows = emptyList())))
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, chrome), guard().decide(ctx(fg = chrome, windows = listOf(chrome), nodes = listOf(chrome))))
    }

    @Test
    fun openAppJudgedByTargetPackageAndAllowsOwnAppOrLauncherAsOrigin() {
        val g = guard(allowlist = setOf(kakao))
        // 허용 목록 대상 → 허용(전경이 자기 앱이어도)
        val fromOwn = ctx(action = GuardedAction.OPEN_APP, fg = own, windows = listOf(own), nodes = emptyList(), openAppTarget = kakao)
        assertEquals(GuardDecision.Allowed, g.decide(fromOwn))
        // 런처 출처에서 open_app → 허용
        val fromLauncher = ctx(action = GuardedAction.OPEN_APP, fg = launcher, windows = listOf(launcher), nodes = emptyList(), openAppTarget = kakao)
        assertEquals(GuardDecision.Allowed, g.decide(fromLauncher))
        // 런처에서 다른 동작은 하드 차단
        val tapOnLauncher = ctx(action = GuardedAction.TAP, fg = launcher, windows = listOf(launcher), nodes = listOf(launcher))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher), g.decide(tapOnLauncher))
        // 허용 목록 밖 대상 → 거부
        val toChrome = ctx(action = GuardedAction.OPEN_APP, fg = kakao, windows = listOf(kakao), nodes = emptyList(), openAppTarget = chrome)
        assertEquals(GuardDecision.Denied(StopReason.TARGET_NOT_ALLOWED, chrome), g.decide(toChrome))
        // 차단·하드 차단 대상 → 거부
        val g2 = guard(allowlist = setOf(kakao, toss, settings, own))
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), g2.decide(ctx(action = GuardedAction.OPEN_APP, fg = kakao, windows = listOf(kakao), nodes = emptyList(), openAppTarget = toss)))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, own), g2.decide(ctx(action = GuardedAction.OPEN_APP, fg = kakao, windows = listOf(kakao), nodes = emptyList(), openAppTarget = own)))
        // 대상 누락
        assertEquals(GuardDecision.Denied(StopReason.UNKNOWN_PACKAGE), g.decide(ctx(action = GuardedAction.OPEN_APP, fg = kakao, windows = listOf(kakao), nodes = emptyList(), openAppTarget = null)))
    }

    @Test
    fun targetNodePackagesAreCheckedToo() {
        val g = guard(allowlist = setOf(kakao, chrome))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(nodes = listOf(kakao, chrome))))
        val d = g.decide(ctx(nodes = listOf(kakao, "com.other.app")))
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, "com.other.app"), d)
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), guard(allowlist = setOf(kakao, toss)).decide(ctx(nodes = listOf(kakao, toss))))
    }

    @Test
    fun stateGuardsTakePrecedence() {
        val g = guard()
        assertEquals(GuardDecision.Denied(StopReason.SCREEN_OFF), g.decide(ctx(interactive = false)))
        assertEquals(GuardDecision.Denied(StopReason.LOCKED), g.decide(ctx(keyguard = true)))
        assertEquals(GuardDecision.Denied(StopReason.CONFIRM_ACTIVE), g.decide(ctx(confirmActive = true)))
        assertEquals(GuardDecision.Denied(StopReason.RATE_LIMITED), g.decide(ctx(rateLimited = true)))
        assertEquals(GuardDecision.Denied(StopReason.PASSWORD_FIELD), g.decide(ctx(password = true)))
    }

    @Test
    fun keywordGuardStopsSensitiveScreensCaseInsensitively() {
        val g = guard()
        // v0.2.0 — 스마트 가드 L1: 화면 산문의 민감 단어는 차단 사유가 아니다(대소문자 무시 — 마스킹·라벨로만).
        //  v0.1.13 까지는 산문 일치만으로 쓰기를 4005 KEYWORD_GUARD 로 막았다(과차단 — 앞서 v0.2 테스트 참고).
        for (t in listOf("인증번호 6자리를 입력하세요", "otp code", "카드번호", "CVC")) {
            assertEquals("산문 text=$t → L1 허용", GuardDecision.Allowed, g.decide(ctx(text = t)))
        }
        // 실제 위험 버튼(짧은 액션 라벨) 탭은 L2 CONFIRM — 화면 산문이 아니라 타깃 기준.
        val risk = g.decide(ctx(text = "결제").copy(tapTargetText = "결제하기"))
        assertTrue("짧은 위험 버튼 라벨 → NeedsConfirm: $risk", risk is GuardDecision.NeedsConfirm)
        (risk as GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_ACTION_BUTTON, risk.rule)
        assertEquals("L2", risk.tier)
        // 정상 화면 문구는 통과
        assertEquals(GuardDecision.Allowed, g.decide(ctx(text = "메시지 입력 · 친구 목록")))
        // 키워드 매치 자체는 그대로(가드 L1 라벨의 근거)
        val kw = KeywordGuard(KeywordGuard.BUILTIN_MINIMUM)
        assertNotNull(kw.match("간편비밀번호 입력"))
        assertTrue(kw.match("평범한 채팅") == null)
    }

    @Test
    fun treeAndScreenshotUseSameChecks() {
        val g = guard()
        assertEquals(GuardDecision.Allowed, g.decide(ctx(action = GuardedAction.TREE)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(action = GuardedAction.SCREENSHOT)))
        assertEquals(GuardDecision.Denied(StopReason.CONFIRM_ACTIVE), g.decide(ctx(action = GuardedAction.TREE, confirmActive = true)))
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, chrome), g.decide(ctx(action = GuardedAction.SCREENSHOT, fg = chrome, windows = listOf(chrome), nodes = listOf(chrome))))
    }
}
