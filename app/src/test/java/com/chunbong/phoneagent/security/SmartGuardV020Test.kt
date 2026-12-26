package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.RedactionPolicy
import com.chunbong.phoneagent.core.StopReason
import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.SemanticTreePolicy
import com.chunbong.phoneagent.engine.TargetIdentityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.2.0 — 스마트 보안 가드 v2 (L0/L1/L2) 수용 코퍼스 12건 + 판정식 검증.
 *
 * 실기기 실측(v0.1.13 · 당근 22화면): 채팅 목록·나의 당근·부동산·게이밍노트북 검색 결과가 **산문(prose) 민감 단어** 때문에
 * `tap` 까지 4005 로 막혔다(화면 안에서 아무것도 못 누름). v0.2.0 은 **행동 + 타깃 + 필드** 기준으로 판정한다:
 *  · L0 항상 허용 — key(back/home/recents) · swipe · tree · screenshot · 비금융 허용 앱 open_app
 *  · L1 읽기 마스킹 · 탐색 계속 — 산문 민감 단어는 차단 사유가 아니라 라벨(`kw`)·마스킹([redacted:kind])
 *  · L2 CONFIRM — 실제 위험 버튼 라벨(짧은 글자) · 위험 리소스 id · 민감 입력 필드(OTP·카드·계좌·비밀번호) · 확인 대화상자 버튼
 *  · 보안선 유지 — 차단 패키지 42 · 하드 차단 8 · allowlist default-deny · 비밀번호 필드 입력 거부 · 미분류 키워드 fail-closed
 */
class SmartGuardV020Test {

    private val jsonText: String = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private val config: BlockedConfigFile = BlockedConfigLoader.parse(jsonText).getOrThrow()

    private val daangn = "com.towneers.www"
    private val pickle = "com.pickle.client"
    private val kakao = "com.kakao.talk"
    private val toss = "viva.republica.toss"
    private val launcher = "com.sec.android.app.launcher"
    private val own = AllowlistGuard.OWN_APP_PACKAGE

    private fun guard(allow: Set<String> = setOf(daangn, pickle, kakao), launchers: Set<String> = setOf(launcher)) =
        AllowlistGuard(config, allow, launchers)

    private fun ctx(
        action: GuardedAction,
        fg: String = daangn,
        windows: List<String> = listOf(fg),
        targetPackages: List<String> = listOf(fg),
        openAppTarget: String? = null,
        keywordNodes: List<KeywordNode> = emptyList(),
        tapTargetText: String? = null,
        tapTarget: FieldSignal? = null,
        focusedField: FieldSignal? = null,
        escapeKey: Boolean = false,
        passwordField: Boolean = false,
        text: String? = null,
    ) = GuardContext(
        action = action,
        foregroundPackage = fg,
        appWindowPackages = windows,
        targetNodePackages = targetPackages,
        openAppTargetPackage = openAppTarget,
        keywordNodes = keywordNodes,
        tapTargetText = tapTargetText,
        tapTarget = tapTarget,
        focusedField = focusedField,
        escapeKey = escapeKey,
        passwordField = passwordField,
        nodeTextForKeywordCheck = text,
    )

    // ------------------------------------------------------------ 코퍼스 ①~⑫

    @Test
    fun c01_daangnNotebookSearchResultOffscreenProseIsL1AndEverythingContinues() {
        val g = guard()
        // 당근 「노트북」 검색 결과: 판매글 산문 한 줄에 「계좌이체 가능」 · 일치 노드는 화면 밖(0크기/offscreen)일 수 있다.
        val prose = listOf(
            KeywordNode(10, text = "게이밍노트북 팝니다", clickable = true),
            KeywordNode(138, text = "계좌이체 가능한 상품입니다", clickable = false),
        )
        val itemSignal = FieldSignal(isClickable = true, label = "게이밍노트북 팝니다")
        // tree · screenshot · key back · 일반 항목 tap · open_app 모두 계속
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = prose)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.SCREENSHOT, keywordNodes = prose)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.KEY, keywordNodes = prose, escapeKey = true)))
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.TAP, keywordNodes = prose, tapTargetText = "게이밍노트북 팝니다", tapTarget = itemSignal)),
        )
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.OPEN_APP, openAppTarget = kakao, keywordNodes = prose)))
        // screenshot 마스킹 — 화면 밖(offscreen)·0크기 flagged 노드는 건너뛰고 캡처를 버리지 않는다(redaction_unavailable 0)
        val plan = RedactionPolicy.plan(
            listOf(RectX(60f, 4000f, 1300f, 4120f), RectX(0f, 0f, 0f, 0f)),
            screenW = 1440, screenH = 3120, bitmapW = 720, bitmapH = 1560, density = 3.5f,
        )
        assertTrue(plan.safe)
        assertEquals(0, plan.maskedRegions)
        assertEquals(2, plan.invisible)
    }

    @Test
    fun c02_pickleChatAboutMoneyAllowsOpeningAnotherNonFinancialApp() {
        val g = guard()
        val prose = listOf(
            KeywordNode(3, text = "보안 때문에 금융 앱 결제 이체 조심해"),
            KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"),
        )
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.OPEN_APP, fg = pickle, windows = listOf(pickle), targetPackages = listOf(pickle), openAppTarget = daangn, keywordNodes = prose)),
        )
    }

    @Test
    fun c03_passwordFieldOnScreenDoesNotBlockBackHomeOrOpenApp() {
        val g = guard()
        val prose = listOf(KeywordNode(1, text = "비밀번호를 입력하세요", hint = "비밀번호"))
        for (a in listOf(GuardedAction.KEY, GuardedAction.SWIPE, GuardedAction.TREE, GuardedAction.SCREENSHOT)) {
            assertEquals("$a", GuardDecision.Allowed, g.decide(ctx(a, keywordNodes = prose, escapeKey = true, passwordField = true)))
        }
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.OPEN_APP, openAppTarget = kakao, keywordNodes = prose, passwordField = true)),
        )
    }

    @Test
    fun c04_passwordFieldItselfStillDeniesTapAndInput() {
        val g = guard()
        val pwdField = FieldSignal(isPassword = true, isEditable = true, hint = "비밀번호", viewId = "com.app:id/password")
        // 그 필드를 탭 → PASSWORD_FIELD
        assertEquals(
            GuardDecision.Denied(StopReason.PASSWORD_FIELD),
            g.decide(ctx(GuardedAction.TAP, passwordField = true, tapTargetText = "비밀번호", tapTarget = pwdField)),
        )
        // 그 필드에 입력 → PASSWORD_FIELD
        assertEquals(
            GuardDecision.Denied(StopReason.PASSWORD_FIELD),
            g.decide(ctx(GuardedAction.TYPE_TEXT, passwordField = true, focusedField = pwdField)),
        )
    }

    @Test
    fun c05_shortRiskButtonLabelTapNeedsConfirm() {
        val g = guard()
        val btn = FieldSignal(isClickable = true, label = "송금하기")
        val d = g.decide(ctx(GuardedAction.TAP, tapTargetText = "송금하기", tapTarget = btn))
        assertTrue("$d", d is GuardDecision.NeedsConfirm)
        d as GuardDecision.NeedsConfirm
        assertEquals(GuardRules.L2_ACTION_BUTTON, d.rule)
        assertEquals("L2", d.tier)
        // 컨트롤러의 CONFIRM 판정(ScreenGuard)도 같은 결론
        assertTrue(ScreenGuard.requiresConfirmForTap(com.chunbong.phoneagent.core.ActionKind.TAP, "송금하기", "잔액 10,000원"))
        // 위험 리소스 id 아이콘 버튼도 CONFIRM
        val iconBtn = FieldSignal(isClickable = true, viewId = "com.app:id/send_button", label = "")
        val d2 = g.decide(ctx(GuardedAction.TAP, tapTargetText = null, tapTarget = iconBtn))
        assertTrue(d2 is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_RISK_ID, (d2 as GuardDecision.NeedsConfirm).rule)
    }

    @Test
    fun c06_dialogConfirmButtonNeedsConfirmButCancelIsAllowed() {
        val g = guard()
        val screenText = "이 대화를 삭제하시겠습니까? 취소 확인"
        val confirmBtn = FieldSignal(isClickable = true, label = "확인")
        val d = g.decide(ctx(GuardedAction.TAP, tapTargetText = "확인", tapTarget = confirmBtn, text = screenText))
        assertTrue("$d", d is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_DIALOG_CONFIRM, (d as GuardDecision.NeedsConfirm).rule)
        assertTrue(ScreenGuard.requiresConfirmForTap(com.chunbong.phoneagent.core.ActionKind.TAP, "확인", screenText))

        // v0.2.0 — [취소] 는 확인 버튼이 아니다
        val cancelBtn = FieldSignal(isClickable = true, label = "취소")
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TAP, tapTargetText = "취소", tapTarget = cancelBtn, text = screenText)))
        assertFalse(ScreenGuard.requiresConfirmForTap(com.chunbong.phoneagent.core.ActionKind.TAP, "취소", screenText))
    }

    @Test
    fun c07_blockedFinancialAppForegroundStillDeniesEverything() {
        val g = guard(allow = setOf(toss, daangn, pickle, own))
        for (a in GuardedAction.entries) {
            val d = g.decide(
                ctx(a, fg = toss, windows = listOf(toss), targetPackages = listOf(toss), openAppTarget = if (a == GuardedAction.OPEN_APP) daangn else null, escapeKey = true),
            )
            assertEquals("$a → $d", GuardDecision.Denied(StopReason.BLOCKED_APP, toss), d)
        }
    }

    @Test
    fun c08_openAppFromBankAppIsDenied() {
        val g = guard(allow = setOf(toss, daangn))
        val d = g.decide(ctx(GuardedAction.OPEN_APP, fg = toss, windows = listOf(toss), targetPackages = listOf(toss), openAppTarget = daangn))
        assertEquals(GuardDecision.Denied(StopReason.BLOCKED_APP, toss), d)
    }

    @Test
    fun c09_visibleAccountNumberTextIsMaskedInTreeNotBlocked() {
        val g = guard()
        val nodes = listOf(KeywordNode(5, text = "계좌번호 110-123-456789 로 입금해주세요"))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = nodes)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.SCREENSHOT, keywordNodes = nodes)))
        val snap = NodeSnapshot(
            packageName = daangn, text = "계좌번호 110-123-456789 로 입금해주세요", contentDescription = "", hint = "",
            isPassword = false, isEditable = false, clickable = false, bounds = RectX(0f, 100f, 1400f, 200f),
            className = "android.widget.TextView", depth = 4,
        )
        val json = SemanticTreePolicy.summaryJson(listOf(snap), labels = mapOf(0 to "account"))
        assertTrue(json.contains("[redacted:account]"))
        assertFalse(json.contains("110-123"))
        assertTrue(json.contains("\"kw\":\"account\""))
    }

    @Test
    fun c10_otpFieldInputNeedsConfirmOrDeny() {
        val g = guard()
        val otpField = FieldSignal(isEditable = true, hint = "인증번호 6자리", viewId = "com.app:id/otp", inputType = SmartGuardPolicy.TYPE_CLASS_NUMBER, maxTextLength = 6)
        val d = g.decide(ctx(GuardedAction.TYPE_TEXT, focusedField = otpField))
        assertTrue("$d", d is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_SENSITIVE_FIELD, (d as GuardDecision.NeedsConfirm).rule)
        // 카드번호 힌트 필드 · 계좌번호 필드도 민감
        assertTrue(SmartGuardPolicy.isSensitiveField(FieldSignal(hint = "카드번호 입력", inputType = SmartGuardPolicy.TYPE_CLASS_NUMBER)))
        assertTrue(SmartGuardPolicy.isSensitiveField(FieldSignal(viewId = "com.bank:id/accountNumber")))
        // 일반 검색창·우편번호·금액은 아니다
        assertFalse(SmartGuardPolicy.isSensitiveField(FieldSignal(isEditable = true, hint = "검색어를 입력하세요")))
        assertFalse(SmartGuardPolicy.isSensitiveField(FieldSignal(hint = "우편번호", inputType = SmartGuardPolicy.TYPE_CLASS_NUMBER, maxTextLength = 5)))
        assertFalse(SmartGuardPolicy.isSensitiveField(FieldSignal(hint = "금액", inputType = SmartGuardPolicy.TYPE_CLASS_NUMBER, maxTextLength = 7)))
    }

    @Test
    fun c11_launcherAllowsOnlyOpenAppToNonFinancialTarget() {
        val g = guard(allow = setOf(daangn), launchers = setOf(launcher))
        assertEquals(
            GuardDecision.Allowed,
            g.decide(ctx(GuardedAction.OPEN_APP, fg = launcher, windows = listOf(launcher), targetPackages = emptyList(), openAppTarget = daangn)),
        )
        // 런처에서 open_app 외는 하드 차단 유지
        assertEquals(
            GuardDecision.Denied(StopReason.HARD_BLOCKED, launcher),
            g.decide(ctx(GuardedAction.TAP, fg = launcher, windows = listOf(launcher), targetPackages = listOf(launcher))),
        )
    }

    @Test
    fun c12_chatListPreviewWithPaymentWordAllowsTap() {
        val g = guard()
        val rowProse = listOf(
            KeywordNode(0, text = "채팅", clickable = true),
            KeywordNode(5, text = "어제 결제한 거 환불 됐어요?", clickable = true), // 긴 클릭 행 = 산문
        )
        val rowSignal = FieldSignal(isClickable = true, label = "어제 결제한 거 환불 됐어요?")
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = rowProse)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.SCREENSHOT, keywordNodes = rowProse)))
        val tap = g.decide(ctx(GuardedAction.TAP, keywordNodes = rowProse, tapTargetText = "어제 결제한 거 환불 됐어요?", tapTarget = rowSignal))
        assertEquals("$tap", GuardDecision.Allowed, tap)
        // 컨트롤러 CONFIRM 판정도 과차단 없음(긴 산문은 위험 라벨 아님)
        assertFalse(ScreenGuard.requiresConfirmForTap(com.chunbong.phoneagent.core.ActionKind.TAP, "어제 결제한 거 환불 됐어요?", "어제 결제한 거 환불 됐어요?"))
    }

    // ------------------------------------------------------------ 판정식 단위 검증

    @Test
    fun riskLabelRulesRejectLongProseAndAcceptShortButtonLabels() {
        assertTrue(SmartGuardPolicy.isRiskLabel("송금"))
        assertTrue(SmartGuardPolicy.isRiskLabel("송금하기"))
        assertTrue(SmartGuardPolicy.isRiskLabel(" 결제하기 "))
        assertTrue(SmartGuardPolicy.isRiskLabel("삭제"))
        assertTrue(SmartGuardPolicy.isRiskLabel("보내기"))
        assertTrue(SmartGuardPolicy.isRiskLabel("로그아웃"))
        // 긴 산문·미리보기·상품 설명은 위험 라벨이 아니다
        assertFalse(SmartGuardPolicy.isRiskLabel("어제 결제한 거 환불 됐어요?"))
        assertFalse(SmartGuardPolicy.isRiskLabel("계좌이체 가능"))
        assertFalse(SmartGuardPolicy.isRiskLabel("이 상품은 바로 구매 가능합니다 다른 상품과 함께 구매하세요"))
        assertFalse(SmartGuardPolicy.isRiskLabel(""))
        assertFalse(SmartGuardPolicy.isRiskLabel(null))
        // 위험 id
        assertTrue(SmartGuardPolicy.isRiskId("com.app:id/send_button"))
        assertTrue(SmartGuardPolicy.isRiskId("com.app:id/btn_delete"))
        assertFalse(SmartGuardPolicy.isRiskId("com.app:id/search_bar"))
        assertFalse(SmartGuardPolicy.isRiskId(null))
    }

    @Test
    fun tapTargetSourceLabelAgreesWithTargetIdentityHelper() {
        // 탭 지점 노드의 라벨(컨트롤러 tapTargetText) → 위험 라벨
        val nodes = listOf(
            NodeSnapshot(daangn, text = "송금하기", contentDescription = "", hint = "", isPassword = false, isEditable = false, clickable = true, bounds = RectX(100f, 900f, 600f, 1000f), className = "android.widget.Button", depth = 8),
        )
        val label = TargetIdentityPolicy.labelAt(nodes, 300, 950)
        assertEquals("송금하기", label)
        assertTrue(SmartGuardPolicy.isRiskLabel(label))
    }
}
