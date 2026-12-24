package com.chunbong.phoneagent.net

import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * 자체 서명 브리지 인증서의 **지문(SHA-256) 고정 + DNS SAN 일치** 검증. TOFU 없음.
 * · 지문이 다르면 절대 연결하지 않는다.
 * · CN·DNS SAN 은 `desktop-pn4ejcq.tail829baf.ts.net` 하나만(IP SAN 없음).
 * · 호스트명·지문이 그대로면 IP 가 바뀌어도 재페어링하지 않는다(§5-2).
 */
object TlsPin {
    private val HEX64 = Regex("^[0-9a-f]{64}$")
    private const val GEN_DNS = 2

    /** ':' 구분·대문자·공백을 받아 소문자 hex 64자로 정규화. 형식이 틀리면 null. */
    fun normalizeFingerprint(hex: String): String? {
        val cleaned = hex.trim().replace(":", "").replace(" ", "").lowercase()
        return cleaned.takeIf { HEX64.matches(it) }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(cert: X509Certificate): String = sha256Hex(cert.encoded)

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    /** 지문 일치 여부(상수시간 비교). */
    fun matches(cert: X509Certificate, pinnedSha256: String): Boolean {
        val pinned = normalizeFingerprint(pinnedSha256) ?: return false
        return constantTimeEquals(sha256Hex(cert), pinned)
    }

    /** 인증서의 DNS SAN 목록(소문자). */
    fun dnsSubjectAltNames(cert: X509Certificate): List<String> {
        val sans = cert.subjectAlternativeNames ?: return emptyList()
        return sans.mapNotNull { entry ->
            if (entry.size >= 2 && (entry[0] as? Int) == GEN_DNS) entry[1]?.toString()?.lowercase() else null
        }
    }

    /** DNS SAN 이 호스트명과 완전 일치하는가(와일드카드 없음 — MagicDNS 이름 하나만). */
    fun dnsSanMatches(cert: X509Certificate, host: String): Boolean {
        val target = host.trim().lowercase()
        return dnsSubjectAltNames(cert).any { it == target }
    }

    /** 최종 검증: 지문 고정 + DNS SAN 일치 + 호스트 화이트리스트. */
    fun verify(cert: X509Certificate, host: String, pinnedSha256: String): Boolean {
        if (!PcBridgeSpec.isAllowedHost(host)) return false
        if (!matches(cert, pinnedSha256)) return false
        return dnsSanMatches(cert, host)
    }
}
