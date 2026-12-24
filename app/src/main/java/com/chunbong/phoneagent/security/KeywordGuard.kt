package com.chunbong.phoneagent.security

import java.util.Locale

/**
 * 민감 키워드 가드 — `blocked_packages_kr.json` 의 `keyword_guard.keywords` 가 단일 정본이다.
 * 노드 text·contentDescription·hint 에서 키워드가 하나라도 보이면 민감 화면으로 보고 정지(fail-closed).
 * 검출된 키워드는 사용자 문구·로그에 쓰지 않는다(내부 판정에만).
 */
class KeywordGuard(keywords: List<String>) {
    private val normalized: List<String> = keywords
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .distinct()

    val size: Int get() = normalized.size

    /** 일치한 키워드(내부용) 또는 null. */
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

    companion object {
        fun from(config: BlockedConfigFile?): KeywordGuard =
            KeywordGuard(if (config?.keywordGuard?.enabled == true) config.sensitiveKeywords else emptyList())

        /** 기본 내장 최소 목록(설정 로드 전에도 절대 비지 않게) — 정본은 JSON 이다. */
        val BUILTIN_MINIMUM: List<String> = listOf(
            "인증번호", "인증 코드", "OTP", "비밀번호", "카드번호", "CVC", "계좌번호",
            "주민등록번호", "공동인증서", "금융인증서", "간편비밀번호", "송금", "이체", "결제",
        )
    }
}
