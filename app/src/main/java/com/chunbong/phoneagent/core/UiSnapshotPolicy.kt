package com.chunbong.phoneagent.core

/**
 * v0.1.9 A24 — UI 에 보여 줄 **한 장의 상태 스냅샷**(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.8 결함: 홈 화면이 `controller.linkState` · `AgentAccessibilityService.isConnected()` · `controller.pairingStatus()`
 * 를 일반 필드에서 직접 읽었다. Compose 상태가 아니고 통지 경로도 `AgentState` 하나뿐이어서,
 *  · WSS 가 CONNECTING → AUTHENTICATED 로 바뀌어도,
 *  · 접근성 서비스가 onUnbind → 재바인딩돼도(같은 AgentState 라면)
 * 화면 문구·「에이전트 켜기」 가능 여부가 갱신되지 않았다.
 *
 * v0.1.9: 컨트롤러가 [UiSnapshot] 하나를 StateFlow 로 내보내고(모든 notifyState·WSS 상태·서비스 연결/해제·페어링 변경에서 publish),
 * Compose 는 그것만 수집한다.
 */
data class UiSnapshot(
    val agent: AgentState = AgentState.OFF,
    /** ReverseWssClient.LinkState 의 이름 (IDLE·CONNECTING·AUTHENTICATED·RECONNECT_WAIT·STOPPED). */
    val link: String = "IDLE",
    val a11yConnected: Boolean = false,
    val pairing: PairingState = PairingState.UNPAIRED,
    /** 접근성 서비스가 마지막으로 끊긴 사유(onUnbind·onDestroy) — 연결되면 null 로 지운다. */
    val lastDisconnect: String? = null,
    /** v0.1.12 — 저전력 대기(ARMED 이면서 active window 밖 · FLAG_KEEP_SCREEN_ON 해제)인가. */
    val standby: Boolean = false,
    /** v0.1.13 — 작업 세션(상시 아일랜드) 진행 중인가 · 정제된 세션 라벨. */
    val sessionActive: Boolean = false,
    val sessionLabel: String = "",
    /** v0.1.13 — 마지막 WSS 끊김 사유(정직한 구분: pong_timeout · replaced · timeout · network_error …). */
    val lastDisconnectReason: String? = null,
    /** v0.2.0 — 지금 「고속 모드」 로 동작하는가(폰 설정 또는 세션 토글) — 홈 화면 표시용. */
    val fastMode: Boolean = false,
    /** v0.2.0 — AccessibilityEvent 스트림(변화 diff 구독)이 켜져 있는가. */
    val streamActive: Boolean = false,
)

object UiSnapshotPolicy {

    /** v0.1.9 A24 — 「에이전트 켜기」 가능: 접근성 서비스가 붙어 있고 페어링 자격 증명이 유효(인증 완료 또는 등록 대기)한가. */
    fun canTurnOn(ui: UiSnapshot): Boolean =
        ui.a11yConnected && (ui.pairing == PairingState.VERIFIED || ui.pairing == PairingState.AWAITING_VERIFY)

    fun linkLabel(link: String): String = when (link) {
        "AUTHENTICATED" -> "연결됨 (아웃바운드 WSS)"
        "CONNECTING" -> "연결 중…"
        "RECONNECT_WAIT" -> "재연결 대기"
        "STOPPED" -> "꺼짐"
        else -> "대기"
    }

    fun a11yLabel(connected: Boolean): String = if (connected) "켜짐" else "꺼짐 — 권한 탭에서 켜세요"

    /** v0.1.13 — 작업 세션 한 줄(홈 화면 표시용): 라벨이 있으면 `작업 중 · 당근 UI 탐색`, 없으면 `작업 중`. */
    fun sessionLabelText(ui: UiSnapshot): String = when {
        !ui.sessionActive -> "없음"
        ui.sessionLabel.isNotBlank() -> "작업 중 · ${ui.sessionLabel}"
        else -> "작업 중"
    }

    /** v0.1.13 — 마지막 WSS 끊김 사유 한 줄(정직한 구분). 없으면 null. */
    fun disconnectReasonLabel(ui: UiSnapshot): String? =
        ui.lastDisconnectReason?.let { "연결 끊김 · ${ActivitySessionPolicy.disconnectReasonText(it)}" }

    /** v0.2.0 — 고속 모드 한 줄(홈 화면 소개용): `켜짐 (리드 80ms)` 또는 `꺼짐 (리드 250ms)`. */
    fun fastModeLabel(ui: UiSnapshot): String = if (ui.fastMode) "켜짐 · 리드 80ms" else "꺼짐 · 리드 250ms"

    /** v0.2.0 — 화면 변화 감시 한 줄. */
    fun streamLabel(ui: UiSnapshot): String = if (ui.streamActive) "구독 중 · 변화 diff 푸시" else "꺼짐"

    /**
     * 서비스가 시스템에 의해 해제(unbind)된 뒤 다시 붙었거나 꺼져 있을 때 보여 줄 안내.
     * 자동 재무장은 하지 않는다 — 폰 ON 스위치를 눌러야 다시 켜진다(사용자 동의 모델).
     */
    fun disconnectNotice(ui: UiSnapshot): String? = when {
        ui.a11yConnected && ui.lastDisconnect != null -> "접근성 서비스가 다시 연결됐어요 — 다시 켜려면 「에이전트 켜기」를 눌러 주세요."
        !ui.a11yConnected && ui.lastDisconnect != null -> "접근성 서비스가 시스템에 의해 해제됐어요 — 설정 → 접근성에서 「폰-에이전트-앱」을 다시 켜 주세요."
        else -> null
    }
}
