# PERMISSIONS_ONBOARDING — 설치 전 안내(다운로드 페이지용) + 앱 안 5단계 마법사 문구 + v0.1.3 첫 로딩 자동 권한 온보딩

정본: `PHONE_AGENT_MASTER_PLAN.md` v1.2 §7-2. 4단계에서 `public/phone-agent/index.html` 에 실을 문구와 같은 내용이다.
*버전·기기별 기본값·메뉴명은 `[미확인]` — 실기기(One UI)에서 확인해 확정한다.*

## 0. v0.1.3 — 설치 후 첫 로딩 자동 전체 권한 온보딩 (`AutoOnboardingScreen`)

혜성 님 지시(2026-12-25 07:04): `"앱 설치하면 자동으로 권한 먼저 요청하게 해 줘. 어차피 이거 앱 나만 사용할 거니까."`

- **진입 조건**: 앱 첫 로딩(또는 미승인 권한이 남은 상태로 다시 열 때) → 미승인 권한이 1개라도 있으면 자동으로 온보딩 화면 표시. 전부 승인된 상태(예: v0.1.2 → v0.1.3 업데이트 직후)면 홈으로 바로 진입.
- **자동 순서**(정본 `core/PermissionOnboarding.kt` · 단위 테스트 `PermissionOnboardingTest`):

| 순서 | 단계 | 요청 방법 | 승인 판정 (`ui/PermissionChecks.kt`) |
|---|---|---|---|
| ① | 알림 | `POST_NOTIFICATIONS` 런타임 요청 (API 33+). API 30~32는 앱 알림 설정 화면 | `checkSelfPermission(POST_NOTIFICATIONS)` / API<33 `areNotificationsEnabled()` |
| ② | 카메라 | `CAMERA` 런타임 요청 (QR 페어링 스캔용) | `checkSelfPermission(CAMERA)` |
| ③ | 배터리 최적화 예외 | `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (`package:` URI) → 실패 시 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 폴백 | `PowerManager.isIgnoringBatteryOptimizations` |
| ④ | 접근성 서비스 | `ACTION_ACCESSIBILITY_SETTINGS` 직접 이동 → 목록에서 「폰-에이전트-앱」 사용 켜고 복귀 | `ENABLED_ACCESSIBILITY_SERVICES` · `AccessibilityManager.getEnabledAccessibilityServiceList` · `AgentAccessibilityService.isConnected()` |

- **동작 규칙**: 각 단계는 온보딩 화면에 들어온 뒤 **한 번만 자동 실행**한다. 거부·미완료한 단계는 `attempted` 로 기록하고 **건너뛰어 나머지 미승인 권한을 계속 순서대로 자동 요청**한다(`PermissionOnboarding.nextAutoStep` — 무한 반복 금지). 시도한 뒤에도 미승인이면 그 카드는 「필요」 + 버튼으로 수동 재시도할 수 있고, 미시도 카드는 「대기」 + 버튼. `MainActivity.onResume()` 이 `resumeTick` 을 올리면 승인 상태를 다시 읽어 다음 단계로 자동 진행하고, **4개 모두 승인되면 `onAllGranted()` → 홈(tab 0) 자동 진입**. 시스템 뒤로가기 = 「나중에」.
- **v0.1.4 수정 — 「한 번에 한 단계만」**: v0.1.3 은 `LaunchedEffect(snapshot, attempted)` 가 `attempted` 변경마다 다시 시작해 350ms 간격으로 **네 단계를 결과를 기다리지 않고 연달아 실행**했다(권한 대화상자 위에 카메라 권한·배터리·접근성 설정 화면이 겹쳐 열림). ⇒ 순수 상태 `AutoOnboardingState`(attempted · pending · pauseTickAtLaunch)로 분리 — pending 이 있으면 다음 단계를 내주지 않고, Activity `onPause`(`pauseTick`)로 실제 화면을 다녀온 뒤 `onResume` 또는 권한 결과 콜백(`settle`)이 왔을 때만 대기 해제 후 다음 단계를 예약한다. 이미 승인된 단계는 `nextAutoStep` 이 건너뛰고, 거부한 단계는 attempted 로 남아 다시 자동 요청하지 않는다. 시작 화면을 열지 못한 단계는 건너뛰고 다음 단계로 이어 간다. (테스트: `PermissionOnboardingTest.autoOnboarding*` 5건)
- **v0.1.5 수정 — 첫 실행 크래시(F-A)**: `MainActivity : FragmentActivity` 인데 `androidx.fragment` 직접 의존성이 없어 `biometric 1.1.0` 이 끌어온 **fragment 1.2.5** 의 `validateRequestPermissionsRequestCode` 가 `activity 1.9.3` 의 requestCode(≥0x10000)에 `IllegalArgumentException: Can only use lower 16 bits for requestCode` 로 앱을 죽였다(대화상자가 뜨기 전 사망) → `androidx.fragment:fragment-ktx:1.8.9` 명시 고정(1.8.9 의 `validateRequestPermissionsRequestCode` 는 no-op). 실기기 SM_S928N: revoke → 첫 실행 크래시 0 → 알림 → 카메라 대화상자 순차 표시 → 홈 자동 진입 확인(`DEVICE_QA_S928N_v0.1.5_2026-12-26.md`).
- **「나중에」 스킵**: 이번 실행 동안만 유지하며 홈 최상단 배너(`⚠ 권한 설정 N개 남았어요 — 이어서 설정 ›`)로 **1탭 재실행**한다. 앱을 다시 열면 미승인 권한이 남은 한 자동 재개된다.
- **`SYSTEM_ALERT_WINDOW` 없음 유지**: 오버레이·STOP·아일랜드·커서는 전부 `TYPE_ACCESSIBILITY_OVERLAY`(접근성 서비스)만 사용하므로 별도 오버레이 권한을 추가하지 않는다(매니페스트 무변경).
- **매니페스트 추가 1건(일반 권한)**: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` — ③ `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 다이얼로그를 띄우려면 필요한 일반 권한(런타임 대화상자 없음).
- **차단목록 +7 (v0.1.3)**: 2026-12-25 SM_S928N 실기기 QA 대조에서 누락을 확인한 금융·인증 앱 7개 추가(35 → 42) — `com.samsung.android.samsungpass` · `com.samsung.android.samsungpassautofill` · `com.samsung.android.authfw` · `com.azure.authenticator` · `com.paypal.android.p2pmobile` · `com.komsco.kpay` · `com.sktelecom.smartcard.SmartcardService`.


## A. 설치 전 안내 — 다운로드 페이지(`/phone-agent/`)에 둔다(앱 밖)

1. APK 를 열면 **출처를 알 수 없는 앱 설치 허용**을 묻는 경우가 있어요 → 그 앱(브라우저·내 파일)에만 **허용**(1회).
2. **Play Protect 경고**가 뜨면 `자세히` → `그래도 설치` → `설치`. *(Play Protect 자체 앱 검사는 끄지 않는다.)*
3. 삼성 One UI 6.1.1+ 신규 기기는 **보안 위험 자동 차단(Auto Blocker)** 이 기본 활성이라 설치가 막힐 수 있어요 →
   `설정 → 보안 및 개인정보 보호 → 보안 위험 자동 차단 → 잠시 OFF → 설치 → 다시 ON`.
4. **완전 차단 시 대체 경로**: ① 메인 PC에서 `adb install`(USB 디버깅) ② 그래도 안 되면 **중단하고 보고**(우회 시도 금지).

## B. 앱 안 권한 마법사 — 첫 실행 (`PermissionsWizardScreen`, 3단계 2차 보완)

- **설치 전 안내 카드(2단 온보딩)** — 권한 탭 맨 위: ① `Play Protect 경고 → 자세히 → 그래도 설치 → 설치`(Play Protect 자체 앱 검사는 끄지 않음) ② `삼성 보안 위험 자동 차단(Auto Blocker) 잠시 OFF → 설치 → 다시 ON` + 완전 차단 시 PC `adb install` 대체 경로 · 「보안 설정 열기」 버튼 · 「두 단계를 확인했어요」 체크.
- **보안 · 차단 정책 카드** — `blocked_packages_kr.json` 로드 상태(성공: 금융·결제·인증 35 · 시스템 하드 8 · 키워드 14 / 실패: 모든 동작 거부) · default-deny 설명.
- 5단계 마법사:

| 단계 | 제목 | 안내 문구 | 버튼 |
|---|---|---|---|
| 1 | 제한된 설정 허용 (Android 13+) | 접근성 스위치가 회색이면 `설정 → 앱 → 폰-에이전트-앱 → ⋮ → 제한된 설정 허용` 후 기기 인증을 완료하세요. | 앱 정보 열기 |
| 2 | 접근성 켜기 | AI가 누를 위치를 미리 보여주고 제어하려면 접근성을 켜세요(One UI 경고 시 확인). 별도 오버레이 권한은 필요 없습니다. | 접근성 설정 열기 |
| 3 | 배터리 예외 | 중단 방지를 위해 절전 않을 앱 / 제한 없음으로 설정하세요. ①`설정→배터리→백그라운드 사용 제한→절전 않을 앱` ②`설정→앱→배터리→제한 없음` ③`최근 앱→잠금`. | 배터리 설정 열기 |
| 4 | 폰 Tailscale 준비 | Play 스토어에서 Tailscale 설치 → 메인 PC와 같은 계정 로그인 → VPN ON → MagicDNS 켬 → Tailscale도 배터리 예외(제한 없음) → 브리지 호스트 `desktop-pn4ejcq.tail829baf.ts.net` 에 연결되는지 확인. | Tailscale 열기 |
| 5 | QR 페어링 · 허용 앱 고르기 · 0.25초 리플 체험 | **`QR 카메라로 스캔`(CameraX + ZXing core `QrDecoder`)** · 카메라 권한 거부 시 `QR 내용 붙여넣기(phoneagent://pair?…)` 또는 수동 코드(호스트·포트·지문 SHA-256 64자·1회용 코드). 스캔하면 `controller.pairFromQr` → 지문 고정 · 1회용 페어 코드를 hello 에 실음 → 허용 앱 고르기(기본 0개) → 0.25초 리플 체험. | QR 카메라로 스캔 · QR 문자열로 페어링 · 페어링 저장 · 허용 앱 고르기 |

### 상태 카드
- 켜짐(초록) / 꺼짐(회색) / 잠김(회색·경로 안내).
- 접근성 서비스가 강제 종료로 사라지면 홈의 「접근성 서비스: 꺼짐」 표시 → 권한 탭 재안내.
- 배터리 예외 미설정·Tailscale 미연결·미페어링이면 홈 ON 버튼이 비활성 + 안내 문구.

## C. 구현 상태(초안)

- 마법사 5단계 화면·설정 딥링크·페어링 검증·허용 앱 고르기(설치된 LAUNCHER 앱 목록 체크) 구현됨.
- **QR 카메라 스캔(CameraX+ZXing)은 아직 붙이지 않았고 수동 코드 입력으로 대체**한다. 의존성은 이미 추가돼 있다(`camera-*`, `zxing-core`, `CAMERA` 권한은 페어링 화면에서만 런타임 요청).
- 수동 페어링은 `PairingPayload`(version·host·port·fingerprint64hex·code·exp) 검증을 통과해야 저장된다. 지문·호스트는 QR 로만 바뀐다.
