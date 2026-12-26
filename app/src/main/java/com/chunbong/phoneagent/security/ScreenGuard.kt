package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.StopReason

/**
 * 보호 화면 fail-closed 판정(순수 로직).
 * `FLAG_SECURE`·보안 창(캡처 실패)은 감지 근거일 뿐 모든 보호 창을 사전에 식별한다는 보장은 없다 → 캡처 실패는 무조건 정지.
 * API 30~33 보안 창 오류 코드 동작은 실기기 `[미확인]`.
 */
object ScreenGuard {
    /** `WindowManager.LayoutParams.FLAG_SECURE` 값(0x00002000). Android import 없이 테스트하려고 상수로 둔다. */
    const val FLAG_SECURE = 0x00002000

    fun hasSecureFlag(windowFlags: Int): Boolean = (windowFlags and FLAG_SECURE) != 0

    /**
     * 실행 전·리드타임 재확인·탭 직전 공통 판정. null = 통과, 아니면 정지 사유.
     */
    fun evaluate(
        screenInteractive: Boolean,
        keyguard: Boolean,
        secureWindowFlags: Boolean,
        keywordMatched: Boolean,
        passwordField: Boolean,
        captureFailed: Boolean,
        confirmActive: Boolean = false,
    ): StopReason? = when {
        !screenInteractive -> StopReason.SCREEN_OFF
        keyguard -> StopReason.LOCKED
        confirmActive -> StopReason.CONFIRM_ACTIVE
        passwordField -> StopReason.PASSWORD_FIELD
        keywordMatched -> StopReason.KEYWORD_GUARD
        secureWindowFlags -> StopReason.CAPTURE_SECURE
        captureFailed -> StopReason.CAPTURE_SECURE
        else -> null
    }

    /**
     * 민감 동작(CONFIRM 필요) 여부 — 폰이 판정하고 불명확하면 확인을 요구한다.
     * 파괴·전송·삭제·권한 변경·결제 키워드가 보이면 민감. 판단 불가한 입력도 확인.
     */
    fun requiresConfirm(kind: ActionKind, nodeText: String?, isUnknown: Boolean = false): Boolean {
        if (isUnknown) return true
        if (kind == ActionKind.TYPE_TEXT) return false
        val text = nodeText ?: return false
        val sensitive = listOf("삭제", "전송", "결제", "송금", "이체", "주문", "구독", "결제하기", "보내기", "허용", "권한")
        return sensitive.any { text.contains(it) }
    }

    /**
     * v0.1.10 V19-F1 — 탭·롱프레스의 CONFIRM 판정(순수 로직 · 컨트롤러가 그대로 호출).
     *
     * v0.1.9 회귀: `(tapTargetText ?: nodeTextForKeywordCheck)` 로 탭 대상 라벨이 **있으면** 화면 텍스트를
     * 아예 보지 않았다 → 「삭제하시겠습니까? [취소][확인]」의 [확인]·[예] 를 누르면 CONFIRM 없이 실행됐다
     * (KeywordGuard 는 결제·송금 등만 보고 삭제·전송·보내기·주문·구독·허용·권한은 없다).
     * v0.1.10: **탭 대상 라벨과 화면 텍스트 둘 다** 검사한다(OR — 거짓 양성 증가는 안전 쪽으로 감수).
     */
    fun requiresConfirmForTap(kind: ActionKind, tapTargetText: String?, screenText: String?): Boolean =
        requiresConfirm(kind, tapTargetText?.take(200)) || requiresConfirm(kind, screenText?.take(200))
}
