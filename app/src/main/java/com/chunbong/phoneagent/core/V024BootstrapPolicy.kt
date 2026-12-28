package com.chunbong.phoneagent.core

/**
 * v0.2.4 **PR-3 — BOOTSTRAP 전이(X25 전반)** 상태기 (순수 Kotlin · Android 의존 0 · JVM 단위 테스트 대상).
 *
 * 정본: `CONTRACTS.md` §3.2(전경 정책 BOOTSTRAP → ACTIVE → ABORTED) · §5.1 · 감사 X25.
 * `V024GuardPolicy.evaluateForeground(phase = BOOTSTRAP, opened, bootstrapReads)`(PR-2 고정)를 그대로 쓰고,
 * 세션 epoch 동안의 전이·명령 허용·재관찰 횟수를 이 상태기가 관리한다.
 *
 *  · **BOOTSTRAP** — `session_start expected_package` 직후(대상 앱이 아직 전경이 아님).
 *      - 승인된 `open_app(expected)` **1회만** 허용. 그 전·그 밖의 UI 조작(`tap`·`tap_node`·`long_press`·`type_text`·`swipe`·`key`) 금지
 *        → `bootstrap_violation`.
 *      - 비내용 관찰(`tree` 최소 응답) 허용. `open_app` 뒤 제한 재관찰 `MAX_BOOTSTRAP_READS=3` 안에 대상 앱이 전경이 아니면
 *        `foreground_unknown`(abort · epoch 무효화).
 *  · **ACTIVE** — 대상 앱이 전경이면 전이. 이후는 PR-2 전경 계약(`V024GuardPolicy.evaluateForeground`) 그대로.
 *  · 이미 대상 앱이 전경이면 `session_start` 즉시 ACTIVE(open_app 0회). 구형(`expected_package` 없음) 세션도 ACTIVE(전경 제한 없음).
 */
class BootstrapGate {

    var phase: String = V024GuardPolicy.PHASE_ACTIVE
        private set
    var opened: Boolean = false
        private set
    var bootstrapReads: Int = 0
        private set
    var expectedPackage: List<String> = emptyList()
        private set
    /** `foreground_unknown` 확정 — 이번 epoch 은 ABORT 상태다. */
    var unknown: Boolean = false
        private set

    fun isBootstrapping(): Boolean = phase == V024GuardPolicy.PHASE_BOOTSTRAP

    /**
     * 명시 `session_start` — 새 epoch 의 BOOTSTRAP 상태를 정한다.
     *  · `expectedPackage` 없음(구형) → ACTIVE(전경 제한 없음)
     *  · 현재 전경(`foregroundPackage`)이 이미 허용 패키지 안 → ACTIVE(open_app 0회)
     *  · 그 밖 → BOOTSTRAP
     */
    fun onSessionStart(expectedPackage: List<String>, foregroundPackage: String?) {
        this.expectedPackage = expectedPackage.toList()
        this.opened = false
        this.bootstrapReads = 0
        this.unknown = false
        phase = when {
            expectedPackage.isEmpty() -> V024GuardPolicy.PHASE_ACTIVE
            foregroundPackage != null && foregroundPackage in expectedPackage -> V024GuardPolicy.PHASE_ACTIVE
            else -> V024GuardPolicy.PHASE_BOOTSTRAP
        }
    }

    fun onSessionEnd() {
        phase = V024GuardPolicy.PHASE_ACTIVE
        opened = false
        bootstrapReads = 0
        unknown = false
        expectedPackage = emptyList()
    }

    /**
     * BOOTSTRAP 에서 이 명령이 허용되는가 — 허용이면 null, 아니면 의미 오류 코드.
     *  · `open_app` — 승인 패키지 1회만. 다른 패키지·2회째 → `bootstrap_violation`
     *  · UI 조작(`tap`·`tap_node`·`long_press`·`type_text`·`swipe`·`key`) → `bootstrap_violation`
     *  · 관찰(`tree`·`screenshot`)·조회·세션 제어 → 허용(null)
     */
    fun commandViolation(method: String, packageName: String? = null): String? {
        if (phase != V024GuardPolicy.PHASE_BOOTSTRAP) return null
        if (method == "open_app") {
            if (packageName.isNullOrBlank() || packageName !in expectedPackage) return CODE_BOOTSTRAP_VIOLATION
            if (opened) return CODE_BOOTSTRAP_VIOLATION
            return null
        }
        if (method in UI_ACT_METHODS) return CODE_BOOTSTRAP_VIOLATION
        return null
    }

    /** 승인된 open_app 실행 시작 기록 — 성공 여부와 무관하게 1회로 센다. 허용되지 않은 호출이면 false. */
    fun noteOpenApp(packageName: String): Boolean {
        if (phase != V024GuardPolicy.PHASE_BOOTSTRAP) return false
        if (opened || packageName !in expectedPackage) return false
        opened = true
        bootstrapReads = 0
        return true
    }

    /** 전경 이벤트로 대상 앱이 확인됐을 때(관찰 횟수와 무관) — BOOTSTRAP → ACTIVE. */
    fun markTargetForeground() {
        if (phase == V024GuardPolicy.PHASE_BOOTSTRAP) phase = V024GuardPolicy.PHASE_ACTIVE
    }

    /**
     * 관찰·명령 전 전경 평가 — BOOTSTRAP 이면 대기/전이/`foreground_unknown`, ACTIVE 면 PR-2 `evaluateForeground`.
     * BOOTSTRAP 에서 대상 앱(또는 대상 앱 위 IME 창)이 확인되면 즉시 ACTIVE 로 전이한다.
     * `open_app` 뒤 대기 관찰 1회마다 `bootstrapReads += 1` — 3회째에 `foreground_unknown`(abort).
     */
    fun evaluateForeground(
        actual: String?,
        windowKind: String = V024GuardPolicy.WINDOW_KIND_APP,
        activeAppPackage: String? = null,
    ): V024GuardPolicy.ForegroundVerdict {
        if (phase != V024GuardPolicy.PHASE_BOOTSTRAP || expectedPackage.isEmpty()) {
            return V024GuardPolicy.evaluateForeground(expectedPackage, actual, windowKind, activeAppPackage)
        }
        val v = V024GuardPolicy.evaluateForeground(
            expected = expectedPackage,
            actual = actual,
            windowKind = windowKind,
            activeAppPackage = activeAppPackage,
            phase = V024GuardPolicy.PHASE_BOOTSTRAP,
            opened = opened,
            bootstrapReads = bootstrapReads,
        )
        return when (v.code) {
            V024GuardPolicy.CODE_OK, V024GuardPolicy.CODE_ALLOW_IME_WINDOW -> {
                phase = V024GuardPolicy.PHASE_ACTIVE
                v
            }
            CODE_BOOTSTRAP_WAIT -> {
                bootstrapReads += 1
                if (bootstrapReads >= V024GuardPolicy.MAX_BOOTSTRAP_READS) {
                    unknown = true
                    V024GuardPolicy.ForegroundVerdict(
                        code = CODE_FOREGROUND_UNKNOWN,
                        abort = true,
                        actual = actual,
                        detail = "target app not foreground after open_app",
                    )
                } else {
                    v
                }
            }
            else -> v // bootstrap_allow_open_only · foreground_unknown(이미 초과)
        }
    }

    companion object {
        const val CODE_BOOTSTRAP_VIOLATION = "bootstrap_violation"
        const val CODE_FOREGROUND_UNKNOWN = "foreground_unknown"
        const val CODE_BOOTSTRAP_WAIT = "bootstrap_wait"
        const val CODE_BOOTSTRAP_ALLOW_OPEN_ONLY = "bootstrap_allow_open_only"

        /** BOOTSTRAP 에서 금지되는 UI 조작 — 관찰(tree·screenshot)은 허용한다. v0.2.5 — batch 도 UI 조작으로 금지. */
        val UI_ACT_METHODS: Set<String> = setOf("tap", "tap_node", "long_press", "type_text", "swipe", "key", "batch")
    }
}
