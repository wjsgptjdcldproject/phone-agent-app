package com.chunbong.phoneagent.core

/**
 * v0.1.6 PA-2 — CONFIRM 승인 화면 지문 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.5 결함: 지문이 `전경 패키지|모든 앱 창 패키지|활성 창 windowId` 그대로여서,
 *  승인 UI(BiometricPrompt 는 폰-에이전트 앱 Home 탭에서만 뜬다)를 띄우려고 자기 앱으로 전환하는
 *  순간 지문이 바뀌어 승인이 실기기에서 사실상 항상 실패했다(→ PA-1 고착으로 이어짐).
 *
 * v0.1.6 해석: 승인 시점에는 「자기 앱(승인 UI)」 과 「시스템 대화상자(생체 인증 시트)」 창이
 *  전경에 끼어드는 것이 정상이다. 따라서
 *   · 자기 앱(`packageName`) · 시스템 대화상자 패키지는 지문에서 제외한다.
 *   · 지문은 "대상 화면을 이루는 앱 창 집합(정렬·중복 제거) + 그중 전경 패키지" 만 남긴다(휘발성 windowId 제외).
 *   · 승인 시점 조건: 잠금 아님(keyguard) · 화면 켜짐 · 요청 때와 지문 동일 · 대상 패키지가 여전히 대상 화면에 존재.
 */
object ConfirmScreenPolicy {
    /** 생체 인증·시스템 대화상자 창 패키지 — 승인 UI 전환으로 보고 지문에서 제외한다. */
    val SYSTEM_DIALOG_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.samsung.android.biometrics.app",
    )

    /** 지문 비교에서 무시하는 패키지인가 — 빈 값 · 자기 앱 · 시스템 대화상자. */
    fun isIgnoredPackage(
        pkg: String?,
        ownPackage: String,
        systemDialogPackages: Set<String> = SYSTEM_DIALOG_PACKAGES,
    ): Boolean {
        if (pkg.isNullOrBlank()) return true
        return pkg == ownPackage || pkg in systemDialogPackages
    }

    /**
     * 승인 지문 — 자기 앱 · 시스템 대화상자 패키지를 뺀 앱 창 집합(정렬·중복 제거)과 그중 전경 패키지.
     * 예: `"com.kakao.talk|com.kakao.talk"` · 대상 화면이 없으면 빈 문자열.
     */
    fun fingerprint(
        foregroundPackage: String?,
        windowPackages: List<String>,
        ownPackage: String,
        systemDialogPackages: Set<String> = SYSTEM_DIALOG_PACKAGES,
    ): String {
        val wins = windowPackages
            .filterNot { isIgnoredPackage(it, ownPackage, systemDialogPackages) }
            .distinct()
            .sorted()
        val fg = foregroundPackage
            ?.takeIf { !isIgnoredPackage(it, ownPackage, systemDialogPackages) }
            ?: wins.firstOrNull().orEmpty()
        if (wins.isEmpty() && fg.isEmpty()) return ""
        return "$fg|${wins.joinToString(",")}"
    }

    /**
     * 승인 시점 검사 — 잠금·화면 꺼짐이 아니고, 요청 때와 승인 때 지문이 같으며,
     * 대상 패키지가 여전히 대상 화면에 있어야 승인한다.
     */
    fun matchesAtApproval(
        requestedFingerprint: String,
        currentFingerprint: String,
        targetPackage: String,
        keyguardLocked: Boolean,
        screenInteractive: Boolean,
        ownPackage: String = "",
        systemDialogPackages: Set<String> = SYSTEM_DIALOG_PACKAGES,
    ): Boolean {
        if (keyguardLocked || !screenInteractive) return false
        if (requestedFingerprint.isEmpty() || requestedFingerprint != currentFingerprint) return false
        // 대상 자체가 시스템 대화상자(예: 'android')면 지문에서 빠지므로 일치 여부로만 판단한다.
        if (isIgnoredPackage(targetPackage, ownPackage, systemDialogPackages)) return true
        val wins = requestedFingerprint.substringAfter("|", "").split(",").filter { it.isNotBlank() }
        return targetPackage in wins
    }
}
