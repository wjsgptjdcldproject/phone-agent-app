package com.chunbong.phoneagent.core

import android.content.Context
import com.chunbong.phoneagent.security.KeystoreVault
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 설정 저장소 — AppSettings(허용 목록·페어링 포함) → JSON → AndroidKeyStore AES-GCM(Base64) → SharedPreferences.
 * 읽기·복호화에 실패하면 기본값(허용 목록 0개 = 전부 거부)으로 떨어진다.
 *
 * v0.1.8 A15 — **원자 저장**: 암호화 성공 + 단일 키 `commit()` 성공일 때만 캐시·리스너를 갱신한다.
 *  · 이전에는 `cached = settings` 를 먼저 바꾸고 암호화 실패를 `getOrNull()` 로 묵살해, 메모리만 새 값이고
 *    디스크는 옛 값인 반쪽 상태가 만들어질 수 있었다.
 *  · 페어링(지문·토큰·1회용 코드·인증 플래그)도 이 레코드 하나에 함께 담겨 한 번의 commit 으로 저장된다.
 */
class SettingsStore internal constructor(
    private val vault: SecretVault,
    private val read: (String) -> String?,
    private val write: (String, String) -> Boolean,
) {
    constructor(context: Context, vault: KeystoreVault = KeystoreVault()) : this(
        vault,
        { key -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) },
        { key, value -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, value).commit() },
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listeners = CopyOnWriteArrayList<(AppSettings) -> Unit>()

    @Volatile
    private var cached: AppSettings = loadFromDisk()

    private fun loadFromDisk(): AppSettings {
        val enc = read(KEY_SETTINGS_ENC) ?: return AppSettings()
        val plain = vault.decryptFromBase64(enc) ?: return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(plain) }.getOrDefault(AppSettings())
    }

    fun get(): AppSettings = cached

    /**
     * 원자 저장 — 성공하면 true. 실패하면 아무것도 바꾸지 않는다(캐시·디스크 모두 이전 값 유지).
     */
    fun save(settings: AppSettings): Boolean {
        val plain = runCatching { json.encodeToString(settings) }.getOrNull() ?: return false
        val enc = runCatching { vault.encryptToBase64(plain) }.getOrNull() ?: return false
        val written = runCatching { write(KEY_SETTINGS_ENC, enc) }.getOrDefault(false)
        if (!written) return false
        cached = settings
        for (l in listeners) l(settings)
        return true
    }

    fun update(block: (AppSettings) -> AppSettings): Boolean = save(block(cached))

    fun addListener(listener: (AppSettings) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (AppSettings) -> Unit) {
        listeners.remove(listener)
    }

    companion object {
        private const val PREFS = "phone_agent_settings"
        private const val KEY_SETTINGS_ENC = "settings_enc_v1"
    }
}
