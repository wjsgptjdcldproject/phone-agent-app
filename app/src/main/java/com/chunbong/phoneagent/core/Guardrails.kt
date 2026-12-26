package com.chunbong.phoneagent.core

/**
 * 안전선 상수 — 마스터 플랜 v1.2 §4·§5·§6·§7·§13 의 수치 정본(코드 단일 출처).
 * 수치는 실기기 검증 전 제안값이 포함된다(`docs/PERF_BUDGET.md` · `docs/TESTING.md` 참고).
 */
object Guardrails {
    /** 선행 리드타임(ms). 폰이 강제하며 원격 요청으로 줄이거나 생략할 수 없다. 200~300 범위. */
    const val LEAD_TIME_MS = 250L
    const val LEAD_TIME_MIN_MS = 200L
    const val LEAD_TIME_MAX_MS = 300L

    /** 리드타임 중 재확인 시점(0.27초)과 후검증 반환 시점(0.65초). */
    const val RECONFIRM_AT_MS = 270L
    const val POST_VERIFY_AT_MS = 650L

    /** CONFIRM(폰 로컬 확인) 유효시간. */
    const val CONFIRM_TTL_MS = 60_000L

    /** 무동작 자동 OFF 15분(화면 꺼짐 시간 포함). */
    const val AUTO_OFF_IDLE_MS = 15 * 60_000L

    /** STOP 표시 유지(접힘 전) · 동작 종료 후 기본 위치(우하단) 복귀까지의 무동작 시간. */
    const val STOP_HOLD_MS = 2_000L
    const val STOP_RETURN_DEFAULT_MS = 1_500L
    const val STOP_SNAP_ANIM_MS = 120L

    /** STOP 터치 영역 최소 48dp · 겹침 판정 8dp 버퍼. */
    const val STOP_TOUCH_TARGET_DP = 48f
    const val STOP_BUFFER_DP = 8f

    /** STOP 겹침 판정에 더하는 반지름(px = dp × density): 터치 반지름(48/2) + 리플 반지름. */
    const val STOP_TOUCH_RADIUS_DP = STOP_TOUCH_TARGET_DP / 2f
    const val STOP_RIPPLE_RADIUS_DP = 44f

    /** 화면 액션 레이트리밋: 30회/분. */
    const val RATE_LIMIT_ACTIONS = 30
    const val RATE_LIMIT_WINDOW_MS = 60_000L

    /** 토큰 인증 실패 잠금: 5회/60초 → 5분(토큰 인증 실패만 집계). */
    const val AUTH_MAX_FAILURES = 5
    const val AUTH_FAILURE_WINDOW_MS = 60_000L
    const val AUTH_LOCKOUT_MS = 300_000L

    /** WebSocket 프레임 상한 4MiB · heartbeat 30초. */
    const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    const val HEARTBEAT_SECONDS = 30L

    /** 노드 트리 상한: 깊이 30 · 500노드(v0.1.9 E2E 핫픽스 — KakaoTalk 등 Compose UI 는 12단계에서 23노드 만에 잘려 텍스트 노드에 도달 못 함). */
    const val TREE_MAX_DEPTH = 30
    const val TREE_MAX_NODES = 500

    /** 스크린샷(요청 시 1회성) 최대 폭 px. */
    const val SCREENSHOT_MAX_WIDTH_PX = 720

    /** 감사 로그 보존 7일. */
    const val AUDIT_RETENTION_DAYS = 7

    /** QR 페어 코드 1회용 TTL 120초. */
    const val PAIR_CODE_TTL_SECONDS = 120L

    /** 아웃바운드 재연결 지수 백오프(초): 1→2→4→8→16→30 상한. */
    val BACKOFF_SECONDS = intArrayOf(1, 2, 4, 8, 16, 30)

    fun nextBackoffSeconds(attempt: Int): Int {
        val idx = attempt.coerceIn(0, BACKOFF_SECONDS.lastIndex)
        return BACKOFF_SECONDS[idx]
    }
}
