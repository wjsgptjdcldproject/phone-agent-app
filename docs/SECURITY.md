# SECURITY — 폰-에이전트-앱 v1 위협 모델과 불변식

정본: `PHONE_AGENT_MASTER_PLAN.md` v1.2 §6·§13-9. 구현 위치와 단위 테스트를 함께 적는다.

## 1. 절대 안전선 (코드에서 지키는 방법)

| 안전선 | 구현 | 테스트 |
|---|---|---|
| `SYSTEM_ALERT_WINDOW` 0 | 매니페스트에 권한 없음 · 모든 오버레이는 접근성 서비스의 `TYPE_ACCESSIBILITY_OVERLAY`(`IslandOverlayController`, `GlassOverlayController`, `StopWindowController`) | APK `aapt2 dump permissions` 출력(권한 목록에 없음) |
| 루트·`su`·셸 0 | `ActionBackend` 구현체는 `AccessibilityBackend` 단독. `Runtime.exec`/`ProcessBuilder` 호출 없음. `shell` 메서드 없음 | `ProtocolTest.parseValidRequest...` · 소스 grep |
| `0.0.0.0` 바인딩 0 | 브리지 `is_allowed_bind_address` 는 Tailnet 100.64/10 만 허용 | `BridgePureFunctionsTest.test_bind_address_must_be_tailnet_only` |
| 명령 경로 격리 | 로컬 API 는 127.0.0.1 + 256bit 로컬 토큰(0600). `CF-Connecting-IP`/`CF-Ray` 헤더·비루프백 거부. 전용 실행기만 토큰 보유, 호출 주체 표식(`PHONE_AGENT_EXEC_CALLER=chunbong-session`) 없으면 거부, 단톡방 웹 서버·터널 부모 프로세스 거부 | `test_bridge.py`, `test_exec.py` |
| 토큰·화면 내용 로그 0 | `AuditLog` 는 화이트리스트 필드만 직렬화. 아일랜드 문구는 고정 템플릿+앱 라벨+경과뿐 | `ProtocolTest.auditLog...`, `ActionPhrasesTest.inputContentNeverAppearsInAnyPhrase` |
| 원격으로 STOP·리드타임·시각화 우회 불가 | 프로토콜에 관련 필드 없음. `DisplayScale.effectiveLeadTimeMs` 는 요청값을 무시하고 250ms. STOP 위치 변경 메서드 없음 | `DisplayScaleTest.remoteCanNeverShortenLeadTime` · `ProtocolTest` |
| 승인 없는 유료·계정·공개 행위 0 | 앱이 결제·로그인·게시를 하지 않는다. 민감 동작은 폰 CONFIRM | `SecurityModelsTest.approvalGate...` |

## 2. 보호 화면 fail-closed

- **허용 목록 우선(default-deny)**: `AllowlistGuard` — 기본 0개 = 전부 거부. 사용자가 폰에서 체크한 앱만 제어.
- 우선순위: 설정 로드 실패 → 화면 꺼짐 → 잠금 → CONFIRM 대기 → 레이트리밋 → 비밀번호 필드 → 키워드 → 패키지 불명/창 없음 → **시스템 하드 차단 > 차단 목록 > 허용 목록**.
- **모든 애플리케이션 창(분할 화면 포함)** 검사. `tree`·`screenshot` 도 같은 검사.
- 차단 목록 정본: `app/src/main/assets/config/blocked_packages_kr.json` — 한국 금융·간편결제·인증·OTP·비밀번호 관리자 **35개 초안** + 시스템 하드 차단 **8개**. 모두 `verified:false` `[초안/미검증]` — 실기기 패키지명 대조 전이며 그래도 그대로 차단한다.
- 키워드 가드: `keyword_guard.keywords` 14개가 단일 정본. 대소문자 무시 부분 일치(오탐보다 안전 우선).
- 보안 확인 캡처: 매 동작마다 리드타임 안 `takeScreenshot()` 1회 — 성공/실패 신호만, 비트맵 즉시 `recycle()`, 실패면 즉시 정지(`Screenshotter.probeSecureSignal` → `StopReason.CAPTURE_SECURE`). API 30~33 보안 창 오류 코드 동작은 `[미확인]`.
- `isPassword` 필드 검출 시 정지.
- **CONFIRM 은 폰에서만**: `ApprovalGate` — 일회성·60초 만료·화면 지문 일치·`deviceAuthPassed`(BiometricPrompt)만 승인. 원격 `confirm:true` 같은 플래그는 프로토콜에 없다. CONFIRM 대기 중에는 `AllowlistGuard` 가 모든 원격 동작을 거부한다.
  - v0.1.6(PA-1·PA-2): 승인 지문은 `ConfirmScreenPolicy` — 자기 앱(승인 UI)·시스템 대화상자(생체 인증 시트) 전환은 무시하고, 잠금 전이·화면 꺼짐·다른 앱 전환·대상 소실만 불일치로 본다. 60초 TTL 만료 감시(`ConfirmWatchPolicy`)와 승인 실패(`!ok`) 모두 `CONFIRM_RESOLVED` → ARMED 로 풀어 고착을 남기지 않는다(자동 OFF 유휴 판정에 CONFIRM 포함).

## 3. STOP 하드 킬 (단일 경로)

- 진입: 오버레이 STOP 버튼 · 지속 알림 STOP 액션 · QS 타일 · 앱 홈 STOP · 원격 `stop` → 모두 `AgentController.stopAll()`.
- `KillSwitch.stop()` 이 세대를 올리고 STOPPED 를 세운다 → `beginAction()` 이 null → **STOP 후 새 동작 0건**.
- STOP 시: 승인 폐기 · 유리판/STOP 창 제거 · 아일랜드 `멈춤 — STOP` 표시(2초) 후 제거 · WSS 종료 · FGS 종료 · 설정 `agentOn=false`.
- 재무장은 폰의 ON 스위치(`AgentController.setAgentOn(true)`)로만. 잠금 해제로 풀리지 않는다(`AgentStateMachine`).

## 4. 상태기계와 화면 수명

- 상태: OFF · ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM · ARMED_SCREEN_OFF · PAUSED_LOCKED · STOPPED.
- OFF/무동작: FGS·소켓·알림·유리판·STOP·아일랜드 창 **0**. (접근성 서비스 바인딩은 시스템이 유지할 수 있음 — 잔류 RAM `[미확인]`. `disableSelf()` 미사용.)
- 아일랜드 창은 동작(PREVIEW~VERIFYING)·CONFIRM·STOP 표시 순간에만 add. `hideImmediately()` 는 창을 즉시 제거하고 프레임을 멈춘다.
- STOP 창은 ON 세션 동안 유지되며 아일랜드·유리판보다 나중에 add(위 z). `FLAG_NOT_TOUCHABLE` 아일랜드는 STOP 터치를 물리적으로 가로챌 수 없다.
- 화면 꺼짐 → `ARMED_SCREEN_OFF`(명령 거부 · 재연결 대기), 잠금 → `PAUSED_LOCKED`. 잠금 해제 시 **직전이 ARMED 계열일 때만** ARMED 복귀. v0.1.6(PA-3): 화면 켜짐(SCREEN_ON) 직후에는 잠금 여부를 `state == ARMED` 보다 먼저 봐(`ScreenOnPolicy`) 잠금화면에서는 PAUSED_LOCKED 로 간다(FLAG_KEEP_SCREEN_ON 미유지).
- 무동작 15분(화면 꺼짐 포함) → 자동 OFF. v0.1.6(PA-6): `tree`·`screenshot`·`status` 관찰 조회도 활동으로 집계한다(`ObservationActivity`).
- v0.1.6(PA-5): 「에이전트 끄기」(`setAgentOn(false)`)·페어링 해제(`unpair`)도 `SessionEndPolicy` → `KillSwitch.stop()` 으로 진행 중 동작 세대를 무효화한다(STOP 과 같은 규칙).

## 5. STOP 무충돌 (§7-3 + §13-5)

- STOP 고정 3위치(우하단 → 좌하단 → 우상단). 자유 드래그 없음. 종료 후 1.5초 뒤 우하단 복귀.
- 겹침 판정 = 대상 원(+터치 반경+리플 반경+8dp) ∪ 아일랜드 점유 영역(알약∪버블∪카드+8dp).
- 셋 다 겹치면 동작 취소(`CancelAction`). 카드 펼침이 우상단 STOP 과 겹칠 예정이면 STOP 을 우하단 → 좌하단 순으로 먼저 옮기고, 둘 다 막히면 **카드만 펼치지 않는다**(`PillOnly`) — 동작은 취소하지 않는다.
- 스냅 이동 ≤120ms(alpha 0.6→1), 이동 완료 후 첫 프레임·리드타임 시작.

## 6. 암호화·저장

- `KeystoreVault`: AndroidKeyStore AES-256-GCM. 설정(허용 목록·지문·호스트) · 테마 · 페어 토큰 저장에 사용.
- `allowBackup=false`, `dataExtractionRules` 로 백업·기기 이전 제외.
- 평문 HTTP 금지(`usesCleartextTraffic=false`, `network_security_config.xml`).
- **PC 브리지·실행기 토큰 파일 권한(2026-12-25 후속)**: POSIX 는 0600. Windows 는 `os.chmod` 가 읽기전용 속성만 바꿔 모드 비트가 0o666 그대로라(POSIX 검사만 쓰면 항상 거부) 브리지 `_chmod_600` 이 `icacls /inheritance:r /grant:r "<user>:F"` 로 ACL 을 좁히고, 실행기는 `icacls` DACL 이 현재 사용자·SYSTEM·Administrators 뿐인지 본다(아니면 거부 · fail-closed). `%LOCALAPPDATA%` 아래 기본 상속 ACL 도 같은 세 계정만 갖는 것을 DESKTOP-PN4EJCQ 에서 실측했다. `C:\pickle-work` 같은 공유 루트 아래 토큰은 Users/Authenticated Users 가 들어 있어 거부된다 — 상태 폴더는 반드시 사용자 프로파일 안에 둔다.

## 7. 남은 위험·`[미확인]`

1. 차단 목록 35+8 패키지명 실기기 대조(`verified:false`).
2. 다른 앱의 `FLAG_SECURE` 보호 창의 보편적 사전 감지 가능 여부 → 허용 목록+보안 확인 캡처+fail-closed 로 대체.
3. 우리 오버레이가 가려졌을 때(`HIDE_OVERLAY_WINDOWS`) 감지 방법.
4. 이미 전달한 제스처의 즉시 취소 보장.
5. 실패 잠금(5회/60초→5분)·4MiB·레이트리밋 수치의 우리 앱 적합성.
6. API 30~33 보안 창 오류 코드(`SECURE_SURFACE` 등) 동작.
7. `TYPE_ACCESSIBILITY_OVERLAY` 의 One UI 상태바 대비 z-order(번호 17) · 접근성 컨텍스트 `WindowMetrics`/`displayCutout` 정확도(18) · add/remove 지연·PSS(19) · `FLAG_NOT_TOUCHABLE` 이 접근성 제스처·STOP 터치를 방해하지 않는지(20) · 60fps 실현(21) · 비대칭 홀/폴더블/가로(22).
