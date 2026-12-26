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
    /** v0.1.9 ⑥ — One UI 「백그라운드 사용 제한」(ActivityManager.isBackgroundRestricted). true 면 배터리 단계 미완료로 본다. */
    val backgroundRestricted: Boolean = false,
) {
    fun isGranted(step: OnboardingStep): Boolean = when (step) {
        OnboardingStep.NOTIFICATIONS -> notifications
        OnboardingStep.CAMERA -> camera
        // 배터리 예외를 받았어도 삼성 「백그라운드 사용 제한」이 걸려 있으면 절전 제한은 살아 있다.
        OnboardingStep.BATTERY_OPTIMIZATION -> batteryExemption && !backgroundRestricted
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
            "화면이 꺼지거나 절전에 들어가도 PC 브리지 연결이 끊기지 않게 해요. 「허용」을 누르면 다음 단계로 넘어갑니다. " +
                "삼성 기기는 「디바이스 케어 → 배터리 → 백그라운드 사용 제한」에서 이 앱을 「절대 잠들지 않는 앱」에 추가하면 더 안정적이에요."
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

/**
 * v0.1.4 — 자동 온보딩 진행 상태(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.3 은 `LaunchedEffect(snapshot, attempted)` 가 `attempted` 변경마다 다시 시작해
 * 350ms 간격으로 **네 단계를 결과를 기다리지 않고 연달아 실행**했다(권한 대화상자 위에 카메라 권한·설정 화면이 겹쳐 열림).
 * 여기서는 **한 번에 한 단계만** 자동 실행한다:
 *  ① [launchNext] 로 미승인·미시도 단계 1개를 예약(pending)한다 — pending 이 있으면 다음 단계를 내주지 않는다.
 *     이때의 `pauseTick`(액티비티 onPause 누적 횟수)을 함께 기록한다.
 *  ② 권한 대화상자·시스템 설정 화면이 뜨며 앱이 내려가면 Activity 의 pauseTick 이 증가한다.
 *  ③ 결과가 돌아오면(대화상자 콜백 [settle] 또는 화면 복귀 [onAppResumed]) pending 을 풀고,
 *     그다음에야 다음 단계를 예약한다. `pauseTick` 이 그대로면(아무 화면도 안 띄운 초기 onResume) 대기를 유지한다.
 * 거부한 단계는 attempted 로 남아 다시 자동 요청하지 않으며, 이미 승인된 단계는 [PermissionOnboarding.nextAutoStep] 이 건너뛴다.
 */
data class AutoOnboardingState(
    val attempted: Set<OnboardingStep> = emptySet(),
    val pending: OnboardingStep? = null,
    val pauseTickAtLaunch: Int = -1,
    /**
     * v0.1.9 A25 — 예약 세대. 자동 예약·수동 실행·대기 해제 때마다 올라간다.
     * Compose 의 350ms 지연 뒤에는 [isScheduled] 로 「내가 예약한 그 세대가 아직 유효한가」를 확인하고 실행한다
     * — 지연 중 수동 탭이나 콜백이 들어오면 이 예약은 버려진다(이중 실행 0).
     */
    val generation: Int = 0,
) {
    /** 대기 중인 단계가 있는가 — 카드 버튼을 잠글 때 쓴다. */
    val busy: Boolean get() = pending != null

    /** 지금 자동으로 예약할 수 있는 다음 단계(대기 중이면 null). */
    fun nextAutoStep(snapshot: PermissionSnapshot): OnboardingStep? =
        if (pending != null) null else PermissionOnboarding.nextAutoStep(snapshot, attempted)

    /**
     * 자동 실행 1단계 예약 — 대기 중(pending)이면 아무것도 내주지 않는다.
     * 반환: (새 상태, 실행할 단계 또는 null).
     */
    fun launchNext(snapshot: PermissionSnapshot, pauseTick: Int): Pair<AutoOnboardingState, OnboardingStep?> {
        if (pending != null) return this to null
        val step = PermissionOnboarding.nextAutoStep(snapshot, attempted) ?: return this to null
        return copy(
            attempted = attempted + step,
            pending = step,
            pauseTickAtLaunch = pauseTick,
            generation = generation + 1,
        ) to step
    }

    /** 카드 버튼 수동 재시도 — 이미 시도한 단계여도 대기로 잡아 결과를 기다린다. 자동 예약을 대체한다(세대 +1). */
    fun launchManual(step: OnboardingStep, pauseTick: Int): AutoOnboardingState =
        copy(attempted = attempted + step, pending = step, pauseTickAtLaunch = pauseTick, generation = generation + 1)

    /** 권한 대화상자 결과 콜백 — 대기 해제(승인·거부 무관). */
    fun settle(): AutoOnboardingState =
        if (pending == null) this else copy(pending = null, pauseTickAtLaunch = -1, generation = generation + 1)

    /** 지연 뒤 실행 직전 확인 — 예약한 세대 그대로이고 아직 그 단계를 기다리는 중인가. */
    fun isScheduled(gen: Int, step: OnboardingStep): Boolean = generation == gen && pending == step

    /**
     * 앱 복귀(onResume) — 대기 중 단계를 띄운 뒤 실제로 다른 화면에 다녀왔으면(pauseTick 증가)
     * 대기 해제. 아직 아무 화면도 안 띄운 그대로의 onResume 이면 대기 유지.
     */
    fun onAppResumed(pauseTick: Int): AutoOnboardingState =
        if (pending != null && pauseTick > pauseTickAtLaunch) settle() else this

    /** 화면에 강조 표시할 단계 — 대기 중이면 그 단계, 아니면 첫 미승인 단계. */
    fun activeStep(snapshot: PermissionSnapshot): OnboardingStep? =
        pending ?: PermissionOnboarding.nextStep(snapshot)
}
