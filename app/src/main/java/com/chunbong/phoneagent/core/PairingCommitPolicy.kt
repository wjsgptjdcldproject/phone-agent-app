package com.chunbong.phoneagent.core

import com.chunbong.phoneagent.net.PcBridgeSpec

/**
 * v0.1.8 A15 — 페어링 원자 커밋 정책(순수 로직 · 단위 테스트 대상).
 *
 * v0.1.7 까지의 결함: 토큰·1회용 코드는 각각 AndroidKeyStore 로 암호화해 **따로** SharedPreferences 에 쓰고
 *  설정(호스트·포트·지문)은 또 따로 저장했다. 두 번째·세 번째 암호화가 실패하면 앞에서 쓴 값만 남고
 *  예외가 UI 로 전파되거나(앞 두 개), 설정은 캐시만 바뀐 채 묵살됐다(세 번째) → 재시작 뒤 반쪽 페어링.
 *
 * v0.1.8 해석: 지문·호스트·포트·토큰·1회용 코드·인증 플래그를 **설정 레코드 하나**(AppSettings)에 함께 담는다.
 *  · 완전한 후보 레코드를 따로 만들어 검증([isComplete])한 뒤,
 *  · 암호화 → 단일 키 commit 이 모두 성공했을 때만 캐시를 교체한다([SettingsStore.save]).
 *  · 실패는 [com.chunbong.phoneagent.net.PairingValidation.SAVE_FAILED] 로 돌려 UI 가 재시도하게 한다.
 */
object PairingCommitPolicy {
    /** 현재 설정을 보존한 채 페어링 필드만 바꾼 후보 레코드. */
    fun candidate(
        current: AppSettings,
        host: String,
        port: Int,
        fingerprintSha256: String,
        tokenEnc: String,
        pendingCodeEnc: String,
        pendingCodeExpSec: Long,
    ): AppSettings = current.copy(
        bridgeHost = host,
        bridgePort = port,
        pinnedSha256 = fingerprintSha256.lowercase(),
        pairTokenEnc = tokenEnc,
        pendingPairCodeEnc = pendingCodeEnc,
        pendingPairCodeExp = pendingCodeExpSec,
        pairVerified = false,
    )

    /** 후보가 「완전한 페어링」인가 — 저장 직전 검증. 하나라도 비면 커밋하지 않는다. */
    fun isComplete(record: AppSettings): Boolean =
        record.bridgeHost.isNotBlank() &&
            record.bridgePort in 1..65535 &&
            record.pinnedSha256.length == 64 &&
            record.pinnedSha256.all { it in "0123456789abcdef" } &&
            record.pairTokenEnc.isNotBlank() &&
            record.pendingPairCodeEnc.isNotBlank() &&
            record.pendingPairCodeExp > 0L

    /** 페어링 해제 기록 — 페어링 필드만 지우고 허용 앱·테마·설정은 보존한다. */
    fun cleared(current: AppSettings): AppSettings = current.copy(
        agentOn = false,
        bridgeHost = PcBridgeSpec.HOST,
        bridgePort = PcBridgeSpec.DEFAULT_PORT,
        pinnedSha256 = "",
        pairTokenEnc = "",
        pendingPairCodeEnc = "",
        pendingPairCodeExp = 0L,
        pairVerified = false,
    )
}
