package com.chunbong.phoneagent.core

import android.os.SystemClock

/**
 * v0.1.13 — **작업 세션(Activity Session)** 수명 정책(순수 로직 · 단위 테스트 대상).
 *
 * 사용자 지시(2026-12-26): `"아일랜드가 접속한 그 순간부터 계속 떠 있게 해 줘. 작업이 시작된 순간부터 떠 있고,
 * 하나하나 다 아일랜드에 뜨게 해 줘. 그 아일랜드가 내려가면 지금은 작업 안 하고 있구나를 알 수 있게."`
 *
 * v0.1.12 까지: `ACTIVE_WINDOW_MS = 20초` 단발 윈도 — 명령 사이가 비거나 긴 작업 도중 아일랜드가 꺼졌다 켜졌다 했다.
 * v0.1.13 해석:
 *  · **세션 시작** = 브리지 `session_start`(라벨 예: `당근 UI 탐색`) **또는** 세션 밖 첫 실제 명령(open_app·tree·screenshot·
 *    tap·tap_node·swipe·key·type_text …) → 아일랜드가 바로 올라와 **계속 떠 있다**(대기 중에도 `춘봉 작업 중 · 12초`).
 *  · **세션 유지** = 마지막 명령 뒤 [SESSION_IDLE_TIMEOUT_MS](기본 60초) 동안. 명령·승인이 들어올 때마다 그 시각으로 연장한다.
 *  · **세션 종료** = `session_end` · 유휴 만료 · `STOP` · WSS 연결 단절 · 화면 꺼짐 · 잠금 · OFF → 아일랜드 내려감
 *    (좀비 아일랜드 0).
 *  · 저전력 원칙 유지: `FLAG_KEEP_SCREEN_ON` 은 **활성 세션 중에만** 켜고 세션 종료·단절 시 즉시 해제한다([KeepScreenOnPolicy]).
 *  · `status`·`hello`·`stop`·`session_status`·`session_end` 는 세션을 시작·연장하지 않는다.
 *  · 문구는 고정 템플릿 + 정제된 세션 라벨(24자·제어문자 제거) + 경과 초뿐 — 화면 내용·노드 텍스트·입력값은 절대 넣지 않는다.
 */
object ActivitySessionPolicy {
    /** 마지막 세션 명령 뒤 아일랜드를 유지하는 유휴 시간(ms). 요구 "기본 60초" — 10~300초 범위로 조정 가능. */
    const val SESSION_IDLE_TIMEOUT_MS = 60_000L
    const val MIN_IDLE_TIMEOUT_MS = 10_000L
    const val MAX_IDLE_TIMEOUT_MS = 300_000L

    /** 세션 라벨 최대 길이(정제 후). 대기 문구에는 더 짧게(10자) 자른다. */
    const val MAX_LABEL_LENGTH = 24
    const val MAX_WAITING_LABEL = 10
    const val MAX_ERROR_REASON = 20

    /** 오류·연결 끊김 한 줄 표시 유지(ms) — 그 뒤 세션 대기(또는 하강)로 돌아간다. */
    const val ERROR_HOLD_MS = 3_000L
    const val DISCONNECT_HOLD_MS = 3_000L

    /** 대기 문구의 경과 시간 갱신 주기(ms) — 1초마다 `12초 → 13초`. */
    const val TICK_INTERVAL_MS = 1_000L

    const val WAITING_PREFIX = "춘봉 작업 중"
    const val WAITING_DEFAULT = "춘봉 작업 중 · 다음 동작 대기"
    const val SEP = " · "
    const val SECOND_UNIT = "초"
    const val START_PREFIX = "작업 시작"
    const val ERROR_PREFIX = "오류"
    const val DISCONNECT_TEXT = "연결 끊김"

    /** 세션을 시작·연장하지 않는 메서드(하트비트성 조회 · 인증 · STOP · 세션 종료 · 스트림 상태/해제).
     *  v0.2.0 — `stream_state` · `stream_stop` 추가(구독 시작 `stream_start` 는 작업 명령으로 본다). */
    val NON_SESSION_METHODS: Set<String> = setOf("hello", "status", "stop", "session_status", "session_end", "stream_state", "stream_stop")

    /** 이 메서드가 작업 세션을 시작(또는 연장)하는가. */
    fun isSessionCommand(method: String): Boolean = method !in NON_SESSION_METHODS

    /** 세션 유휴 시간 정제 — null·0 이하 = 기본 60초 · 범위 밖은 경계로 자른다. */
    fun clampIdleTimeout(ms: Long?): Long = when {
        ms == null || ms <= 0L -> SESSION_IDLE_TIMEOUT_MS
        ms < MIN_IDLE_TIMEOUT_MS -> MIN_IDLE_TIMEOUT_MS
        ms > MAX_IDLE_TIMEOUT_MS -> MAX_IDLE_TIMEOUT_MS
        else -> ms
    }

    /** 세션 라벨 정제 — 제어문자·중괄호 제거 · 공백 접기 · 24자 절단. */
    fun sanitizeLabel(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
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
        return if (collapsed.length <= MAX_LABEL_LENGTH) collapsed else collapsed.take(MAX_LABEL_LENGTH).trim()
    }

    fun truncate(s: String, max: Int): String {
        if (max <= 0) return ""
        if (s.length <= max) return s
        return s.take((max - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    fun secondsOf(elapsedMs: Long): Long = elapsedMs.coerceAtLeast(0L) / 1000L

    /**
     * 세션 대기 문구(알약 한 줄).
     * · 라벨 없음 → `춘봉 작업 중 · 12초`
     * · 라벨 있음 → `당근 UI 탐색 · 12초` (라벨은 10자로 자른다)
     */
    fun waitingText(label: String, elapsedSeconds: Long): String {
        val secs = "${elapsedSeconds.coerceAtLeast(0L)}$SECOND_UNIT"
        val clean = sanitizeLabel(label)
        return if (clean.isEmpty()) "$WAITING_PREFIX$SEP$secs" else "${truncate(clean, MAX_WAITING_LABEL)}$SEP$secs"
    }

    /** 세션 시작 문구: `작업 시작 · 당근 UI 탐색` / 라벨 없으면 `작업 시작`. */
    fun startText(label: String?): String {
        val clean = sanitizeLabel(label)
        return if (clean.isEmpty()) START_PREFIX else "$START_PREFIX$SEP${truncate(clean, MAX_WAITING_LABEL + 4)}"
    }

    /** 오류 한 줄: `오류 · 민감 화면` (사유 정제·20자 절단 · 비면 `다시 시도`). */
    fun errorText(reason: String?): String {
        val clean = truncate(sanitizeLabel(reason).ifEmpty { "다시 시도" }, MAX_ERROR_REASON)
        return "$ERROR_PREFIX$SEP$clean"
    }

    /** WSS 끊김 사유(코드/영문 키) → 쉬운 한국어 한 줄. 뭉뚱그리지 않고 사유별로 구분한다. */
    fun disconnectReasonText(reason: String?): String = when (reason?.trim()?.lowercase()) {
        "pong_timeout" -> "응답 시간 초과"
        "timeout", "connect_timeout", "sockettimeoutexception" -> "연결 시간 초과"
        "replaced" -> "다른 연결로 교체"
        "auth_failed", "bad_token", "unauthenticated" -> "인증 실패"
        "no_hello", "bad_hello", "hello_required", "no_token", "auth_timeout" -> "서버 응답 오류"
        "client_closed", "closed", "normal", "gone" -> "연결 종료"
        "network_error", "network_lost", "unreachable", "unknownhostexception", "connectexception", "socketexception", "no route to host" -> "네트워크 없음"
        "sslhandshakeexception", "sslpeerunverifiedexception", "certificateexception" -> "보안 연결 실패"
        "eofexception" -> "연결 유실"
        "send_failed" -> "전송 실패"
        "server_stop" -> "브리지 종료"
        "local_disconnect", "off", "stop" -> "연결 해제"
        "connection_lost", "failed", "ioexception" -> "연결 유실"
        else -> "연결 유실"
    }

    /** 아일랜드 연결 끊김 한 줄: `연결 끊김 · 응답 시간 초과`. */
    fun disconnectedText(reason: String?): String = "$DISCONNECT_TEXT$SEP${disconnectReasonText(reason)}"
}

/** 세션이 끝난 사유(진단·status 응답용). */
enum class SessionEndReason(val key: String) {
    SESSION_END("session_end"),
    IDLE_TIMEOUT("idle_timeout"),
    STOP("stop"),
    DISCONNECT("disconnect"),
    SCREEN_OFF("screen_off"),
    LOCKED("locked"),
    OFF("off"),
    SERVICE_LOST("service_lost"),
    ERROR("error"),
    /** v0.2.4 PR-2 — `expected_package` 이탈 즉시 ABORT(복귀 유예 0 · epoch 무효화). `termination_reason` 에 그대로 싣는다. */
    FOREGROUND_ESCAPED("foreground_escaped"),
    /** v0.2.4 PR-3 (X25 전반) — BOOTSTRAP `open_app` 뒤 제한 재관찰(3회) 안에 대상 앱이 전경이 아니면 `foreground_unknown` ABORT. */
    FOREGROUND_UNKNOWN("foreground_unknown"),
}

/**
 * 작업 세션 상태 홀더(순수 로직 · 시각은 호출자가 uptimeMillis 로 넘긴다).
 * 아일랜드·화면 유지·status 응답이 모두 이 하나의 상태를 본다.
 */
class ActivitySession(private val clock: () -> Long = { SystemClock.uptimeMillis() }) {
    var active: Boolean = false
        private set
    var label: String = ""
        private set
    var startedAtMs: Long = 0L
        private set
    var lastActivityAtMs: Long = 0L
        private set
    var idleUntilMs: Long = 0L
        private set
    var idleTimeoutMs: Long = ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS
        private set
    var commandCount: Int = 0
        private set
    /** v0.2.0 — 세션 토글 고속 모드(`session_start.fast_mode`) — null 이면 설정 값에 맡긴다. 세션 종료 시 사라진다. */
    var fastMode: Boolean? = null
        private set
    /**
     * v0.2.4 PR-1 — 세션 epoch. 세션이 새로 시작될 때마다(명시 `session_start` 또는 첫 실제 명령의 자동 시작) 1씩 증가한다.
     * 취소·이탈·세션 교체 뒤 이전 epoch 명령은 실행하지 않는다(CONTRACTS §3.1).
     */
    var epoch: Long = 0L
        private set
    /** v0.2.4 PR-1 — `session_start.expected_package`(허용 전경 패키지). 구형(v0.2.3) 요청은 빈 목록(전경 제한 없음). */
    var expectedPackage: List<String> = emptyList()
        private set
    /** v0.2.4 PR-1 — `session_start.on_foreground_escape` — `"abort"` 만 허용 · 구형 요청은 null. */
    var onForegroundEscape: String? = null
        private set

    /**
     * 명시적 세션 시작(`session_start`) — 라벨·유휴 시간을 바꾸고 유휴 마감을 지금부터 연다.
     * 이미 진행 중이면 시작 시각·라벨을 유지한 채 유휴 마감만 연장한다(label != null 이면 교체).
     * @param fastMode v0.2.0 — 세션 고속 모드 토글(null = 변경 없음 · 세션이 새로 시작되면 null 로 시작)
     * @return 이번 호출로 세션이 새로 시작됐는가
     */
    fun start(
        now: Long = clock(),
        label: String? = null,
        idleTimeoutMs: Long? = null,
        fastMode: Boolean? = null,
        expectedPackage: List<String>? = null,
        onForegroundEscape: String? = null,
    ): Boolean {
        val wasActive = active
        if (!wasActive) {
            active = true
            startedAtMs = now
            commandCount = 0
            this.label = ""
            this.idleTimeoutMs = ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS
            this.fastMode = null
            this.expectedPackage = emptyList()
            this.onForegroundEscape = null
        }
        // v0.2.4 PR-1 — 세션 시작(명시 session_start 또는 자동 시작)마다 epoch 증가.
        epoch += 1
        if (expectedPackage != null) {
            this.expectedPackage = expectedPackage
            this.onForegroundEscape = onForegroundEscape
        }
        if (label != null) this.label = ActivitySessionPolicy.sanitizeLabel(label)
        if (idleTimeoutMs != null) this.idleTimeoutMs = ActivitySessionPolicy.clampIdleTimeout(idleTimeoutMs)
        if (fastMode != null) this.fastMode = fastMode
        lastActivityAtMs = now
        idleUntilMs = now + this.idleTimeoutMs
        commandCount += 1
        return !wasActive
    }

    /**
     * 명령 수신 — 세션이 없으면 빈 라벨로 **자동 시작**하고, 있으면 유휴 마감을 연장한다.
     * @return 이번 호출로 세션이 새로 시작됐는가
     */
    fun touch(now: Long = clock()): Boolean {
        if (!active) return start(now, label = null, idleTimeoutMs = null)
        lastActivityAtMs = now
        idleUntilMs = now + idleTimeoutMs
        commandCount += 1
        return false
    }

    /** 세션 종료 — 이번 호출로 실제로 끝났는지 반환. */
    fun end(): Boolean {
        val was = active
        active = false
        idleUntilMs = 0L
        fastMode = null
        return was
    }

    fun isExpired(now: Long = clock()): Boolean = active && now >= idleUntilMs

    fun remainingMs(now: Long = clock()): Long = if (!active) 0L else (idleUntilMs - now).coerceAtLeast(0L)

    fun elapsedMs(now: Long = clock()): Long = if (!active) 0L else (now - lastActivityAtMs).coerceAtLeast(0L)

    fun elapsedSeconds(now: Long = clock()): Long = elapsedMs(now) / 1000L

    /** 대기 문구(경과 초 포함). */
    fun waitingText(now: Long = clock()): String = ActivitySessionPolicy.waitingText(label, elapsedSeconds(now))

    /** 진단·status 응답용 스냅샷. */
    data class Snapshot(
        val active: Boolean,
        val label: String,
        val startedAtMs: Long,
        val lastActivityAtMs: Long,
        val idleUntilMs: Long,
        val idleTimeoutMs: Long,
        val commandCount: Int,
        val fastMode: Boolean? = null,
        // v0.2.4 PR-1 — 세션 epoch · 예상 패키지 계약
        val epoch: Long = 0L,
        val expectedPackage: List<String> = emptyList(),
        val onForegroundEscape: String? = null,
    )

    fun snapshot(): Snapshot = Snapshot(
        active = active,
        label = label,
        startedAtMs = startedAtMs,
        lastActivityAtMs = lastActivityAtMs,
        idleUntilMs = if (active) idleUntilMs else 0L,
        idleTimeoutMs = if (active) idleTimeoutMs else ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS,
        commandCount = commandCount,
        fastMode = if (active) fastMode else null,
        epoch = epoch,
        expectedPackage = expectedPackage,
        onForegroundEscape = onForegroundEscape,
    )
}
