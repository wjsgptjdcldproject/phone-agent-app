package com.chunbong.phoneagent.core

/**
 * v0.1.7 A14 — 페어링 진행 상태 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.6 까지 `isPaired()` 는 폰 로컬 저장값(지문 고정 + 토큰)만 봤다. 그래서 QR 을 읽자마자(서버가 아직
 * 그 토큰을 등록하지 않았거나, 페어 코드가 만료돼 첫 hello 가 거절돼도) UI 는 「완료」로 표시했다.
 *
 * v0.1.7: 등록 대기(첫 연결 확인 중) · 인증 완료(서버 hello 인증 성공) · 재발급 필요(페어 코드 만료) · 미완료를 나눈다.
 */
enum class PairingState {
    /** 자격 증명 없음 — QR·수동 코드 필요. */
    UNPAIRED,

    /** 자격 증명은 있지만 아직 서버 hello 인증 전 + 1회용 페어 코드가 아직 유효 → 첫 연결을 기다리는 중. */
    AWAITING_VERIFY,

    /** 서버 hello 인증을 한 번 이상 통과 — 연결 성립이 확인됨. */
    VERIFIED,

    /** 자격 증명은 있지만 인증 전이고 페어 코드도 만료됨 → 재페어링(재발급) 필요. */
    CODE_EXPIRED,
}

object PairingStatusPolicy {
    fun resolve(hasCredentials: Boolean, verified: Boolean, pendingCodeValid: Boolean): PairingState = when {
        !hasCredentials -> PairingState.UNPAIRED
        verified -> PairingState.VERIFIED
        pendingCodeValid -> PairingState.AWAITING_VERIFY
        else -> PairingState.CODE_EXPIRED
    }

    fun label(status: PairingState, host: String): String = when (status) {
        PairingState.UNPAIRED -> "미완료 — QR 또는 수동 코드"
        PairingState.AWAITING_VERIFY -> "등록 대기 — 첫 연결에서 확정 · $host"
        PairingState.VERIFIED -> "인증 완료 · $host"
        PairingState.CODE_EXPIRED -> "재발급 필요 — 페어 코드 만료 · $host"
    }
}
