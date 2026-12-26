package com.chunbong.phoneagent.core

/**
 * v0.1.9 A37 — 페어링 만료 경계 정본(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.8 결함: QR 검사(PairingPayload.validate)는 `nowSec > expiresAtSec` 로 now==exp 를 허용했는데,
 * 보류 코드 로드(AgentController.loadPendingPairCode)는 `exp <= nowSec` 로 즉시 지워, 같은 경계 초에서
 * 「저장 성공인데 첫 연결에 필요한 코드가 없다」가 됐다.
 * 해석: 만료 시각(exp)은 **배타적 상한**이다 — `now >= exp` 면 만료. 저장·첫 사용·QR 검사가 모두 이 함수 하나를 쓴다.
 */
object PairingExpiryPolicy {
    fun isExpired(nowSec: Long, expiresAtSec: Long): Boolean = nowSec >= expiresAtSec
    fun isValid(nowSec: Long, expiresAtSec: Long): Boolean = !isExpired(nowSec, expiresAtSec)
}
