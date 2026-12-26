package com.chunbong.phoneagent.security

/**
 * v0.2.0 — **스마트 보안 가드 v2 (L0/L1/L2)** 의 순수 판정식(단위 테스트 대상).
 *
 * v0.1.13 까지: 가드는 「화면 글자에 민감 단어가 1개 → 화면 전체 동결」 모델이었다 —
 * 당근 「노트북」 검색 결과의 상품 설명 산문 한 줄에 「이체」 가 있으면 `screenshot` 4005(`redaction_unavailable`) ·
 * `key back` 까지 막혀 화면에 갇혔고(데드엔드), 비밀번호 필드가 화면에 하나라도 있으면 `back`/`home`/`open_app` 까지 거부됐다.
 *
 * v0.2.0 해석 — 판정 단위를 **화면 → 행동(무엇을 하려는가) + 타깃(무엇을 누르려는가) + 필드(무엇에 입력하려는가)** 로 바꾼다:
 *  · **L0 (항상 허용)** — `key(back/home/recents)` · `swipe` · 비금융 허용 앱 `open_app` · `tree` · `screenshot`.
 *    패키지 불변식(차단 42 · 하드 8 · allowlist default-deny)만 통과하면 화면 글자를 보지 않는다.
 *  · **L1 (읽기 마스킹 · 탐색 계속)** — 일반 앱 산문의 민감 단어(상품설명·채팅·뉴스·약관)와 데이터 모양(계좌·카드·주민·휴대폰·이메일·긴 숫자)은
 *    **차단 사유가 아니라 마스킹·라벨**이다. 텍스트는 `[redacted:<kind>]`, 스크린샷은 보이는 노드만 검게 · 못 덮으면 캡처를 버리지 않고 텍스트 모드.
 *  · **L2 (강제 확인 CONFIRM · 폰 생체/기기 인증)** — **실제 위험 동작만** 정밀 보호:
 *    ① 실제 액션 버튼 라벨(짧은 버튼 글자 `≤30자 · ≤4단어` — 「송금」「결제하기」「삭제」 …) 또는 위험 리소스 id
 *    ② 민감 입력 필드(`inputType` 비밀번호/OTP · 카드번호 · 계좌번호 · 비밀번호 힌트/id) — 비밀번호 필드는 종전처럼 거부(PASSWORD_FIELD)
 *    ③ 확인 대화상자 버튼(「삭제하시겠습니까? [취소][확인]」 → [확인] 등)
 *  · 미분류 키워드(`OTHER`)는 분류표에 없는 새 키워드 → 종전처럼 fail-closed(`KEYWORD_GUARD`).
 *
 * 보안선 불변식은 그대로: 차단 패키지 42(읽기 포함)·하드 차단 8·allowlist default-deny·비밀번호 필드 입력 거부·
 * CONFIRM 미승인 상태 전 원격 동작 거부·리드타임·시각화 실패 시 탭 0.
 */
enum class GuardTier(val key: String) { L0("L0"), L1("L1"), L2("L2") }

/**
 * 탭 대상 노드 · 포커스된 입력 필드의 **필드 신호**(순수 값 · 원문 텍스트 최소).
 * 컨트롤러가 `NodeSnapshot` 에서 만든다([signalOf]).
 */
data class FieldSignal(
    val isPassword: Boolean = false,
    val isEditable: Boolean = false,
    val isClickable: Boolean = false,
    val hint: String = "",
    val viewId: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val inputType: Int = 0,
    val maxTextLength: Int = -1,
    /** 노드의 표시 라벨(`text` 우선 · 없으면 contentDescription · hint). */
    val label: String = "",
)

object SmartGuardPolicy {
    /** 위험 라벨 판정 상한 — 「짧은 버튼 글자」만 위험 라벨이다(채팅 미리보기 같은 산문 자동 제외). */
    const val RISK_LABEL_MAX_CHARS = 30
    const val RISK_LABEL_MAX_WORDS = 4

    // android.text.InputType 상수(안드로이드 import 없이 JVM 테스트 가능 — 값은 플랫폼과 동일).
    const val TYPE_CLASS_NUMBER = 2
    const val TYPE_CLASS_PHONE = 3
    const val TYPE_CLASS_MASK = 0x0F

    /** 위험한 액션 버튼 라벨 정본(한국어). 공백 제거·소문자·끝 문장부호 제거 후 정확 일치. */
    val RISK_LABELS: Set<String> = setOf(
        "송금", "송금하기", "이체", "이체하기",
        "결제", "결제하기", "확인 및 결제", "결제하기", "간편결제",
        "구매", "바로 구매", "구매하기", "주문", "주문하기", "장바구니 담기", "장바구니에 담기", "장바구니에담기",
        "삭제", "삭제하기", "전체 삭제", "대화 삭제",
        "전송", "전송하기", "보내기", "메시지 보내기", "답장 보내기", "게시", "게시하기",
        "탈퇴", "탈퇴하기", "회원 탈퇴", "계정 삭제",
        "구독", "구독하기", "구독 취소", "결제 취소",
        "차단", "차단하기", "신고", "신고하기",
        "로그아웃", "로그인", "인증", "인증하기", "본인 인증", "본인인증",
        "등록", "등록하기", "카드 등록", "계좌 등록",
        "허용", "허용하기", "권한 부여", "권한 허용",
        "전화 걸기", "전화하기",
    )

    /** 위험한 리소스 id 조각(아이콘 버튼 — 라벨이 없을 때만). */
    private val RISKY_ID = Regex("(?i)(^|[._/])(send|delete|remove|pay|buy|purchase|order|checkout|submit|add_to_cart|unsubscribe|logout)($|[._/])")

    /** 민감 입력 필드 문구(힌트·viewId·설명·클래스). */
    private val SENSITIVE_FIELD_TERMS = listOf(
        "otp", "인증번호", "인증 코드", "인증코드", "일회용", "one time", "one-time",
        "cvc", "cvn", "카드번호", "카드 번호", "cardnumber", "card number", "security code",
        "계좌번호", "계좌 번호", "accountnumber", "account number",
        "비밀번호", "password", "passcode", "pin번호", "간편비밀번호", "주민등록번호",
    )

    /** 민감 문구가 있어도 이 무해 숫자 문맥이면 민감 필드가 아니다(우편번호·금액·나이·생년·전화·검색). */
    private val HARMLESS_NUMERIC_TERMS = listOf("우편번호", "금액", "나이", "생년", "전화번호", "검색", "수량")

    /** 확인 대화상자 문구 — 화면에 이 문구가 보이면 [확인]/[예] 탭은 확인을 요구한다. */
    val DIALOG_CONFIRM_PHRASES: List<String> = listOf(
        "삭제하시겠습니까", "삭제할까요", "전송할까요", "전송하시겠습니까", "결제하시겠습니까", "결제할까요",
        "송금하시겠습니까", "이체하시겠습니까", "주문하시겠습니까", "구독하시겠습니까", "탈퇴하시겠습니까", "차단하시겠습니까",
    )

    /** 대화상자 확인 버튼 라벨(짧은 것만). */
    val DIALOG_CONFIRM_BUTTONS: Set<String> = setOf("확인", "예", "네", "ok", "삭제", "전송", "결제", "송금", "이체", "주문", "구독", "탈퇴", "차단", "신고")

    private fun normalizeLabel(label: String?): String {
        if (label.isNullOrBlank()) return ""
        val cleaned = label.trim().replace(Regex("\\s+"), " ")
        return cleaned.trimEnd('…', '.', '!', '?', ' ', '·', '>').trim()
    }

    /**
     * 실제 위험 액션 버튼 라벨인가.
     *  · 길이 `≤30자` · 단어 `≤4개` — 긴 산문(미리보기·상품설명)은 자동 제외.
     *  · 정본 [RISK_LABELS] 와 정확 일치(공백 접기 · 소문자 · 끝 문장부호 제거).
     *  · [RISKY_ID] 는 리소스 id 가 있을 때만 별도 판정([isRiskId]).
     */
    fun isRiskLabel(label: String?): Boolean {
        val n = normalizeLabel(label)
        if (n.isEmpty() || n.length > RISK_LABEL_MAX_CHARS) return false
        if (n.split(' ').count { it.isNotBlank() } > RISK_LABEL_MAX_WORDS) return false
        return n.lowercase() in RISK_LABELS
    }

    /** 아이콘 버튼의 리소스 id 가 위험한가 — `send|delete|pay|buy|submit|add_to_cart…` 조각. */
    fun isRiskId(viewId: String?): Boolean {
        if (viewId.isNullOrBlank()) return false
        // 패키지 접두사(com.foo)는 떼고 리소스 이름만 본다.
        val id = viewId.substringAfterLast('/')
        return RISKY_ID.containsMatchIn(id)
    }

    private fun isNumericInputType(inputType: Int): Boolean {
        val cls = inputType and TYPE_CLASS_MASK
        return cls == TYPE_CLASS_NUMBER || cls == TYPE_CLASS_PHONE
    }

    /**
     * 민감 입력 필드인가(LLDroid ConnectorRedaction 이식) —
     *  · isPassword → true
     *  · 힌트 · viewId · 설명 · 클래스에 OTP/인증번호/카드번호/계좌번호/비밀번호/CVC/주민등록번호 문구
     *  · 숫자 입력 + 그 문구 + maxTextLength 4..8 (예: 「인증번호 6자리」 숫자칸)
     *  · 단 우편번호·금액·나이·생년·전화·검색 같은 무해 숫자 문맥은 제외.
     */
    fun isSensitiveField(field: FieldSignal?): Boolean {
        if (field == null) return false
        if (field.isPassword) return true
        val hay = listOf(field.hint, field.viewId, field.contentDescription, field.className).joinToString(" ").lowercase()
        if (hay.isBlank()) return false
        val hasTerm = SENSITIVE_FIELD_TERMS.any { hay.contains(it) }
        if (!hasTerm) return false
        val numeric = isNumericInputType(field.inputType) || (field.maxTextLength in 4..8)
        val harmless = HARMLESS_NUMERIC_TERMS.any { hay.contains(it) }
        // 비밀번호·OTP·카드·계좌 문구는 숫자 칸이 아니어도 민감하다 — 단 무해 숫자 문맥 + 숫자 칸이면 제외.
        if (numeric && harmless) return false
        return true
    }

    /** 화면 어딘가에 확인 대화상자 문구가 있는가. */
    fun dialogConfirm(screenText: String?): Boolean {
        if (screenText.isNullOrBlank()) return false
        return DIALOG_CONFIRM_PHRASES.any { screenText.contains(it) }
    }

    /** 이 탭이 확인 대화상자의 확인 버튼인가 — 화면에 확인 문구 + 대상 라벨이 확인 버튼. */
    fun isDialogConfirmTap(screenText: String?, targetLabel: String?): Boolean {
        if (!dialogConfirm(screenText)) return false
        val n = normalizeLabel(targetLabel).lowercase()
        return n in DIALOG_CONFIRM_BUTTONS
    }

    /** L1 마스킹 라벨(진단용 — 원문 키워드 문자열은 담지 않는다). */
    fun labelFor(scan: KeywordScan): List<Pair<Int, String>> =
        scan.hits.groupBy { it.nodeIndex }.map { (idx, hits) -> idx to hits.first().category.key }.sortedBy { it.first }
}

/** [FieldSignal] → 탭 대상 확인 규칙(L2). true 면 CONFIRM. */
fun FieldSignal?.riskRule(targetLabel: String?): String? = when {
    this?.isPassword == true -> "L2.password_field"
    SmartGuardPolicy.isRiskLabel(targetLabel) -> "L2.action_button"
    SmartGuardPolicy.isRiskId(this?.viewId) -> "L2.risk_id"
    SmartGuardPolicy.isSensitiveField(this) -> "L2.sensitive_field"
    else -> null
}

/** 확인이 필요한 동작의 사유(진단용 키 — `guard_rule`). */
object GuardRules {
    const val L2_ACTION_BUTTON = "L2.action_button"
    const val L2_RISK_ID = "L2.risk_id"
    const val L2_SENSITIVE_FIELD = "L2.sensitive_field"
    const val L2_DIALOG_CONFIRM = "L2.dialog_confirm"
    const val L2_UNVERIFIED_TARGET = "L2.unverified_target"
}

