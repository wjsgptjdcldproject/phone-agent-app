# SECURITY — 폰-에이전트-앱 v1 위협 모델과 불변식

정본: `PHONE_AGENT_MASTER_PLAN.md` v1.2 §6·§13-9. 구현 위치와 단위 테스트를 함께 적는다.

## 1. 절대 안전선 (코드에서 지키는 방법)

| 안전선 | 구현 | 테스트 |
|---|---|---|
| `SYSTEM_ALERT_WINDOW` 0 | 매니페스트에 권한 없음 · 모든 오버레이는 접근성 서비스의 `TYPE_ACCESSIBILITY_OVERLAY`(`IslandOverlayController`, `GlassOverlayController`, `StopWindowController`) | APK `aapt2 dump permissions` 출력(권한 목록에 없음) |
| v0.1.12 권한 추가 0(부트만) | `RECEIVE_BOOT_COMPLETED` 하나 추가 — `BootReceiver` 는 `BOOT_COMPLETED` 만 받고 발신자에 같은 권한을 요구. 결제·위치·연락처 권한 없음 · v0.1.13 권한 추가 0 | `aapt2 dump permissions` · `AndroidManifest.xml` · `BootRestorePolicyTest` |
| 루트·`su`·셸 0 | `ActionBackend` 구현체는 `AccessibilityBackend` 단독. `Runtime.exec`/`ProcessBuilder` 호출 없음. `shell` 메서드 없음 | `ProtocolTest.parseValidRequest...` · 소스 grep |
| `0.0.0.0` 바인딩 0 | 브리지 `is_allowed_bind_address` 는 Tailnet 100.64/10 만 허용 | `BridgePureFunctionsTest.test_bind_address_must_be_tailnet_only` |
| 명령 경로 격리 | 로컬 API 는 127.0.0.1 + 256bit 로컬 토큰(0600). `CF-Connecting-IP`/`CF-Ray` 헤더·비루프백 거부. 전용 실행기만 토큰 보유, 호출 주체 표식(`PHONE_AGENT_EXEC_CALLER=chunbong-session`) 없으면 거부, 단톡방 웹 서버·터널 부모 프로세스 거부 | `test_bridge.py`, `test_exec.py` |
| 토큰·화면 내용 로그 0 | `AuditLog` 는 화이트리스트 필드만 직렬화. 아일랜드 문구는 고정 템플릿+앱 라벨+경과뿐 | `ProtocolTest.auditLog...`, `ActionPhrasesTest.inputContentNeverAppearsInAnyPhrase` |
| 원격으로 STOP·리드타임·시각화 우회 불가 | 프로토콜에 관련 필드 없음. `DisplayScale.effectiveLeadTimeMs` 는 요청값을 무시하고 250ms. STOP 위치 변경 메서드 없음 | `DisplayScaleTest.remoteCanNeverShortenLeadTime` · `ProtocolTest` |
| 승인 없는 유료·계정·공개 행위 0 | 앱이 결제·로그인·게시를 하지 않는다. 민감 동작은 폰 CONFIRM | `SecurityModelsTest.approvalGate...` |

## 2. 보호 화면 fail-closed

- **허용 목록 우선(default-deny)**: `AllowlistGuard` — 기본 0개 = 전부 거부. 사용자가 폰에서 체크한 앱만 제어.
- 우선순위: 설정 로드 실패 → 화면 꺼짐 → 잠금 → CONFIRM 대기 → 레이트리밋 → 비밀번호 필드 → 패키지 불명/창 없음 → **시스템 하드 차단 > 차단 목록 > 허용 목록** → 민감 키워드(v0.1.12).
- **모든 애플리케이션 창(분할 화면 포함)** 검사. `tree`·`screenshot` 도 같은 검사.
- 차단 목록 정본: `app/src/main/assets/config/blocked_packages_kr.json` — 한국 금융·간편결제·인증·OTP·비밀번호 관리자 **35개 초안** + 시스템 하드 차단 **8개**. 모두 `verified:false` `[초안/미검증]` — 실기기 패키지명 대조 전이며 그래도 그대로 차단한다.
- 키워드 가드(v0.1.12): `keyword_guard.keywords` 14개가 단일 정본. 대소문자 무시 부분 일치. 노드별 **문맥**으로 나눔:
  - **ACTIONABLE(fail-closed)** — 편집 필드(`isEditable`·`isPassword`) · 힌트(`hint`) · 클릭 가능한 **짧은 액션 라벨**(키워드 길이+4자 이하 — 「송금」·「결제하기」 버튼) · 카테고리 미분류(`OTHER`) → 읽기 포함 모든 동작 `4005 keyword_guard`.
  - **PROSE** — 허용된 일반 앱의 **편집 불가·비액션 산문**(채팅 목록 미리보기 같은 문장) 안에서만 일치 → **읽기 전용 `tree`·`screenshot` 만** 허용하고 일치 노드를 마스킹한다(`tree` `"redacted":"[redacted]"` — 텍스트 자체는 여전히 싣지 않음 · `screenshot` 일치 노드 영역을 비트맵에서 검게 덮음 · 덮지 못하면 캡처 내보내기 0). `tap`·`long_press`·`swipe`·`type_text`·`key`·`open_app` 은 계속 `4005 keyword_guard`.
  - 민감 앱 패키지(차단·하드 차단)는 패키지 단계에서 먼저 거부되어 키워드 완화 경로에 도달하지 않는다. 허용 목록 밖 앱도 동일. `isPassword` 필드는 `PASSWORD_FIELD` 로 먼저 거부.
  - 차단 진단은 `error.data` 에 **원문 없이** — `reason`·`action`·`keyword_category`·`keyword_scope`·`matched_condition` 만 싣는다(`Protocol.errorForKeyword`).
- **v0.1.13 — 안전 탈출 내비게이션 화이트리스트(`SafeNavigationPolicy`)**: 키워드가 걸린 화면(prose·actionable 모두)에서도 **입력·전송·결제·확인이 불가능한 이동**만 허용한다 — `key back` · `key home` · **허용 목록 안 일반 앱(비차단·비하드차단)으로의 `open_app`**. 보안선 유지: 차단/하드 차단 패키지(금융·결제·인증) 화면에서의 back·home·open_app → `BLOCKED_APP`/`HARD_BLOCKED` · `PASSWORD_FIELD` · `CONFIRM_ACTIVE` · `LOCKED` · `SCREEN_OFF` · `NOT_ALLOWLISTED` 가 모두 키워드보다 먼저 거부. `recents`·탭·스와이프·입력은 화이트리스트 밖(계속 `4005 keyword_guard`). 근거: 실전 P0(당근 검색 결과 산문 1건에 `key back` 까지 막혀 데드엔드 · Pickle 채팅의 “보안·금융” 문구에 일반 앱 `open_app` 까지 막힘).
- **v0.1.13 — screenshot 마스킹 정직화(`RedactionPolicy.classify/plan`)**: 뷰포트 안에 **보이는** flagged 노드만 검게 덮고, 0크기·화면 밖 노드(교차 면적 0)는 보이지 않으므로 건너뛴다(`skipped_invisible`). 보이는 노드인데 가리지 못하거나 손상(음수 크기·NaN·기하 없음)된 경우만 `redaction_unavailable` 로 캡처를 내보내지 않는다(fail-closed). 노드 텍스트는 응답에 싣지 않는다.
- **v0.1.13 — `open_app` 멱등성**: 대상 패키지가 이미 전경이면 `startActivity` 를 다시 부르지 않고 `already_open:true` 로 답한다(검사·패키지 판정은 그대로 통과한 뒤에만). 기기 기본 홈(런처 · `CATEGORY_HOME`)은 허용 목록에 없어도 **`open_app` 출발점으로만** 허용한다(런처에서 탭 등 다른 동작은 `HARD_BLOCKED` 유지).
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
- **v0.1.13 — 작업 세션 상시 아일랜드**: `session_start` 또는 세션 밖 첫 실제 명령 → 세션 시작(기본 유휴 60초 · `session_end`·`STOP`·WSS 단절·화면 꺼짐·잠금·OFF → 종료). 세션 중 아일랜드는 **표시 전용** (`FLAG_NOT_TOUCHABLE` 유지 · 원격으로 아일랜드 문구·위치·테마를 바꾸는 필드 없음). 문구는 고정 템플릿 + 정제된 세션 라벨(24자) + 경과 초뿐이고, 대상 라벨(`tap_node`)은 16자 절단·민감 키워드/개인정보 패턴이면 `[가림]` · `type_text` 입력 내용은 절대 표시하지 않는다(`CommandLabelPolicy`). 대기 상태에서는 프레임 루프 0fps · 1초 틱 코루틴만.
- STOP 창은 ON 세션 동안 유지되며 아일랜드·유리판보다 나중에 add(위 z). `FLAG_NOT_TOUCHABLE` 아일랜드는 STOP 터치를 물리적으로 가로챌 수 없다.
- 화면 꺼짐 → `ARMED_SCREEN_OFF`(명령 거부 · 재연결 대기), 잠금 → `PAUSED_LOCKED`. 잠금 해제 시 **직전이 ARMED 계열일 때만** ARMED 복귀. v0.1.6(PA-3): 화면 켜짐(SCREEN_ON) 직후에는 잠금 여부를 `state == ARMED` 보다 먼저 봐(`ScreenOnPolicy`) 잠금화면에서는 PAUSED_LOCKED 로 간다(FLAG_KEEP_SCREEN_ON 미유지).
- **v0.1.12 — 저전력 상시 대기**: `FLAG_KEEP_SCREEN_ON` 은 실행 중(PREVIEW~CONFIRM) 과 ARMED 의 active window(명령 직후 20초 · `StandbyPolicy`) 에서만. ARMED 대기는 화면 유지 0 · 폴링 0 · WSS heartbeat 만. ARMED 대기 중 화면이 꺼지면 세션(STOP 핸들 창·FGS·WSS)을 유지하지만 명령은 `4006 screen_off` 로 거부되고, 화면이 켜질 때 잠금화면이면 `PAUSED_LOCKED` 로 세션을 정리한다(잠금 상태 동작 0 · 잠금·생체인증 우회 0). 동작·승인 중 화면 꺼짐은 기존대로 즉시 중단(`ARMED_SCREEN_OFF` · 연결 종료).
- **v0.1.12 — 재부팅 자동 복귀**: `BOOT_COMPLETED` 에서는 사용자가 ON 스위치로 켜 둔 의도(`resumeAfterBoot`)가 있고 페어링 자격이 있으며 상태 OFF 일 때만 `PHONE_TURN_ON` 으로 저전력 대기 복귀(`BootRestorePolicy`). 사용자가 OFF·STOP·자동 OFF 로 끄면 `resumeAfterBoot=false` → 절대 복귀하지 않는다. 잠금화면이면 `PAUSED_LOCKED` 로 두고 잠금 해제 전까지 세션을 열지 않는다. 새 권한은 `RECEIVE_BOOT_COMPLETED` 하나뿐(보호 브로드캐스트).
- 무동작 15분(화면 꺼짐 포함) → 자동 OFF. v0.1.6(PA-6): `tree`·`screenshot`·`status` 관찰 조회도 활동으로 집계한다(`ObservationActivity`). v0.1.12: 설정 「자동 OFF」에 `0 = 항상(자동 OFF 없음)` 추가(기본값 15분 유지) — 상시 대기는 사용자가 이 값을 고르면 유지된다.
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

## 8. v0.2.0 — 스마트 보안 가드 v2 (L0/L1/L2 · 행동 기준)

- **판정 단위**: 화면 글자 → **행동 + 타깃(누르는 노드) + 필드(입력 대상)**.
- **L0(항상 허용)**: `key(back/home/recents)` · `swipe` · `tree` · `screenshot` · 비금융 허용 앱 `open_app` — 패키지 불변식(차단 42 · 하드 8 · allowlist default-deny) 통과 시 화면 글자를 보지 않는다.
- **L1(읽기 마스킹 · 탐색 계속)**: 일반 앱 산문의 민감 단어는 차단 사유가 아니라 `kw` 라벨 · 데이터 모양(계좌·카드·주민·휴대폰·이메일·긴 숫자)은 `[redacted:<kind>]` · 스크린샷은 보이는 flagged 노드만 검게, 못 덮으면 캡처를 버리지 않고 `mode:"text"` 로 강등.
- **L2(CONFIRM · 폰 생체/기기 인증)**: ① 짧은 위험 버튼 라벨(`≤30자 · ≤4단어` · `SmartGuardPolicy.RISK_LABELS` — 송금·이체·결제·구매·주문·삭제·전송·보내기·구독·탈퇴·차단·신고·로그아웃·로그인·인증·등록·허용·전화 걸기) ② 위험 리소스 id(`send|delete|pay|buy|order|checkout|submit|add_to_cart|unsubscribe|logout`) ③ 민감 입력 필드(OTP·카드번호·계좌번호·비밀번호·CVC·주민등록번호 힌트/id/inputType) ④ 확인 대화상자 버튼(「삭제하시겠습니까? [취소][확인]」의 [확인]·[예]).
- **비밀번호 필드는 필드 단위**: 화면에 비밀번호 필드가 있어도 `back`/`home`/`open_app`·다른 필드 탭은 허용 — 그 필드를 탭하거나 입력할 때만 `PASSWORD_FIELD`.
- **불변식 유지**: 차단 패키지 42(읽기 포함 거부)·하드 차단 8·allowlist default-deny·CONFIRM 미승인 상태 전 원격 동작 거부·리드타임(일반 250ms / 고속 80ms 는 폰 로컬 토글에서만)·시각화 실패 시 탭 0·STOP 하드 킬·잠금·화면 꺼짐 거부·미분류 키워드 fail-closed(`KEYWORD_GUARD`).


## 9. v0.2.1 — 오탐 제거와 진단·대조 강화 (안전선 불변)

- **F2 `capture_secure` 오탐 제거(`ScreenshotProbePolicy`)**: `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)`(AOSP 서버측 333ms 간격 제한)은 보안 신호가 아니라 허용하고, 직전 `takeScreenshot` 요청에서 350ms 안이면 프로브를 건너뛴다. **`ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` · `NO_ACCESSIBILITY_ACCESS(2)` · `INVALID_DISPLAY(4)` · `INVALID_WINDOW(5)` · `INTERNAL_ERROR(1)` · 예외/시간 초과는 그대로 fail-closed(`capture_secure`).** 화면의 FLAG_SECURE 보호는 변경 없음.
- **F3 진단 분리(`DispatchGate`)**: `UNKNOWN` 두 분기를 `PREVIEW_LOST("preview_lost")` · `SERVICE_CHANGED("service_changed")` 로 나눈다 — 동작을 실제로 실행하지 않는다는 안전선은 그대로이고, logcat(`ActionExecutor` `denied stage=…`, `AgentController` `gate denied reason=…`)으로 원인을 구분한다.
- **F4 app_map 전경 패키지 대조(`HybridReadPolicy`)**: `tree` 응답의 `app_map` 은 **전경 패키지와 같은 힌트일 때만** 붙는다(패키지 없는 범용 힌트 `""`/`"*"` 예외 · 전경을 모르면 fail-closed). 다른 앱 화면에 잘못된 화면 지도가 붙어 에이전트 판단을 흔들던 문제를 막는다. `tree` 응답에 `package`(실제 전경) 추가 — 브리지는 이 값으로 `ui_pkg` 를 보정한다.
- **F5 `if_none_match`**: rev 스킵은 fresh 읽기 **전** rev 와 직전 스크린샷 의미 트리 다이제스트가 모두 같을 때만 `unchanged:true`.
- **터치 흔적 UX(`TouchTracePolicy`)**: 유리판 가시 시간 950ms(0.85~1.1초) — 실행 타임라인(고속 리드 80ms · 재확인 40ms · 시각화 실패 시 탭 0)은 **바뀌지 않는다**. 좌표 없는 동작의 유리판 생략(B-4)과 STOP·취소·화면 꺼짐·오류 시 즉시 `hide()` 규칙도 그대로.

## 10. v0.2.2 — 스로틀 오판·느린 앱 전환 보정 (안전선 불변)

- **N-1 스로틀 ≠ 보안 화면**: `screenshot` 캡처 경로도 `ScreenshotProbePolicy` 로 판정한다 — `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 은 AOSP 333ms 간격 제한이라 보안 신호가 아니고, 380ms 안전 간격까지 기다렸다가 1회 재시도한다. 재시도까지 스로틀이면 **4008 `capture_throttled`**(재시도 가능)로 돌려주고, **4005 `capture_secure` 는 보안/$ERROR_* 실패에만 남긴다**(`SECURE_WINDOW(6)` 등은 그대로 fail-closed).
- **N-2 `open_app` 전경 확정**: 관측 창을 늘려(최소 900ms · 이벤트 대기 · 기한 직전 강제 창 재확인) 앱 전환을 놓쳐 `verified:false` 가 되는 오탐을 줄인다 — 실행·가드·리드타임 불변.
- **N-3 app_map 힌트 카탈로그**: 브리지 로컬 상태(저장된 app-map)만 `tree` params `app_map_hints` 로 폰에 내려간다(외부 전송 0 · 새 권한·저장소 0). 폰의 전경 패키지 대조(F4)는 그대로다.
- **N-4 no-op 탭**: `postverify:no_change` 결과는 실패 경고 카드 대신 조용한 한 줄 — 문구는 고정 템플릿뿐(화면 텍스트 없음).
- **N-5 `unchanged` rev 유지**: `peekSemanticTree` 는 fresh 읽기이지만 rev 를 올리지 않는다 — 스냅샷·해시 스킵 계약에 영향 없음.
- **N-6 SAFE_GAP_MS 380ms**(서버 최소 333ms + 47ms 여유).
- **불변식**: 차단 패키지 42(읽기 포함 거부) · 하드 차단 8 · allowlist default-deny · CONFIRM 미승인 상태 전 원격 동작 거부 · 리드타임(일반 250ms / 고속 80ms 는 폰 로컬 토글에서만) · 시각화 실패 시 탭 0 · STOP 하드 킬 · 잠금·화면 꺼짐 거부 · 미분류 키워드 fail-closed. **새 권한·새 저장소·외부 전송 0** (`SYSTEM_ALERT_WINDOW` 여전히 없음).
