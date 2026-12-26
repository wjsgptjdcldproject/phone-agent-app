package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.1.10 V19-F3 — A24 부분 FAIL 회귀 방지.
 *
 * v0.1.9: AgentAccessibilityService.onUnbind 이 `reportDisconnected("onUnbind")` 를 `instance = null` **보다 먼저**
 * 불렀다. 컨트롤러 `publishUi` 는 `AgentAccessibilityService.isConnected()`(= instance != null)를 읽으므로
 * OFF 상태에서 접근성 서비스를 해제하면 스냅샷이 `a11yConnected = true` 로 남았다 →
 * 홈이 「접근성 켜짐 · 다시 연결됐어요 · 「에이전트 켜기」 가능」으로 거짓 표시.
 * v0.1.10: instance 를 먼저 비우고 통지(→ 해제 끝 publishUi/notifyState 가 꺼짐 상태를 발행).
 */
class UnbindDisconnectRegressionTest {

    /** AgentAccessibilityService.isConnected() = (instance != null). */
    private fun isConnected(instance: String?): Boolean = instance != null

    @Test
    fun regression_unbindPublishesA11yDisconnectedHomeState() {
        // v0.1.10 실행 순서 모델:
        //   onUnbind: isUnbinding=true → (instance === this) instance=null → reportDisconnected("onUnbind")
        //     → controller.onAccessibilityDisconnected → … → service=null → notifyState()→publishUi()
        var instance: String? = "svc"
        // onUnbind — reportDisconnected 앞에서 비운다
        instance = null
        // controller.onAccessibilityDisconnected("onUnbind") 가 발행하는 스냅샷
        val published = UiSnapshot(
            agent = AgentState.OFF,
            link = "IDLE",
            a11yConnected = isConnected(instance),
            pairing = PairingState.VERIFIED,
            lastDisconnect = "onUnbind",
        )

        assertFalse("해제 직후 스냅샷은 접근성 꺼짐이어야 한다", published.a11yConnected)
        assertEquals("꺼짐 — 권한 탭에서 켜세요", UiSnapshotPolicy.a11yLabel(published.a11yConnected))
        val notice = UiSnapshotPolicy.disconnectNotice(published)
        assertNotNull(notice)
        assertTrue(notice!!.contains("시스템에 의해 해제됐어요"))
        assertFalse("접근성 꺼짐 상태에서 「에이전트 켜기」가 가능으로 보이면 안 된다", UiSnapshotPolicy.canTurnOn(published))
    }

    @Test
    fun source_onUnbindAndOnDestroyClearInstanceBeforeReportDisconnected() {
        val src = File("src/main/java/com/chunbong/phoneagent/service/AgentAccessibilityService.kt").readText()

        val onUnbind = src.substringAfter("override fun onUnbind(").substringBefore("override fun onDestroy(")
        val unbindClear = onUnbind.indexOf("instance === this) instance = null")
        val unbindReport = onUnbind.indexOf("reportDisconnected(\"onUnbind\")")
        assertTrue("onUnbind: instance 해제 문이 있어야 한다", unbindClear >= 0)
        assertTrue("onUnbind: reportDisconnected 가 있어야 한다", unbindReport >= 0)
        assertTrue("onUnbind: instance = null 이 reportDisconnected 보다 먼저여야 한다", unbindClear < unbindReport)

        val onDestroy = src.substringAfter("override fun onDestroy(").substringBefore("private fun reportDisconnected(")
        val destroyClear = onDestroy.indexOf("instance === this) instance = null")
        val destroyReport = onDestroy.indexOf("reportDisconnected(\"onDestroy\")")
        assertTrue("onDestroy: instance 해제 문이 있어야 한다", destroyClear >= 0)
        assertTrue("onDestroy: reportDisconnected 가 있어야 한다", destroyReport >= 0)
        assertTrue("onDestroy: instance = null 이 reportDisconnected 보다 먼저여야 한다", destroyClear < destroyReport)
    }

    @Test
    fun source_controllerPublishesUiAfterClearingServiceOnDisconnect() {
        val src = File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()
        val body = src.substringAfter("fun onAccessibilityDisconnected(").substringBefore("fun onGeometryChanged(")
        val serviceNull = body.indexOf("service = null")
        assertTrue("onAccessibilityDisconnected 안에 service = null 이 있어야 한다", serviceNull >= 0)
        val tail = body.substring(serviceNull)
        assertTrue(
            "해제 끝(service = null 뒤)에 publishUi() 로 이어지는 notifyState() 가 있어야 한다",
            tail.contains("notifyState()") && src.substringAfter("private fun notifyState()").substringBefore("private fun publishUi()").contains("publishUi()"),
        )
        // notifyState() 는 마지막에 있다 — 그 뒤에 다른 상태 변경이 없어야 스냅샷이 최종 상태를 담는다
        assertTrue(tail.trimEnd().endsWith("notifyState()\n    }"))
    }
}
