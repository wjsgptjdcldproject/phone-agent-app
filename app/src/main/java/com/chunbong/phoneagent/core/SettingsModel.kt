package com.chunbong.phoneagent.core

import kotlinx.serialization.Serializable

/**
 * 설정 탭의 사용자 토글(5개 이하) + 항상 켜짐 5(끌 수 없음, 여기 값으로 저장하지 않는다).
 * 항상 켜짐: 시각화 · STOP 버튼 표시 · 민감 화면 자동 정지 · 선행 리드타임 250ms · 화면 꺼짐 실행 거부.
 */
@Serializable
data class AppSettings(
    /** 홈 스위치와 동일 · 기본 OFF(폰에서만 재무장). */
    val agentOn: Boolean = false,
    /** 소리·진동. */
    val soundAndVibration: Boolean = true,
    /** 요청 시 1회성 스크린샷 허용(캡처 후 즉시 폐기 · 연속 스트리밍 금지). */
    val oneShotScreenshotAllowed: Boolean = true,
    /** 감사 로그 기록(명령 ID·결과만). */
    val auditLogEnabled: Boolean = true,
    /** 자동 OFF(무동작, 분): 5/15/30/60 · **0 = 자동 OFF 없음(항상 대기)**. v0.1.12: 저전력 상시 대기를 위해 0 추가. */
    val autoOffMinutes: Int = 15,
    /**
     * v0.1.12 — 사용자가 ON 스위치를 켜 둔 의도(재부팅·프로세스 재시작 뒤 저전력 대기 자동 복귀의 근거).
     *  · ON 성공 시 true · 사용자가 OFF 하거나 STOP·자동 OFF·시작 실패로 세션이 끝나면 false.
     *  · 프로세스 시작 정리([StartupReconcilePolicy])는 `agentOn` 만 비우고 이 값은 보존한다 —
     *    BOOT_COMPLETED 가 왔을 때만 복귀한다. 잠금·생체인증은 절대 우회하지 않는다.
     */
    val resumeAfterBoot: Boolean = false,
    /** 폰에서 고른 허용 앱(패키지명). 기본 0개 = 전부 거부(default-deny). 런타임에 암호화 저장. */
    val allowlist: Set<String> = emptySet(),
    /** 페어링된 PC 브리지 호스트(MagicDNS) — QR 로만 바뀐다. */
    val bridgeHost: String = "desktop-pn4ejcq.tail829baf.ts.net",
    val bridgePort: Int = 8443,
    /** 브리지 인증서 SHA-256 지문(소문자 hex 64자) — QR 로만 바뀐다. */
    val pinnedSha256: String = "",
    /** v0.1.8 A15 — 페어링 토큰(AndroidKeyStore 암호문 base64). QR 저장 때 한 레코드로 원자 커밋된다. */
    val pairTokenEnc: String = "",
    /** v0.1.8 A15 — 1회용 페어 코드(암호문 base64)와 만료 시각(epoch sec). */
    val pendingPairCodeEnc: String = "",
    val pendingPairCodeExp: Long = 0L,
    /** v0.1.7 A14 — 서버 hello 인증 성공 여부. */
    val pairVerified: Boolean = false,
    /** 사용자가 고른 실행기(런처) 패키지 — open_app 만 허용하는 예외. */
    val launcherPackages: Set<String> = emptySet(),
) {
    /** 0(항상 대기) 이면 0 — 자동 OFF 없음. 그 밖에는 5~60분 범위로 묶는다. */
    val autoOffMs: Long get() = if (autoOffMinutes <= 0) 0L else autoOffMinutes.coerceIn(5, 60) * 60_000L

    companion object {
        val AUTO_OFF_CHOICES = listOf(5, 15, 30, 60, 0)
        /** 0 = 항상 대기(자동 OFF 없음) */
        const val AUTO_OFF_ALWAYS = 0
        fun autoOffLabel(minutes: Int): String = if (minutes <= 0) "항상 대기 (자동 OFF 없음)" else "${minutes}분 무동작"
    }
}
