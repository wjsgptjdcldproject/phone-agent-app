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
    val passwordField: Boolean = false,
    /** 탭·롱프레스 지점의 대상 노드 라벨(텍스트·설명·힌트) — 민감 동작(CONFIRM) 판정 전용(v0.1.9). */
    val tapTargetText: String? = null,
    /** v0.1.12 — 노드별 키워드 스캔 입력(문맥 판정용). 비어 있으면 [nodeTextForKeywordCheck] 를 산문 1노드로 본다. */
    val keywordNodes: List<KeywordNode> = emptyList(),
    /** v0.1.13 — `key` 동작이 탈출 화이트리스트(back·home)인가 — 키워드 일치 화면에서도 허용한다([SafeNavigationPolicy]). */
    val escapeKey: Boolean = false,
)

/**
 * v0.1.12 — 차단 진단 메타데이터(안전한 값만 · 민감 원문 텍스트 절대 금지).
 * 응답의 JSON-RPC `error.data` (`reason`, `keyword_category`, `keyword_scope`, `matched_condition`, `action`)로 나간다.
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
)

sealed interface GuardDecision {
    data object Allowed : GuardDecision
    data class Denied(
        val reason: StopReason,
        val packageName: String? = null,
        /** v0.1.12 — 키워드 가드 차단 사유 메타데이터(원문 텍스트 없음). 그 밖에는 null. */
        val detail: GuardDetail? = null,
    ) : GuardDecision
}

/**
 * 허용 목록 우선(default-deny) 안전 검사 — 순수 Kotlin.
 *
 * 우선순위: 설정 로드 실패 → 화면 꺼짐 → 잠금 → CONFIRM 대기 → 레이트리밋 → 비밀번호 필드
 * → 패키지 불명/창 없음 → **시스템 하드 차단 > 차단 목록 > 허용 목록** → 민감 키워드(v0.1.12).
 * 허용 목록 밖은 키워드·캡처와 무관하게 거부한다. 차단 목록·하드 차단은 승인·원격 요청으로 해제되지 않는다.
 *
 * v0.1.12 — 민감 키워드 과차단 개선:
 *  · 키워드 검사를 패키지 검사 **뒤로** 옮겼다 → 민감 앱(차단 목록)은 `BLOCKED_APP`/`HARD_BLOCKED` 로 먼저 거부되고
 *    키워드 완화(마스킹) 경로에 절대 도달하지 않는다.
 *  · 일반 앱의 **산문(편집 불가·비액션)** 일치만 [KeywordScope.PROSE] — 읽기 전용 `tree`·`screenshot` 만 허용하고
 *    컨트롤러가 일치 노드를 마스킹한다. 탭·입력·전송·스와이프·키는 계속 `KEYWORD_GUARD` 로 차단한다.
 *  · 편집 필드·힌트·짧은 액션 라벨·미분류 키워드는 [KeywordScope.ACTIONABLE] — 읽기 포함 전부 차단(fail-closed).
 *
 * v0.1.13 — 안전 탈출 내비게이션([SafeNavigationPolicy]): 키워드가 일치한 화면에서도 `key back`·`key home` 과
 *  **허용 목록 안 일반 앱으로의 `open_app`** 은 허용한다(둘 다 위 패키지 검사·비밀번호 필드 검사를 통과한 뒤에만 판정).
 *  차단/하드 차단(금융·결제·인증) 패키지·허용 밖 앱·비밀번호 필드·CONFIRM 대기·잠금·화면 꺼짐은 종전대로 먼저 거부된다.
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
        if (ctx.passwordField) return deny(StopReason.PASSWORD_FIELD)

        val fg = ctx.foregroundPackage?.takeIf { it.isNotBlank() } ?: return deny(StopReason.UNKNOWN_PACKAGE)
        if (ctx.appWindowPackages.isEmpty()) return deny(StopReason.EMPTY_WINDOWS)

        val isOpenApp = ctx.action == GuardedAction.OPEN_APP
        val windows = ctx.appWindowPackages.distinct()

        // 1) 모든 앱 창(분할 화면 포함) 검사 — 하나라도 걸리면 거부
        for (pkg in windows) {
            if (pkg.isBlank()) return deny(StopReason.UNKNOWN_PACKAGE)
            val verdict = checkOriginWindow(pkg, isOpenApp)
            if (verdict != null) return verdict
        }
        // 2) 전경 패키지도 창 목록과 같은 규칙으로 검사
        checkOriginWindow(fg, isOpenApp)?.let { return it }

        if (isOpenApp) {
            val target = ctx.openAppTargetPackage?.takeIf { it.isNotBlank() }
                ?: return deny(StopReason.UNKNOWN_PACKAGE)
            if (target in cfg.hardBlockedPackages) return deny(StopReason.HARD_BLOCKED, target)
            if (target in blocked) return deny(StopReason.BLOCKED_APP, target)
            if (target !in allowlist) return deny(StopReason.TARGET_NOT_ALLOWED, target)
        } else {
            // 3) 대상 노드 소속 패키지 검사
            for (pkg in ctx.targetNodePackages) {
                if (pkg.isBlank()) return deny(StopReason.UNKNOWN_PACKAGE)
                if (pkg in cfg.hardBlockedPackages) return deny(StopReason.HARD_BLOCKED, pkg)
                if (pkg in blocked) return deny(StopReason.BLOCKED_APP, pkg)
                if (pkg !in allowlist) return deny(StopReason.NOT_ALLOWLISTED, pkg)
            }
            // 4) 전경 앱 자체가 허용 목록에 있어야 한다 (default-deny)
            if (fg !in allowlist) return deny(StopReason.NOT_ALLOWLISTED, fg)
        }

        // 5) 민감 키워드(v0.1.12 → v0.1.13) — 통과한(일반·허용) 앱 화면에서만 문맥을 본다.
        val scan = keywordScan(ctx)
        if (scan.matched) {
            val readOnly = ctx.action == GuardedAction.TREE || ctx.action == GuardedAction.SCREENSHOT
            val allowsMaskedRead = scan.scope == KeywordScope.PROSE && readOnly
            // v0.1.13 — 비파괴 탈출 내비게이션 화이트리스트(back·home · 허용된 일반 앱 open_app)는 키워드 일치와 무관하게 허용.
            //  차단/하드 차단 패키지·허용 목록 밖·비밀번호 필드·CONFIRM 대기·잠금·화면 꺼짐은 위 1~4 단계에서 이미 거부된다.
            val allowsSafeNavigation = SafeNavigationPolicy.allowsKeywordBypass(ctx.action, ctx.escapeKey)
            if (!allowsMaskedRead && !allowsSafeNavigation) {
                return GuardDecision.Denied(
                    reason = StopReason.KEYWORD_GUARD,
                    detail = GuardDetail(
                        keywordCategory = scan.categoryKey,
                        keywordScope = scan.scope.key,
                        matchedCondition = scan.primaryCondition,
                        action = ctx.action.key(),
                    ),
                )
            }
        }

        return GuardDecision.Allowed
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
    private fun checkOriginWindow(pkg: String, isOpenApp: Boolean): GuardDecision.Denied? {
        val cfg = config ?: return GuardDecision.Denied(StopReason.CONFIG_LOAD_ERROR)
        val isOwnApp = pkg == OWN_APP_PACKAGE
        val isLauncher = pkg in launcherPackages

        if (pkg in cfg.hardBlockedPackages) {
            if (isOpenApp && (isOwnApp || isLauncher)) {
                // 자기 앱·런처의 출처에서는 open_app 만 허용
            } else {
                return GuardDecision.Denied(StopReason.HARD_BLOCKED, pkg)
            }
        } else if (isLauncher && !isOpenApp) {
            return GuardDecision.Denied(StopReason.HARD_BLOCKED, pkg)
        }
        if (pkg in blocked) return GuardDecision.Denied(StopReason.BLOCKED_APP, pkg)
        if (pkg !in allowlist) {
            if (isOpenApp && (isOwnApp || isLauncher)) {
                // open_app 출처 예외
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
