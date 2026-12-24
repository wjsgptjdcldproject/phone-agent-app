package com.chunbong.phoneagent.net

import com.chunbong.phoneagent.core.Guardrails

/**
 * 메인 PC 브리지 규격(확정) — 폰은 **아웃바운드 리버스 WSS** 클라이언트만 된다(리스닝 소켓 0).
 * 1차 제어 주체 = 메인 PC `DESKTOP-PN4EJCQ` (Tailscale tailnet `tail829baf.ts.net`, MagicDNS).
 *
 * 브리지 쪽 규칙(로컬 API):
 *  · 리스닝은 Tailscale 인터페이스 주소에만(0.0.0.0·LAN·:: 금지)
 *  · 로컬 제어 API 는 127.0.0.1 + 별도 256bit 로컬 토큰(전용 실행기 `phone-agent-exec` 만 보유)
 *  · Cloudflare 터널 헤더(`CF-Connecting-IP`·`CF-Ray`)가 붙은 요청과 비루프백 요청은 전부 거부
 *  · 명령 큐 없음 · 결과 불명 변이 자동 재전송 금지
 */
object PcBridgeSpec {
    const val HOST = "desktop-pn4ejcq.tail829baf.ts.net"
    const val DEFAULT_PORT = 8443
    const val WS_PATH = "/ws"
    const val PROTOCOL_VERSION = 1
    const val TLS_DNS_SAN = HOST

    /** 브리지 로컬 API(127.0.0.1) — 전용 실행기만 호출. */
    const val LOCAL_API_HOST = "127.0.0.1"
    const val LOCAL_API_PORT = 18765
    const val LOCAL_TOKEN_BYTES = 32 // 256bit
    const val LOCAL_TOKEN_ENV = "PHONE_AGENT_LOCAL_TOKEN_FILE"

    /** 이 헤더가 하나라도 있으면 터널 경유 요청 → 거부. */
    val TUNNEL_HEADERS: Set<String> = setOf("cf-connecting-ip", "cf-ray")

    fun wsUrl(port: Int = DEFAULT_PORT): String = "wss://$HOST:$port$WS_PATH"

    /** IP 직접 접속 금지 — MagicDNS 호스트명만 쓴다. 대소문자 무시 완전 일치. */
    fun isAllowedHost(host: String?): Boolean = host != null && host.equals(HOST, ignoreCase = true)

    fun isLoopbackHost(host: String?): Boolean =
        host == LOCAL_API_HOST || host.equals("localhost", ignoreCase = true) || host == "::1"

    /** 헤더 이름 대소문자 무시 — 터널 헤더가 하나라도 있으면 true. */
    fun hasTunnelHeaders(headerNames: Collection<String>): Boolean =
        headerNames.any { it.trim().lowercase() in TUNNEL_HEADERS }

    /** 로컬 API 요청 허용 판정: 루프백 + 터널 헤더 없음 + 유효한 로컬 토큰. */
    fun isLocalApiRequestAllowed(
        remoteHost: String?,
        headerNames: Collection<String>,
        presentedToken: String?,
        expectedToken: String,
    ): Boolean {
        if (!isLoopbackHost(remoteHost)) return false
        if (hasTunnelHeaders(headerNames)) return false
        if (presentedToken.isNullOrEmpty() || expectedToken.isEmpty()) return false
        return constantTimeEquals(presentedToken, expectedToken)
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        val x = a.toByteArray(Charsets.UTF_8)
        val y = b.toByteArray(Charsets.UTF_8)
        if (x.size != y.size) return false
        var diff = 0
        for (i in x.indices) diff = diff or (x[i].toInt() xor y[i].toInt())
        return diff == 0
    }

    fun nextBackoffSeconds(attempt: Int): Int = Guardrails.nextBackoffSeconds(attempt)
}
