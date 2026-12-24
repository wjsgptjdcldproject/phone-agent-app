package com.chunbong.phoneagent.core

import android.content.Context
import com.chunbong.phoneagent.security.KeystoreVault
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 설정 저장소 — AppSettings(허용 목록 포함) → JSON → AndroidKeyStore AES-GCM(Base64) → SharedPreferences.
 * 읽기·복호화에 실패하면 기본값(허용 목록 0개 = 전부 거부)으로 떨어진다.
 */
class SettingsStore(
    context: Context,
    private val vault: KeystoreVault = KeystoreVault(),
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listeners = CopyOnWriteArrayList<(AppSettings) -> Unit>()

    @Volatile
    private var cached: AppSettings = loadFromDisk()

    private fun loadFromDisk(): AppSettings {
        val enc = prefs.getString(KEY_SETTINGS_ENC, null) ?: return AppSettings()
        val plain = vault.decryptFromBase64(enc) ?: return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(plain) }.getOrDefault(AppSettings())
    }

    fun get(): AppSettings = cached

    fun save(settings: AppSettings) {
        cached = settings
        val enc = runCatching { vault.encryptToBase64(json.encodeToString(settings)) }.getOrNull()
        if (enc != null) {
            prefs.edit().putString(KEY_SETTINGS_ENC, enc).apply()
        }
        for (l in listeners) l(settings)
    }

    fun update(block: (AppSettings) -> AppSettings) {
        save(block(cached))
    }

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
