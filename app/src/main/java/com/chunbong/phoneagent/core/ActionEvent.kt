package com.chunbong.phoneagent.core

/**
 * 엔진(`ActionExecutor`)에서 아일랜드(`IslandOverlayController`)로 흐르는 표시 전용 이벤트.
 * 아일랜드 문구는 이 이벤트의 `kind`·`appLabel`·`elapsedMs`·`reason` 과 고정 템플릿만으로 만든다.
 * 화면 내용·노드 텍스트·입력값·OTP·URL·계정명은 절대 담지 않는다(v1.2 §13-9).
 */
enum class ActionKind(val key: String) {
    CURSOR_MOVE("cursor_move"),
    TAP("tap"),
    LONG_PRESS("long_press"),
    SWIPE("swipe"),
    TYPE_TEXT("type_text"),
    KEY_BACK("key_back"),
    KEY_HOME("key_home"),
    KEY_RECENTS("key_recents"),
    /** v0.2.4 PR-3 — 검색 전용 IME 제출(`key enter` · ACTION_IME_ENTER). */
    KEY_ENTER("key_enter"),
    OPEN_APP("open_app"),
    SCREENSHOT("screenshot"),
}

enum class ActionPhase {
    /** 요청 검증 완료 · 리드타임 시작(알약 첫 프레임과 동시). */
    STARTED,

    /** 실제 제스처·입력 실행 중. */
    ACTING,

    /** 후검증 중. */
    VERIFYING,

    /** 후검증 통과 → `완료! · 2.1초` + 결과 버블 ✓. */
    FINISHED_OK,

    /** 후검증 불일치 → `완료 확인 못 함 · 다시 시도 안 함`. */
    FINISHED_UNVERIFIED,

    /** 허용 목록 밖·하드 차단·레이트리밋 등으로 거부. */
    NOT_ALLOWED,

    /** 보안 화면(FLAG_SECURE·키워드·차단 앱) 정지. */
    BLOCKED_SECURITY,

    /** 폰 로컬 확인(CONFIRM) 대기. */
    CONFIRM_REQUIRED,

    /** STOP — 단일 경로. */
    STOPPED,
}

/** 사용자에게는 고정 사유 문구로만 매핑해 보여 준다(세부 패키지명·키워드 표시 금지). */
enum class StopReason(val key: String) {
    NOT_ALLOWLISTED("not_allowlisted"),
    HARD_BLOCKED("hard_blocked"),
    BLOCKED_APP("blocked_app"),
    KEYWORD_GUARD("keyword_guard"),
    PASSWORD_FIELD("password_field"),
    CAPTURE_SECURE("capture_secure"),
    SCREEN_OFF("screen_off"),
    LOCKED("locked"),
    CONFIRM_ACTIVE("confirm_active"),
    RATE_LIMITED("rate_limited"),
    UNKNOWN_PACKAGE("unknown_package"),
    EMPTY_WINDOWS("empty_windows"),
    TARGET_NOT_ALLOWED("target_not_allowed"),
    CONFIG_LOAD_ERROR("config_load_error"),
    FAILED_UNVERIFIED("failed_unverified"),
    STOPPED_BY_USER("stopped_by_user"),
    CONFIRM_NEEDED("confirm_needed"),
    /** v0.1.8 A06 — 재검사 때 준비한 대상(창·노드·경계·회전)과 달라 취소. */
    TARGET_CHANGED("target_changed"),
    /** v0.2.1 (F3) — DispatchGate: 게이트 시점에 선행 시각화(유리판)가 내려가 있음. */
    PREVIEW_LOST("preview_lost"),
    /** v0.2.1 (F3) — DispatchGate: 게이트 시점에 접근성 서비스 인스턴스가 교체됨. */
    SERVICE_CHANGED("service_changed"),
    /** v0.2.2 (N-1) — AOSP 333ms 스크린샷 스로틀이 재시도 후에도 남음(보안 화면 아님 · 재시도 가능). */
    CAPTURE_THROTTLED("capture_throttled"),
    UNKNOWN("unknown"),
}

data class ActionEvent(
    val phase: ActionPhase,
    val kind: ActionKind? = null,
    val appLabel: String = "",
    val appPackage: String = "",
    val elapsedMs: Long = 0L,
    val reason: StopReason? = null,
    val commandId: String = "",
    /**
     * v0.2.2 (N-4) — 사후 검증 결과 문구(예: `gesture_completed+postverify:no_change`).
     * 아일랜드가 no-op(변화 없음)를 실패 경고와 구분해 조용히 확인하는 데만 쓴다(화면 텍스트 없음 · 고정 증거 문자열).
     */
    val evidence: String = "",
)
