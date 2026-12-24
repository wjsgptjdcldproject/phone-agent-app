package com.chunbong.phoneagent.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * 아웃바운드 WSS 첫 프레임 `hello` params.
 * · 최초 페어링이면 QR 로 받은 **1회용 페어 코드(TTL 120초)** 를 `code` 로 함께 보낸다(브리지가 소비 후 폐기).
 * · 이미 페어링된 뒤에는 code 를 보내지 않는다(브리지는 token 해시로만 인증).
 */
object HelloPayload {
    const val KEY_CODE = "code"

    fun params(token: String, device: String, caps: String, pairCode: String? = null): JsonObject =
        buildJsonObject {
            put("version", JsonPrimitive(PcBridgeSpec.PROTOCOL_VERSION))
            put("token", JsonPrimitive(token))
            put("device", JsonPrimitive(device))
            put("caps", JsonPrimitive(caps))
            val code = pairCode?.trim().orEmpty()
            if (code.isNotEmpty()) put(KEY_CODE, JsonPrimitive(code.uppercase()))
        }
}
