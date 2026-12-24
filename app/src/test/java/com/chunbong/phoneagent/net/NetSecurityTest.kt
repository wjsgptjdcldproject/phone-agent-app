package com.chunbong.phoneagent.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PcBridgeSpec · PairingPayload · TlsPin · AuthGate · ReplayGuard 검증. */
class NetSecurityTest {

    private val fp = "a".repeat(64)
    private val code = "AB12CD"
    private val nowSec = 1_800_000_000L

    private fun payload(expiresAt: Long = nowSec + 120) =
        PairingPayload(1, PcBridgeSpec.HOST, 8443, fp, code, expiresAt)

    @Test
    fun bridgeSpecUsesMagicDnsHostOnlyAndRejectsIpOrTunnel() {
        assertEquals("desktop-pn4ejcq.tail829baf.ts.net", PcBridgeSpec.HOST)
        assertEquals("wss://desktop-pn4ejcq.tail829baf.ts.net:8443/ws", PcBridgeSpec.wsUrl())
        assertTrue(PcBridgeSpec.isAllowedHost(PcBridgeSpec.HOST))
        assertTrue(PcBridgeSpec.isAllowedHost(PcBridgeSpec.HOST.uppercase()))
        assertFalse(PcBridgeSpec.isAllowedHost("100.108.55.25"))
        assertFalse(PcBridgeSpec.isAllowedHost("desktop-pn4ejcq"))
        assertFalse(PcBridgeSpec.isAllowedHost(null))
    }

    @Test
    fun localApiRejectsTunnelHeadersNonLoopbackAndWrongToken() {
        val token = AuthGate.newTokenHex()
        assertEquals(64, token.length) // 256bit hex
        // 정상: 루프백 + 터널 헤더 없음 + 올바른 토큰
        assertTrue(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", listOf("Host", "Content-Type"), token, token))
        // Cloudflare 터널 헤더가 붙으면 거부(단톡방 /api/send → 브리지 명령 0건 경로)
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", listOf("CF-Connecting-IP", "CF-Ray"), token, token))
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", listOf("cf-connecting-ip"), token, token))
        // 비루프백 거부
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("192.168.219.140", emptyList(), token, token))
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("100.108.55.25", emptyList(), token, token))
        // 토큰 불일치·누락
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", emptyList(), token + "x", token))
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", emptyList(), null, token))
        assertFalse(PcBridgeSpec.isLocalApiRequestAllowed("127.0.0.1", emptyList(), token, ""))
        // localhost·::1 도 루프백
        assertTrue(PcBridgeSpec.isLoopbackHost("localhost"))
        assertTrue(PcBridgeSpec.isLoopbackHost("::1"))
        assertTrue(PcBridgeSpec.hasTunnelHeaders(listOf("cf-ray")))
    }

    @Test
    fun pairingPayloadRoundTripAndValidation() {
        val encoded = payload().encode()
        assertTrue(encoded.startsWith("phoneagent://pair?"))
        val parsed = PairingPayload.parse(encoded)!!
        assertEquals(PcBridgeSpec.HOST, parsed.host)
        assertEquals(8443, parsed.port)
        assertEquals(fp, parsed.fingerprintSha256)
        assertEquals(code, parsed.code)
        assertEquals(PairingValidation.OK, parsed.validate(nowSec))
        assertEquals(PairingValidation.EXPIRED, parsed.validate(nowSec + 121))
        assertEquals(PairingValidation.BAD_VERSION, payload().copy(version = 2).validate(nowSec))
        assertEquals(PairingValidation.BAD_HOST, payload().copy(host = "100.108.55.25").validate(nowSec))
        assertEquals(PairingValidation.BAD_HOST, payload().copy(host = "evil.example.com").validate(nowSec))
        assertEquals(PairingValidation.BAD_PORT, payload().copy(port = 0).validate(nowSec))
        assertEquals(PairingValidation.BAD_FINGERPRINT, payload().copy(fingerprintSha256 = "zz").validate(nowSec))
        assertEquals(PairingValidation.BAD_CODE, payload().copy(code = "ab").validate(nowSec))
        // 다른 스킴·형식 거부
        assertNull(PairingPayload.parse("https://pair?v=1"))
        assertNull(PairingPayload.parse("phoneagent://other?v=1"))
        assertNull(PairingPayload.parse("garbage"))
    }

    @Test
    fun tlsPinNormalizesAndHashesSha256() {
        assertEquals(fp, TlsPin.normalizeFingerprint(fp.uppercase()))
        assertEquals("aa".repeat(32), TlsPin.normalizeFingerprint("AA:".repeat(32).dropLast(1)))
        assertNull(TlsPin.normalizeFingerprint("abc"))
        assertNull(TlsPin.normalizeFingerprint("g".repeat(64)))
        // SHA-256("abc") 정본값
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", TlsPin.sha256Hex("abc".toByteArray()))
        assertTrue(TlsPin.constantTimeEquals("abc", "abc"))
        assertFalse(TlsPin.constantTimeEquals("abc", "abd"))
    }

    @Test
    fun authGateLocksAfterFiveTokenFailuresWithinSixtySeconds() {
        var now = 0L
        val gate = AuthGate { now }
        val expected = "token-123"
        assertTrue(gate.verify(expected, expected, now))
        // 네트워크 오류·중복 연결 거부는 집계하지 않는다
        repeat(100) { gate.recordNonAuthRejection() }
        assertFalse(gate.isLocked(now))
        repeat(4) { assertFalse(gate.verify("wrong", expected, now)); assertFalse(gate.isLocked(now)) }
        // 5번째 → 잠금(5분)
        assertFalse(gate.verify("wrong", expected, now))
        assertTrue(gate.isLocked(now))
        assertEquals(300_000L, gate.lockRemainingMs(now))
        // 잠금 중에는 올바른 토큰도 거부(집계도 하지 않음)
        assertFalse(gate.verify(expected, expected, now))
        assertFalse(gate.verify(expected, expected, now + 299_999))
        assertTrue(gate.verify(expected, expected, now + 300_000))
        assertFalse(gate.isLocked(now + 300_000))
        // 창(60초) 밖 실패는 세지 않는다
        gate.reset()
        now = 0
        repeat(4) { gate.verify("x", expected, now); now += 20_000 }
        // 60초 넘어 오래된 실패는 빠짐
        assertFalse(gate.isLocked(now))
        gate.verify("x", expected, now)
        assertFalse(gate.isLocked(now))
    }

    @Test
    fun replayGuardRejectsDuplicatesExpiredAndNonIncreasingSeq() {
        val guard = ReplayGuard()
        assertTrue(guard.accept(1, "cmd-1", expiresAtMs = 1_000, now = 0))
        // 같은 commandId 재전송
        assertFalse(guard.accept(2, "cmd-1", expiresAtMs = 1_000, now = 10))
        // 순번이 증가하지 않음
        assertFalse(guard.accept(1, "cmd-2", expiresAtMs = 1_000, now = 10))
        // 만료
        assertFalse(guard.accept(3, "cmd-3", expiresAtMs = 100, now = 200))
        // 정상 다음
        assertTrue(guard.accept(2, "cmd-2", expiresAtMs = 1_000, now = 10))
        assertTrue(guard.accept(3, "cmd-3", expiresAtMs = 1_000, now = 11))
        assertFalse(guard.accept(4, "", expiresAtMs = 1_000, now = 12))
        guard.reset()
        assertTrue(guard.accept(1, "cmd-1", expiresAtMs = 1_000, now = 0))
    }

    @Test
    fun tokenHashIsStableSha256Hex() {
        val token = AuthGate.newTokenHex()
        val hash = AuthGate.hashToken(token)
        assertEquals(64, hash.length)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AuthGate.hashToken("abc"))
        assertNotNull(token)
    }
}
