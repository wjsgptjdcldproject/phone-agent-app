package com.chunbong.phoneagent.core

/**
 * v0.1.3 — 설치 후 첫 로딩 자동 전체 권한 요청 온보딩의 순서·문구 정본(순수 로직 · 단위 테스트 대상).
 *
 * 순서(정본):
 *   ① 알림 (`POST_NOTIFICATIONS` 런타임 요청)
 *   ② 카메라 (`CAMERA` 런타임 요청 — QR 페어링 스캔용)
 *   ③ 배터리 최적화 예외 (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)
 *   ④ 접근성 서비스 (`ACTION_ACCESSIBILITY_SETTINGS` 직접 이동 → `AgentAccessibilityService` 켜기 → 복귀 시 자동 감지)
 *
 * `SYSTEM_ALERT_WINDOW` 는 쓰지 않는다 — 오버레이는 `TYPE_ACCESSIBILITY_OVERLAY`(접근성 서비스)만 사용하므로 불필요한 권한을 추가하지 않는다.
 */
enum class OnboardingStep(val key: String, val label: String) {
    NOTIFICATIONS("notifications", "알림"),
    CAMERA("camera", "카메라"),
    BATTERY_OPTIMIZATION("battery_optimization", "배터리 최적화 예외"),
    ACCESSIBILITY("accessibility", "접근성 서비스"),
}

/** 온보딩 4단계의 현재 승인 상태 스냅샷(Android 의존 없음). */
data class PermissionSnapshot(
    val notifications: Boolean = false,
    val camera: Boolean = false,
    val batteryExemption: Boolean = false,
    val accessibility: Boolean = false,
) {
    fun isGranted(step: OnboardingStep): Boolean = when (step) {
        OnboardingStep.NOTIFICATIONS -> notifications
        OnboardingStep.CAMERA -> camera
        OnboardingStep.BATTERY_OPTIMIZATION -> batteryExemption
        OnboardingStep.ACCESSIBILITY -> accessibility
    }

    val allGranted: Boolean get() = PermissionOnboarding.ORDER.all { isGranted(it) }
    val missingCount: Int get() = PermissionOnboarding.ORDER.count { !isGranted(it) }
    val grantedCount: Int get() = PermissionOnboarding.ORDER.size - missingCount

    companion object {
        val NONE = PermissionSnapshot()
        val ALL_GRANTED = PermissionSnapshot(
            notifications = true,
            camera = true,
            batteryExemption = true,
            accessibility = true,
        )
    }
}

object PermissionOnboarding {
    val ORDER: List<OnboardingStep> = listOf(
        OnboardingStep.NOTIFICATIONS,
        OnboardingStep.CAMERA,
        OnboardingStep.BATTERY_OPTIMIZATION,
        OnboardingStep.ACCESSIBILITY,
    )

    val TOTAL: Int get() = ORDER.size

    /** 남은 권한 중 가장 먼저 요청해야 하는 단계 — 전부 승인됐으면 null. */
    fun nextStep(snapshot: PermissionSnapshot): OnboardingStep? =
        ORDER.firstOrNull { !snapshot.isGranted(it) }

    /**
     * 아직 자동 요청하지 않은 남은 권한 중 다음 단계 — 모두 시도했거나 전부 승인됐으면 null.
     * 거부한 단계(attempted)는 건너뛰고 나머지 미승인 권한을 순서대로 계속 자동 요청한다.
     */
    fun nextAutoStep(snapshot: PermissionSnapshot, attempted: Set<OnboardingStep>): OnboardingStep? =
        ORDER.firstOrNull { !snapshot.isGranted(it) && it !in attempted }

    fun missingSteps(snapshot: PermissionSnapshot): List<OnboardingStep> =
        ORDER.filter { !snapshot.isGranted(it) }

    fun stepNumber(step: OnboardingStep): Int = ORDER.indexOf(step) + 1

    fun title(step: OnboardingStep): String = when (step) {
        OnboardingStep.NOTIFICATIONS -> "알림 권한"
        OnboardingStep.CAMERA -> "카메라 권한"
        OnboardingStep.BATTERY_OPTIMIZATION -> "배터리 최적화 예외"
        OnboardingStep.ACCESSIBILITY -> "접근성 서비스"
    }

    fun body(step: OnboardingStep): String = when (step) {
        OnboardingStep.NOTIFICATIONS ->
            "에이전트가 켜져 있을 때만 뜨는 세션 알림(STOP 포함)에 필요해요. 「허용」을 누르면 다음 단계로 넘어갑니다."
        OnboardingStep.CAMERA ->
            "PC 브리지 화면의 QR을 스캔해 1회 페어링할 때만 씁니다. 「허용」을 누르면 다음 단계로 넘어갑니다."
        OnboardingStep.BATTERY_OPTIMIZATION ->
            "화면이 꺼지거나 절전에 들어가도 PC 브리지 연결이 끊기지 않게 해요. 「허용」을 누르면 다음 단계로 넘어갑니다."
        OnboardingStep.ACCESSIBILITY ->
            "AI가 누를 위치를 0.25초 먼저 보여 주고 제어하려면 필요해요. 열린 설정 화면에서 「폰-에이전트-앱」을 찾아 사용을 켜고 뒤로 돌아오면 자동으로 이어집니다. " +
                "별도 오버레이 권한(SYSTEM_ALERT_WINDOW)은 필요 없습니다."
    }

    fun actionLabel(step: OnboardingStep): String = when (step) {
        OnboardingStep.NOTIFICATIONS -> "알림 허용"
        OnboardingStep.CAMERA -> "카메라 허용"
        OnboardingStep.BATTERY_OPTIMIZATION -> "배터리 예외 허용"
        OnboardingStep.ACCESSIBILITY -> "접근성 설정 열기"
    }
}
