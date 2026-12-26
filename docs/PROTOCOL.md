# PROTOCOL — 폰-에이전트-앱 v1 (초안 구현 기준)

정본 설계: `work/phone-agent-app-plan-2026-12-24/PHONE_AGENT_MASTER_PLAN.md` v1.2 §5.
이 문서는 **구현된 코드**(`core/Protocol.kt`, `net/PcBridgeSpec.kt`, `net/AuthGate.kt`, `net/ReverseWssClient.kt`, `bridge/phone_agent_bridge.py`)와 설계의 대조표다.

## 1. 연결 방향

```
폰(ReverseWssClient) ── 아웃바운드 WSS ──▶ 메인 PC 브리지 (Tailscale 인터페이스 주소에만 바인딩)
폰 리스닝 소켓: 0개
```

- 주소: `wss://desktop-pn4ejcq.tail829baf.ts.net:<PORT>/ws` (MagicDNS 호스트명만. IP 직접 접속 금지)
- TLS: 브리지 자체 서명 인증서. CN·DNS SAN = `desktop-pn4ejcq.tail829baf.ts.net` 하나만(IP SAN 없음)
- 폰 검증(`TlsPin.verify`): **SHA-256 지문 고정(상수시간) + DNS SAN 완전 일치 + 호스트 화이트리스트**. TOFU 없음
- heartbeat: 30초(OkHttp `pingInterval(30s)` / 브리지 ping) — **v0.1.7 A18**: 브리지 ping 에 식별 토큰을 실어 보내고 **pong 수신 시각으로만** `last_seen` 을 갱신한다(10초 안에 그 토큰의 pong 이 없으면 세션 무효화·`4001 pong_timeout`). 이전에는 ping 송신만으로 생존으로 판단했다.
- 재연결: 폰 주도. 백오프 1→2→4→8→16→30초 상한 (`Guardrails.BACKOFF_SECONDS`)
- **v0.1.12 — `onAvailable` 즉시 재연결**: `ConnectivityManager.NetworkCallback.onAvailable` 이 오면 직전 망 키와 무관하게(망 소실 `LOST` 뒤 included) `reconnectNow()` — 시도 횟수 `attempt=0` 으로 지수 백오프를 초기화하고 새 소켓을 연다(`ReconnectTriggerPolicy` · `ReverseWssClient.doReconnectNow`).
- **v0.1.12 — 저전력 상시 대기**: ON 세션은 ① 실행 중(PREVIEW~CONFIRM) ② 명령 직후 active window(20초 · `StandbyPolicy.ACTIVE_WINDOW_MS`)일 때만 Active(화면 유지 `FLAG_KEEP_SCREEN_ON` · 오버레이 활성). 그 밖의 ARMED 대기는 저전력 대기 — 화면 유지 0 · 폴링 0 · WSS 연결/30초 heartbeat 만 유지한다. `status`·`hello`·`stop` 은 깨우지 않는다.
- **v0.1.12 — 화면 꺼짐 대기(ARMED)**: 대기 중 화면이 저절로 꺼지면 세션(STOP 핸들 창·FGS·WSS)을 유지한다(이전: 즉시 연결 종료). 이때 명령은 `4006 screen_off` 로 거부되고, 화면이 다시 켜질 때 잠금화면이면 `PAUSED_LOCKED` 로 세션을 정리한다(잠금·생체인증 우회 0). 동작·승인 중 화면이 꺼지면 기존대로 중단(`ARMED_SCREEN_OFF` · 연결 종료).
- **v0.1.12 — 재부팅 자동 복귀**: `BOOT_COMPLETED`(`BootReceiver`) → 사용자가 ON 으로 켜 둔 의도(`resumeAfterBoot`)가 있고 페어링 자격이 있으며 상태 OFF 일 때만 폰 ON 스위치와 같은 `PHONE_TURN_ON` 경로로 저전력 대기 복귀(`BootRestorePolicy`). OFF·STOP·자동 OFF 로 끈 경우 복귀 0 · 잠금화면이면 `PAUSED_LOCKED` 로 두고 잠금 해제 전에는 세션을 열지 않는다 · 접근성 서비스가 아직 없으면 연결 시점에 복귀.
- 프레임 상한 4MiB (`Guardrails.MAX_FRAME_BYTES`) — 초과 시 close 1009
- ON 세션(ARMED 계열) 동안만 연결. OFF·STOP·동작 중 화면 꺼짐·잠금 → 즉시 종료 (v0.1.12 — ARMED 대기의 화면 꺼짐만 유지)

## 2. 첫 프레임 인증 (`hello`)

```json
{"jsonrpc":"2.0","id":"hello-1","method":"hello",
 "params":{"version":1,"token":"<64 hex 256bit>","device":"Samsung ...","caps":"tap,long_press,swipe,type_text,key,open_app,screenshot,tree"}}
```

- 페어링 전 첫 연결: `params.code` 에 1회용 페어 코드(TTL 120초)를 함께 보내 브리지가 토큰 해시·지문을 저장한다
  (`BridgeCore.complete_pairing`). 토큰 원문은 브리지에 저장하지 않는다(SHA-256 해시만).
  **구현(3단계 2차)**: `ReverseWssClient` → `HelloPayload.params(token, device, caps, pairCode)` 가 `PairingPayload`/`pairManual` 로 저장한 1회용 코드(Keystore 암호화 · 만료 시각 검사)를 `code`(대문자)로 싣는다. 브리지가 AUTHENTICATED 를 돌려주면 폰은 저장된 코드를 지운다. 이미 페어링된 뒤에는 `code` 키를 보내지 않는다(토큰 해시로만 인증).
- **hello 응답 id(2026-12-25 후속)**: 브리지는 hello 요청의 `id` 를 그대로 응답에 돌려준다 — `id` 가 비지 않은 문자열 1~128자가 아니면 close `4001 bad_hello`(폰 `HelloAck` 은 `id == "hello-1"` 로 판별).
- 인증 전 명령 차단. 인증된 제어 연결은 하나만. 같은 기기 재연결은 옛 세션 생존(**v0.1.7 A18: 옛 소켓에 탐침 ping → 2초 안에 pong 이 와야 생존** · 무응답이면 교체하며 옛 소켓은 `4001 replaced`, 옛 대기자는 `RPC_ERR_RESULT_UNKNOWN` → HTTP 504) 확인 후 교체.
- **페어 코드 발급(v0.1.7 A14)**: 실행 중인 브리지 인스턴스가 발급한다 — 서버 시작 시 stdout URI 또는 로컬 API `POST /pairing/new`(루프백 + 로컬 토큰) → `{ok, uri, code, fingerprint, expires_at, ttl_seconds}`. CLI `--print-pairing` 은 산출 후 종료되는 프로세스의 견본일 뿐 페어링되지 않는다(종료 코드 2).
- **폰의 페어링 표시(v0.1.7 A14)**: 로컬 저장만으로 「완료」라 하지 않는다 — 미완료 · 등록 대기(첫 연결 확인 중) · 인증 완료(hello 인증 성공) · 재발급 필요(코드 만료) 로 나눈다.
- 실패 잠금: 5회/60초 → 5분. **토큰 인증 실패만** 집계(`AuthGate`). 중복 연결 거부·네트워크 오류는 미산입.

## 3. 리플레이 가드 (v0.1.4 적용)

- `ReplayGuard`: 세션 순번(엄격히 증가) · 명령 ID(최근 512개) · 만료시간(now > expiresAtMs 거부)
- **수신 경로 적용(v0.1.4)**: 브리지는 명령 `params` 에 `_seq` · `_command_id` · `_expires_at_ms` 를 붙이고, 폰은 `BridgeReplayFieldsParser` 로 세 필드를 요구해 `ReplayGuard.accept` 로 검사한다(필드 누락·만료·중복·역순 → `-4002 replay_rejected`). 새 세션 `AUTHENTICATED` 시 가드를 초기화한다.
- **hello 응답 판별(v0.1.4)**: 폰은 `HelloAck.classify` 로 JSON 파싱해 `id == "hello-1"` · `error` 유무를 본다(이전 문자열 검사가 Python `json.dumps` 공백과 성공 `result` 의 `"error":""` 키 때문에 실패·오인이 냈다). 인증 응답이 10초 안에 없으면 소켓을 끊고 백오프 재연결한다(`AUTH_TIMEOUT_SECONDS`).
- **파싱 오류 응답(v0.1.4)**: 깨진 JSON/-32700, 형식 틀림/-32600, 모르는 메서드/-32601, params 비객체/-32602 를 `Protocol.parseRequestDetailed` 로 구분해 id 가 있으면 JSON-RPC 오류로 답한다.
- 브리지는 명령 큐가 없다 — 폰 연결이 없으면 503. 결과 불명 변이는 자동 재전송하지 않는다.

## 4. 메서드 (v1 최소 집합 — `Protocol.METHODS`, 11개)

| method | params | 응답 `result` | 비고 |
|---|---|---|---|
| `hello` | version, token, device, caps, (code) | accepted | 인증 |
| `status` | — | state, link, version, protocol, allowlist_count, screen, paired, blocked_loaded, blocked_count, hard_blocked_count, keyword_count, **standby(idle\|active), keep_screen_on, active_window_ms, active_window_remaining_ms** (v0.1.12) | 상태 · 깨우지 않음 |
| `tree` | — | nodes(요약 JSON 문자열), truncated, **keyword_guard**(v0.1.12 · PROSE 마스킹 시에만) | 허용/차단·창·키워드 검사 통과 필요. 화면 텍스트 대신 번호·클래스·경계 요약 · PROSE 키워드 일치 노드에는 `"redacted":"[redacted]"` 표식 |
| `screenshot` | — | mime, data(base64 JPEG ≤720px), **keyword_guard**(v0.1.12 · PROSE 마스킹 시에만) | 요청 시 1회성 · 즉시 폐기 · 설정 토글 · PROSE 키워드 일치 노드 영역은 비트맵에서 검게 덮는다(덮지 못하면 내보내지 않음) |
| `tap` | x, y | ok, verified, evidence, error, elapsed_ms | 250ms 리드타임 강제 |
| `tap_node` | index (번호 · `tree` 응답의 `i`) 또는 text 또는 x,y | 같음 | **index 우선** → 텍스트(정확→부분 · text/contentDescription) → 좌표(하위 호환). 경계 0 노드·범위 밖 index 는 `node_not_found` (`NodeTarget`) |
| `long_press` | x, y, duration_ms | 같음 | 엔진(`dispatchCommand`·`AccessibilityBackend.longPress`)에는 있으나 **v1 `Protocol.METHODS`·브리지 `SUPPORTED_METHODS`·실행기에 없음** → 받으면 `-32601 method_not_found`(마스터 플랜 v1 최소 집합 아님 · 예약 — 2026-12-25 문서 정정) |
| `swipe` | x, y, x2, y2, duration_ms | 같음 | |
| `type_text` | text | 같음 | 아일랜드 문구는 항상 `검색창에 입력 중…`(내용 미표시) |
| `key` | key: back/home/recents | 같음 | |
| `open_app` | package | 같음 | 대상 패키지로 판정 |
| `stop` | — | stopped | STOP 하드 킬 |

- `shell` 없음(Shizuku·셸 v1 제외). 아일랜드 문구·위치·테마를 바꾸는 원격 필드 없음.
- 모든 액션 응답: `{"ok":bool, "verified":bool, "evidence":str, "error":str}`. `verified:true` 는 후검증 통과 때만.
- **사후 검증(v0.1.8 A05)**: `verified:true` 는 **동작 유형별 관측 조건**을 실제로 확인했을 때만이다 — `open_app` = 대상 패키지가 전경(`postverify:foreground_package`) · `type_text` = 포커스된 편집 노드 텍스트가 입력값과 같음(`postverify:focused_text`) · `key(home)` = 홈 패키지가 전경(`postverify:home_package`) · `tap·long_press·swipe·key(back·recents)` = 동작 전후 활성 화면 지문이 달라짐(`postverify:ui_changed`). 관측하지 못하면 **`ok=true, verified=false`** 와 사유(`postverify:no_change`·`postverify:not_observable`·`postverify:foreground_mismatch` 등)를 돌려준다. `evidence` 는 `동작증거+postverify:*` 형식.
- **승인(CONFIRM) 작업(v0.1.8 A12)**: 민감 동작은 원래 요청 `id` 로 **한 번만** 아래 `pending_confirm` 결과를 돌려받는다(성공 아님).
  `{"id":"<cmd>", "result":{"ok":false,"verified":false,"pending":true,"state":"pending_confirm","operation_id":"op-…","command_id":"<cmd>","method":"tap","expires_at_ms":…,"evidence":"confirm_required","error":"confirm_needed"}}`
  최종 결과는 **`operation_id` 를 `id` 로 쓰는 별도 응답**: `{"id":"op-…","result":{"ok":bool,"verified":bool,"evidence":str,"error":str,"state":"executed|rejected|cancelled|expired|stopped|failed","operation_id":"op-…","command_id":"<cmd>"}}`. 승인 뒤 실행 결과(`executed`)·거부(`rejected`)·취소(`cancelled`, 화면 꺼짐·OFF 포함)·만료(`expired`, 60초)·STOP(`stopped`)·실패(`failed`)가 모두 최종 상태로 기록된다.
- **재검사 대상 동일성(v0.1.8 A06)**: 선행 250ms·재확인(270ms) 뒤 실행 직전에 준비 때와 같은 규칙으로 대상을 다시 해석해 전경 패키지·창 id·회전·화면 크기·대상 노드(패키지·클래스·리소스 id·경계·텍스트 해시)·`type_text` 포커스 노드가 하나라도 다르면 `4004 target_changed` 로 취소한다.

## 5. 오류 코드 (`Protocol.Errors`)

| 코드 | 의미 |
|---|---|
| -32700 / -32600 / -32601 / -32602 / -32603 | 표준 JSON-RPC |
| 4001 | 인증 실패(unauthenticated) |
| 4002 | 리플레이 거부 |
| 4003 | CONFIRM 대기 중 원격 동작 |
| 4004 | 허용 목록 밖·하드 차단 등 거부 |
| 4005 | 보안 화면 정지(키워드·비밀번호·차단 앱·캡처 실패) · v0.1.12 `keyword_guard` 차단은 `error.data` 에 진단 메타데이터 |
| 4006 / 4007 | 화면 꺼짐 / 잠금 |
| 4008 | 레이트리밋(30회/분) 또는 동작 중 |
| 4009 | 결과 불명(후검증 불일치) |
| 4010 | STOP |
| 4011 | 프레임 초과 |

`StopReason → 코드` 매핑은 `Protocol.errorFor` (테스트로 전 항목 검증).

### v0.1.12 — `keyword_guard` 진단 메타데이터(`error.data`) · 마스킹

차단 응답(`4005 keyword_guard`)에는 민감 원문 텍스트·일치 키워드 없이 아래만 `error.data` 로 싣는다
(`Protocol.errorForKeyword` — 예: `{"code":4005,"message":"keyword_guard","data":{"reason":"keyword_guard","action":"tap","keyword_category":"payment","keyword_scope":"prose","matched_condition":"keyword_in_prose"}}`).

| 필드 | 값 |
|---|---|
| `reason` | `keyword_guard` |
| `action` | 요청 메서드(`tree`·`screenshot`·`tap`·`swipe`·`type_text`·`key`·`open_app` …) |
| `keyword_category` | `payment` · `transfer` · `card` · `account` · `certificate` · `auth` · `password` · `identity` · `other` · 여러 개면 `mixed` |
| `keyword_scope` | `prose`(일반 앱의 편집 불가·비액션 산문 일치만) · `actionable`(편집 필드·힌트·짧은 액션 라벨·미분류) |
| `matched_condition` | `keyword_in_prose` · `keyword_in_editable_field` · `keyword_in_password_field` · `keyword_in_hint` · `keyword_in_action_label` · `keyword_category_unclassified` · `redaction_unavailable` |

| 동작 | PROSE (일반 앱 · 산문 일치만) | ACTIONABLE (편집 필드·힌트·짧은 버튼 라벨·미분류) |
|---|---|---|
| `tree` · `screenshot` | **허용 + 마스킹** (tree: 일치 노드 `"redacted":"[redacted]"` · screenshot: 일치 노드 영역 검게 덮음) · 결과에 `keyword_guard` 메타 | `4005 keyword_guard` |
| `tap` · `long_press` · `swipe` · `type_text` · `key` · `open_app` | `4005 keyword_guard` (계속 차단) | `4005 keyword_guard` |

- 민감 앱 패키지(차단 42 · 하드 차단 8)는 패키지 단계에서 먼저 거부(`BLOCKED_APP`/`HARD_BLOCKED`) — 키워드 완화 경로 0 · 허용 목록 밖 앱은 `NOT_ALLOWLISTED` · `isPassword` 필드는 `PASSWORD_FIELD`.
- 허용된 `tree`/`screenshot` 결과의 `keyword_guard`: `{applied, action, keyword_scope, keyword_category, matched_condition, masked_nodes[], masked_regions?(screenshot), redaction:"[redacted]"}`.

## 6. 로컬 제어 API (메인 PC, `127.0.0.1:18765`)

- 인증: 256bit 로컬 토큰 헤더 `X-Phone-Agent-Token` (파일 `state/local_token`, 0600 — **전용 실행기만 보유**)
- 거부: 비루프백 · `CF-Connecting-IP`/`CF-Ray` 헤더가 하나라도 있음 · 토큰 불일치 → 403
- `GET /status` · `POST /command` (`{method, params, id, expiresAtMs?, wait_seconds?}`)
- 브리지 → 폰 봉투: `params` 에 `_seq`, `_expires_at_ms`, `_command_id` 를 붙여 보낸다 (`BridgeCore.submit_command`).
- **만료(v0.1.4)**: 실행기가 보낸 `expiresAtMs` 가 이미 지났으면 400 `command_expired`(-32002), 아니면 브리지 TTL(최대 30초)과 실행기 마감 중 이른 쪽을 `_expires_at_ms` 로 쓴다.
- **승인 작업 조회(v0.1.8 A12)**: `GET /operation?id=<operation_id>`(루프백 + 로컬 토큰) → `{"ok":true,"operation":{"operation_id","command_id","method","state","result"}}` · 모르는 id → 404 `unknown_operation`. `state` 가 `pending_confirm` 이면 아직 폰에서 확인 중, 90초 TTL 이 지나면 `expired`. 폰이 보낸 `pending_confirm` 결과는 원래 요청 id 의 대기자에게 그대로 전달되고(HTTP 200), `operation_id` 를 id 로 온 최종 응답은 대기자 없이도 작업 기록에 반영된다.
- **연결 세대(v0.1.8 A09)**: 폰은 소켓을 열 때마다 연결 세대를 새로 발급하고, 받은 요청의 응답을 **요청이 온 세대의 소켓**으로만 보낸다. 재연결·OFF 로 세대가 바뀐 뒤 도착한 옛 결과는 보내지 않는다(PC 에서는 결과 불명 — 세션 교체 시 504 `result_unknown`).
- **윤영 대기(v0.1.4)**: `wait_seconds`(0~30)를 주면 폰 응답을 기다렸다가 200 으로 그대로 돌려주고, 시간이 넘으면 `504 result_unknown`(-32003) — 재전송 없음. 실행기 `--wait 초` 옵션. 폰이 보낸 응답은 `id` 로 대기자에게 전달된다(`BridgeCore.deliver_phone_reply`). 같은 `id` 로 이미 대기 중이면 `409 duplicate_id`(-32600) — 대기자를 덮어쓰지 않는다(2026-12-25 후속).
- **전송 실패 수집(v0.1.6 PA-b1)**: `ws.send_text` 를 fire-and-forget 으로 버리지 않는다. 닫힘·프레임 상한(4MiB)은 즉시 `502 send_failed`(-32001) · `drain` 실패는 태스크 콜백이 수집해 세션 무효화 + 감사 `send_failed` + 대기자를 `502 send_failed` 로 깨운다(타임아웃 504 를 기다리지 않음).
- **토큰 파일 권한**: POSIX 는 0600. Windows 는 `os.chmod` 가 읽기전용 속성만 바꿔 모드 비트가 0o666 그대로라 **icacls DACL**(현재 사용자·SYSTEM·Administrators 만)로 검사한다(fail-closed · 실행기) · 브리지 `_chmod_600` 이 `icacls /inheritance:r /grant:r "<user>:F"` 로 좁힌다(2026-12-25 후속 · DESKTOP-PN4EJCQ 실측).
- **형식 오류 응답(v0.1.4)**: JSON 깨짐 -32700 · 비객체/잘못된 id -32600 · 모르는 메서드 -32601 · params 비객체·잘못된 만료/wait -32602 · 본문 1MiB 초과 400.
- 페어링 토큰은 64자 hex 만 허용(아니면 `bad_token_format` · 페어 코드는 소모하지 않는다). 핸드셰이크 헤더·hello 읽기에 10초 상한.
- 감사 로그: `state/audit.jsonl` — `ts, command_id, method, result, detail` 만(좌표·화면 내용 없음).

## 7. v0.1.8 변경 요약 (교차 감사 잔여 P1 7건)

| 항목 | 내용 | 구현 |
|---|---|---|
| A05 | 사후 검증을 상태명이 아닌 동작 유형별 **관측 조건**으로 / 관측 못 하면 `verified=false` | `engine/PostVerifyPolicy.kt` · `AgentController.observePostVerify` |
| A06 | 재검사 때 준비 대상(창·회전·노드·경계·텍스트·포커스) 동일성 비교 → `target_changed` | `engine/TargetIdentity.kt` · `AgentAccessibilityService.refreshWindows`(옛 전경 제거) |
| A09 | 연결 세대(epoch) — 응답은 요청 세대의 소켓으로만, 상태 콜백은 세대 순서로만 | `core/LinkEpoch.kt` · `net/ReverseWssClient.kt`(단일 actor) · `AgentController.handleFrame(epoch,text)` |
| A12 | 승인 중간 응답(`pending_confirm`)과 최종 결과(`operation_id`) 분리 · 취소·만료도 최종 상태 | `core/ConfirmOperationPolicy.kt` · 브리지 `GET /operation` · 실행기 `--operation` |
| A15 | 페어링 필드를 설정 레코드 하나로 원자 커밋 · 실패 시 `SAVE_FAILED` | `core/PairingCommitPolicy.kt` · `core/SettingsStore.kt` · `core/SecretVault.kt` |
| A16 | FGS 접수·승격 결과를 숨기지 않음 — 승격 뒤에만 연결, 실패·3초 초과는 ON 롤백 | `core/ForegroundStartPolicy.kt` · `service/AgentForegroundService.kt` |
| A17 | 스크린샷 2초·제스처 길이+1.5초 콜백 기한 — 초과 시 결과 불명 | `core/CallbackTimeoutPolicy.kt` · `Screenshotter` · `AccessibilityBackend.dispatch` |

## 7-1. v0.1.12 변경 요약 (저전력 상시 대기 · keyword_guard 과차단 개선)

| 항목 | 내용 | 구현 |
|---|---|---|
| Idle Standby ↔ Active | 명령 직후 20초 active window 만 화면 유지 · 그 밖의 ARMED 대기는 `FLAG_KEEP_SCREEN_ON` 해제 · 폴링 0 · WSS heartbeat 만 | `core/StandbyPolicy.kt` · `core/KeepScreenOnPolicy.kt(activeWindow)` · `AgentController.touchActiveWindow/onActiveWindowExpired` |
| 화면 꺼짐 대기 | ARMED 대기 중 화면 꺼짐 → 세션 유지(명령 4006) · 잠금화면이면 `PAUSED_LOCKED` 정리 | `StandbyPolicy.keepsSessionOnScreenOff` · `AgentController.onScreenOff/onScreenOn/suspendSessionForLock` |
| onAvailable 재연결 | 네트워크 `AVAILABLE` → 직전 키 무관 즉시 재연결 · 백오프 초기화 | `core/ReconnectTriggerPolicy.kt` · `ReverseWssClient.doReconnectNow(attempt=0)` |
| 재부팅 자동 복귀 | `BOOT_COMPLETED` → `resumeAfterBoot` 인 경우만 `PHONE_TURN_ON` 저전력 대기 · 잠금 우회 0 · OFF/STOP/자동 OFF 는 복귀 0 | `core/BootRestorePolicy.kt` · `service/BootReceiver.kt` · `AgentController.onBootCompleted` · `AppSettings.resumeAfterBoot` |
| 자동 OFF 「항상」 | `autoOffMinutes = 0` 이면 자동 OFF 없음(저전력 상시 대기) | `AppSettings.AUTO_OFF_CHOICES` · `AgentStateMachine.isIdleTimeoutDue(idleMs<=0)` |
| keyword_guard | 문맥(편집 필드·힌트·짧은 액션 라벨·미분류=ACTIONABLE, 산문만=PROSE) · PROSE 읽기 전용 마스킹 · error.data 진단 · 쓰기 계속 차단 | `security/KeywordGuard.kt` · `security/AllowlistGuard.kt` · `core/RedactionPolicy.kt` · `engine/NodeTreeReader.kt` · `core/Protocol.kt` |

## 8. 시험 기준 대응

| 기준 | 구현·테스트 |
|---|---|
| 터널 `/api/send` 지시 → 브리지 명령 0건 | `BridgeCore.local_api_allowed` 가 터널 헤더 거부 · `bridge/tests/test_bridge.py::test_local_api_rejects_tunnel_headers_and_non_loopback_and_wrong_token` · `exec/tests/test_exec.py::test_exec_sends_no_tunnel_headers_and_no_proxy` |
| STOP 후 새 동작 0건 | `KillSwitch` (`SecurityModelsTest.killSwitchStopsNewActionsUntilPhoneRearm`) · `ActionExecutor` 세대 검사 |
| 리드타임 우회 불가 | `DisplayScale.effectiveLeadTimeMs` 항상 250 · `ActionExecutor` 고정 대기 (`DisplayScaleTest`) |
| 지문 불일치 연결 거부 | `TlsPin.verify` · `ReverseWssClient` 지문 형식 오류 시 연결 안 함 (`NetSecurityTest`) |
| 화면 꺼짐 실행 거부 | `AgentStateMachine` (`AgentStateMachineTest`) · `AllowlistGuard` · `ScreenGuard` |
