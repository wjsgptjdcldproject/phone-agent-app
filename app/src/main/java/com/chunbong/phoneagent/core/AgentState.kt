package com.chunbong.phoneagent.core

/**
 * 상태기계 상태(v1.2 §3).
 * OFF → ARMED → PREVIEW → ACTING → VERIFYING → ARMED
 *  · 어느 상태든 → STOPPED (폰 스위치로만 재무장)
 *  · 민감 동작은 CONFIRM
 *  · 화면 꺼짐 → ARMED_SCREEN_OFF (명령 거부 · 화면 켜짐에 재연결)
 *  · 잠금화면 → PAUSED_LOCKED (명령 거부 · 직전이 ARMED 계열일 때만 잠금 해제 후 복귀)
 */
enum class AgentState {
    OFF,
    ARMED,
    PREVIEW,
    ACTING,
    VERIFYING,
    CONFIRM,
    ARMED_SCREEN_OFF,
    PAUSED_LOCKED,
    STOPPED;

    /** ARMED / PREVIEW / ACTING / VERIFYING — 잠금 전이가 일어나면 복귀 대상이 되는 계열. */
    val isArmedFamily: Boolean
        get() = this == ARMED || this == PREVIEW || this == ACTING || this == VERIFYING

    /** 실제 동작 진행 중(PREVIEW·ACTING·VERIFYING). */
    val isRunning: Boolean
        get() = this == PREVIEW || this == ACTING || this == VERIFYING

    /** 원격 명령을 받을 수 있는 유일한 상태. */
    val acceptsRemoteCommands: Boolean
        get() = this == ARMED

    /** 아일랜드 창이 존재할 수 있는 상태(동작 중·CONFIRM·STOP 표시). OFF/ARMED/화면 꺼짐/잠금은 창 0. */
    val islandMayShow: Boolean
        get() = isRunning || this == CONFIRM || this == STOPPED

    /** STOP 창이 존재할 수 있는 상태(ON 세션 동안 유지, OFF 시 0). 화면 꺼짐·잠금에서는 그리지 않는다. */
    val stopMayShow: Boolean
        get() = this == ARMED || isRunning || this == CONFIRM || this == STOPPED
}

enum class AgentEvent {
    /** 폰의 ON 스위치 — OFF/STOPPED 에서만 재무장. */
    PHONE_TURN_ON,

    /** 폰의 OFF 스위치. */
    PHONE_TURN_OFF,
    SCREEN_OFF,
    SCREEN_ON,
    LOCKED,
    UNLOCKED,

    /** ARMED 에서만 명령 수락 → PREVIEW. */
    COMMAND_ACCEPTED,
    PREVIEW_DONE,
    ACTING_DONE,
    VERIFYING_DONE,
    VERIFY_FAILED,
    NEED_CONFIRM,
    CONFIRM_RESOLVED,
    BLOCKED,

    /** STOP 하드 킬(오버레이 STOP·알림·타일·앱 OFF·원격 stop) 단일 경로. */
    STOP,

    /** 무동작 자동 OFF(15분, 화면 꺼짐 포함). */
    IDLE_TIMEOUT,
}

/**
 * 순수 Kotlin 상태기계. Android 의존 0 → 단위 테스트로 전이 전부를 검증한다.
 * 스레드 안전: 호출자는 메인(또는 단일 직렬) 스레드에서만 호출한다.
 */
class AgentStateMachine(
    initial: AgentState = AgentState.OFF,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var state: AgentState = initial
        private set

    /** 마지막 명령·동작 시각(자동 OFF 판정용). */
    var lastActivityAt: Long = clock()
        private set

    private var screenOn: Boolean = true
    private var locked: Boolean = false
    private var returnArmedAfterUnlock: Boolean = false

    fun markActivity(now: Long = clock()) {
        lastActivityAt = now
    }

    /**
     * 무동작 자동 OFF 시각인가. [idleMs] 는 설정 「자동 OFF」(5/15/30/60분 · [AppSettings.autoOffMs])이 넘어온다.
     * v0.1.4 후속: 이전에는 설정값과 무관하게 상수 15분([Guardrails.AUTO_OFF_IDLE_MS])만 썼다.
     */
    fun isIdleTimeoutDue(now: Long = clock(), idleMs: Long = Guardrails.AUTO_OFF_IDLE_MS): Boolean {
        // v0.1.12 — 0 이하 = 자동 OFF 없음(항상 대기 · 저전력 상시 대기용 설정).
        if (idleMs <= 0L) return false
        if (state != AgentState.ARMED && state != AgentState.ARMED_SCREEN_OFF &&
            state != AgentState.PAUSED_LOCKED && state != AgentState.STOPPED && state != AgentState.CONFIRM
        ) {
            return false
        }
        return now - lastActivityAt >= idleMs
    }

    /** 한 이벤트를 적용하고 새 상태를 반환한다. 허용되지 않는 전이는 무시(상태 유지). */
    fun onEvent(event: AgentEvent, now: Long = clock()): AgentState {
        when (event) {
            AgentEvent.PHONE_TURN_ON -> {
                if (state == AgentState.OFF || state == AgentState.STOPPED) {
                    returnArmedAfterUnlock = true
                    state = when {
                        !screenOn -> AgentState.ARMED_SCREEN_OFF
                        locked -> AgentState.PAUSED_LOCKED
                        else -> AgentState.ARMED
                    }
                    markActivity(now)
                }
            }

            AgentEvent.PHONE_TURN_OFF -> {
                state = AgentState.OFF
                returnArmedAfterUnlock = false
            }

            AgentEvent.STOP -> {
                if (state != AgentState.OFF) {
                    state = AgentState.STOPPED
                    returnArmedAfterUnlock = false
                }
            }

            AgentEvent.SCREEN_OFF -> {
                screenOn = false
                when (state) {
                    AgentState.ARMED, AgentState.PREVIEW, AgentState.ACTING,
                    AgentState.VERIFYING, AgentState.CONFIRM -> {
                        returnArmedAfterUnlock = true
                        state = AgentState.ARMED_SCREEN_OFF
                    }

                    else -> Unit
                }
            }

            AgentEvent.SCREEN_ON -> {
                screenOn = true
                if (state == AgentState.ARMED_SCREEN_OFF) {
                    state = if (locked) AgentState.PAUSED_LOCKED else AgentState.ARMED
                }
            }

            AgentEvent.LOCKED -> {
                locked = true
                when (state) {
                    AgentState.ARMED, AgentState.PREVIEW, AgentState.ACTING,
                    AgentState.VERIFYING, AgentState.CONFIRM, AgentState.ARMED_SCREEN_OFF -> {
                        returnArmedAfterUnlock = true
                        state = AgentState.PAUSED_LOCKED
                    }

                    else -> Unit
                }
            }

            AgentEvent.UNLOCKED -> {
                locked = false
                if (state == AgentState.PAUSED_LOCKED) {
                    state = when {
                        !screenOn -> AgentState.ARMED_SCREEN_OFF
                        returnArmedAfterUnlock -> AgentState.ARMED
                        else -> AgentState.PAUSED_LOCKED
                    }
                }
            }

            AgentEvent.COMMAND_ACCEPTED -> {
                if (state == AgentState.ARMED) {
                    state = AgentState.PREVIEW
                    markActivity(now)
                }
            }

            AgentEvent.PREVIEW_DONE -> {
                if (state == AgentState.PREVIEW) state = AgentState.ACTING
            }

            AgentEvent.ACTING_DONE -> {
                if (state == AgentState.ACTING) state = AgentState.VERIFYING
            }

            AgentEvent.VERIFYING_DONE -> {
                if (state == AgentState.VERIFYING) {
                    state = AgentState.ARMED
                    markActivity(now)
                }
            }

            AgentEvent.VERIFY_FAILED -> {
                if (state == AgentState.VERIFYING) {
                    state = AgentState.ARMED
                    markActivity(now)
                }
            }

            AgentEvent.NEED_CONFIRM -> {
                if (state == AgentState.PREVIEW || state == AgentState.ACTING || state == AgentState.VERIFYING) {
                    state = AgentState.CONFIRM
                }
            }

            AgentEvent.CONFIRM_RESOLVED -> {
                if (state == AgentState.CONFIRM) {
                    state = AgentState.ARMED
                    markActivity(now)
                }
            }

            AgentEvent.BLOCKED -> {
                if (state.isArmedFamily || state == AgentState.CONFIRM) {
                    state = AgentState.ARMED
                    markActivity(now)
                }
            }

            AgentEvent.IDLE_TIMEOUT -> {
                // v0.1.6 PA-1 — CONFIRM 도 포함: 만료 감시(60초)가 유실돼도 최소 유휴 시간 뒤에는 OFF 된다.
                if (state == AgentState.ARMED || state == AgentState.ARMED_SCREEN_OFF ||
                    state == AgentState.PAUSED_LOCKED || state == AgentState.STOPPED || state == AgentState.CONFIRM
                ) {
                    state = AgentState.OFF
                    returnArmedAfterUnlock = false
                }
            }
        }
        return state
    }
}
