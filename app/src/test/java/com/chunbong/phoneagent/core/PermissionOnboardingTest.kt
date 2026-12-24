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
}
