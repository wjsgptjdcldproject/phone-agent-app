package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.security.KeywordGuard

/**
 * v0.1.13 — 브리지 명령 하나하나를 아일랜드에 **쉬운 한국어 한 줄**로 표시하는 라벨 정책(순수 로직 · 단위 테스트 대상).
 *
 * 사용자 지시: `"하나하나 다 아일랜드에 뜨게 해 줘."`
 *  · `open_app` → `앱 열기 · 당근` (앱 이름 우선 · 못 읽으면 패키지 이름 조각으로 축약)
 *  · `tree` → `화면 구조 읽는 중` · `screenshot` → `화면 캡처 중`
 *  · `tap_node` → `누르기 · {label}` (16자 절단 · 민감 키워드·개인정보 패턴이면 `[가림]`)
 *  · `tap` → `화면 터치 중` · `swipe` → `스크롤 중` · `key back` → `뒤로 가기` · `type_text` → `검색창에 입력 중`
 *
 * 안전 규칙(문구 화이트리스트):
 *  · `type_text` 입력 내용·화면 노드 원문은 절대 넣지 않는다 — 대상 라벨은 [tapNodeLabel] 을 거쳐 정제·마스킹한다.
 *  · 민감 키워드(KeywordGuard 정본 목록) 또는 개인정보 패턴(6자리 이상 연속 숫자 · 하이픈 숫자 · 이메일 · URL)이
 *    하나라도 보이면 원문 대신 `[가림]` 만 표시한다.
 */
object CommandLabelPolicy {
    const val MAX_TARGET_LABEL = 16
    const val MAX_APP_LABEL = 16
    const val MAX_PACKAGE_TAIL = 14
    const val MAX_RAW_SCAN = 64
    const val MASKED_TARGET = "[가림]"

    /** 개인정보로 볼 수 있는 패턴 — 하나라도 맞으면 라벨을 가린다. */
    private val PII_PATTERNS: List<Regex> = listOf(
        Regex("\\d{6,}"),                             // 6자리 이상 연속 숫자(카드·계좌·인증번호·전화번호 등)
        Regex("\\d{2,4}-\\d{2,4}-\\d{4}"),            // 하이픈 숫자(생년월일·사업자번호 등)
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+"),    // 이메일
        Regex("(?i)https?://|www\\."),                 // URL
    )

    /** 키워드 가드와 무관한 고정 문구 — 노드·입력 내용 없음. 이름 없는 메서드는 null. */
    fun fixedLabel(method: String): String? = when (method) {
        "tree" -> "화면 구조 읽는 중"
        "screenshot" -> "화면 캡처 중"
        "tap" -> "화면 터치 중"
        "swipe" -> "스크롤 중"
        "type_text" -> "검색창에 입력 중"
        "long_press" -> "길게 누르기"
        "session_start" -> "작업 시작"
        "session_end" -> "작업 끝"
        "stream_start" -> "화면 변화 감시 시작"
        "stream_stop" -> "화면 변화 감시 중지"
        "stream_state" -> "화면 변화 감시 상태"
        // v0.2.5 — 고속·정밀 명령 한 줄
        "batch" -> "연속 동작 실행 중"
        "wait_for_text" -> "화면 글자 기다리는 중"
        "wait_idle" -> "화면 안정 기다리는 중"
        else -> null
    }

    /** `key` 메서드의 key 파라미터(back/home/recents) → 한 줄 문구. */
    fun keyLabel(key: String?): String = when (key?.trim()?.lowercase()) {
        "back" -> "뒤로 가기"
        "home" -> "홈으로 가기"
        "recents" -> "최근 앱 보기"
        "enter" -> "검색 실행"
        else -> "키 입력"
    }

    /** `open_app` → `앱 열기 · 당근`.
     * 앱 이름을 읽었으면 정제·16자 절단, 못 읽었으면 패키지 이름의 의미 있는 마지막 조각으로 축약한다.
     */
    fun openAppLabel(appName: String?, packageName: String?): String {
        val name = cleanText(appName, MAX_APP_LABEL)
        if (name.isNotEmpty()) return "앱 열기 · $name"
        val pkg = packageFallback(packageName)
        return if (pkg.isEmpty()) "앱 열기" else "앱 열기 · $pkg"
    }

    /** v0.1.13 — `open_app` 인데 대상 패키지가 이미 전경에 있다(멱등) — `이미 열림 · 당근`. */
    fun alreadyOpenLabel(appName: String?, packageName: String?): String {
        val name = cleanText(appName, MAX_APP_LABEL).ifEmpty { packageFallback(packageName) }
        return if (name.isEmpty()) "이미 열림" else "이미 열림 · $name"
    }

    /** 패키지명 축약: `com.towneers.www` → `towneers` · `com.kakao.talk` → `talk`. */
    fun packageFallback(packageName: String?): String {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return ""
        val parts = pkg.split('.').filter { it.isNotBlank() }
        val tail = parts.lastOrNull { it.lowercase() != "www" } ?: parts.lastOrNull() ?: pkg
        return cleanText(tail, MAX_PACKAGE_TAIL)
    }

    /**
     * 대상 라벨 정제·마스킹: 민감하면 `[가림]`, 아니면 16자 절단. 빈 라벨이면 null(호출자가 `누르기` 등 기본 문구 사용).
     * @param keywords KeywordGuard 정본 민감 키워드 목록(설정에서 온다)
     */
    fun targetLabel(raw: String?, keywords: List<String> = emptyList()): String? {
        val cleaned = cleanText(raw, MAX_RAW_SCAN)
        if (cleaned.isEmpty()) return null
        if (isSensitive(cleaned, keywords)) return MASKED_TARGET
        return truncateWithEllipsis(cleaned, MAX_TARGET_LABEL)
    }

    /** `tap_node` → `누르기 · {label}` (라벨 없으면 `누르기`). */
    fun tapNodeLabel(raw: String?, keywords: List<String> = emptyList()): String {
        val t = targetLabel(raw, keywords) ?: return "누르기"
        return "누르기 · $t"
    }

    /** `long_press` → `길게 누르기 · {label}` (라벨 없으면 `길게 누르기`). */
    fun longPressLabel(raw: String?, keywords: List<String> = emptyList()): String {
        val t = targetLabel(raw, keywords) ?: return "길게 누르기"
        return "길게 누르기 · $t"
    }

    /** 세션 시작 문구: `작업 시작 · 당근 UI 탐색`. */
    fun sessionStartLabel(label: String?): String = ActivitySessionPolicy.startText(label)

    /**
     * 메서드 하나의 기본 라벨(컨트롤러가 인자별 라벨을 따로 넘기지 않았을 때의 통합 입구).
     */
    fun commandLabel(
        method: String,
        packageName: String? = null,
        appName: String? = null,
        key: String? = null,
        targetText: String? = null,
        keywords: List<String> = emptyList(),
        sessionLabel: String? = null,
    ): String = when (method) {
        "open_app" -> openAppLabel(appName, packageName)
        "key" -> keyLabel(key)
        "tap_node" -> tapNodeLabel(targetText, keywords)
        "long_press" -> longPressLabel(targetText, keywords)
        "session_start" -> sessionStartLabel(sessionLabel)
        else -> fixedLabel(method) ?: "동작 중"
    }

    /**
     * 민감 라벨 판정 — 정본 키워드 목록 + 내장 최소 목록 + 개인정보 패턴(6자리 이상 숫자·하이픈 숫자·이메일·URL).
     */
    fun isSensitive(text: String, keywords: List<String> = emptyList()): Boolean {
        val lower = text.lowercase()
        for (k in keywords) {
            val kw = k.trim().lowercase()
            if (kw.isNotEmpty() && lower.contains(kw)) return true
        }
        for (k in KeywordGuard.BUILTIN_MINIMUM) {
            if (lower.contains(k.lowercase())) return true
        }
        return PII_PATTERNS.any { it.containsMatchIn(text) }
    }

    /** 제어문자·중괄호 제거 · 공백 접기 · [max] 자 절단(끝은 잘라내기만, 말줄임 없음). */
    fun cleanText(raw: String?, max: Int): String {
        if (raw.isNullOrBlank() || max <= 0) return ""
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                when {
                    ch == '{' || ch == '}' -> Unit
                    ch.isISOControl() -> append(' ')
                    else -> append(ch)
                }
            }
        }
        val collapsed = cleaned.trim().replace(Regex("\\s+"), " ")
        return if (collapsed.length <= max) collapsed else collapsed.take(max).trim()
    }

    /** 16자 절단 — 자르면 마지막 글자를 `…` 로 바꿔 최대 길이를 넘지 않게 한다. */
    fun truncateWithEllipsis(text: String, max: Int): String {
        if (max <= 0) return ""
        if (text.length <= max) return text
        return text.take((max - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    /** RPC 오류 메시지(영문 키) → 쉬운 한국어 사유(오류 한 줄에 들어가는 부분). 원문 데이터·패키지명 없음. */
    fun errorReasonFor(message: String?): String = when (message?.trim()?.lowercase()) {
        "keyword_guard" -> "민감 화면"
        "password_field" -> "비밀번호 화면"
        "blocked_app" -> "차단된 앱"
        "hard_blocked" -> "조작 불가 앱"
        "not_allowlisted", "target_not_allowed" -> "허용 안 된 앱"
        "capture_secure" -> "보안 화면"
        "screen_off" -> "화면 꺼짐"
        "locked" -> "잠김"
        "confirm_active", "confirm_needed" -> "확인 대기"
        "rate_limited", "busy" -> "잠시 후"
        "stopped", "stopped_by_user" -> "STOP"
        "agent_off" -> "에이전트 꺼짐"
        "service_not_connected" -> "서비스 끊김"
        "node_not_found" -> "대상 없음"
        "bad_coordinates", "missing_text", "missing_key", "missing_package", "bad_key", "invalid_params" -> "잘못된 요청"
        "unknown_package", "empty_windows" -> "화면을 모름"
        "config_load_error" -> "안전 설정 오류"
        "target_changed" -> "화면이 바뀜"
        "replay_rejected" -> "요청 거부"
        "internal_error" -> "내부 오류"
        "method_not_found" -> "모르는 명령"
        "failed_unverified", "action_failed", "failed" -> "동작 실패"
        "screenshot_disabled" -> "캡처 꺼짐"
        else -> "다시 시도"
    }

    /** RPC 오류 메시지 → 아일랜드 오류 한 줄(`오류 · 민감 화면`). */
    fun errorTextFor(message: String?): String = ActivitySessionPolicy.errorText(errorReasonFor(message))
}
