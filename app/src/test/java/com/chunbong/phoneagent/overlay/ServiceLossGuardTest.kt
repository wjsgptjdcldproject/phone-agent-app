package com.chunbong.phoneagent.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.5 F-B — 접근성 서비스 해제(onUnbind) 시 오버레이 안전 정책(순수 로직).
 * 실기기 QA 23:45·23:46·23:47 크래시: onUnbind → stopAll → island STOP 표시 addView → BadTokenException.
 */
class ServiceLossGuardTest {

    @Test
    fun addOverlayAllowedOnlyWhenServiceUsableAndWindowAllowed() {
        assertTrue(ServiceLossGuard.mayAddOverlay(serviceUsable = true, windowAddAllowed = true))
        // 해제 중인 서비스 — 창 추가 금지
        assertFalse(ServiceLossGuard.mayAddOverlay(serviceUsable = false, windowAddAllowed = true))
        // 이미 해제된 컨트롤러 — 창 추가 금지
        assertFalse(ServiceLossGuard.mayAddOverlay(serviceUsable = true, windowAddAllowed = false))
        assertFalse(ServiceLossGuard.mayAddOverlay(serviceUsable = false, windowAddAllowed = false))
    }

    @Test
    fun stoppedIslandIsSuppressedOnServiceLostPath() {
        // onUnbind → onAccessibilityDisconnected → stopAll(notifyIsland=false): STOP 알약 addView 0
        assertFalse(ServiceLossGuard.shouldShowStoppedIsland(fromServiceLost = true, serviceUsable = true))
        assertFalse(ServiceLossGuard.shouldShowStoppedIsland(fromServiceLost = true, serviceUsable = false))
    }

    @Test
    fun stoppedIslandStillShowsOnNormalStopWhileServiceIsUsable() {
        // STOP 버튼·알림·타일·원격 stop — 서비스가 살아 있을 때만 STOP 알약 표시
        assertTrue(ServiceLossGuard.shouldShowStoppedIsland(fromServiceLost = false, serviceUsable = true))
        // 서비스가 이미 무효화됐다면 알약을 새로 띄우지 않는다
        assertFalse(ServiceLossGuard.shouldShowStoppedIsland(fromServiceLost = false, serviceUsable = false))
    }

    @Test
    fun serviceIsNotUsableWhileUnbindingOrOnceInstanceIsCleared() {
        assertTrue(ServiceLossGuard.isServiceUsable(instancePresent = true, isUnbinding = false))
        // onUnbind 진입 즉시 isUnbinding=true — 이후 어떤 경로도 addView 금지
        assertFalse(ServiceLossGuard.isServiceUsable(instancePresent = true, isUnbinding = true))
        // instance=null 정리 뒤
        assertFalse(ServiceLossGuard.isServiceUsable(instancePresent = false, isUnbinding = false))
        assertFalse(ServiceLossGuard.isServiceUsable(instancePresent = false, isUnbinding = true))
    }
}
