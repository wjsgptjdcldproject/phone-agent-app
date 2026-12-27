package com.chunbong.phoneagent.overlay.island

import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.StopReason
import com.chunbong.phoneagent.engine.PostVerifyPolicy

/**
 * 실시간 액션 문구 정본(v1.2 §13-2).
 *
 * **문구 화이트리스트**: 고정 템플릿 + 허용 목록 앱 라벨 + 경과 시간뿐.
 * 노드 텍스트·입력값·스크린샷·OTP·알림·URL·계정명은 절대 넣지 않는다.
 * · `typeText` 는 항상 `검색창에 입력 중…` 고정 — 입력 내용 절대 금지.
 * · 앱 라벨을 못 얻으면 `{앱}` 자리를 비운다(`누르는 중…`).
 * · 진행률·퍼센트 바 없음 — 문장은 행동 서술 `…하는 중…`.
 * · 템플릿 삽입 변수는 `{앱}` 하나뿐(이름 변수 없음 — 「누가」는 아바타가 말한다).
 */
object ActionPhrases {
    const val PLACEHOLDER = "{앱}"
    const val CURSOR_MOVING = "커서 옮기는 중…"
    const val TYPE_TEXT_FIXED = "검색창에 입력 중…"
    const val DONE_PREFIX = "완료!"
    const val ELAPSED_UNIT = "초"
    const val SEP = " · "
    const val UNVERIFIED_TEXT = "완료 확인 못 함 · 다시 시도 안 함"
    /** v0.2.2 (N-4) — no-op 탭(이미 선택된 탭 등)은 실패 경고가 아니라 조용한 확인 문구. */
    const val NO_CHANGE_TEXT = "변화 없음 · 그대로예요"
    const val BLOCKED_SECURITY_TEXT = "잠깐 멈춤 (보안 화면)"
    const val CONFIRM_TEXT = "잠깐 멈춤 (확인 필요)"
    const val STOPPED_TEXT = "멈춤 — STOP"
    const val NOT_ALLOWED_TEXT = "안 됐어요 · 다시 시도 안 함"

    const val MAX_APP_LABEL = 24
    const val MAX_TEMPLATE = 40

    /** 동작별 기본 문구 템플릿(디자인 탭 편집 대상). 빈 값이면 기본 문구. */
    val DEFAULT_TEMPLATES: Map<String, String> = linkedMapOf(
        ActionKind.CURSOR_MOVE.key to CURSOR_MOVING,
        ActionKind.TAP.key to "{앱} 누르는 중…",
        ActionKind.LONG_PRESS.key to "{앱} 길게 누르는 중…",
        ActionKind.SWIPE.key to "{앱} 넘기는 중…",
        ActionKind.TYPE_TEXT.key to TYPE_TEXT_FIXED,
        ActionKind.KEY_BACK.key to "뒤로 가는 중…",
        ActionKind.KEY_HOME.key to "홈으로 가는 중…",
        ActionKind.KEY_RECENTS.key to "최근 앱 여는 중…",
        ActionKind.KEY_ENTER.key to "검색 실행 중…",
        ActionKind.OPEN_APP.key to "{앱} 여는 중…",
        ActionKind.SCREENSHOT.key to "화면 확인하는 중…",
    )

    /**
     * 앱 라벨 정리 — 제어문자·줄바꿈·중괄호 제거, 공백 접기, 24자 제한.
     * 라벨은 PackageManager 가 준 앱 이름이지만, 문구 화이트리스트를 지키기 위해 한 번 더 다듬는다.
     */
    fun sanitizeAppLabel(raw: String?): String {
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
        return if (collapsed.length <= MAX_APP_LABEL) collapsed else collapsed.take(MAX_APP_LABEL).trim()
    }

    /** 템플릿 검증: 삽입 변수는 `{앱}` 만 · 줄바꿈·중괄호 금지 · 40자 이하. */
    fun validateTemplate(template: String): Boolean {
        if (template.isBlank() || template.length > MAX_TEMPLATE) return false
        if (template.any { it == '\n' || it == '\r' || it.isISOControl() }) return false
        val withoutPlaceholder = template.replace(PLACEHOLDER, "")
        if (withoutPlaceholder.contains('{') || withoutPlaceholder.contains('}')) return false
        return true
    }

    /** `{앱}` 치환 후 공백 정리. 라벨이 비면 앞뒤 공백·중복 공백을 접는다. */
    fun applyTemplate(template: String, appLabel: String): String {
        val label = sanitizeAppLabel(appLabel)
        val replaced = template.replace(PLACEHOLDER, label)
        return replaced.trim().replace(Regex(" {2,}"), " ")
    }

    private fun templateFor(kind: ActionKind, templates: Map<String, String>): String {
        val fallback = DEFAULT_TEMPLATES[kind.key] ?: return ""
        val custom = templates[kind.key]?.trim().orEmpty()
        if (custom.isEmpty() || !validateTemplate(custom)) return fallback
        return custom
    }

    /** 지금 하는 동작 하나의 알약 문구·카드 제목·부제. */
    fun forAction(kind: ActionKind, appLabel: String, templates: Map<String, String> = emptyMap()): Phrase {
        val label = sanitizeAppLabel(appLabel)
        val text = applyTemplate(templateFor(kind, templates), label)
        val target = if (label.isEmpty()) "대상" else "대상$SEP$label"
        val subject = if (label.isEmpty()) "" else label

        return when (kind) {
            ActionKind.CURSOR_MOVE -> Phrase(
                text = text.ifEmpty { CURSOR_MOVING },
                title = "커서를 옮기는 중",
                subtitle = target,
            )

            ActionKind.TAP -> Phrase(
                text = text.ifEmpty { "누르는 중…" },
                title = if (subject.isEmpty()) "누르는 중" else "${subject}을(를) 누르는 중",
                subtitle = target,
            )

            ActionKind.LONG_PRESS -> Phrase(
                text = text.ifEmpty { "길게 누르는 중…" },
                title = if (subject.isEmpty()) "길게 누르는 중" else "${subject}을(를) 길게 누르는 중",
                subtitle = target,
            )

            ActionKind.SWIPE -> Phrase(
                text = text.ifEmpty { "넘기는 중…" },
                title = if (subject.isEmpty()) "화면을 넘기는 중" else "${subject} 화면을 넘기는 중",
                subtitle = target,
            )

            ActionKind.TYPE_TEXT -> Phrase(
                text = TYPE_TEXT_FIXED,
                title = "입력 중",
                subtitle = "내용은 표시하지 않음",
            )

            ActionKind.KEY_BACK -> Phrase(text = text.ifEmpty { "뒤로 가는 중…" }, title = "뒤로 가는 중", subtitle = target)
            ActionKind.KEY_HOME -> Phrase(text = text.ifEmpty { "홈으로 가는 중…" }, title = "홈으로 가는 중", subtitle = target)
            ActionKind.KEY_RECENTS -> Phrase(text = text.ifEmpty { "최근 앱 여는 중…" }, title = "최근 앱 여는 중", subtitle = target)
            ActionKind.KEY_ENTER -> Phrase(text = text.ifEmpty { "검색 실행 중…" }, title = "검색 실행 중", subtitle = target)

            ActionKind.OPEN_APP -> Phrase(
                text = text.ifEmpty { "여는 중…" },
                title = if (subject.isEmpty()) "여는 중" else "${subject}을(를) 여는 중",
                subtitle = target,
            )

            ActionKind.SCREENSHOT -> Phrase(
                text = text.ifEmpty { "화면 확인하는 중…" },
                title = "화면을 확인하는 중",
                subtitle = target,
            )
        }
    }

    /** 경과 시간 0.1초 단위 표기(`2.1초`). 최소 0.1초, 반올림. */
    fun formatElapsed(elapsedMs: Long): String {
        val tenths = ((elapsedMs.coerceAtLeast(0L) + 50L) / 100L).coerceIn(1L, 9999L)
        return "${tenths / 10}.${tenths % 10}"
    }

    fun formatDoneText(elapsedMs: Long): String = "$DONE_PREFIX$SEP${formatElapsed(elapsedMs)}$ELAPSED_UNIT"

    /** VERIFYING → 성공: `완료! · 2.1초` + 결과 버블 ✓. */
    fun done(elapsedMs: Long, appLabel: String = ""): Phrase {
        val label = sanitizeAppLabel(appLabel)
        val t = "${formatElapsed(elapsedMs)}$ELAPSED_UNIT"
        return Phrase(
            text = formatDoneText(elapsedMs),
            title = "완료",
            subtitle = if (label.isEmpty()) t else "$t$SEP$label",
        )
    }

    fun unverified(): Phrase = Phrase(
        text = UNVERIFIED_TEXT,
        title = "확인하지 못했어요",
        subtitle = "동작이 적용됐는지 확인하지 못했어요",
    )

    /** v0.2.2 (N-4) — 화면이 그대로인 no-op(이미 선택된 탭 재탭 등): 실패 카드 대신 조용한 한 줄. */
    fun noChange(): Phrase = Phrase(
        text = NO_CHANGE_TEXT,
        title = "변화 없음",
        subtitle = "누른 화면이 그대로예요",
    )

    fun blockedSecurity(): Phrase = Phrase(
        text = BLOCKED_SECURITY_TEXT,
        title = "민감한 화면이라 멈췄어요",
        subtitle = "동작을 실행하지 않았어요",
    )

    fun confirmNeeded(): Phrase = Phrase(
        text = CONFIRM_TEXT,
        title = "폰에서 지문으로 확인해 주세요",
        subtitle = "60초 안에 확인",
    )

    fun stopped(): Phrase = Phrase(
        text = STOPPED_TEXT,
        title = "STOP — 새 동작 없음",
        subtitle = "폰의 ON 스위치를 다시 켜야 재개해요",
    )

    /**
     * 허용 목록 밖 · 하드 차단 · 실패 → `안 됐어요 · 다시 시도 안 함` + 고정 사유 문구.
     * 차단 사유의 세부(패키지명·키워드)는 카드에도 쓰지 않는다.
     */
    fun notAllowed(reason: StopReason?): Phrase {
        val title = when (reason) {
            StopReason.NOT_ALLOWLISTED, StopReason.TARGET_NOT_ALLOWED -> "허용되지 않은 앱이에요"
            StopReason.HARD_BLOCKED -> "조작할 수 없는 앱이에요"
            StopReason.BLOCKED_APP -> "차단된 앱이에요"
            StopReason.KEYWORD_GUARD -> "민감한 화면이에요"
            StopReason.PASSWORD_FIELD -> "비밀번호 입력 화면이에요"
            StopReason.CAPTURE_SECURE -> "보안 화면이에요"
            StopReason.CAPTURE_THROTTLED -> "잠시 후에 다시 시도해 주세요"
            StopReason.SCREEN_OFF -> "화면이 꺼져 있어요"
            StopReason.LOCKED -> "잠겨 있어요"
            StopReason.CONFIRM_ACTIVE -> "확인을 기다리는 중이에요"
            StopReason.RATE_LIMITED -> "잠시 후에 다시 시도해 주세요"
            StopReason.UNKNOWN_PACKAGE, StopReason.EMPTY_WINDOWS -> "어떤 화면인지 알 수 없어요"
            StopReason.CONFIG_LOAD_ERROR -> "안전 설정을 읽지 못했어요"
            StopReason.FAILED_UNVERIFIED -> "확인하지 못했어요"
            StopReason.STOPPED_BY_USER -> "STOP — 새 동작 없음"
            StopReason.CONFIRM_NEEDED -> "폰에서 지문으로 확인해 주세요"
            StopReason.TARGET_CHANGED -> "화면이 바뀌어 취소했어요"
            StopReason.PREVIEW_LOST -> "터치 표시가 사라져 취소했어요"
            StopReason.SERVICE_CHANGED -> "접근성 연결이 바뀌어 취소했어요"
            else -> "지금은 할 수 없어요"
        }
        return Phrase(text = NOT_ALLOWED_TEXT, title = title, subtitle = "동작을 실행하지 않았어요")
    }

    /**
     * `ActionEvent` → 알약 문구.
     * STARTED: 탭·롱프레스·스와이프·입력은 먼저 `커서 옮기는 중…`, 그 밖의 동작은 자기 문구.
     * ACTING/VERIFYING: 동작별 문구(예: `카카오톡 누르는 중…`).
     */
    fun forEvent(event: ActionEvent, templates: Map<String, String> = emptyMap()): Phrase? = when (event.phase) {
        ActionPhase.STARTED -> {
            val kind = event.kind ?: return null
            val first = when (kind) {
                ActionKind.TAP, ActionKind.LONG_PRESS, ActionKind.SWIPE, ActionKind.TYPE_TEXT -> ActionKind.CURSOR_MOVE
                else -> kind
            }
            forAction(first, event.appLabel, templates)
        }

        ActionPhase.ACTING, ActionPhase.VERIFYING -> event.kind?.let { forAction(it, event.appLabel, templates) }
        ActionPhase.FINISHED_OK -> done(event.elapsedMs, event.appLabel)
        ActionPhase.FINISHED_UNVERIFIED -> if (PostVerifyPolicy.isNoChange(event.evidence)) noChange() else unverified()
        ActionPhase.BLOCKED_SECURITY -> blockedSecurity()
        ActionPhase.CONFIRM_REQUIRED -> confirmNeeded()
        ActionPhase.STOPPED -> stopped()
        ActionPhase.NOT_ALLOWED -> notAllowed(event.reason)
    }
}
