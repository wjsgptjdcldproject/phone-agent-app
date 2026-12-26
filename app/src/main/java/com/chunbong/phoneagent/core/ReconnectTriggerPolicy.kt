package com.chunbong.phoneagent.core

/**
 * v0.1.9 — 외부망(LTE/5G) + Tailscale VPN 경유 아웃바운드 리버스 WSS **재연결 트리거 정책**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.8 결함:
 *  · `registerDefaultNetworkCallback` 의 `onAvailable` 하나만 보고, 그마저도 `state == ARMED` 일 때만 `reconnectNow()` 를 불렀다.
 *  · VPN(Tailscale)이 기본 네트워크로 남은 채 물리망(LTE↔Wi-Fi)이 바뀌면 기본 망 핸들이 그대로라 `onAvailable` 이 오지 않는다 —
 *    하위 망 변화는 `onCapabilitiesChanged`(transports) / `onLinkPropertiesChanged`(interface·DNS) 로만 온다.
 *    그동안 죽은 소켓을 heartbeat 실패(30초)까지 끌고 가 재연결이 최대 30~60초 늦어졌다.
 *  · PREVIEW·ACTING·VERIFYING·CONFIRM(동작·승인 중)에는 조건이 걸리지 않아 망이 돌아와도 backoff 만큼 기다렸다.
 *  · `onLost` 는 보지 않았고, 이미 인증된 정상 소켓도 `onAvailable` 만 오면 무조건 끊었다.
 *
 * v0.1.9 해석: 네트워크 이벤트를 **불변 키([NetworkKey])** 의 변경으로 판정한다.
 *  · 기본 네트워크가 새로 바뀌면(`AVAILABLE` with previous) → 즉시 재연결.
 *  · VPN 아래 물리망 교체(transports/`hasVpn` 변경)나 경로 변경(interface·DNS)이 **유효망(validated)** 일 때 → 즉시 재연결.
 *  · 첫 관측 또는 검증(false→true)이 생겼는데 아직 인증 전이면 → 즉시 재연결(백오프 30초 건너뜀).
 *  · 망 소실(`LOST`) → 아무것도 하지 않는다(다음 AVAILABLE·CAPS 에서 처리).
 *  · 세션 비활성(OFF·STOPPED·화면 꺼짐 대기·잠금 대기) 또는 서비스 사용 불가 → 항상 NONE.
 *
 * v0.1.12 — **`onAvailable` 은 언제나 즉시 재연결(백오프 초기화)**:
 *  · v0.1.9 는 직전 망 키가 있을 때만(previous != null) AVAILABLE 에서 재연결했다 → 망 소실(LOST) 뒤
 *    previous 가 null 로 비워진 상태에서 망이 돌아오면 AVAILABLE 이 아무것도 하지 않아 백오프(최대 30초)를 기다렸다.
 *  · 이제 세션이 살아 있으면 직전 키와 무관하게 AVAILABLE → RECONNECT_NOW (ReverseWssClient.doReconnectNow 가
 *    시도 횟수 attempt=0 으로 지수 백오프를 초기화하고 새 소켓을 연다).
 */
enum class NetworkChangeEvent { AVAILABLE, CAPABILITIES_CHANGED, LINK_PROPERTIES_CHANGED, LOST }

/**
 * 네트워크 관측 키(불변 스냅샷). `transports` 는 관심 전송 계층 비트마스크, `dnsKey` 는 정렬·결합한 DNS 목록 해시.
 */
data class NetworkKey(
    val hasVpn: Boolean,
    val validated: Boolean,
    val transports: Int,
    val interfaceName: String = "",
    val dnsKey: String = "",
)

enum class ReconnectAction { NONE, RECONNECT_NOW }

object ReconnectTriggerPolicy {

    /** 세션이 살아 있는(소켓을 유지·재연결해야 하는) 상태인가 — 화면 꺼짐 대기·잠금 대기·OFF·STOPPED 는 아니다. */
    fun isSessionActive(state: AgentState): Boolean = when (state) {
        AgentState.OFF,
        AgentState.STOPPED,
        AgentState.ARMED_SCREEN_OFF,
        AgentState.PAUSED_LOCKED -> false

        AgentState.ARMED,
        AgentState.PREVIEW,
        AgentState.ACTING,
        AgentState.VERIFYING,
        AgentState.CONFIRM -> true
    }

    /**
     * @param previous 직전까지 보관한 키(망 소실·최초에는 null)
     * @param current 이번 이벤트로 계산한 키(LOST·AVAILABLE 처럼 키를 모르는 이벤트는 null)
     * @param linkAuthenticated 지금 연결이 hello 인증까지 끝난 상태인가
     * @param sessionActive [isSessionActive]
     * @param serviceUsable 접근성 서비스가 살아 있고 해제 중이 아닌가
     */
    fun decide(
        event: NetworkChangeEvent,
        previous: NetworkKey?,
        current: NetworkKey?,
        linkAuthenticated: Boolean,
        sessionActive: Boolean,
        serviceUsable: Boolean,
    ): ReconnectAction {
        if (!sessionActive || !serviceUsable) return ReconnectAction.NONE
        when (event) {
            NetworkChangeEvent.LOST -> return ReconnectAction.NONE
            // v0.1.12 — 기본 네트워크가 (다시) 사용 가능해짐 → 직전 망 키와 무관하게 즉시 재연결 · 지수 백오프 초기화.
            NetworkChangeEvent.AVAILABLE -> return ReconnectAction.RECONNECT_NOW
            NetworkChangeEvent.CAPABILITIES_CHANGED,
            NetworkChangeEvent.LINK_PROPERTIES_CHANGED -> Unit
        }
        val cur = current ?: return ReconnectAction.NONE
        if (previous == null) {
            // 첫 관측 — 유효망이 확인됐고 아직 인증 전이면 지금 붙는다(백오프 건너뜀).
            return if (cur.validated && !linkAuthenticated) ReconnectAction.RECONNECT_NOW else ReconnectAction.NONE
        }
        if (previous == cur) return ReconnectAction.NONE
        val transportChanged = previous.transports != cur.transports || previous.hasVpn != cur.hasVpn
        val pathChanged = (previous.interfaceName.isNotEmpty() && previous.interfaceName != cur.interfaceName) ||
            (previous.dnsKey.isNotEmpty() && previous.dnsKey != cur.dnsKey)
        if (transportChanged || pathChanged) {
            return if (cur.validated) ReconnectAction.RECONNECT_NOW else ReconnectAction.NONE
        }
        // 검증 상태 변화 — 유효해졌는데 아직 인증 전이면 재연결 기회.
        if (!previous.validated && cur.validated) {
            return if (!linkAuthenticated) ReconnectAction.RECONNECT_NOW else ReconnectAction.NONE
        }
        return ReconnectAction.NONE
    }
}
