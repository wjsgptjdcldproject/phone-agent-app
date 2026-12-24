# 폰-에이전트-앱 (Phone Agent) — v0.1.0 · 3단계 1차 구현

패키지 `com.chunbong.phoneagent` · Kotlin · minSdk 30 · compileSdk/targetSdk 35 · **노루팅** (접근성 단독, Shizuku 제외)
설계 정본: `work/phone-agent-app-plan-2026-12-24/PHONE_AGENT_MASTER_PLAN.md` **v1.2 §1~§13** · `DYNAMIC_ISLAND_DEEP_DIVE.md` · `config/blocked_packages_kr.json`.
기존 「피클과 아이들」 저장소·서버(`com.chunbong.aichatroom`, `ai-chatroom-download.pages.dev`)는 건드리지 않았다.

> 한 줄: 「AI 단톡방(춘봉)이 명령하면 내 안드로이드 폰을 실제로 조작하되, 누르기 0.25초 전에 어디를 누를지 화면에 보여 주고(접근성 오버레이 + 실시간 아일랜드), STOP 한 번으로 즉시 멈추는」 전용 앱.

## 구성

```
phone-agent-app-v1/
├── app/                                   Android 앱 (단일 app 모듈)
│   ├── build.gradle.kts · proguard-rules.pro
│   └── src/
│       ├── main/AndroidManifest.xml       최소 권한 · SYSTEM_ALERT_WINDOW 없음 · Shizuku/셸/루트 0
│       ├── main/assets/config/blocked_packages_kr.json   (초안 35 + 시스템 하드 차단 8, 단일 정본)
│       ├── main/res/                      accessibility_service_config.xml · 네트워크 보안 · 공식 아바타 7종 drawable
│       ├── main/java/com/chunbong/phoneagent/
│       │   ├── core/        Protocol · AgentStateMachine · ActionEvent · AuditLog · Guardrails · SettingsStore
│       │   ├── net/         PcBridgeSpec · PairingPayload · TlsPin · AuthGate/ReplayGuard · ReverseWssClient
│       │   ├── security/    AllowlistGuard · BlockedConfig · KeywordGuard · ScreenGuard · RateLimiter · KillSwitch · ApprovalGate · KeystoreVault
│       │   ├── engine/      ActionBackend · AccessibilityBackend · ActionExecutor · NodeTreeReader · Screenshotter · DisplayScale
│       │   ├── overlay/     StopSnapPlanner(3위치) · GlassOverlay(유리판) · StopWindow · CursorRenderer · ThemeModel/Repository
│       │   │   └── island/  Spring · Motion · Easing · Springs · LiquidBridge · Metaball · IslandMetrics/Geometry ·
│       │   │                IslandShapes · IslandLayer · IslandContentHandoff · IslandCard · IslandCardBridge ·
│       │   │                IslandPillPainter · IslandStackPainter · IslandCompactContent · IslandBubbleContent ·
│       │   │                IslandScene · IslandDirector · IslandView · IslandOverlayController · IslandModels ·
│       │   │                ActionPhrases · IslandAvatarRing · StopSnapIsland · BridgePath
│       │   ├── service/     AgentAccessibilityService · AgentForegroundService · AgentTileService · Notifications · AgentController
│       │   └── ui/          MainActivity · HomeScreen · PermissionsWizardScreen(5단계) · DesignTabScreen · SettingsTabScreen · PhoneAgentTheme
│       └── test/            JVM 단위 테스트 120개 (JUnit 4)
├── bridge/                 phone-agent-bridge (Python) — Tailnet 전용 리버스 WSS · QR 페어링 · 127.0.0.1 로컬 API · tests
├── exec/                   phone-agent-exec (Python) — 로컬 토큰 단독 보유 실행기 초안 · tests
├── docs/                   PROTOCOL · SECURITY · PERMISSIONS_ONBOARDING · DESIGN_TOKENS · PERF_BUDGET · TESTING
├── THIRD_PARTY_NOTICES.md  dynamicisland(MIT) 전문 + 이식 범위 표
├── .github/workflows/android-build.yml
└── gradlew · gradle/wrapper · gradle/libs.versions.toml
```

## 이번 1차 구현에서 한 것

- **안전 불변식**: `AllowlistGuard` default-deny(허용 목록 우선 · 차단 목록/시스템 하드 차단 > 허용 목록 · `tree`/`screenshot` 포함 동일 검사) · `KillSwitch` 단일 STOP 경로(폰 스위치로만 재무장) · `AgentStateMachine` 9상태 · `ApprovalGate`(일회성·60초·화면 지문·생체) · `ScreenGuard` fail-closed.
- **통신**: `ReverseWssClient` 아웃바운드 WSS(지문 고정 + DNS SAN, TOFU 없음, 백오프 1→2→4→8→16→30초, 30초 ping, 4MiB 상한) · `AuthGate`(토큰 실패만 5회/60초→5분) · `ReplayGuard`(seq·ID·만료) · `PairingPayload`(TTL 120초·지문 형식) · `PcBridgeSpec`(MagicDNS·터널 헤더 거부·127.0.0.1 로컬 토큰).
- **실시간 아일랜드(v1.2 §13)**: 원본 수치 그대로 — 스프링 16 프리셋/씬 13 · 액체 다리(LiquidBridge)·메타볼 · squash&stretch · 레이어 크로스페이드(IN 260/OUT 110) · 결과 버블(`BUBBLE_SPLIT 0.46/0.56`) · 자동 카드 1장(`CARD_DROP/WIDEN/GROW`) · `TYPE_ACCESSIBILITY_OVERLAY` 단일 창 · `FLAG_NOT_TOUCHABLE` · 동작 중에만 창(정지 시 0프레임) · `ActionPhrases` 문구 정본(화면 내용 0) · 공식 AI 아바타 7종 컬러 링 · STOP 3위치 무충돌(`StopSnapIsland`).
- **시각화**: 유리판(리플·아바타 커서·배너·빛 테두리, 1회 재생 후 창 제거) · STOP 버튼 창(고정 3위치·스냅 ≤120ms·1.5초 후 우하단 복귀·z 위).
- **앱 UI**: 「피클과 아이들」 톤(화이트 세라믹 + 6색 궤도 링) · 홈(큰 ON/OFF·STOP·CONFIRM 생체 인증) · 권한 5단계 마법사 · 디자인 탭(프리셋·커서·리플·빛 테두리·아일랜드 묶음·미리보기) · 설정 탭(항상 켜짐 5 · 토글 · 라이선스).
- **브리지/실행기 초안**: Tailnet 인터페이스 주소에만 바인딩 · 자체 서명 인증서(DNS SAN 하나) · 1회용 페어 코드 · 토큰 해시만 저장 · 단일 인증 연결 · 터널 헤더 요청 거부 · 명령 큐 없음 · 호출 주체 제한(대화 세션만).

## 검증 결과 (2026-12-24 · Linux 작업실)

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **120 tests, 0 failed** |
| `./gradlew assembleDebug` | BUILD SUCCESSFUL · `app/build/outputs/apk/debug/app-debug.apk` (29.9MB, debug 서명) |
| `aapt2 dump permissions` | SYSTEM_ALERT_WINDOW 없음 · 7개 최소 권한만 |
| `python3 -m unittest discover -s bridge/tests` | 15 tests OK |
| `python3 -m unittest discover -s exec/tests` | 7 tests OK |

상세: `docs/TESTING.md`. **실기기(One UI) 검증 항목은 전부 `[미확인]`으로 분리**했다(`docs/TESTING.md §4`).

## 지금 구현되지 않은 것 / 다음 단계에서 할 것

- **QR 카메라 스캔(CameraX+ZXing)** — 의존성만 추가, 현재는 수동 코드 입력(`pairManual`)으로 대체. 폰 `hello` 첫 프레임에 1회용 페어 코드를 싣는 연결부도 2차 보완.
- `tap_node` 는 텍스트 일치(또는 좌표)만 지원 — 번호 기반 노드 선택은 미구현.
- 릴리스 R8 규칙·서명 키·GitHub 저장소 생성/푸시·Actions 실행은 4단계(사용자 승인 후).
- 다운로드 페이지(`/phone-agent/`)·`version.json`·`_headers` 는 4단계.
- 실기기 검증(One UI z-order·DisplayCutout 값·add/remove 지연·`FLAG_NOT_TOUCHABLE` 상호작용·60fps 등)은 5·7단계.

## 라이선스

dynamicisland(MIT, © 2026 sampple-korea, @ 4fbf47f)의 스프링·형상·액체 다리·치수·타이밍을 이식했습니다. 전문과 파일별 이식 표: `THIRD_PARTY_NOTICES.md`.
