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
- 프레임 상한 4MiB (`Guardrails.MAX_FRAME_BYTES`) — 초과 시 close 1009
- ON 세션(ARMED 계열) 동안만 연결. OFF·화면 꺼짐·잠금·STOP → 즉시 종료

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
| `status` | — | state, link, version, protocol, allowlist_count, screen, paired, blocked_loaded, blocked_count, hard_blocked_count, keyword_count | 상태 |
| `tree` | — | nodes(요약 JSON 문자열), truncated | 허용/차단·창·키워드 검사 통과 필요. 화면 텍스트 대신 번호·클래스·경계 요약 |
| `screenshot` | — | mime, data(base64 JPEG ≤720px) | 요청 시 1회성 · 즉시 폐기 · 설정 토글 |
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

## 5. 오류 코드 (`Protocol.Errors`)

| 코드 | 의미 |
|---|---|
| -32700 / -32600 / -32601 / -32602 / -32603 | 표준 JSON-RPC |
| 4001 | 인증 실패(unauthenticated) |
| 4002 | 리플레이 거부 |
| 4003 | CONFIRM 대기 중 원격 동작 |
| 4004 | 허용 목록 밖·하드 차단 등 거부 |
| 4005 | 보안 화면 정지(키워드·비밀번호·차단 앱·캡처 실패) |
| 4006 / 4007 | 화면 꺼짐 / 잠금 |
| 4008 | 레이트리밋(30회/분) 또는 동작 중 |
| 4009 | 결과 불명(후검증 불일치) |
| 4010 | STOP |
| 4011 | 프레임 초과 |

`StopReason → 코드` 매핑은 `Protocol.errorFor` (테스트로 전 항목 검증).

## 6. 로컬 제어 API (메인 PC, `127.0.0.1:18765`)

- 인증: 256bit 로컬 토큰 헤더 `X-Phone-Agent-Token` (파일 `state/local_token`, 0600 — **전용 실행기만 보유**)
- 거부: 비루프백 · `CF-Connecting-IP`/`CF-Ray` 헤더가 하나라도 있음 · 토큰 불일치 → 403
- `GET /status` · `POST /command` (`{method, params, id, expiresAtMs?, wait_seconds?}`)
- 브리지 → 폰 봉투: `params` 에 `_seq`, `_expires_at_ms`, `_command_id` 를 붙여 보낸다 (`BridgeCore.submit_command`).
- **만료(v0.1.4)**: 실행기가 보낸 `expiresAtMs` 가 이미 지났으면 400 `command_expired`(-32002), 아니면 브리지 TTL(최대 30초)과 실행기 마감 중 이른 쪽을 `_expires_at_ms` 로 쓴다.
- **윤영 대기(v0.1.4)**: `wait_seconds`(0~30)를 주면 폰 응답을 기다렸다가 200 으로 그대로 돌려주고, 시간이 넘으면 `504 result_unknown`(-32003) — 재전송 없음. 실행기 `--wait 초` 옵션. 폰이 보낸 응답은 `id` 로 대기자에게 전달된다(`BridgeCore.deliver_phone_reply`). 같은 `id` 로 이미 대기 중이면 `409 duplicate_id`(-32600) — 대기자를 덮어쓰지 않는다(2026-12-25 후속).
- **전송 실패 수집(v0.1.6 PA-b1)**: `ws.send_text` 를 fire-and-forget 으로 버리지 않는다. 닫힘·프레임 상한(4MiB)은 즉시 `502 send_failed`(-32001) · `drain` 실패는 태스크 콜백이 수집해 세션 무효화 + 감사 `send_failed` + 대기자를 `502 send_failed` 로 깨운다(타임아웃 504 를 기다리지 않음).
- **토큰 파일 권한**: POSIX 는 0600. Windows 는 `os.chmod` 가 읽기전용 속성만 바꿔 모드 비트가 0o666 그대로라 **icacls DACL**(현재 사용자·SYSTEM·Administrators 만)로 검사한다(fail-closed · 실행기) · 브리지 `_chmod_600` 이 `icacls /inheritance:r /grant:r "<user>:F"` 로 좁힌다(2026-12-25 후속 · DESKTOP-PN4EJCQ 실측).
- **형식 오류 응답(v0.1.4)**: JSON 깨짐 -32700 · 비객체/잘못된 id -32600 · 모르는 메서드 -32601 · params 비객체·잘못된 만료/wait -32602 · 본문 1MiB 초과 400.
- 페어링 토큰은 64자 hex 만 허용(아니면 `bad_token_format` · 페어 코드는 소모하지 않는다). 핸드셰이크 헤더·hello 읽기에 10초 상한.
- 감사 로그: `state/audit.jsonl` — `ts, command_id, method, result, detail` 만(좌표·화면 내용 없음).

## 7. 시험 기준 대응

| 기준 | 구현·테스트 |
|---|---|
| 터널 `/api/send` 지시 → 브리지 명령 0건 | `BridgeCore.local_api_allowed` 가 터널 헤더 거부 · `bridge/tests/test_bridge.py::test_local_api_rejects_tunnel_headers_and_non_loopback_and_wrong_token` · `exec/tests/test_exec.py::test_exec_sends_no_tunnel_headers_and_no_proxy` |
| STOP 후 새 동작 0건 | `KillSwitch` (`SecurityModelsTest.killSwitchStopsNewActionsUntilPhoneRearm`) · `ActionExecutor` 세대 검사 |
| 리드타임 우회 불가 | `DisplayScale.effectiveLeadTimeMs` 항상 250 · `ActionExecutor` 고정 대기 (`DisplayScaleTest`) |
| 지문 불일치 연결 거부 | `TlsPin.verify` · `ReverseWssClient` 지문 형식 오류 시 연결 안 함 (`NetSecurityTest`) |
| 화면 꺼짐 실행 거부 | `AgentStateMachine` (`AgentStateMachineTest`) · `AllowlistGuard` · `ScreenGuard` |
