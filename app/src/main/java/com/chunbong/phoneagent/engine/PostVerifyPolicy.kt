package com.chunbong.phoneagent.engine

import com.chunbong.phoneagent.core.ActionKind

/**
 * v0.1.8 A05 — 사후 검증 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: `ActionExecutor` 의 `postVerify` 가 `state == AgentState.VERIFYING` 만 봤다
 *  — 실행기가 스스로 VERIFYING 으로 바꾼 뒤 그 상태인지 검사해 사실상 `result.ok` 만 보고 성공을 선언했다.
 *  `gesture_completed`(제스처가 시스템에 전달됨) 와 `launch_intent`(인텐트를 보냄) 는 **의도한 화면 변화의 증거가 아니다**.
 *
 * v0.1.8 해석: 동작 유형마다 **관측 가능한 사후 조건**을 정의하고, 관측하지 못하면 `verified=false` 로 분리한다.
 *  · `open_app` → 대상 패키지가 전경(활성 창)으로 올라왔는가
 *  · `type_text` → 포커스된 편집 노드의 텍스트가 입력한 값과 같은가 (텍스트 원문은 비교에만 쓰고 저장·전송하지 않는다)
 *  · `key(home)` → 홈 패키지가 전경인가 (홈 패키지를 모르면 화면 변화 관찰로 대체)
 *  · `tap·long_press·swipe·key(back·recents)·cursor_move` → 동작 전후 활성 화면 지문이 달라졌는가
 *  · `screenshot` → 요청 처리 경로가 비트맵 자체로 검증한다 → `NONE`
 */
object PostVerifyPolicy {
    /** 사후 관측을 기다리는 최대 시간(ms). */
    const val OBSERVE_TIMEOUT_MS = 800L

    /** 관측 재시도 간격(ms). */
    const val OBSERVE_INTERVAL_MS = 100L

    enum class VerifyBasis(val evidence: String) {
        FOREGROUND_PACKAGE("foreground_package"),
        FOCUSED_TEXT("focused_text"),
        HOME_PACKAGE("home_package"),
        UI_CHANGED("ui_changed"),
        NONE("not_observable"),
    }

    /** 동작 전후 활성 화면 지문 — 전경 패키지 · 앱 창 목록 · 활성 창 트리 다이제스트. */
    data class UiDigest(
        val foregroundPackage: String?,
        val windowPackages: List<String>,
        val treeDigest: Long,
    )

    data class PostVerifyInput(
        val kind: ActionKind,
        val expectedPackage: String = "",
        val expectedText: String = "",
        val foregroundPackage: String? = null,
        val focusedText: String? = null,
        val homePackage: String? = null,
        val before: UiDigest? = null,
        val after: UiDigest? = null,
    )

    data class PostVerifyOutcome(val verified: Boolean, val evidence: String)

    fun basisFor(kind: ActionKind): VerifyBasis = when (kind) {
        ActionKind.OPEN_APP -> VerifyBasis.FOREGROUND_PACKAGE
        ActionKind.TYPE_TEXT -> VerifyBasis.FOCUSED_TEXT
        ActionKind.KEY_HOME -> VerifyBasis.HOME_PACKAGE
        ActionKind.TAP, ActionKind.LONG_PRESS, ActionKind.SWIPE, ActionKind.KEY_BACK, ActionKind.KEY_RECENTS,
        ActionKind.CURSOR_MOVE -> VerifyBasis.UI_CHANGED
        ActionKind.SCREENSHOT -> VerifyBasis.NONE
    }

    /**
     * 활성 창 트리 지문 — 노드의 패키지·클래스·리소스 id·경계·상태 플래그·텍스트(해시)를 64bit 로 접는다.
     * 텍스트 원문은 해시에만 쓰고 밖으로 내보내지 않는다. 같은 트리면 항상 같은 값.
     */
    fun digestOf(nodes: List<NodeSnapshot>): Long {
        var h = 1_125_899_906_842_597L
        for (n in nodes) {
            h = 31L * h + n.packageName.hashCode()
            h = 31L * h + n.className.hashCode()
            h = 31L * h + n.viewId.hashCode()
            h = 31L * h + n.bounds.left.toInt()
            h = 31L * h + n.bounds.top.toInt()
            h = 31L * h + n.bounds.right.toInt()
            h = 31L * h + n.bounds.bottom.toInt()
            h = 31L * h + flags(n)
            h = 31L * h + n.text.hashCode()
            h = 31L * h + n.contentDescription.hashCode()
            h = 31L * h + n.hint.hashCode()
            h = 31L * h + n.depth
        }
        return h
    }

    private fun flags(n: NodeSnapshot): Int {
        var f = 0
        if (n.clickable) f = f or 1
        if (n.isEditable) f = f or 2
        if (n.isChecked) f = f or 4
        if (n.isSelected) f = f or 8
        if (n.isFocused) f = f or 16
        if (n.isPassword) f = f or 32
        return f
    }

    /** 관측값으로 사후 조건을 판정한다. 관측 기준이 없으면 항상 `verified=false`. */
    fun evaluate(input: PostVerifyInput): PostVerifyOutcome = when (basisFor(input.kind)) {
        VerifyBasis.FOREGROUND_PACKAGE -> {
            val expected = input.expectedPackage
            when {
                expected.isBlank() -> PostVerifyOutcome(false, "postverify:target_package_missing")
                input.foregroundPackage == expected -> PostVerifyOutcome(true, "postverify:foreground_package")
                else -> PostVerifyOutcome(false, "postverify:foreground_mismatch")
            }
        }

        VerifyBasis.FOCUSED_TEXT -> {
            val expected = input.expectedText
            when {
                expected.isEmpty() -> PostVerifyOutcome(false, "postverify:not_observable")
                input.focusedText == null -> PostVerifyOutcome(false, "postverify:no_focus")
                input.focusedText == expected -> PostVerifyOutcome(true, "postverify:focused_text")
                else -> PostVerifyOutcome(false, "postverify:focused_text_mismatch")
            }
        }

        VerifyBasis.HOME_PACKAGE -> {
            val home = input.homePackage
            if (!home.isNullOrBlank()) {
                if (input.foregroundPackage == home) PostVerifyOutcome(true, "postverify:home_package")
                else PostVerifyOutcome(false, "postverify:home_mismatch")
            } else {
                // 홈 패키지를 확인할 수 없는 기기 — 화면 변화 관찰로 대체한다.
                uiChanged(input, fallbackEvidence = "postverify:home_unknown")
            }
        }

        VerifyBasis.UI_CHANGED -> uiChanged(input, fallbackEvidence = "postverify:no_observation")

        VerifyBasis.NONE -> PostVerifyOutcome(false, VerifyBasis.NONE.evidence.let { "postverify:$it" })
    }

    private fun uiChanged(input: PostVerifyInput, fallbackEvidence: String): PostVerifyOutcome {
        val before = input.before
        val after = input.after
        return when {
            before == null || after == null -> PostVerifyOutcome(false, fallbackEvidence)
            before != after -> PostVerifyOutcome(true, "postverify:ui_changed")
            else -> PostVerifyOutcome(false, "postverify:no_change")
        }
    }
}
