package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.net.PcBridgeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.8 A15 — 설정·페어링 저장소의 **원자 커밋**: 암호화·쓰기가 모두 성공해야만 캐시·디스크가 바뀐다.
 */
class SettingsStoreTest {

    /** 가짜 vault — Base64 대신 접두사를 붙여 암복호를 흉내 내고, 실패 주입이 가능하다. */
    private class FakeVault : SecretVault {
        var failEncryptOnCall: Int = -1
        var calls = 0
        override fun encryptToBase64(plain: String): String {
            calls++
            if (calls == failEncryptOnCall) throw IllegalStateException("keystore unavailable")
            return "enc:" + plain.reversed()
        }

        override fun decryptFromBase64(encoded: String): String? {
            if (!encoded.startsWith("enc:")) return null
            return encoded.removePrefix("enc:").reversed()
        }
    }

    /** 가짜 저장 — 한 키에 한 번에 쓴다. 쓰기 실패 주입 가능. */
    private class FakeDisk {
        val map = LinkedHashMap<String, String>()
        var writes = 0
        var failWrite = false
        fun read(key: String): String? = map[key]
        fun write(key: String, value: String): Boolean {
            writes++
            if (failWrite) return false
            map[key] = value
            return true
        }
    }

    private fun newStore(vault: SecretVault, disk: FakeDisk) = SettingsStore(vault, disk::read, disk::write)

    private val fingerprint = "a".repeat(64)

    @Test
    fun saveEncryptsAndCommitsThenUpdatesCache() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        val next = store.get().copy(allowlist = setOf("com.kakao.talk"), autoOffMinutes = 30)
        assertTrue(store.save(next))
        assertEquals(1, disk.writes)
        assertEquals(next, store.get())
        // 디스크에는 암호문 한 건 — 평문 패키지명이 그대로 남지 않는다.
        assertEquals(1, disk.map.size)
        assertFalse(disk.map.values.first().contains("com.kakao.talk"))
        // 다시 불러와도 같은 값
        val reloaded = newStore(FakeVault(), disk)
        assertEquals(next, reloaded.get())
    }

    @Test
    fun encryptFailureLeavesCacheAndDiskUntouched() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        val before = store.get()
        assertTrue(store.save(before.copy(allowlist = setOf("com.kakao.talk"))))
        val cached = store.get()
        val writesBefore = disk.writes

        vault.calls = 0
        vault.failEncryptOnCall = 1
        val ok = store.save(store.get().copy(allowlist = setOf("com.other.app"), autoOffMinutes = 60))
        assertFalse(ok)
        // 캐시·디스크 모두 이전 값 그대로 — 반쪽 저장 0.
        assertEquals(cached, store.get())
        assertEquals(writesBefore, disk.writes)
    }

    @Test
    fun writeFailureLeavesCacheUntouched() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        val before = store.get()
        disk.failWrite = true
        assertFalse(store.save(before.copy(allowlist = setOf("com.kakao.talk"))))
        assertEquals(before, store.get())
        assertTrue(disk.map.isEmpty())
    }

    @Test
    fun updateFailureReturnsFalseAndKeepsPreviousSettings() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        val before = store.get()
        vault.failEncryptOnCall = vault.calls + 1
        val ok = store.update { it.copy(auditLogEnabled = false) }
        assertFalse(ok)
        assertEquals(before, store.get())
        assertTrue(store.get().auditLogEnabled)
    }

    @Test
    fun listenerIsNotifiedOnlyAfterSuccessfulSave() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        var notified = 0
        store.addListener { notified++ }
        disk.failWrite = true
        store.update { it.copy(autoOffMinutes = 5) }
        assertEquals(0, notified)
        disk.failWrite = false
        store.update { it.copy(autoOffMinutes = 5) }
        assertEquals(1, notified)
    }

    @Test
    fun pairingCandidateIsCommittedAsOneCompleteRecord() {
        val vault = FakeVault()
        val disk = FakeDisk()
        val store = newStore(vault, disk)
        store.update { it.copy(allowlist = setOf("com.kakao.talk"), launcherPackages = setOf("com.sec.android.app.launcher")) }

        val tokenEnc = vault.encryptToBase64("token-123")
        val codeEnc = vault.encryptToBase64("ABC123")
        val candidate = PairingCommitPolicy.candidate(
            current = store.get(),
            host = PcBridgeSpec.HOST,
            port = 8443,
            fingerprintSha256 = fingerprint,
            tokenEnc = tokenEnc,
            pendingCodeEnc = codeEnc,
            pendingCodeExpSec = 1_766_000_000L,
        )
        assertTrue(PairingCommitPolicy.isComplete(candidate))
        val writesBefore = disk.writes
        assertTrue(store.save(candidate))
        // 한 번의 commit 으로 호스트·포트·지문·토큰·코드·인증 플래그가 함께 저장된다.
        assertEquals(writesBefore + 1, disk.writes)
        assertEquals(1, disk.map.size)

        val reloaded = newStore(FakeVault(), disk).get()
        assertEquals(PcBridgeSpec.HOST, reloaded.bridgeHost)
        assertEquals(8443, reloaded.bridgePort)
        assertEquals(fingerprint, reloaded.pinnedSha256)
        assertEquals(tokenEnc, reloaded.pairTokenEnc)
        assertEquals(codeEnc, reloaded.pendingPairCodeEnc)
        assertEquals(1_766_000_000L, reloaded.pendingPairCodeExp)
        assertFalse(reloaded.pairVerified)
        // 나머지 설정(허용 앱·런처)은 그대로 보존
        assertEquals(setOf("com.kakao.talk"), reloaded.allowlist)
        assertEquals(setOf("com.sec.android.app.launcher"), reloaded.launcherPackages)
    }

    @Test
    fun incompletePairingRecordIsNotComplete() {
        val base = AppSettings(
            bridgeHost = PcBridgeSpec.HOST, bridgePort = 8443, pinnedSha256 = fingerprint,
            pairTokenEnc = "tok", pendingPairCodeEnc = "code", pendingPairCodeExp = 100L,
        )
        assertTrue(PairingCommitPolicy.isComplete(base))
        // 하나라도 비면 불완전 — 저장 금지 판단.
        assertFalse(PairingCommitPolicy.isComplete(base.copy(pairTokenEnc = "")))
        assertFalse(PairingCommitPolicy.isComplete(base.copy(pendingPairCodeEnc = "")))
        assertFalse(PairingCommitPolicy.isComplete(base.copy(pendingPairCodeExp = 0L)))
        assertFalse(PairingCommitPolicy.isComplete(base.copy(pinnedSha256 = "xyz")))
        assertFalse(PairingCommitPolicy.isComplete(base.copy(bridgePort = 0)))
        assertFalse(PairingCommitPolicy.isComplete(base.copy(bridgeHost = " ")))
    }

    @Test
    fun clearedRecordDropsPairingButKeepsOtherSettings() {
        val auth = AppSettings(
            agentOn = true, allowlist = setOf("com.kakao.talk"),
            bridgeHost = "h", bridgePort = 1234, pinnedSha256 = fingerprint,
            pairTokenEnc = "tok", pendingPairCodeEnc = "code", pendingPairCodeExp = 100L, pairVerified = true,
        )
        val cleared = PairingCommitPolicy.cleared(auth)
        assertEquals("", cleared.pinnedSha256)
        assertEquals("", cleared.pairTokenEnc)
        assertEquals("", cleared.pendingPairCodeEnc)
        assertEquals(0L, cleared.pendingPairCodeExp)
        assertFalse(cleared.pairVerified)
        assertFalse(cleared.agentOn)
        assertEquals(PcBridgeSpec.HOST, cleared.bridgeHost)
        assertEquals(PcBridgeSpec.DEFAULT_PORT, cleared.bridgePort)
        assertEquals(setOf("com.kakao.talk"), cleared.allowlist)
    }

    @Test
    fun corruptOrUndecryptableRecordFallsBackToDefaults() {
        val disk = FakeDisk()
        disk.map["settings_enc_v1"] = "not-a-valid-cipher"
        val store = newStore(FakeVault(), disk)
        assertEquals(AppSettings(), store.get())
        // 허용 목록 0개 = 전부 거부(fail-closed) 기본값
        assertTrue(store.get().allowlist.isEmpty())
        assertTrue(store.get().pinnedSha256.isEmpty())
    }
}
