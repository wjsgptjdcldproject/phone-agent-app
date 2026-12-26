package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.StopReason
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.12 — keyword_guard 과차단 개선 회귀 테스트.
 *
 * 기준:
 *  1) 일반 앱(허용 목록 안 · 차단/하드차단 패키지 아님)의 **산문**(편집 불가·비액션 문구) 일치만 있는 화면:
 *     - 읽기 전용 `tree` · `screenshot` → 허용(컨트롤러가 일치 노드 마스킹).
 *     - 쓰기(탭·롱프레스·스와이프·입력·키) · `open_app` → 계속 `KEYWORD_GUARD` 차단.
 *  2) 편집 필드·힌트·짧은 액션 라벨(버튼)·미분류 키워드 → ACTIONABLE · 읽기 포함 전부 차단(fail-closed).
 *  3) 민감 앱 패키지(차단 목록)는 패키지 단계에서 먼저 차단(BLOCKED_APP) — 키워드 완화 경로에 도달하지 않는다.
 *  4) 비밀번호 필드(isPassword) → PASSWORD_FIELD (기존과 동일).
 *  5) 차단에는 진단 메타데이터만 붙는다(민감 원문 텍스트·키워드 문자열 없음).
 */
class KeywordGuardV012Test {

    private val jsonText: String = javaClass.classLoader!!.getResourceAsStream("blocked_packages_kr.json")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
    private val config: BlockedConfigFile = BlockedConfigLoader.parse(jsonText).getOrThrow()
    private val guard = KeywordGuard.from(config)

    private val daangn = "com.towneers.www"
    private val toss = "viva.republica.toss"

    private fun ctx(
        action: GuardedAction,
        pkg: String = daangn,
        allow: Set<String> = setOf(daangn),
        keywordNodes: List<KeywordNode> = emptyList(),
        passwordField: Boolean = false,
        text: String? = null,
    ) = GuardContext(
        action = action,
        foregroundPackage = pkg,
        appWindowPackages = listOf(pkg),
        targetNodePackages = listOf(pkg),
        openAppTargetPackage = if (action == GuardedAction.OPEN_APP) daangn else null,
        nodeTextForKeywordCheck = text,
        passwordField = passwordField,
        keywordNodes = keywordNodes,
    )

    private fun allowlistGuard(allow: Set<String> = setOf(daangn, toss)) = AllowlistGuard(config, allow, emptySet())

    // ------------------------------------------------------------ 카테고리 분류

    @Test
    fun everyConfiguredKeywordIsClassifiedIntoAKnownCategory() {
        assertEquals(14, config.sensitiveKeywords.size)
        val byKeyword = config.sensitiveKeywords.associateWith { KeywordCategory.of(it) }
        assertEquals(KeywordCategory.PAYMENT, byKeyword["결제"])
        assertEquals(KeywordCategory.TRANSFER, byKeyword["송금"])
        assertEquals(KeywordCategory.TRANSFER, byKeyword["이체"])
        assertEquals(KeywordCategory.CARD, byKeyword["카드번호"])
        assertEquals(KeywordCategory.CARD, byKeyword["CVC"])
        assertEquals(KeywordCategory.ACCOUNT, byKeyword["계좌번호"])
        assertEquals(KeywordCategory.CERTIFICATE, byKeyword["공동인증서"])
        assertEquals(KeywordCategory.CERTIFICATE, byKeyword["금융인증서"])
        assertEquals(KeywordCategory.AUTH, byKeyword["인증번호"])
        assertEquals(KeywordCategory.AUTH, byKeyword["인증 코드"])
        assertEquals(KeywordCategory.AUTH, byKeyword["OTP"])
        assertEquals(KeywordCategory.AUTH, byKeyword["간편비밀번호"]) // 「비밀번호」보다 AUTH 우선
        assertEquals(KeywordCategory.PASSWORD, byKeyword["비밀번호"])
        assertEquals(KeywordCategory.IDENTITY, byKeyword["주민등록번호"])
        // 정본 목록의 어떤 키워드도 미분류(OTHER)가 아니다 — 새 키워드가 생기면 OTHER 로 fail-closed 된다.
        assertTrue(byKeyword.values.none { it == KeywordCategory.OTHER })
        // 대소문자 무시
        assertEquals(KeywordCategory.AUTH, KeywordCategory.of("otp"))
        assertEquals(KeywordCategory.CARD, KeywordCategory.of("cvc"))
        // 목록에 없는 키워드는 OTHER
        assertEquals(KeywordCategory.OTHER, KeywordCategory.of("새키워드"))
    }

    // ------------------------------------------------------------ scan: 문맥 범위

    @Test
    fun chatListPreviewProseIsProseScopeAndMasked() {
        val nodes = listOf(
            KeywordNode(0, text = "채팅", clickable = true),                                    // 탭 라벨(키워드 없음)
            KeywordNode(1, text = "동네 이웃", clickable = true),
            KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"),                                  // 미리보기 산문
            KeywordNode(3, text = "중고거래 문의드려요"),
        )
        val scan = guard.scan(nodes)
        assertTrue(scan.matched)
        assertEquals(KeywordScope.PROSE, scan.scope)
        assertFalse(scan.actionable)
        assertEquals(listOf(2), scan.maskedNodeIndices)
        assertEquals(listOf("payment"), scan.categories) // 필드당 첫 일치(정본 목록 순)
        assertEquals("payment", scan.categoryKey)
        assertEquals(KeywordGuard.CONDITION_PROSE, scan.primaryCondition)
        assertEquals(1, scan.hits.size)
        assertEquals(setOf("text"), scan.hits.map { it.field }.toSet())

        // 서로 다른 카테고리 두 노드 → "mixed"
        val mixed = guard.scan(
            listOf(
                KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"),
                KeywordNode(4, text = "계좌번호 보내줄게 알려줘"),
            ),
        )
        assertEquals(KeywordScope.PROSE, mixed.scope)
        assertEquals(listOf("account", "payment"), mixed.categories)
        assertEquals("mixed", mixed.categoryKey)
        assertEquals(listOf(2, 4), mixed.maskedNodeIndices)
    }

    @Test
    fun clickableChatRowWithLongProseStaysProse() {
        // 목록 행 전체가 클릭 가능해도 긴 문장이면 액션 라벨이 아니다 → PROSE
        val scan = guard.scan(listOf(KeywordNode(5, text = "저번 주에 이체한 돈 확인 부탁드려요 빠르게요", clickable = true)))
        assertEquals(KeywordScope.PROSE, scan.scope)
        assertEquals(listOf(5), scan.maskedNodeIndices)
    }

    @Test
    fun shortClickableActionLabelIsActionableFailClosed() {
        // 「송금」 버튼 · 「결제하기」 버튼 → ACTIONABLE
        val transfer = guard.scan(listOf(KeywordNode(1, text = "송금", clickable = true)))
        assertEquals(KeywordScope.ACTIONABLE, transfer.scope)
        assertEquals(KeywordGuard.CONDITION_ACTION_LABEL, transfer.primaryCondition)
        assertEquals("transfer", transfer.categoryKey)

        val pay = guard.scan(listOf(KeywordNode(2, text = "결제하기", clickable = true)))
        assertEquals(KeywordScope.ACTIONABLE, pay.scope)
        assertEquals(KeywordGuard.CONDITION_ACTION_LABEL, pay.primaryCondition)
    }

    @Test
    fun editableFieldHintOrPasswordHitIsActionable() {
        // 편집 필드 안의 키워드
        val editable = guard.scan(listOf(KeywordNode(3, text = "인증번호", editable = true, clickable = true)))
        assertEquals(KeywordScope.ACTIONABLE, editable.scope)
        assertEquals(KeywordGuard.CONDITION_EDITABLE_FIELD, editable.primaryCondition)
        assertEquals("auth", editable.categoryKey)

        // 힌트(입력칸 안내 문구)의 키워드 — 필드 자체가 편집 불가여도 힌트면 ACTIONABLE
        val hint = guard.scan(listOf(KeywordNode(4, hint = "비밀번호 입력", editable = true)))
        assertEquals(KeywordScope.ACTIONABLE, hint.scope)
        assertEquals(KeywordGuard.CONDITION_HINT, hint.primaryCondition)
        assertEquals("password", hint.categoryKey)

        // isPassword 필드의 키워드
        val pwd = guard.scan(listOf(KeywordNode(5, text = "비밀번호", password = true)))
        assertEquals(KeywordScope.ACTIONABLE, pwd.scope)
        assertEquals(KeywordGuard.CONDITION_PASSWORD_FIELD, pwd.primaryCondition)
    }

    @Test
    fun unknownKeywordCategoryIsActionableFailClosed() {
        // 정본에 새 키워드가 추가됐는데 분류표에 없으면 산문이라도 ACTIONABLE(fail-closed)
        val g = KeywordGuard(listOf("새키워드"))
        val scan = g.scan(listOf(KeywordNode(0, text = "안녕하세요 새키워드 입니다")))
        assertEquals(KeywordScope.ACTIONABLE, scan.scope)
        assertEquals(KeywordGuard.CONDITION_UNCLASSIFIED, scan.primaryCondition)
        assertEquals("other", scan.categoryKey)
    }

    @Test
    fun mixedActionableAndProseIsActionable() {
        val scan = guard.scan(
            listOf(
                KeywordNode(0, text = "어제 결제했어요 길게 쓴 산문 문장입니다"),
                KeywordNode(1, text = "송금", clickable = true),
            ),
        )
        assertEquals(KeywordScope.ACTIONABLE, scan.scope)
        assertEquals(KeywordGuard.CONDITION_ACTION_LABEL, scan.primaryCondition)
        assertEquals(listOf(0, 1), scan.maskedNodeIndices)
    }

    @Test
    fun cleanScreenHasNoHits() {
        val scan = guard.scan(listOf(KeywordNode(0, text = "메시지 입력"), KeywordNode(1, text = "친구 목록")))
        assertFalse(scan.matched)
        assertEquals(KeywordScope.NONE, scan.scope)
        assertNull(scan.categoryKey)
        assertNull(scan.primaryCondition)
        assertTrue(scan.maskedNodeIndices.isEmpty())
    }

    // ------------------------------------------------------------ AllowlistGuard: 읽기 허용 · 쓰기 차단

    @Test
    fun proseKeywordIsL1MaskedNotBlockedInV02() {
        val g = allowlistGuard()
        val prose = listOf(KeywordNode(2, text = "어제 결제한 거 환불 됐어요?"))

        // v0.2.0 스마트 가드 L1 — 산문 민감 단어는 차단 사유가 아니라 마스킹·라벨이다(탐색·쓰기 계속).
        //  v0.1.12 는 읽기 전용(tree·screenshot)만 허용하고 탭·스와이프·입력·키를 4005 로 막았다(과차단).
        for (a in listOf(GuardedAction.TREE, GuardedAction.SCREENSHOT, GuardedAction.TAP, GuardedAction.LONG_PRESS, GuardedAction.SWIPE, GuardedAction.TYPE_TEXT, GuardedAction.KEY)) {
            assertEquals("$a → L1 허용", GuardDecision.Allowed, g.decide(ctx(a, keywordNodes = prose)))
        }
        // v0.1.13 — open_app 은 허용 목록 안 일반 앱이면 키워드 일치 화면(prose·actionable 모두)에서도 허용(안전 탈출 화이트리스트).
        //  차단·하드 차단·허용 밖 대상은 종전처럼 거부된다 — KeywordGuardV013Test 에서 회귀 검증.
        val open = g.decide(ctx(GuardedAction.OPEN_APP, keywordNodes = prose))
        assertEquals(GuardDecision.Allowed, open)
    }

    @Test
    fun actionableKeywordInV02NeedsConfirmInsteadOfHardBlock() {
        val g = allowlistGuard()
        val actionable = listOf(KeywordNode(1, text = "송금", clickable = true))
        // v0.2.0 — 읽기(tree·screenshot)는 L1 로 허용(마스킹·라벨).
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = actionable)))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.SCREENSHOT, keywordNodes = actionable)))
        // 짧은 위험 버튼 라벨(「송금」) 탭 → L2 CONFIRM.
        val tapLabel = g.decide(ctx(GuardedAction.TAP, keywordNodes = actionable).copy(tapTargetText = "송금"))
        assertTrue("$tapLabel", tapLabel is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_ACTION_BUTTON, (tapLabel as GuardDecision.NeedsConfirm).rule)
        assertEquals("transfer", tapLabel.detail?.keywordCategory)
        // 탭 대상 신호를 모르는 레거시 호출 + actionable 민감어 → L2 확인(보수적).
        val unknownTarget = g.decide(ctx(GuardedAction.TAP, keywordNodes = actionable))
        assertTrue(unknownTarget is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_UNVERIFIED_TARGET, (unknownTarget as GuardDecision.NeedsConfirm).rule)
        // 편집 필드(OTP 입력칸) 민감어 — 읽기는 허용, 입력 대상 필드 신호가 없으면 확인.
        val otp = listOf(KeywordNode(4, text = "인증번호", editable = true, clickable = true))
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = otp)))
        val typed = g.decide(ctx(GuardedAction.TYPE_TEXT, keywordNodes = otp))
        assertTrue(typed is GuardDecision.NeedsConfirm)
        assertEquals(GuardRules.L2_SENSITIVE_FIELD, (typed as GuardDecision.NeedsConfirm).rule)
        // 미분류 키워드(분류표에 없는 새 키워드)는 종전처럼 fail-closed(KEYWORD_GUARD).
        val unclassified = AllowlistGuard(config, setOf(daangn), emptySet(), KeywordGuard(listOf("새키워드")))
        val d = unclassified.decide(ctx(GuardedAction.TAP, keywordNodes = listOf(KeywordNode(3, text = "새키워드 안내", clickable = true))).copy(tapTargetText = "새키워드 안내"))
        assertTrue("$d", d is GuardDecision.Denied)
        assertEquals(StopReason.KEYWORD_GUARD, (d as GuardDecision.Denied).reason)
        assertEquals("L2", d.detail?.tier)
        assertEquals("L2.unclassified_keyword", d.detail?.rule)
    }

    @Test
    fun sensitiveBlockedPackageIsDeniedBeforeKeywordAndNeverRelaxed() {
        // 토스(차단 목록) + 산문 키워드 → BLOCKED_APP (키워드 완화 경로 도달 0)
        val g = allowlistGuard(allow = setOf(daangn, toss))
        val prose = listOf(KeywordNode(0, text = "어제 결제했어요"))
        for (a in listOf(GuardedAction.TREE, GuardedAction.SCREENSHOT, GuardedAction.TAP)) {
            val d = g.decide(ctx(a, pkg = toss, allow = setOf(daangn, toss), keywordNodes = prose))
            assertEquals("$a", GuardDecision.Denied(StopReason.BLOCKED_APP, toss), d)
        }
        // 차단 목록 밖의 일반 앱이어도 하드 차단 패키지(설정 등) → HARD_BLOCKED
        val settings = "com.android.settings"
        val h = g.decide(ctx(GuardedAction.TREE, pkg = settings, allow = setOf(daangn, settings), keywordNodes = prose))
        assertEquals(GuardDecision.Denied(StopReason.HARD_BLOCKED, settings), h)
    }

    @Test
    fun passwordFieldIsFieldLevelInV02() {
        val g = allowlistGuard()
        // v0.2.0 — 비밀번호 필드는 필드 단위. 화면에 비밀번호 필드가 있어도 읽기(_TREE)는 허용된다.
        assertEquals(GuardDecision.Allowed, g.decide(ctx(GuardedAction.TREE, keywordNodes = listOf(KeywordNode(0, text = "결제 문의")), passwordField = true)))
        // 그 필드를 탭하거나 입력할 때만 PASSWORD_FIELD.
        val tapPwd = g.decide(
            ctx(GuardedAction.TAP, passwordField = true).copy(tapTarget = FieldSignal(isPassword = true, isEditable = true))
        )
        assertEquals(GuardDecision.Denied(StopReason.PASSWORD_FIELD), tapPwd)
        val typePwd = g.decide(
            ctx(GuardedAction.TYPE_TEXT, passwordField = true).copy(focusedField = FieldSignal(isPassword = true, isEditable = true))
        )
        assertEquals(GuardDecision.Denied(StopReason.PASSWORD_FIELD), typePwd)
        // 필드 신호가 없는 레거시 탭 호출은 종전처럼 보수적으로 거부(fallback).
        assertEquals(GuardDecision.Denied(StopReason.PASSWORD_FIELD), g.decide(ctx(GuardedAction.TAP, passwordField = true)))
    }

    @Test
    fun notAllowlistedPackageIsDeniedBeforeKeywordRelaxation() {
        // 허용 목록 밖 앱(크롬) + 산문 키워드 → NOT_ALLOWLISTED (허용 목록 밖은 키워드와 무관하게 거부)
        val g = allowlistGuard(allow = setOf(daangn))
        val chrome = "com.android.chrome"
        val d = g.decide(ctx(GuardedAction.TREE, pkg = chrome, allow = setOf(daangn), keywordNodes = listOf(KeywordNode(0, text = "결제"))))
        assertEquals(GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, chrome), d)
    }

    @Test
    fun keywordScanExposesMaskedIndicesAndGuardDetailNeverLeaksRawText() {
        val g = allowlistGuard()
        val prose = listOf(
            KeywordNode(1, text = "카드번호 보내줄게 1234-5678-9012-3456"),
            KeywordNode(4, text = "CVC 도 같이 알려줬어"),
        )
        val c = ctx(GuardedAction.TREE, keywordNodes = prose)
        val scan = g.keywordScan(c)
        assertEquals(listOf(1, 4), scan.maskedNodeIndices)
        assertEquals(KeywordScope.PROSE, scan.scope)
        // 진단 메타데이터에는 카테고리 키만 — 원문 숫자·키워드 문자열은 없음
        val json = scan.toGuardJson("tree").toString()
        assertTrue(json.contains("keyword_category"))
        assertTrue(json.contains("card"))
        assertTrue("v0.2.0 — L1 등급·라벨 메타", json.contains("\"tier\":\"L1\"") && json.contains("\"labels\""))
        assertFalse(json.contains("1234-5678"))
        assertFalse(json.contains("카드번호"))
        // 차단 상세(미분류 키워드 → KEYWORD_GUARD)에도 원문 없음
        val unclassified = AllowlistGuard(config, setOf(daangn), emptySet(), KeywordGuard(listOf("새카드비밀")))
        val denied = unclassified.decide(
            ctx(GuardedAction.TAP, keywordNodes = listOf(KeywordNode(1, text = "새카드비밀 넣기"), KeywordNode(4, text = "새카드비밀"))).copy(tapTargetText = "새카드비밀")
        ) as GuardDecision.Denied
        val detailText = denied.detail.toString()
        assertFalse(detailText.contains("새카드비밀"))
        assertNotNull(denied.detail?.matchedCondition)
        assertEquals("L2", denied.detail?.tier)
    }
}
