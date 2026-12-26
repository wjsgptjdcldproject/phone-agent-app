package com.chunbong.phoneagent.security

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.util.Locale

/**
 * 민감 키워드 카테고리 — 진단 메타데이터(`keyword_category=payment` 등)로만 쓴다.
 * 민감 원문 텍스트(일치한 키워드·노드 문구)는 응답·로그에 절대 싣지 않는다.
 */
enum class KeywordCategory(val key: String) {
    PAYMENT("payment"),
    TRANSFER("transfer"),
    CARD("card"),
    ACCOUNT("account"),
    CERTIFICATE("certificate"),
    AUTH("auth"),
    PASSWORD("password"),
    IDENTITY("identity"),
    /** `keyword_guard.keywords` 에 있으나 분류표에 없는 키워드 — fail-closed(ACTIONABLE 취급). */
    OTHER("other");

    companion object {
        /** 키워드(대소문자 무시) → 카테고리. 순서 중요: 「간편비밀번호」는 AUTH 로 먼저 분류한다. */
        fun of(keyword: String): KeywordCategory {
            val k = keyword.lowercase(Locale.ROOT)
            return when {
                k.contains("결제") -> PAYMENT
                k.contains("송금") || k.contains("이체") -> TRANSFER
                k.contains("카드번호") || k.contains("cvc") -> CARD
                k.contains("계좌번호") -> ACCOUNT
                k.contains("공동인증서") || k.contains("금융인증서") -> CERTIFICATE
                k.contains("간편비밀번호") || k.contains("인증번호") || k.contains("인증 코드") ||
                    k.contains("인증코드") || k == "otp" -> AUTH
                k.contains("비밀번호") -> PASSWORD
                k.contains("주민등록번호") -> IDENTITY
                else -> OTHER
            }
        }
    }
}

/**
 * 키워드 일치의 **문맥 범위**.
 *  · [PROSE] — 일반 앱의 편집 불가 · 비액션 문구(채팅 목록 미리보기 같은 산문) 안에서만 일치.
 *    읽기 전용 조회(`tree`·`screenshot`)만 노드를 마스킹해 허용한다. 쓰기·탭·전송은 계속 차단(KEYWORD_GUARD).
 *  · [ACTIONABLE] — 편집 필드/힌트/짧은 액션 라벨(버튼)/미분류 키워드. fail-closed — 읽기 포함 모든 동작 차단.
 */
enum class KeywordScope(val key: String) {
    NONE("none"),
    PROSE("prose"),
    ACTIONABLE("actionable"),
}

/** 키워드 스캔 입력 — 노드 하나의 검사 대상 필드. */
data class KeywordNode(
    val index: Int,
    val text: String = "",
    val contentDescription: String = "",
    val hint: String = "",
    val editable: Boolean = false,
    val password: Boolean = false,
    val clickable: Boolean = false,
)

/** 키워드 일치 1건 — 원문 키워드 문자열은 담지 않는다(카테고리·위치·조건만). */
data class KeywordHit(
    val nodeIndex: Int,
    val category: KeywordCategory,
    /** "text" | "contentDescription" | "hint" */
    val field: String,
    /** [KeywordGuard.CONDITION_PROSE] 등 매칭 조건 키 */
    val condition: String,
)

/** 화면 단위 키워드 스캔 결과(순수 값). */
data class KeywordScan(val hits: List<KeywordHit> = emptyList()) {
    val matched: Boolean get() = hits.isNotEmpty()

    val categories: List<String> get() = hits.map { it.category.key }.distinct().sorted()

    /** 단일 카테고리 키, 여러 개면 "mixed", 없으면 null. */
    val categoryKey: String? get() = when (categories.size) {
        0 -> null
        1 -> categories[0]
        else -> "mixed"
    }

    val scope: KeywordScope get() = when {
        hits.isEmpty() -> KeywordScope.NONE
        hits.any { it.condition in KeywordGuard.ACTIONABLE_CONDITIONS } -> KeywordScope.ACTIONABLE
        else -> KeywordScope.PROSE
    }

    val actionable: Boolean get() = scope == KeywordScope.ACTIONABLE

    /** 마스킹할 노드 인덱스(오름차순 · 중복 제거). */
    val maskedNodeIndices: List<Int> get() = hits.map { it.nodeIndex }.distinct().sorted()

    /** 대표 매칭 조건 — actionable 이 하나라도 있으면 그것을, 없으면 첫 일치를 쓴다. */
    val primaryCondition: String?
        get() = hits.firstOrNull { it.condition in KeywordGuard.ACTIONABLE_CONDITIONS }?.condition
            ?: hits.firstOrNull()?.condition
}

/**
 * 민감 키워드 가드 — `blocked_packages_kr.json` 의 `keyword_guard.keywords` 가 단일 정본이다.
 *
 * v0.1.11 까지: 노드 text·contentDescription·hint 를 합친 문자열에 키워드가 **하나라도** 보이면
 *  민감 화면으로 보고 모든 요청(`tree`·`screenshot` 포함)을 통째로 `4005 keyword_guard` 로 차단했다.
 *  → 당근 채팅 목록(`com.towneers.www`)처럼 평범한 목록의 **미리보기 문구**에 「결제」 같은 단어가 섞이면
 *    목록을 읽을 수도, 캡처할 수도 없었다(과차단).
 *
 * v0.1.12: 노드별로 **문맥**을 본다([KeywordNode] · [KeywordHit] · [KeywordScan]).
 *  · 편집 필드(isEditable·isPassword) · 힌트(hint) · 클릭 가능한 짧은 액션 라벨(「송금」·「결제하기」) · 미분류 키워드
 *    → [KeywordScope.ACTIONABLE] — v0.1.11 과 똑같이 fail-closed(모든 동작 차단).
 *  · 일반 앱의 편집 불가·비액션 산문 안에서만 일치 → [KeywordScope.PROSE] — **읽기 전용**(`tree`·`screenshot`)만
 *    일치 노드를 마스킹해 허용([KeywordGuard.REDACTED]). 탭·입력·전송·스와이프·키는 계속 차단한다.
 *    (v0.1.13 — 단 `key back`·`key home` · 허용된 일반 앱 `open_app` 은 안전 탈출 화이트리스트로 허용 — [SafeNavigationPolicy])
 *  · 민감 앱 패키지(차단 목록)는 `AllowlistGuard` 가 패키지 단계에서 먼저 차단한다(이 가드에 도달하지 않음).
 */
class KeywordGuard(keywords: List<String>) {
    private val normalized: List<String> = keywords
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .distinct()

    val size: Int get() = normalized.size

    /** 일치한 키워드(내부용) 또는 null. 응답·로그에 쓰지 않는다. */
    fun match(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val lowered = text.lowercase(Locale.ROOT)
        return normalized.firstOrNull { lowered.contains(it) }
    }

    fun matchAny(texts: Iterable<String?>): String? {
        for (t in texts) {
            val hit = match(t)
            if (hit != null) return hit
        }
        return null
    }

    /** v0.1.12 — 노드별 문맥 스캔. 일치 노드 인덱스·카테고리·조건만 담는다(원문 키워드 미보관). */
    fun scan(nodes: List<KeywordNode>): KeywordScan {
        if (nodes.isEmpty()) return KeywordScan()
        val hits = ArrayList<KeywordHit>()
        for (n in nodes) {
            hitOf(n, FIELD_TEXT, n.text)?.let { hits.add(it) }
            hitOf(n, FIELD_DESCRIPTION, n.contentDescription)?.let { hits.add(it) }
            hitOf(n, FIELD_HINT, n.hint)?.let { hits.add(it) }
        }
        return KeywordScan(hits)
    }

    /** 레거시 단일 문자열(합쳐진 텍스트) 경로 — 편집 불가 산문 한 노드로 본다. */
    fun scan(text: String?): KeywordScan =
        if (text.isNullOrBlank()) KeywordScan() else scan(listOf(KeywordNode(index = 0, text = text)))

    private fun hitOf(node: KeywordNode, field: String, value: String): KeywordHit? {
        val kw = match(value) ?: return null
        val category = KeywordCategory.of(kw)
        val trimmed = value.trim()
        val condition = when {
            field == FIELD_HINT -> CONDITION_HINT
            node.password -> CONDITION_PASSWORD_FIELD
            node.editable -> CONDITION_EDITABLE_FIELD
            category == KeywordCategory.OTHER -> CONDITION_UNCLASSIFIED
            node.clickable && trimmed.length <= kw.length + ACTION_LABEL_EXTRA_CHARS -> CONDITION_ACTION_LABEL
            else -> CONDITION_PROSE
        }
        return KeywordHit(nodeIndex = node.index, category = category, field = field, condition = condition)
    }

    companion object {
        fun from(config: BlockedConfigFile?): KeywordGuard =
            KeywordGuard(if (config?.keywordGuard?.enabled == true) config.sensitiveKeywords else emptyList())

        /** 기본 내장 최소 목록(설정 로드 전에도 절대 비지 않게) — 정본은 JSON 이다. */
        val BUILTIN_MINIMUM: List<String> = listOf(
            "인증번호", "인증 코드", "OTP", "비밀번호", "카드번호", "CVC", "계좌번호",
            "주민등록번호", "공동인증서", "금융인증서", "간편비밀번호", "송금", "이체", "결제",
        )

        /** v0.1.12 — 마스킹 자리표시자(민감 노드 텍스트 대신 응답에 쓰는 유일한 문자열). */
        const val REDACTED = "[redacted]"

        const val FIELD_TEXT = "text"
        const val FIELD_DESCRIPTION = "contentDescription"
        const val FIELD_HINT = "hint"

        /** 매칭 조건 키 — 응답 진단 메타데이터(`matched_condition`)로 그대로 나간다. */
        const val CONDITION_PROSE = "keyword_in_prose"
        const val CONDITION_EDITABLE_FIELD = "keyword_in_editable_field"
        const val CONDITION_PASSWORD_FIELD = "keyword_in_password_field"
        const val CONDITION_HINT = "keyword_in_hint"
        const val CONDITION_ACTION_LABEL = "keyword_in_action_label"
        const val CONDITION_UNCLASSIFIED = "keyword_category_unclassified"

        /** 이 조건들은 fail-closed(ACTIONABLE) — 읽기 전용 조회도 차단한다. */
        val ACTIONABLE_CONDITIONS: Set<String> = setOf(
            CONDITION_EDITABLE_FIELD, CONDITION_PASSWORD_FIELD, CONDITION_HINT, CONDITION_ACTION_LABEL, CONDITION_UNCLASSIFIED,
        )

        /** 짧은 액션 라벨 판정 여유 글자 수 — 「송금」→「송금하기」(2자)·「결제」→「결제하기」(2자) 등. */
        const val ACTION_LABEL_EXTRA_CHARS = 4
    }
}

/** scan 결과 → 응답의 `keyword_guard` 메타데이터(허용된 읽기 전용 조회에 붙인다). */
fun KeywordScan.toGuardJson(action: String, maskedRegions: Int? = null, skippedInvisible: Int? = null, tier: String = GuardTier.L1.key): JsonObject = buildJsonObject {
    put("applied", JsonPrimitive(true))
    // v0.2.0 — 가드 등급(L1 = 읽기 마스킹 · 탐색 계속). 차단 사유가 아니라 라벨이다.
    put("tier", JsonPrimitive(tier))
    put("action", JsonPrimitive(action))
    put("keyword_scope", JsonPrimitive(scope.key))
    categoryKey?.let { put("keyword_category", JsonPrimitive(it)) }
    primaryCondition?.let { put("matched_condition", JsonPrimitive(it)) }
    put("masked_nodes", JsonArray(maskedNodeIndices.map { JsonPrimitive(it) }))
    // v0.2.0 — 노드별 L1 라벨 {node, cat}(카테고리 키만 · 원문 키워드 문자열 없음)
    put("labels", JsonArray(
        hits.groupBy { it.nodeIndex }.toSortedMap().map { (idx, hs) ->
            buildJsonObject {
                put("node", JsonPrimitive(idx))
                put("cat", JsonPrimitive(hs.first().category.key))
            }
        }
    ))
    if (maskedRegions != null) put("masked_regions", JsonPrimitive(maskedRegions))
    // v0.1.13 — 0크기·화면 밖이라 보이지 않아 가리기를 건너뛴 노드 수(실제 덮은 사각형은 masked_regions).
    if (skippedInvisible != null) put("skipped_invisible", JsonPrimitive(skippedInvisible))
    put("redaction", JsonPrimitive(KeywordGuard.REDACTED))
}
