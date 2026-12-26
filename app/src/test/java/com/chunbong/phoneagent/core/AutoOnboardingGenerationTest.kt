package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.9 A25 — 자동 온보딩 예약 세대(gen) — 350ms 지연 중 수동 탭·콜백이 예약을 대체하면 그 예약은 버려진다.
 */
class AutoOnboardingGenerationTest {

    @Test
    fun manualTapDuringDelaySupersedesThePendingAutoRun() {
        val (scheduled, step) = AutoOnboardingState().launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertEquals(OnboardingStep.NOTIFICATIONS, step)
        val gen = scheduled.generation
        assertTrue(scheduled.isScheduled(gen, step!!))
        assertTrue(scheduled.busy)

        // 350ms 지연 중 사용자가 「카메라 허용」을 수동 탭
        val manual = scheduled.launchManual(OnboardingStep.CAMERA, pauseTick = 0)
        assertFalse("이전 예약은 무효", manual.isScheduled(gen, step))
        assertTrue(manual.isScheduled(manual.generation, OnboardingStep.CAMERA))
        assertEquals(OnboardingStep.CAMERA, manual.pending)

        // 지연 뒤 자동 예약은 실행되지 않는다 — 세대가 달라 isScheduled=false
        assertEquals(gen + 1, manual.generation)
    }

    @Test
    fun settleAndResumeInvalidateTheAutoReservation() {
        val (scheduled, step) = AutoOnboardingState().launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        val gen = scheduled.generation

        // 결과 콜백으로 먼저 해제됨 → 같은 세대의 지연 예약은 버려진다
        val settled = scheduled.settle()
        assertFalse(settled.isScheduled(gen, step!!))
        assertFalse(settled.busy)

        // 화면을 다녀와(onAppResumed) 해제된 경우도 마찬가지
        val resumed = scheduled.onAppResumed(pauseTick = 1)
        assertFalse(resumed.isScheduled(gen, step))
    }

    @Test
    fun generationIncrementsOnEveryReservationAndRelease() {
        var st = AutoOnboardingState()
        assertEquals(0, st.generation)

        val (a, step) = st.launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertEquals(1, a.generation)
        // 대기 중에는 새 자동 예약 없음(세대도 그대로)
        val (blocked, none) = a.launchNext(PermissionSnapshot.NONE, pauseTick = 0)
        assertEquals(a, blocked)
        assertEquals(null, none)

        val settled = a.settle()
        assertEquals(2, settled.generation)
        // 이미 대기 없음 → settle 은 no-op(세대 불변)
        assertEquals(settled, settled.settle())

        val (b, nextStep) = settled.launchNext(PermissionSnapshot.NONE, pauseTick = 2)
        assertEquals(OnboardingStep.CAMERA, nextStep)
        assertEquals(3, b.generation)
        assertEquals(OnboardingStep.NOTIFICATIONS, step)
    }

    @Test
    fun backgroundRestrictedBlocksBatteryStepEvenWithExemption() {
        val exempt = PermissionSnapshot(
            notifications = true, camera = true, batteryExemption = true, accessibility = true,
        )
        assertTrue(exempt.isGranted(OnboardingStep.BATTERY_OPTIMIZATION))
        assertTrue(exempt.allGranted)

        // v0.1.9 ⑥ — One UI 「백그라운드 사용 제한」이 걸리면 배터리 단계는 아직 미완료
        val restricted = exempt.copy(backgroundRestricted = true)
        assertFalse(restricted.isGranted(OnboardingStep.BATTERY_OPTIMIZATION))
        assertFalse(restricted.allGranted)
        assertEquals(OnboardingStep.BATTERY_OPTIMIZATION, PermissionOnboarding.nextAutoStep(restricted, setOf(OnboardingStep.NOTIFICATIONS, OnboardingStep.CAMERA)))
        assertEquals(1, restricted.missingCount)
    }
}
