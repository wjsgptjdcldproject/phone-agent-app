package com.chunbong.phoneagent.core

/**
 * AndroidKeyStore 암호화 저장의 추상화 — 구현은 `security/KeystoreVault`(AES-256-GCM).
 * [SettingsStore] 의 원자 커밋 단위 테스트에서 가짜 vault 를 주입하기 위한 경계다.
 */
interface SecretVault {
    fun encryptToBase64(plain: String): String
    fun decryptFromBase64(encoded: String): String?
}
