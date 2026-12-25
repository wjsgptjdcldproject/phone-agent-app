package com.chunbong.phoneagent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.6 PA-2 — CONFIRM 승인 지문: 자기 앱(승인 UI)·시스템 대화상자(BiometricPrompt) 전환은 불일치가 아니다.
 * 잠금 전이·화면 꺼짐·다른 앱 전환·대상 소실은 계속 fail-closed.
 */
class ConfirmScreenPolicyTest {

    private val own = "com.chunbong.phoneagent"

    private fun fp(fg: String?, wins: List<String>) = ConfirmScreenPolicy.fingerprint(fg, wins, own)

    @Test
    fun approvalWithOwnAppAndBiometricDialogInFrontStillMatches() {
        // 1) 요청 시점: 카카오톡이 전경
        val requested = fp("com.kakao.talk", listOf("com.kakao.talk", "com.android.systemui"))
        assertEquals("com.kakao.talk|com.kakao.talk", requested)
        // 2) 승인 시점: 사용자가 폰-에이전트 앱 Home 탭을 열어 BiometricPrompt(시스템 대화상자)가 그 위에 뜬 상태
        val atApproval = fp(own, listOf(own, "com.android.systemui", "android", "com.kakao.talk"))
        assertEquals(requested, atApproval)
        assertTrue(
            ConfirmScreenPolicy.matchesAtApproval(
                requestedFingerprint = requested,
                currentFingerprint = atApproval,
                targetPackage = "com.kakao.talk",
                keyguardLocked = false,
                screenInteractive = true,
                ownPackage = own,
            )
        )
    }

    @Test
    fun fingerprintDropsOwnAppAndSystemDialogsAndIsOrderIndependent() {
        assertEquals("com.kakao.talk|com.kakao.talk", fp(own, listOf(own, "com.kakao.talk")))
        assertEquals("com.kakao.talk|com.kakao.talk", fp("android", listOf(own, "android", "com.kakao.talk")))
        assertEquals("com.kakao.talk|com.kakao.talk", fp("com.samsung.android.biometrics.app", listOf("com.kakao.talk", "com.samsung.android.biometrics.app")))
        // 창 순서가 달라도 같은 지문
        assertEquals(fp("com.kakao.talk", listOf("com.kakao.talk", "com.android.chrome")), fp("com.kakao.talk", listOf("com.android.chrome", "com.kakao.talk")))
        // 무시 패키지 목록(직접 주입)
        assertEquals("com.kakao.talk|com.kakao.talk", ConfirmScreenPolicy.fingerprint("com.other.dialog", listOf("com.kakao.talk", "com.other.dialog"), own, setOf("com.other.dialog")))
        // 대상 화면이 없으면 빈 문자열
        assertEquals("", fp(own, listOf(own)))
        assertEquals("", fp(null, emptyList()))
    }

    @Test
    fun switchingToAnotherAppOrLockingStillFailsClosed() {
        val requested = fp("com.kakao.talk", listOf("com.kakao.talk"))
        // 다른 앱으로 전환
        val otherApp = fp("com.android.chrome", listOf("com.android.chrome"))
        assertFalse(ConfirmScreenPolicy.matchesAtApproval(requested, otherApp, "com.kakao.talk", false, true, own))
        // 잠금 전이
        assertFalse(ConfirmScreenPolicy.matchesAtApproval(requested, requested, "com.kakao.talk", keyguardLocked = true, screenInteractive = true, ownPackage = own))
        // 화면 꺼짐
        assertFalse(ConfirmScreenPolicy.matchesAtApproval(requested, requested, "com.kakao.talk", keyguardLocked = false, screenInteractive = false, ownPackage = own))
        // 대상 창이 사라진 경우(앱 종료 → 자기 앱만 남음 → 지문 "")
        val ownOnly = fp(own, listOf(own))
        assertFalse(ConfirmScreenPolicy.matchesAtApproval(requested, ownOnly, "com.kakao.talk", false, true, own))
        // 요청 지문이 비어 있으면 승인 불가
        assertFalse(ConfirmScreenPolicy.matchesAtApproval("", "", "com.kakao.talk", false, true, own))
        // 지문은 같지만 대상 패키지가 대상 화면에 없으면 거부
        assertFalse(ConfirmScreenPolicy.matchesAtApproval("com.other|com.other", "com.other|com.other", "com.kakao.talk", false, true, own))
    }

    @Test
    fun systemDialogTargetIsJudgedByFingerprintEqualityAlone() {
        // 대상 자체가 시스템 대화상자(android)면 지문에서 빠지므로 지문 일치로만 판단한다
        val requested = fp("com.android.settings", listOf("com.android.settings"))
        assertTrue(ConfirmScreenPolicy.matchesAtApproval(requested, requested, "android", false, true, own))
        assertFalse(ConfirmScreenPolicy.matchesAtApproval(requested, fp("com.android.chrome", listOf("com.android.chrome")), "android", false, true, own))
    }
}
