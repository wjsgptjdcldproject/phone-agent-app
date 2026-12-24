package com.chunbong.phoneagent.security

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

/**
 * `assets/config/blocked_packages_kr.json` (한국 금융·간편결제·인증·OTP·비밀번호 관리자 초안 35 +
 * 시스템 하드 차단 8) 모델. `verified:false` 는 실기기 대조 전이라는 뜻이며 그래도 fail-closed 로 그대로 차단한다.
 * 설정 파일을 못 읽거나 JSON 이 깨졌으면 `null` → 모든 동작 거부(on_config_load_error: deny_all_actions).
 */
@Serializable
data class BlockedPackage(
    @SerialName("package") val packageName: String,
    val app: String = "",
    val categories: List<String> = emptyList(),
    val verified: Boolean = false,
    val evidence: String = "",
    val reason: String = "",
)

@Serializable
data class KeywordGuardConfig(
    val enabled: Boolean = true,
    val keywords: List<String> = emptyList(),
    val singleSourceOfTruth: Boolean = true,
)

@Serializable
data class BlockedConfigFile(
    val schemaVersion: Int = 1,
    val id: String = "blocked_packages_kr",
    val status: String = "draft_unverified",
    val packages: List<BlockedPackage> = emptyList(),
    @SerialName("system_hard_block") val systemHardBlock: List<BlockedPackage> = emptyList(),
    @SerialName("keyword_guard") val keywordGuard: KeywordGuardConfig = KeywordGuardConfig(),
) {
    val blockedPackages: Set<String> get() = packages.map { it.packageName }.toSet()
    val hardBlockedPackages: Set<String> get() = systemHardBlock.map { it.packageName }.toSet()
    val sensitiveKeywords: List<String> get() = keywordGuard.keywords
}

object BlockedConfigLoader {
    const val ASSET_PATH = "config/blocked_packages_kr.json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /** JSON 문자열 파싱. 빈 문자열·깨진 JSON·패키지 0개는 실패로 본다(fail-closed). */
    fun parse(text: String): Result<BlockedConfigFile> = runCatching {
        val cfg = json.decodeFromString<BlockedConfigFile>(text)
        require(cfg.packages.isNotEmpty()) { "blocked package list is empty" }
        require(cfg.systemHardBlock.isNotEmpty()) { "system hard block list is empty" }
        require(cfg.sensitiveKeywords.isNotEmpty()) { "keyword guard list is empty" }
        cfg
    }

    fun load(stream: InputStream): Result<BlockedConfigFile> =
        runCatching { parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }).getOrThrow() }
}
