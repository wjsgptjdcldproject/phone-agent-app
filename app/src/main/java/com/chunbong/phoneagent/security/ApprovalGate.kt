package com.chunbong.phoneagent.security

import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.Guardrails
import java.util.UUID

/** CONFIRM 대기 항목 — 대상·행동·매개변수 해시·화면 상태에 묶인 일회성·만료형. */
data class ConfirmChallenge(
    val id: String,
    val commandId: String,
    val targetPackage: String,
    val actionKind: ActionKind,
    val paramsHash: String,
    val screenFingerprint: String,
    val createdAtMs: Long,
    val expiresAtMs: Long,
)

/**
 * 승인 게이트(CONFIRM) — 폰 로컬 확인 전용.
 * · CONFIRM 대기 중에는 원격 동작을 전부 거부(AllowlistGuard `confirmActive`).
 * · `confirm:true` 같은 원격 플래그로는 승인되지 않는다 — 폰의 생체/기기 인증 결과(`deviceAuthPassed`)만 받는다.
 * · 일회성 · 60초 만료 · 화면 변경/STOP/재연결 시 폐기.
 */
class ApprovalGate(
    private val ttlMs: Long = Guardrails.CONFIRM_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var pending: ConfirmChallenge? = null
    private var usedIds = ArrayDeque<String>()

    fun request(
        commandId: String,
        targetPackage: String,
        actionKind: ActionKind,
        paramsHash: String,
        screenFingerprint: String,
        now: Long = clock(),
    ): ConfirmChallenge {
        val c = ConfirmChallenge(
            id = UUID.randomUUID().toString(),
            commandId = commandId,
            targetPackage = targetPackage,
            actionKind = actionKind,
            paramsHash = paramsHash,
            screenFingerprint = screenFingerprint,
            createdAtMs = now,
            expiresAtMs = now + ttlMs,
        )
        pending = c
        return c
    }

    fun current(now: Long = clock()): ConfirmChallenge? {
        val c = pending ?: return null
        if (now >= c.expiresAtMs) {
            pending = null
            return null
        }
        return c
    }

    fun isPending(now: Long = clock()): Boolean = current(now) != null

    /**
     * 폰에서 생체/기기 인증을 마친 뒤 호출. 화면 지문이 그대로이고 만료 전이며 아직 쓰지 않았을 때만 승인.
     * 승인 시 항목은 즉시 폐기(일회성).
     */
    fun approveOnDevice(
        id: String,
        currentScreenFingerprint: String,
        deviceAuthPassed: Boolean,
        now: Long = clock(),
    ): Boolean {
        val c = pending ?: return false
        if (!deviceAuthPassed) return false
        if (id != c.id) return false
        if (now >= c.expiresAtMs) {
            pending = null
            return false
        }
        if (c.id in usedIds) return false
        if (currentScreenFingerprint != c.screenFingerprint) {
            pending = null
            return false
        }
        usedIds.addLast(c.id)
        if (usedIds.size > 64) usedIds.removeFirst()
        pending = null
        return true
    }

    /** 화면 변경·STOP·재연결·사용자 취소 시 폐기. */
    fun invalidate() {
        pending = null
    }

    /** 테스트용: 승인된 id 소진 여부. */
    fun wasUsed(id: String): Boolean = id in usedIds
}
