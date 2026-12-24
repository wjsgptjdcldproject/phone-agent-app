package com.chunbong.phoneagent.net

import com.chunbong.phoneagent.core.Guardrails
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 토큰 인증 게이트.
 * · 실패 잠금(5회/60초 → 5분)은 **토큰 인증 실패만** 집계한다.
 *   중복 연결 거부·네트워크 오류·재연결 시도는 이 카운터에 넣지 않는다(자가 차단 방지).
 * · 토큰 비교는 상수시간.
 */
class AuthGate(
    private val maxFailures: Int = Guardrails.AUTH_MAX_FAILURES,
    private val failureWindowMs: Long = Guardrails.AUTH_FAILURE_WINDOW_MS,
    private val lockoutMs: Long = Guardrails.AUTH_LOCKOUT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val failures = ArrayDeque<Long>()
    private var lockedUntil: Long = 0L

    fun lockRemainingMs(now: Long = clock()): Long = (lockedUntil - now).coerceAtLeast(0L)

    fun isLocked(now: Long = clock()): Boolean = now < lockedUntil

    /** 토큰 인증 실패 1건 기록. 잠금에 들어갔으면 true. */
    fun recordTokenFailure(now: Long = clock()): Boolean {
        evict(now)
        failures.addLast(now)
        if (failures.size >= maxFailures) {
            lockedUntil = now + lockoutMs
            failures.clear()
        }
        return isLocked(now)
    }

    fun recordTokenSuccess() {
        failures.clear()
    }

    /** 헷갈리기 쉬운 호출자용: 중복 연결 거부·네트워크 오류는 실패로 집계하지 않는다. */
    fun recordNonAuthRejection() = Unit

    /** 토큰 검증 + 실패 집계. 잠금 중이면 무조건 false(집계도 하지 않는다). */
    fun verify(presentedToken: String?, expectedToken: String, now: Long = clock()): Boolean {
        if (isLocked(now)) return false
        if (presentedToken.isNullOrEmpty() || expectedToken.isEmpty()) {
            recordTokenFailure(now)
            return false
        }
        val ok = PcBridgeSpec.constantTimeEquals(presentedToken, expectedToken)
        if (ok) recordTokenSuccess() else recordTokenFailure(now)
        return ok
    }

    /** 실패 잠금을 시험에서 초기화. */
    fun reset() {
        failures.clear()
        lockedUntil = 0L
    }

    private fun evict(now: Long) {
        while (failures.isNotEmpty() && now - failures.first() >= failureWindowMs) {
            failures.removeFirst()
        }
    }

    companion object {
        /** 256bit 토큰(64 hex) 생성 — AndroidKeyStore 암호화 저장은 KeystoreVault 담당. */
        fun newTokenHex(bytes: Int = PcBridgeSpec.LOCAL_TOKEN_BYTES): String {
            val b = ByteArray(bytes)
            SecureRandom().nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }

        /** 브리지가 보관하는 토큰 해시(SHA-256 hex). */
        fun hashToken(tokenHex: String): String =
            MessageDigest.getInstance("SHA-256").digest(tokenHex.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}

/**
 * 세션별 순번 · 명령 ID · 만료시간으로 중복·리플레이를 거부한다.
 * 순번은 엄격히 증가해야 하고, 같은 commandId 는 두 번 받지 않으며, 만료된 명령은 버린다.
 */
class ReplayGuard(private val maxSeen: Int = 512) {
    private var lastSeq: Long = Long.MIN_VALUE
    private val seen = LinkedHashSet<String>()

    @Synchronized
    fun accept(seq: Long, commandId: String, expiresAtMs: Long, now: Long): Boolean {
        if (commandId.isBlank() || commandId.length > 128) return false
        if (now > expiresAtMs) return false
        if (seq <= lastSeq) return false
        if (!seen.add(commandId)) return false
        if (seen.size > maxSeen) {
            val it = seen.iterator()
            it.next()
            it.remove()
        }
        lastSeq = seq
        return true
    }

    @Synchronized
    fun reset() {
        lastSeq = Long.MIN_VALUE
        seen.clear()
    }
}
