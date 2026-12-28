package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.StopReason

/** 검사 대상 동작(계획 §6 `covers`). `tree`·`screenshot` 도 동작과 같은 검사를 통과해야 한다. */
enum class GuardedAction { TAP, LONG_PRESS, SWIPE, TYPE_TEXT, KEY, OPEN_APP, SCREENSHOT, TREE }

data class GuardContext(
    val action: GuardedAction,
    /** 전경(활성) 앱 패키지. 불명이면 null. */
    val foregroundPackage: String?,
    /** 모든 애플리케이션 창(분할 화면 포함)의 패키지. 비어 있으면 거부. */
    val appWindowPackages: List<String>,
    /** 대상 노드와 그 조상들의 패키지. */
    val targetNodePackages: List<String> = emptyList(),
    /** `open_app` 의 대상 패키지 — 판정은 대상 패키지로 한다. */
    val openAppTargetPackage: String? = null,
    val isKeyguard: Boolean = false,
    val screenInteractive: Boolean = true,
    /** CONFIRM 대기 중이면 원격 동작(탭·입력·key 포함) 전부 거부. */
    val confirmActive: Boolean = false,
    val rateLimited: Boolean = false,
    /** 노드 text·contentDescription·hint 를 합친 검사용 문자열(로그·표시 금지). */
    val nodeTextForKeywordCheck: String? = null,
    /** 화면 어딘가에 isPassword 필드가 있는가(v0.1.13 까지 화면 단위 거부 — v0.2 부터는 필드 신호가 없을 때의 보수적 fallback). */
    val passwordField: Boolean = false,
    /** 탭·롱프레스 지점의 대상 노드 라벨(텍스트·설명·힌트) — 민감 동작(CONFIRM) 판정 전용(v0.1.9). */
    val tapTargetText: String? = null,
    /** v0.1.12 — 노드별 키워드 스캔 입력(문맥 판정용). 비어 있으면 [nodeTextForKeywordCheck] 를 산문 1노드로 본다. */
    val keywordNodes: List<KeywordNode> = emptyList(),
    /** v0.1.13 — `key` 동작이 탈출 화이트리스트(back·home)인가 — 키워드 일치 화면에서도 허용한다([SafeNavigationPolicy]). */
    val escapeKey: Boolean = false,
    /** v0.2.5 — 내비게이션 키(back·home·recents)인가 — 런처·SystemUI 표면 예외([V025NavGuardPolicy]) 판정에만 쓴다. */
    val navigationKey: Boolean = false,
    /** v0.2.0 — 탭·롱프레스 지점 노드의 필드 신호(비밀번호·힌트·viewId·inputType …) — L2 필드 판정. */
    val tapTarget: FieldSignal? = null,
    /** v0.2.0 — `type_text` 대상(포커스된 편집 노드)의 필드 신호 — L2 필드 판정. */
    val focusedField: FieldSignal? = null,
)

/**
 * v0.1.12 — 차단 진단 메타데이터(안전한 값만 · 민감 원문 텍스트 절대 금지).
 * 응답의 JSON-RPC `error.data` (`reason`, `keyword_category`, `keyword_scope`, `matched_condition`, `action`)로 나간다.
 * v0.2.0 — `guard_tier`("L0|L1|L2") · `guard_rule`("L2.action_button" …) 추가.
 */
data class GuardDetail(
    /** "payment" | "transfer" | … | "mixed" | null */
    val keywordCategory: String? = null,
    /** "prose" | "actionable" | null */
    val keywordScope: String? = null,
    /** "keyword_in_prose" 등 [KeywordGuard.CONDITION_PROSE] */
    val matchedCondition: String? = null,
    /** 요청 메서드 이름("tree"·"screenshot"·"tap" …) */
    val action: String? = null,
    /** v0.2.0 — 가드 등급("L0"·"L1"·"L2"). */
    val tier: String? = null,
    /** v0.2.0 — 판정 규칙 키(`L2.action_button` · `L2.sensitive_field` …). */
    val rule: String? = null,
)

sealed interface GuardDecision {
    data object Allowed : GuardDecision

    data class Denied(
        val reason: StopReason,
        val packageName: String? = null,
        /** v0.1.12 — 키워드 가드 차단 사유 메타데이터(원문 텍스트 없음). 그 밖에는 null. */
        val detail: GuardDetail? = null,
    ) : GuardDecision

    /**
     * v0.2.0 — L2 강제 확인(CONFIRM) — 폰 생체/기기 인증(ApprovalGate)을 거쳐야 실행된다.
     * 컨트롤러는 이 결정을 만나면 종전 「민감 동작 CONFIRM」 경로(operation_id · 60초 TTL)로 보낸다.
     */
    data class NeedsConfirm(
        val rule: String,
        val reason: StopReason = StopReason.CONFIRM_NEEDED,
        val tier: String = GuardTier.L2.key,
        val detail: GuardDetail? = null,
    ) : GuardDecision
}

/**
 * 허용 목록 우선(default-deny) 안전 검사 — 순수 Kotlin.
 *
 * 우선순위(v0.2.0): 설정 로드 실패 → 화면 꺼짐 → 잠금 → CONFIRM 대기 → 레이트리밋 → 패키지(창 없음 · 하드 차단 > 차단 목록 > 허용 목록)
 * → **L0 동작(KEY·SWIPE·TREE·SCREENSHOT · 허용 일반 앱 OPEN_APP)은 여기서 통과** →
 * TAP/LONG_PRESS·TYPE_TEXT 는 **타깃·필드 기준 L2(CONFIRM) 또는 비밀번호 필드 거부** → 미분류 키워드만 fail-closed(`KEYWORD_GUARD`).
 *
 * v0.2.0 변경 요지(「스마트 가드」):
 *  · 화면 산문의 민감 단어(PROSE)는 차단 사유가 아니다 — L1 마스킹·라벨로 강등(탐색·뒤로가기·앱 열기·캡처 계속).
 *  · 비밀번호 필드는 **필드 단위** — 화면에 비밀번호 필드가 있어도 `back`/`home`/`open_app`·다른 필드 탭은 허용.
 *    그 필드를 탭(`tapTarget.isPassword`)하거나 입력(`focusedField.isPassword`)할 때만 `PASSWORD_FIELD`.
 *  · 실제 위험 동작만 정밀 보호 — 짧은 위험 버튼 라벨([SmartGuardPolicy.isRiskLabel]) · 위험 리소스 id ·
 *    민감 입력 필드(OTP·카드·계좌…) · 확인 대화상자 버튼 → [GuardDecision.NeedsConfirm](CONFIRM 유지).
 *  · 차단/하드 차단(금융·결제·인증) 패키지 · 허용 목록 밖 앱 · CONFIRM 대기 · 잠금 · 화면 꺼짐은 종전대로 **먼저** 거부.
 */
class AllowlistGuard(
    private val config: BlockedConfigFile?,
    private val allowlist: Set<String>,
    private val launcherPackages: Set<String> = emptySet(),
    private val keywordGuard: KeywordGuard = KeywordGuard.from(config),
) {
    val hardBlocked: Set<String> = config?.hardBlockedPackages ?: emptySet()
    val blocked: Set<String> = config?.blockedPackages ?: emptySet()

    fun decide(ctx: GuardContext): GuardDecision {
        val cfg = config ?: return deny(StopReason.CONFIG_LOAD_ERROR)
        if (!ctx.screenInteractive) return deny(StopReason.SCREEN_OFF)
        if (ctx.isKeyguard) return deny(StopReason.LOCKED)
        if (ctx.confirmActive) return deny(StopReason.CONFIRM_ACTIVE)
        if (ctx.rateLimited) return deny(StopReason.RATE_LIMITED)

        val fg = ctx.foregroundPackage?.takeIf { it.isNotBlank() } ?: return deny(StopReason.UNKNOWN_PACKAGE)
        if (ctx.appWindowPackages.isEmpty()) return deny(StopReason.EMPTY_WINDOWS)

        val isOpenApp = ctx.action == GuardedAction.OPEN_APP
        val windows = ctx.appWindowPackages.distinct()
        // v0.2.5 — 4005/recents 가드 개선: 홈(런처) 표면 관찰·내비게이션 · SystemUI 내비게이션 탈출만 예외
        //  (보안·금융 패키지 차단은 창 목록 검사에서 먼저 거부 — 예외보다 우선한다).
        val launcherObserve = V025NavGuardPolicy.launcherAllowsObservation(ctx.action, ctx.navigationKey)

        // 1) 모든 앱 창(분할 화면 포함) 검사 — 하나라도 걸리면 거부
        for (pkg in windows) {
            if (pkg.isBlank()) return deny(StopReason.UNKNOWN_PACKAGE)
            val sysNav = V025NavGuardPolicy.systemUiAllowsNavigation(pkg, ctx.action, ctx.navigationKey)
            val verdict = checkOriginWindow(pkg, isOpenApp, launcherObserve, sysNav)
            if (verdict != null) return verdict
        }
        // 2) 전경 패키지도 창 목록과 같은 규칙으로 검사
        checkOriginWindow(
            fg, isOpenApp, launcherObserve,
            V025NavGuardPolicy.systemUiAllowsNavigation(fg, ctx.action, ctx.navigationKey),
        )?.let { return it }

        if (isOpenApp) {
            val target = ctx.openAppTargetPackage?.takeIf { it.isNotBlank() }
                ?: return deny(StopReason.UNKNOWN_PACKAGE)
            if (target in cfg.hardBlockedPackages) return deny(StopReason.HARD_BLOCKED, target)
            if (target in blocked) return deny(StopReason.BLOCKED_APP, target)
            if (target !in allowlist) return deny(StopReason.TARGET_NOT_ALLOWED, target)
            // L0 — 비금융·허용 일반 앱 열기. 화면 글자는 보지 않는다.
            return GuardDecision.Allowed
        }

        // 3) 대상 노드 소속 패키지 검사
        for (pkg in ctx.targetNodePackages) {
            if (pkg.isBlank()) return deny(StopReason.UNKNOWN_PACKAGE)
            if (pkg in cfg.hardBlockedPackages) return deny(StopReason.HARD_BLOCKED, pkg)
            if (pkg in blocked) return deny(StopReason.BLOCKED_APP, pkg)
            if (pkg !in allowlist) return deny(StopReason.NOT_ALLOWLISTED, pkg)
        }
        // 4) 전경 앱 자체가 허용 목록에 있어야 한다 (default-deny)
        //  v0.2.5 — 런처 관찰·내비게이션 · SystemUI 내비게이션 탈출 예외(그 밖의 모든 경우 종전대로 거부).
        val launcherExemptFg = launcherObserve && fg in launcherPackages
        val sysNavFg = V025NavGuardPolicy.systemUiAllowsNavigation(fg, ctx.action, ctx.navigationKey)
        if (fg !in allowlist && !launcherExemptFg && !sysNavFg) return deny(StopReason.NOT_ALLOWLISTED, fg)

        // 5) L0 — 화면 글자로 막지 않는 동작: key(back/home/recents) · swipe · tree · screenshot
        when (ctx.action) {
            GuardedAction.KEY, GuardedAction.SWIPE, GuardedAction.TREE, GuardedAction.SCREENSHOT -> return GuardDecision.Allowed
            GuardedAction.OPEN_APP -> return GuardDecision.Allowed
            GuardedAction.TAP, GuardedAction.LONG_PRESS -> return decideTap(ctx)
            GuardedAction.TYPE_TEXT -> return decideTypeText(ctx)
        }
    }

    /** TAP · LONG_PRESS — 「누르려는 그 노드」로만 판정한다(화면 산문은 보지 않는다 · L1 마스킹만). */
    private fun decideTap(ctx: GuardContext): GuardDecision {
        val field = ctx.tapTarget
        // 비밀번호 필드 대상 탭 → 거부(필드 단위).
        if (field?.isPassword == true) return deny(StopReason.PASSWORD_FIELD)
        // 필드 신호가 없는 레거시·좌표 경로에서 화면에 비밀번호 필드가 있으면 종전처럼 보수적으로 거부한다.
        if (field == null && ctx.passwordField) return deny(StopReason.PASSWORD_FIELD)

        val label = ctx.tapTargetText ?: field?.label
        if (SmartGuardPolicy.isRiskLabel(label)) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_ACTION_BUTTON,
                detail = detailFor(ctx, rule = GuardRules.L2_ACTION_BUTTON),
            )
        }
        if (field != null && SmartGuardPolicy.isRiskId(field.viewId)) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_RISK_ID,
                detail = detailFor(ctx, rule = GuardRules.L2_RISK_ID),
            )
        }
        if (SmartGuardPolicy.isSensitiveField(field)) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_SENSITIVE_FIELD,
                detail = detailFor(ctx, rule = GuardRules.L2_SENSITIVE_FIELD),
            )
        }
        if (SmartGuardPolicy.isDialogConfirmTap(ctx.nodeTextForKeywordCheck, label)) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_DIALOG_CONFIRM,
                detail = detailFor(ctx, rule = GuardRules.L2_DIALOG_CONFIRM),
            )
        }

        val scan = keywordScan(ctx)
        // 미분류 키워드(분류표에 없는 새 키워드)는 종전처럼 fail-closed.
        if (scan.hits.any { it.category == KeywordCategory.OTHER }) {
            return keywordDenied(ctx, scan)
        }
        // 화면에 짧은 액션 라벨·편집 필드·힌트 민감어가 있는데 탭 대상 신호를 모른다 → 확인(CONFIRM).
        if (scan.actionable && field == null && label == null) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_UNVERIFIED_TARGET,
                detail = detailFor(ctx, rule = GuardRules.L2_UNVERIFIED_TARGET, scan = scan),
            )
        }
        // L1 — 산문 민감 단어는 마스킹·라벨일 뿐 탐색을 막지 않는다.
        return GuardDecision.Allowed
    }

    /** TYPE_TEXT — 「입력 대상 필드」로만 판정한다. */
    private fun decideTypeText(ctx: GuardContext): GuardDecision {
        val field = ctx.focusedField
        if (field != null) {
            if (field.isPassword) return deny(StopReason.PASSWORD_FIELD)
            if (SmartGuardPolicy.isSensitiveField(field)) {
                return GuardDecision.NeedsConfirm(
                    rule = GuardRules.L2_SENSITIVE_FIELD,
                    detail = detailFor(ctx, rule = GuardRules.L2_SENSITIVE_FIELD),
                )
            }
            return GuardDecision.Allowed
        }
        // 포커스 필드 신호 없음 — 화면에 비밀번호 필드가 있으면 거부, 민감어(ACTIONABLE)가 있으면 확인.
        if (ctx.passwordField) return deny(StopReason.PASSWORD_FIELD)
        val scan = keywordScan(ctx)
        if (scan.hits.any { it.category == KeywordCategory.OTHER }) {
            return keywordDenied(ctx, scan)
        }
        if (scan.actionable) {
            return GuardDecision.NeedsConfirm(
                rule = GuardRules.L2_SENSITIVE_FIELD,
                detail = detailFor(ctx, rule = GuardRules.L2_SENSITIVE_FIELD, scan = scan),
            )
        }
        return GuardDecision.Allowed
    }

    private fun keywordDenied(ctx: GuardContext, scan: KeywordScan): GuardDecision.Denied = GuardDecision.Denied(
        reason = StopReason.KEYWORD_GUARD,
        detail = GuardDetail(
            keywordCategory = scan.categoryKey,
            keywordScope = scan.scope.key,
            matchedCondition = scan.primaryCondition,
            action = ctx.action.key(),
            tier = GuardTier.L2.key,
            rule = "L2.unclassified_keyword",
        ),
    )

    private fun detailFor(ctx: GuardContext, rule: String, scan: KeywordScan? = null): GuardDetail? {
        val s = scan ?: keywordScan(ctx).takeIf { it.matched }
        return GuardDetail(
            keywordCategory = s?.categoryKey,
            keywordScope = s?.scope?.key,
            matchedCondition = s?.primaryCondition,
            action = ctx.action.key(),
            tier = GuardTier.L2.key,
            rule = rule,
        )
    }

    fun isAllowed(ctx: GuardContext): Boolean = decide(ctx) == GuardDecision.Allowed

    /** v0.1.12 — 이 컨텍스트의 키워드 스캔 결과(컨트롤러가 마스킹·진단에 그대로 쓴다). */
    fun keywordScan(ctx: GuardContext): KeywordScan {
        val nodes = ctx.keywordNodes.ifEmpty {
            ctx.nodeTextForKeywordCheck?.takeIf { it.isNotBlank() }
                ?.let { listOf(KeywordNode(index = 0, text = it)) }
                ?: emptyList()
        }
        return keywordGuard.scan(nodes)
    }

    /**
     * 원점(전경·창) 패키지 판정.
     * · 하드 차단은 언제나 거부. 단 `open_app` 의 출처로 자기 앱·런처는 허용(그 화면에서 `open_app` 만 허용).
     * · 런처는 어느 경우든 `open_app` 외 동작 하드 차단.
     * · 차단 목록은 언제나 거부.
     * · 허용 목록 밖은 거부.
     */
    private fun checkOriginWindow(
        pkg: String,
        isOpenApp: Boolean,
        launcherObserve: Boolean = false,
        systemUiNav: Boolean = false,
    ): GuardDecision.Denied? {
        val cfg = config ?: return GuardDecision.Denied(StopReason.CONFIG_LOAD_ERROR)
        val isOwnApp = pkg == OWN_APP_PACKAGE
        val isLauncher = pkg in launcherPackages
        // v0.2.5 — 런처(홈) 표면 예외: open_app 출처(기존) 또는 관찰·내비게이션 키(v0.2.5, 비파괴 읽기·이동만).
        val launcherExempt = isLauncher && (isOpenApp || launcherObserve)

        if (pkg in cfg.hardBlockedPackages) {
            if (isOpenApp && (isOwnApp || isLauncher)) {
                // 자기 앱·런처의 출처에서는 open_app 만 허용
            } else if (systemUiNav) {
                // v0.2.5 — SystemUI 표면의 내비게이션 키(back·home·recents) 탈출만 허용(관찰·조작·그 밖의 키 0).
            } else {
                return GuardDecision.Denied(StopReason.HARD_BLOCKED, pkg)
            }
        } else if (isLauncher && !launcherExempt) {
            return GuardDecision.Denied(StopReason.HARD_BLOCKED, pkg)
        }
        if (pkg in blocked) return GuardDecision.Denied(StopReason.BLOCKED_APP, pkg)
        if (pkg !in allowlist) {
            if ((isOpenApp && (isOwnApp || isLauncher)) || launcherExempt || systemUiNav) {
                // open_app 출처 · 런처 관찰 · SystemUI 내비게이션 탈출 예외
            } else {
                return GuardDecision.Denied(StopReason.NOT_ALLOWLISTED, pkg)
            }
        }
        return null
    }

    private fun deny(reason: StopReason, pkg: String? = null): GuardDecision.Denied =
        GuardDecision.Denied(reason, pkg)

    companion object {
        const val OWN_APP_PACKAGE = "com.chunbong.phoneagent"

        /** JSON 텍스트에서 바로 만든다(실패하면 config=null → 전부 거부). */
        fun fromJson(jsonText: String, allowlist: Set<String>, launcherPackages: Set<String> = emptySet()): AllowlistGuard =
            AllowlistGuard(BlockedConfigLoader.parse(jsonText).getOrNull(), allowlist, launcherPackages)
    }
}

/** [GuardedAction] → 요청 메서드 이름(진단 메타데이터용). */
fun GuardedAction.key(): String = when (this) {
    GuardedAction.TAP -> "tap"
    GuardedAction.LONG_PRESS -> "long_press"
    GuardedAction.SWIPE -> "swipe"
    GuardedAction.TYPE_TEXT -> "type_text"
    GuardedAction.KEY -> "key"
    GuardedAction.OPEN_APP -> "open_app"
    GuardedAction.SCREENSHOT -> "screenshot"
    GuardedAction.TREE -> "tree"
}
