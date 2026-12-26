package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.9 ④ — 외부망(LTE/5G) + Tailscale VPN 전환 시 리버스 WSS 재연결 트리거 정책 검증.
 */
class ReconnectTriggerPolicyTest {

    private val wifi = NetworkKey(hasVpn = false, validated = true, transports = 1 shl 0, interfaceName = "wlan0", dnsKey = "192.168.219.1")
    private val lte = NetworkKey(hasVpn = false, validated = true, transports = 1 shl 1, interfaceName = "rmnet_data0", dnsKey = "10.0.0.1")
    private val vpnOverWifi = NetworkKey(hasVpn = true, validated = true, transports = (1 shl 0) or (1 shl 2), interfaceName = "tun0", dnsKey = "100.100.100.100")
    private val vpnOverLte = NetworkKey(hasVpn = true, validated = true, transports = (1 shl 1) or (1 shl 2), interfaceName = "tun0", dnsKey = "100.100.100.100")
    private val vpnUnvalidated = vpnOverLte.copy(validated = false)

    private fun decide(
        event: NetworkChangeEvent,
        previous: NetworkKey?,
        current: NetworkKey?,
        linkAuthenticated: Boolean = true,
        sessionActive: Boolean = true,
        serviceUsable: Boolean = true,
    ) = ReconnectTriggerPolicy.decide(event, previous, current, linkAuthenticated, sessionActive, serviceUsable)

    @Test
    fun sessionIsActiveInEveryArmedFamilyAndConfirmState() {
        assertTrue(ReconnectTriggerPolicy.isSessionActive(AgentState.ARMED))
        assertTrue(ReconnectTriggerPolicy.isSessionActive(AgentState.PREVIEW))
        assertTrue(ReconnectTriggerPolicy.isSessionActive(AgentState.ACTING))
        assertTrue(ReconnectTriggerPolicy.isSessionActive(AgentState.VERIFYING))
        assertTrue(ReconnectTriggerPolicy.isSessionActive(AgentState.CONFIRM))
        assertFalse(ReconnectTriggerPolicy.isSessionActive(AgentState.OFF))
        assertFalse(ReconnectTriggerPolicy.isSessionActive(AgentState.STOPPED))
        assertFalse(ReconnectTriggerPolicy.isSessionActive(AgentState.ARMED_SCREEN_OFF))
        assertFalse(ReconnectTriggerPolicy.isSessionActive(AgentState.PAUSED_LOCKED))
    }

    @Test
    fun inactiveSessionOrUnusableServiceNeverReconnects() {
        for (s in listOf(AgentState.OFF, AgentState.STOPPED, AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED)) {
            assertEquals(
                "state=$s",
                ReconnectAction.NONE,
                decide(NetworkChangeEvent.AVAILABLE, previous = wifi, current = null, sessionActive = ReconnectTriggerPolicy.isSessionActive(s)),
            )
            assertEquals(
                "state=$s",
                ReconnectAction.NONE,
                decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverWifi, current = vpnOverLte, sessionActive = ReconnectTriggerPolicy.isSessionActive(s)),
            )
        }
        // 서비스 해제 중 — 어떤 이벤트도 재연결하지 않는다
        assertEquals(
            ReconnectAction.NONE,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverWifi, current = vpnOverLte, serviceUsable = false),
        )
    }

    @Test
    fun lostNetworkDoesNothingAndWaitsForNextAvailable() {
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.LOST, previous = wifi, current = null))
        // 망 소실 뒤 첫 규칙(validated) — 아직 인증 전이면 지금 붙는다
        assertEquals(ReconnectAction.RECONNECT_NOW, decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = null, current = lte, linkAuthenticated = false))
        // 이미 인증된 상태에서 LOST/CAPS 만 오면 끊지 않는다
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = null, current = lte, linkAuthenticated = true))
    }

    @Test
    fun v012AvailableAlwaysReconnectsImmediatelyEvenAfterLost() {
        // v0.1.12 — onAvailable 는 직전 망 키와 무관하게 즉시 재연결(지수 백오프 초기화는 클라이언트 reconnectNow).
        // 망 소실(LOST) 뒤 previous=null 로 비워진 상태에서도 망이 돌아오면(previous=null) 바로 붙는다.
        assertEquals(ReconnectAction.RECONNECT_NOW, decide(NetworkChangeEvent.AVAILABLE, previous = null, current = null))
        assertEquals(ReconnectAction.RECONNECT_NOW, decide(NetworkChangeEvent.AVAILABLE, previous = wifi, current = null))
        assertEquals(ReconnectAction.RECONNECT_NOW, decide(NetworkChangeEvent.AVAILABLE, previous = vpnOverWifi, current = null, linkAuthenticated = false))
        // 이미 인증된 세션이어도 새 기본망이 올라오면 즉시 재연결 시도
        assertEquals(ReconnectAction.RECONNECT_NOW, decide(NetworkChangeEvent.AVAILABLE, previous = wifi, current = null, linkAuthenticated = true))
        // 세션 비활성·서비스 해제면 AVAILABLE 이어도 NONE
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.AVAILABLE, previous = null, current = null, sessionActive = false))
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.AVAILABLE, previous = null, current = null, serviceUsable = false))
    }

    @Test
    fun tailscaleUnderlyingNetworkSwitchReconnectsEvenWhileAuthenticated() {
        // VPN 이 기본망으로 남은 채 Wi-Fi → LTE (transports 변경)
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverWifi, current = vpnOverLte, linkAuthenticated = true),
        )
        // LTE → Wi-Fi 반대 방향
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverLte, current = vpnOverWifi, linkAuthenticated = true),
        )
        // 비VPN 기본망 변경
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = wifi, current = lte, linkAuthenticated = true),
        )
        // VPN 이 새로 붙음(hasVpn 변경) — 유효할 때 재연결
        val noVpn = wifi.copy(hasVpn = false)
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = noVpn, current = vpnOverWifi.copy(transports = 1 shl 0), linkAuthenticated = false),
        )
    }

    @Test
    fun transportChangeWithoutValidationWaits() {
        assertEquals(
            ReconnectAction.NONE,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverWifi, current = vpnUnvalidated, linkAuthenticated = false),
        )
    }

    @Test
    fun validatedBecomingTrueTriggersOnlyWhenNotAuthenticated() {
        // backoff 대기 중 validated 가 살아나면 즉시(30초 건너뜀)
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnUnvalidated, current = vpnOverLte, linkAuthenticated = false),
        )
        // 이미 인증된 정상 소켓은 건드리지 않는다
        assertEquals(
            ReconnectAction.NONE,
            decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnUnvalidated, current = vpnOverLte, linkAuthenticated = true),
        )
    }

    @Test
    fun linkPropertiesPathChangeReconnectsOnlyWhenSomethingWasKnown() {
        // 인터페이스 변경
        val otherIface = vpnOverWifi.copy(interfaceName = "tun1")
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.LINK_PROPERTIES_CHANGED, previous = vpnOverWifi, current = otherIface, linkAuthenticated = true),
        )
        // DNS 변경(Tailscale 재접속으로 MagicDNS 서버 교체)
        val otherDns = vpnOverWifi.copy(dnsKey = "100.100.100.101")
        assertEquals(
            ReconnectAction.RECONNECT_NOW,
            decide(NetworkChangeEvent.LINK_PROPERTIES_CHANGED, previous = vpnOverWifi, current = otherDns, linkAuthenticated = true),
        )
        // 아직 경로를 모르던 첫 LINK 이벤트(interface/dns 가 비어 있던 키) → 부가 정보만 채워진 것 → 없음
        val firstLink = NetworkKey(hasVpn = true, validated = true, transports = (1 shl 0) or (1 shl 2), interfaceName = "tun0", dnsKey = "100.100.100.100")
        val noPathYet = firstLink.copy(interfaceName = "", dnsKey = "")
        assertEquals(
            ReconnectAction.NONE,
            decide(NetworkChangeEvent.LINK_PROPERTIES_CHANGED, previous = noPathYet, current = firstLink, linkAuthenticated = true),
        )
    }

    @Test
    fun identicalKeyNeverReconnects() {
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = vpnOverWifi, current = vpnOverWifi))
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.LINK_PROPERTIES_CHANGED, previous = vpnOverWifi, current = vpnOverWifi))
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = wifi, current = wifi, linkAuthenticated = false))
        assertEquals(ReconnectAction.NONE, decide(NetworkChangeEvent.CAPABILITIES_CHANGED, previous = wifi, current = null))
    }
}
