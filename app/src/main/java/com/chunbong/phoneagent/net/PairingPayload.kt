package com.chunbong.phoneagent.net

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import com.chunbong.phoneagent.core.PairingExpiryPolicy

enum class PairingValidation { OK, BAD_VERSION, BAD_HOST, BAD_PORT, BAD_FINGERPRINT, BAD_CODE, EXPIRED,
    /** v0.1.8 A15 — 저장(암호화·커밋) 실패. 이전 페어링은 그대로 유지되며 다시 시도할 수 있다. */
    SAVE_FAILED }

/**
 * PC 브리지 화면의 QR 내용. 최초 페어링에만 쓴다.
 * `phoneagent://pair?v=1&host=<MagicDNS>&port=<port>&fp=<sha256 hex 64>&code=<1회용>&exp=<epoch sec>`
 * · 1회용 페어 코드 TTL 120초
 * · 지문(SHA-256)은 QR 로만 받는다(TOFU 금지)
 */
data class PairingPayload(
    val version: Int,
    val host: String,
    val port: Int,
    val fingerprintSha256: String,
    val code: String,
    val expiresAtSec: Long,
) {
    fun encode(): String {
        val q = "v=$version" +
            "&host=${enc(host)}" +
            "&port=$port" +
            "&fp=${enc(fingerprintSha256)}" +
            "&code=${enc(code)}" +
            "&exp=$expiresAtSec"
        return "$SCHEME://pair?$q"
    }

    fun validate(nowSec: Long): PairingValidation = when {
        version != SUPPORTED_VERSION -> PairingValidation.BAD_VERSION
        !PcBridgeSpec.isAllowedHost(host) -> PairingValidation.BAD_HOST
        port !in 1..65535 -> PairingValidation.BAD_PORT
        TlsPin.normalizeFingerprint(fingerprintSha256) == null -> PairingValidation.BAD_FINGERPRINT
        code.length !in 6..64 || !code.all { it.isLetterOrDigit() || it == '-' } -> PairingValidation.BAD_CODE
        // v0.1.9 A37 — 만료 경계는 PairingExpiryPolicy 하나로 통일(now >= exp = 만료 · 보류 코드 로드와 동일).
        PairingExpiryPolicy.isExpired(nowSec, expiresAtSec) -> PairingValidation.EXPIRED
        else -> PairingValidation.OK
    }

    companion object {
        const val SCHEME = "phoneagent"
        const val HOST_PART = "pair"
        const val SUPPORTED_VERSION = 1

        fun parse(uriText: String): PairingPayload? {
            val uri = runCatching { URI(uriText.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
            if (!uri.host.equals(HOST_PART, ignoreCase = true)) return null
            val q = parseQuery(uri.rawQuery ?: return null)
            val version = q["v"]?.toIntOrNull() ?: return null
            val host = q["host"] ?: return null
            val port = q["port"]?.toIntOrNull() ?: return null
            val fp = q["fp"] ?: return null
            val code = q["code"] ?: return null
            val exp = q["exp"]?.toLongOrNull() ?: return null
            return PairingPayload(version, host, port, fp.lowercase(), code, exp)
        }

        private fun parseQuery(raw: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (pair in raw.split('&')) {
                val i = pair.indexOf('=')
                if (i <= 0) continue
                val k = dec(pair.substring(0, i))
                val v = dec(pair.substring(i + 1))
                out[k] = v
            }
            return out
        }

        private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
