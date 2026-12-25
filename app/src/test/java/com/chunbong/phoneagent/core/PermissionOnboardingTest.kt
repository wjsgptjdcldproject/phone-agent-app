package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.1.3 — 설치 후 첫 로딩 자동 권한 온보딩 순서·문구 검증(순수 로직). */
class PermissionOnboardingTest {

    @Test
    fun orderIsNotificationsThenCameraThenBatteryThenAccessibility() {
        assertEquals(
            listOf(
                OnboardingStep.NOTIFICATIONS,
                OnboardingStep.CAMERA,
                OnboardingStep.BATTERY_OPTIMIZATION,
                OnboardingStep.ACCESSIBILITY,
            ),
            PermissionOnboarding.ORDER,
        )
        assertEquals(4, PermissionOnboarding.TOTAL)
        assertEquals(listOf(1, 2, 3, 4), PermissionOnboarding.ORDER.map { PermissionOnboarding.stepNumber(it) })
    }

    @Test
    fun nextStepFollowsTheRequiredOrder() {
        assertEquals(OnboardingStep.NOTIFICATIONS, PermissionOnboarding.nextStep(PermissionSnapshot.NONE))
        assertEquals(OnboardingStep.CAMERA, PermissionOnboarding.nextStep(PermissionSnapshot(notifications = true)))
        assertEquals(
            OnboardingStep.BATTERY_OPTIMIZATION,
            PermissionOnboarding.nextStep(PermissionSnapshot(notifications = true, camera = true)),
        )
        assertEquals(
            OnboardingStep.ACCESSIBILITY,
            PermissionOnboarding.nextStep(PermissionSnapshot(notifications = true, camera = true, batteryExemption = true)),
        )
        assertNull(PermissionOnboarding.nextStep(PermissionSnapshot.ALL_GRANTED))
    }

    @Test
    fun aLaterGrantDoesNotSkipAnEarlierMissingStep() {
        // 카메라만 승인돼 있어도 알림이 먼저다 — 순서를 건너뛰지 않는다.
        val onlyCamera = PermissionSnapshot(camera = true, batteryExemption = true, accessibility = true)
        assertEquals(OnboardingStep.NOTIFICATIONS, PermissionOnboarding.nextStep(onlyCamera))
        assertEquals(listOf(OnboardingStep.NOTIFICATIONS), PermissionOnboarding.missingSteps(onlyCamera))

        // 중간(카메라)만 빠진 경우
        val missingCamera = PermissionSnapshot(notifications = true, camera = false, batteryExemption = true, accessibility = true)
        assertEquals(OnboardingStep.CAMERA, PermissionOnboarding.nextStep(missingCamera))
        assertEquals(listOf(OnboardingStep.CAMERA), PermissionOnboarding.missingSteps(missingCamera))
    }

    @Test
    fun nextAutoStepSkipsAlreadyAttemptedDeniedStepAndRequestsTheRestInOrder() {
        // 알림을 거부(시도됨)해도 카메라·배터리·접근성을 순서대로 계속 자동 요청한다.
        val deniedNotifications = PermissionSnapshot(notifications = false)
        val triedNotifications = setOf(OnboardingStep.NOTIFICATIONS)
        assertEquals(OnboardingStep.CAMERA, PermissionOnboarding.nextAutoStep(deniedNotifications, triedNotifications))
        assertEquals(OnboardingStep.NOTIFICATIONS, PermissionOnboarding.nextStep(deniedNotifications)) // 표시상 첫 미승인은 알림
        assertEquals(
            OnboardingStep.BATTERY_OPTIMIZATION,
            PermissionOnboarding.nextAutoStep(deniedNotifications, triedNotifications + OnboardingStep.CAMERA),
        )
        assertEquals(
            OnboardingStep.ACCESSIBILITY,
            PermissionOnboarding.nextAutoStep(deniedNotifications, triedNotifications + OnboardingStep.CAMERA + OnboardingStep.BATTERY_OPTIMIZATION),
        )
        // 모두 시도했으면 자동 재시도 없음(무한 반복 금지) — null
        assertNull(PermissionOnboarding.nextAutoStep(deniedNotifications, PermissionOnboarding.ORDER.toSet()))
        // 전부 승인되면 자동 요청할 단계 없음
        assertNull(PermissionOnboarding.nextAutoStep(PermissionSnapshot.ALL_GRANTED, emptySet()))
        // 승인된 단계는 건너뛴다
        assertEquals(
            OnboardingStep.BATTERY_OPTIMIZATION,
            PermissionOnboarding.nextAutoStep(
                PermissionSnapshot(notifications = true, camera = true),
                setOf(OnboardingStep.NOTIFICATIONS, OnboardingStep.CAMERA),
            ),
        )
    }

    @Test
    fun countsAndAllGrantedReflectEveryStep() {
        assertFalse(PermissionSnapshot.NONE.allGranted)
        assertEquals(4, PermissionSnapshot.NONE.missingCount)
        assertEquals(0, PermissionSnapshot.NONE.grantedCount)

        val three = PermissionSnapshot(notifications = true, camera = true, batteryExemption = true)
        assertFalse(three.allGranted)
        assertEquals(1, three.missingCount)
        assertEquals(3, three.grantedCount)

        assertTrue(PermissionSnapshot.ALL_GRANTED.allGranted)
        assertEquals(0, PermissionSnapshot.ALL_GRANTED.missingCount)
        assertEquals(4, PermissionSnapshot.ALL_GRANTED.grantedCount)
    }

    @Test
    fun everyStepHasUniqueKeyAndNonBlankGuidance() {
        assertEquals(4, PermissionOnboarding.ORDER.map { it.key }.toSet().size)
        PermissionOnboarding.ORDER.forEach { step ->
            assertTrue(PermissionOnboarding.title(step).isNotBlank())
            assertTrue(PermissionOnboarding.body(step).isNotBlank())
            assertTrue(PermissionOnboarding.actionLabel(step).isNotBlank())
            assertTrue(step.label.isNotBlank())
        }
        // 접근성 안내에는 별도 오버레이 권한(SYSTEM_ALERT_WINDOW)이 필요 없다는 문구를 유지한다.
        assertTrue(PermissionOnboarding.body(OnboardingStep.ACCESSIBILITY).contains("SYSTEM_ALERT_WINDOW"))
        // 배터리 단계는 시스템 최적화 예외 요청임을 문구로 명시한다.
        assertTrue(PermissionOnboarding.body(OnboardingStep.BATTERY_OPTIMIZATION).contains("절전"))
    }

    // ------------------------------------------------------------ v0.1.4 자동 온보딩 상태
    @Test
    fun autoOnboardingLaunchesOnlyOneStepAtATime() {
        var st = AutoOnboardingState()
        // 1) 첫 예약 — 알림 1개만
        val (s1, first) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertEquals(OnboardingStep.NOTIFICATIONS, first)
        assertEquals(OnboardingStep.NOTIFICATIONS, s1.pending)
        // 2) 대기 중에는 결과를 기다린다 — 다음 단계를 연달아 내주지 않는다(v0.1.3 연쇄 실행 회귀 방지)
        val (s2, second) = s1.launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertNull(second)
        assertEquals(s1, s2)
        assertNull(s1.nextAutoStep(PermissionSnapshot.NONE))
        // 3) 아무 화면도 안 띄운 onResume(pauseTick 그대로)은 대기를 풀지 않는다
        assertEquals(s1, s1.onAppResumed(pauseTick = 0))
        assertEquals(OnboardingStep.NOTIFICATIONS, s1.pending)
        // 4) 권한 대화상자가 뜨며 pauseTick 증가 → 복귀하면 대기 해제
        val resumed = s1.onAppResumed(pauseTick = 1)
        assertNull(resumed.pending)
        assertEquals(OnboardingStep.NOTIFICATIONS, resumed.activeStep(PermissionSnapshot.NONE)) // 거부 시 표시 강조는 첫 미승인
        // 5) 이제야 다음 단계(카메라)를 예약한다
        val (s3, third) = resumed.launchNext(PermissionSnapshot.NONE, pauseTick = 1)
        assertEquals(OnboardingStep.CAMERA, third)
        assertEquals(OnboardingStep.CAMERA, s3.pending)
    }

    @Test
    fun autoOnboardingSkipsAlreadyGrantedSteps() {
        val st = AutoOnboardingState()
        // 알림·카메라가 이미 승인돼 있으면 배터리부터
        val (s1, step) = st.launchNext(PermissionSnapshot(notifications = true, camera = true), pauseTick = 0)
        assertEquals(OnboardingStep.BATTERY_OPTIMIZATION, step)
        // 배터리도 승인돼 있으면 접근성부터
        val (s2, step2) = AutoOnboardingState().launchNext(
            PermissionSnapshot(notifications = true, camera = true, batteryExemption = true), pauseTick = 0,
        )
        assertEquals(OnboardingStep.ACCESSIBILITY, step2)
        assertEquals(OnboardingStep.ACCESSIBILITY, s2.pending)
        // 일부 승인(snapshot)은 attempted 에 넣지 않는다 — 권한 회수 시 다시 요청 가능
        assertFalse(s1.attempted.contains(OnboardingStep.NOTIFICATIONS))
    }

    @Test
    fun autoOnboardingSkipsDeniedStepAndContinuesInOrder() {
        var st = AutoOnboardingState()
        // 알림 대화상자 → 거부(콜백 settle)
        val (a, first) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertEquals(OnboardingStep.NOTIFICATIONS, first)
        st = a.settle()
        assertNull(st.pending)
        // 거부된 알림은 다시 자동 요청하지 않고 카메라로 넘어간다
        val (b, second) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 1)
        assertEquals(OnboardingStep.CAMERA, second)
        // 카메라: 시스템 설정에 다녀왔다(pauseTick 1 → 2)고 해도 여전히 미승인이면 접근성 아님 — 배터리로
        st = b.onAppResumed(pauseTick = 2)
        val (c, third) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 2)
        assertEquals(OnboardingStep.BATTERY_OPTIMIZATION, third)
        // 배터리 허용됨
        val grantedBattery = PermissionSnapshot(batteryExemption = true)
        st = c.settle()
        val (d, fourth) = st.launchNext(grantedBattery, pauseTick = 3)
        assertEquals(OnboardingStep.ACCESSIBILITY, fourth)
        // 접근성까지 다녀온 뒤 — 모든 단계 시도됨 → 자동 요청 없음(무한 반복 금지)
        st = d.onAppResumed(pauseTick = 4)
        val (e, fifth) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 4)
        assertNull(fifth)
        assertEquals(OnboardingStep.NOTIFICATIONS, e.activeStep(PermissionSnapshot.NONE))
    }

    @Test
    fun autoOnboardingStopsWhenEverythingIsGranted() {
        val st = AutoOnboardingState(attempted = setOf(OnboardingStep.NOTIFICATIONS, OnboardingStep.CAMERA))
        val (_, step) = st.launchNext(PermissionSnapshot.ALL_GRANTED, pauseTick = 0)
        assertNull(step)
        assertNull(st.activeStep(PermissionSnapshot.ALL_GRANTED))
        assertNull(AutoOnboardingState().launchNext(PermissionSnapshot.ALL_GRANTED, pauseTick = 0).second)
    }

    @Test
    fun manualRetryGrabsPendingAndSettles() {
        // 자동 대기 중이 아닐 때 수동 버튼으로 거부한 단계를 다시 시도
        val st = AutoOnboardingState(attempted = PermissionOnboarding.ORDER.toSet())
        val manual = st.launchManual(OnboardingStep.CAMERA, pauseTick = 5)
        assertEquals(OnboardingStep.CAMERA, manual.pending)
        // 수동 실행 중에는 자동 예약이 끼어들지 않는다
        assertNull(manual.launchNext(PermissionSnapshot.NONE, pauseTick = 5).second)
        // 화면을 다녀오면(pauseTick 5 → 6) 대기 해제
        val resumed = manual.onAppResumed(pauseTick = 6)
        assertNull(resumed.pending)
        // 대화상자 결과 콜백으로도 해제된다(이미 대기 없음 → 그대로)
        assertEquals(resumed, resumed.settle())
    }
}
