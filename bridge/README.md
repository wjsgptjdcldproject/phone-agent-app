# phone-agent-bridge — 메인 PC 브리지 (초안)

> **v0.1.7 A14 주의 — 페어 코드는 「실행 중인 브리지 서버」가 발급한다.**
> 예전 문서의 `--print-pairing` 은 출력 직후 프로세스가 종료되어 코드가 사라지므로 실행 중 서버와 무관하다
> (지금은 견본 전용 · 비영 종료 2로 명시). **서버를 먼저 실행한 뒤** 아래 순서로 페어링한다.

```bash
# 1) 서버 시작 — Tailscale 인터페이스 주소(100.64.0.0/10)에만 바인딩. 없으면 '시작 안 됨'으로 종료(코드 2)
#    시작 stdout 에 phoneagent://pair?... URI 와 fingerprint·expires_at(TTL 120초)이 출력된다 — 이 코드가 유효하다.
python3 bridge/phone_agent_bridge.py --state-dir ./bridge/state --port 8443 --local-port 18765

# 2) (선택) 실행 중에 새 페어 코드가 필요하면 — **같은 프로세스**가 새 1회용 코드를 발급(이전 코드는 폐기)
curl -s -X POST -H "X-Phone-Agent-Token: $(cat bridge/state/local_token)" http://127.0.0.1:18765/pairing/new
#   → {"ok":true,"uri":"phoneagent://pair?...code=<6자>&exp=<epoch>","code":"...","fingerprint":"<sha256 64>","expires_at":...}

# 3) 로컬 API 상태 확인(로컬 토큰은 state/local_token, 0600)
curl -s -H "X-Phone-Agent-Token: $(cat bridge/state/local_token)" http://127.0.0.1:18765/status

# 4) 테스트
python3 -m unittest discover -s bridge/tests -v   # 61 tests OK
```

# 5) (v0.1.8 A12) 승인 작업 최종 결과 조회 — 폰에서 지문 확인 뒤의 결과
curl -s -H "X-Phone-Agent-Token: $(cat bridge/state/local_token)" \
  "http://127.0.0.1:18765/operation?id=op-<operation_id>"
#   → {"ok":true,"operation":{"operation_id":"op-…","command_id":"…","method":"tap","state":"executed|cancelled|expired|…","result":{…}}}
#   pending_confirm = 아직 폰에서 확인 중 · 90초 TTL 이 지나면 expired · 모르면 404 unknown_operation
```

`--print-pairing` 은 이제 **[SAMPLE ONLY]** 안내를 stderr 로 내고 코드 2 로 끝난다 — 실제 페어링에는 쓰지 않는다.

## v0.2.2 (2026-12-27) — tree 에 전체 app-map 힌트 카탈로그 첨부 (N-3)
- `BridgeCore.app_map_catalog(max_items=APP_MAP_CATALOG_MAX)` — 저장된 모든 app-map 힌트(패키지별) 목록.
- `submit_command`: `tree` 요청에 ui_pkg 기반 `app_map_hint`(v0.2.0) + **`app_map_hints`**(전체 카탈로그 · 최대 8개 앱)를 함께 첨부한다. 앱 전환 직후 `ui_pkg` 가 스테일이어도 폰이 실제 전경 패키지(응답 `package`)에 맞는 힌트를 첫 `tree` 에서 고르도록(폰은 패키지별 캐시).
- 테스트 72 → **73** (`test_tree_attaches_app_map_catalog_for_first_tree_after_app_switch`).

## v0.2.1 (2026-12-26) — tree 응답으로 ui_pkg 보정 (F4)
- `BridgeCore.observe_phone_reply`: 폰의 `tree` 응답(`result.evidence == "tree"`)에 `result.package`(폰이 읽은 실제 전경 패키지)가 있으면 `ui_pkg` 를 그 값으로 보정한다. v0.2.0 은 `ui_diff` 이벤트가 있을 때만 갱신해 스트림이 없으면 스테일된 패키지의 app-map 힌트가 다른 앱 화면에 자동으로 붙었다.
- 테스트 71 → **72** (`test_tree_reply_refreshes_ui_pkg_from_phone_foreground`).

## v0.2.0 (2026-12-26) — 화면 이벤트 스트림(ui_diff 롱폴) · app-map 캐시 힌트 · fast_mode
- **`SUPPORTED_METHODS` + `stream_start` · `stream_stop` · `stream_state`** (셸 금지 유지) · `NON_ACTIVITY_METHODS` + `stream_state`·`stream_stop`(세션을 열지 않는다).
- **`ui_diff` notification**: 폰이 보내는 `{"jsonrpc":"2.0","method":"ui_diff","params":{rev,t,pkg,reason,settled,changed_count,total,added,changed,removed}}`(id 없음)는 응답 대기자에게 가지 않고 `BridgeCore.note_ui_diff` 로 링 버퍼(2000)에 기록된다.
- **`GET /events?since=<rev>&timeout_ms=<ms>`**(로컬 토큰 · 롱폴 ≤30000) → `{ok, since, rev, pkg, timeout, events, count}` · `GET /ui/state` → `{ok, rev, pkg, last_at, events, last, stream_active}`.
- **app-map 캐시 힌트**: `POST /app-map`(힌트 배열 스키마 또는 `phone-agent-app-map/v1` 객체 · ≤512KB) → `state_dir/app_maps/<package>.json` · `GET /app-map?package=` · `tree` 명령에 `app_map_hint` 자동 첨부(이미 `hint`/`app_map_hint` 가 있으면 그대로).
- `/session/start` body `fast_mode:true|false`(선택 · 비불리언 400 `invalid_fast_mode`) → `session_start` 로 전달 · `GET /status` + `ui_rev`·`ui_pkg`·`ui_events`.
- 테스트 61 → **71** (`BridgeV020EventsPureTest` 5 · `BridgeV020HttpEventsTest` 4 · `BridgeV020WsNotificationTest` 1).

## v0.1.13 (2026-12-26) — 작업 세션 엔드포인트 · 정직한 연결 진단
- **콘솔 편의 엔드포인트(로컬 토큰·루프백·터널 헤더 거부 동일)**:
  - `POST /session/start` body `{"label":"당근 UI 탐색", "idle_timeout_ms":60000}`(둘 다 선택) → 폰 RPC `session_start` 전달 → 202 `{ok, accepted, id, method, session:{active,label,…}, connection:{connected,last_seen_at,disconnect_reason,…}, response}` · 폰 미연결 503
  - `POST /session/end` → `session_end` 전달 → 202
  - `GET /session/status` → `{ok, paired, host, connected, connected_at, last_seen_at, last_disconnect_at, disconnect_reason, session:{…}}` (폰으로 명령을 안 보낸다)
- **`SUPPORTED_METHODS` + `session_start` · `session_end` · `session_status`** — 기존 `/command` 명령만 보내도 첫 명령에서 세션이 자동 시작되고 유휴 60초(`SESSION_IDLE_TIMEOUT_MS` · 10~300초 클램프) 뒤 자동 종료되는 사본을 `BridgeCore.activity_session` 에 추적(`_note_activity` · `session_snapshot`).
- **정직한 연결 진단** — `note_phone_seen`(응답·pong 수신 시각) · `note_disconnect`(`client_closed`·`pong_timeout`·`replaced`·`send_failed`·`server_stop`) · `connection_snapshot`. `GET /status` 에 `connected_at`·`last_seen_at`·`last_disconnect_at`·`disconnect_reason`·`session_active`·`session_label` 추가.
- 테스트 53 → **61**: `BridgeV013SessionAndDiagnosisTest` 5 · `BridgeV013HttpSessionTest` 3.

## v0.1.8 (2026-12-26 · A12)
- **승인(CONFIRM) 작업 분리**: 폰은 민감 동작(민감 탭 등)에 대해 원래 요청 `id` 로 `result.pending=true` + `operation_id`(`op-…`) 를 **한 번만** 돌려준다(성공 아님 — 실행기는 `confirm_needed` 로 종료 1). 최종 결과는 `operation_id` 를 `id` 로 쓰는 별도 응답(`state=executed|rejected|cancelled|expired|stopped|failed`)으로 온다.
- `BridgeCore.record_phone_reply` · `observe_phone_reply` — 중간 응답은 pending 작업 등록 + 대기자 전달, 최종 응답은 작업 상태 갱신(대기자 없어도 기록). `pending_operation_of`(순수) · `OPERATION_TTL_SECONDS=90` · `MAX_OPERATIONS=256`(오래된 것부터 제거).
- 로컬 API **`GET /operation?id=<operation_id>`**(루프백 + 로컬 토큰) → `{ok, operation:{operation_id, command_id, method, state, result}}`. TTL 이 지난 pending 은 `expired`. 모르는 id → 404 `unknown_operation`.
- 테스트 46 → **53**: `BridgeA12ConfirmOperationTest` 7 — pending 판별(같은 id 재사용 거부 포함) · pending→final 상태 전이 · 취소·만료·거부·STOP·실패 기록 · TTL expired · 대기자 전달 · HTTP wait→pending 200→`GET /operation`→executed·404·403.

## v0.1.7 (2026-12-26 · A18·A10·A14)
- **A18 실제 생존 확인**: heartbeat 가 pong(제어 프레임 0xA)을 버리던 것을 수집(`on_pong`)해 **pong 수신 시각으로만** `last_seen` 을 움직인다. ping 에 식별 토큰을 실어 보내고 `PONG_TIMEOUT_SECONDS(10s)` 안에 그 토큰의 pong 이 없으면 세션을 무효화·소켓을 닫는다(이전: ping 송신만으로 last_seen 갱신).
- **A18 재연결 탐침**: 같은 기기의 새 hello 가 오면 옛 세션에 `probe-<uuid>` ping 을 보내고 `RECONNECT_PROBE_TIMEOUT_SECONDS(2s)` 안에 pong 이 와야 살아 있음(`old_session_alive` 거부). 없으면 죽은 연결로 보고 교체 — 옛 소켓을 `4001 replaced` 로 닫고, 옛 세션의 대기자(`wait_seconds`)는 `RPC_ERR_RESULT_UNKNOWN`(“session_replaced”)으로 깨워 HTTP 504 로 응답한다. 옛 수신 루프는 세션이 바뀌면 응답을 전달하지 않고 끝난다.
- **A10 대기자 소유권**: `cancel_wait(id, fut)` 가 그 Future 가 아직 주인일 때만 지운다. `wait_seconds=0` 인 비대기 요청이 같은 id 로 와도 기존 대기자를 지우지 않고 409 `duplicate_id` 로 거절한다(`has_pending`).
- **A14 페어 코드 발급 경로**: `POST /pairing/new`(루프백 + 로컬 토큰) — 실행 중 인스턴스가 코드·URI·지문·만료를 돌려준다.

## v0.1.6 — PA-b1
- `submit_command` 가 sender 의 awaitable(Future) 반환을 붙잡아 `_on_async_send_done` 으로 예외를 수집(세션 무효화·감사 `send_failed`·대기자 즉시 502 `send_failed`). `sender_task` 는 닫힘·4MiB 초과를 즉시 예외(502).

## v0.1.4 후속(2026-12-25 저녁)
- hello 프레임에 유효한 `id`(비지 않은 문자열 1~128자) 요구 — 없으면 close 4001 `bad_hello`(응답 id 를 그대로 돌려줘야 폰 `HelloAck` 이 인증을 알아본다).
- 닫힌 소켓에 명령을 쓰면 502 `send_failed` · 세션 종료(`sender_task` 가 ws.closed 에서 예외).
- `wait_seconds` 같은 `id` 로 이미 대기 중이면 409 `duplicate_id` — `begin_wait` 가 None 을 돌려쥐 대기자를 덮어쓰지 않는다.
- WS 프레임의 길이·마스크·페이로드 읽기 실패를 모두 `WebSocketClosed` 로 통일(부분 프레임에서 `IncompleteReadError` 누수 방지).
- Windows: `_chmod_600` 이 `icacls <file> /inheritance:r /grant:r "<user>:F"` 로 상태 파일 ACL 을 좁힌다(= 실측상 `DESKTOP-PN4EJCQ\wjsgp:(F)` 한 줄). 상태 폴더는 `%LOCALAPPDATA%\phone-agent-bridge` 처럼 사용자 프로파일 안에 둘 것.
- 테스트 18 → **31**: 실제 로컬 HTTP API(asyncio 127.0.0.1) 6 — 403/200 · 1MiB 본문 상한(헤더만 보고 400) · JSON-RPC 오류 6종 · 폰 미연결 503 · wait 응답/409/504 · WS 흐름 3 — hello 페어링·명령 봉투·폰 응답 전달 · hello id 없으면 4001 · 닫힌 소켓 502.


## v0.1.4 보강
- `POST /command` 에 `expiresAtMs`(이미 지났으면 400 `command_expired` -32002), `wait_seconds`(0~30 — 폰 응답을 기다려 200, 타임아웃 504 `result_unknown` -32003) 추가.
- 본문 비객체·잘못된 id·params 비객체·잘못된 만료/wait → JSON-RPC 오류 400(-32700/-32600/-32601/-32602) · 본문 1MiB 상한 · 핸드셰이크 읽기 10초 상한.
- 페어링 토큰은 64자 hex 만 허용(`bad_token_format` · 형식 오류는 페어 코드를 소모하지 않음). 헤더 파싱 실패 JSON 은 close 4001 `bad_hello`.
- WS 핸들러가 예외로 끝나도 세션을 finally 에서 확실히 해제 · 폰 응답은 `BridgeCore.deliver_phone_reply(id)` 로 대기자에게 전달.
- `_respond` 를 async + drain 으로 바꿔 응답이 닫히기 전에 플러시되도록 함.

## 보안 동작 요약

- 리스닝: `wss://desktop-pn4ejcq.tail829baf.ts.net:8443/ws` (Tailnet 주소만) · 로컬 API `127.0.0.1:18765`
- 인증서: `state/tls/bridge_cert.pem` — 자체 서명, DNS SAN 은 `desktop-pn4ejcq.tail829baf.ts.net` 하나만, 키 0600
- 페어링: 1회용 코드(TTL 120초 · 한 번 시도하면 폐기) → 폰이 보낸 256bit 토큰을 **SHA-256 해시로만** 저장(`state/pairing.json`)
- 단일 인증 연결: 같은 기기 재연결은 옛 세션 생존(≤2초) 확인 후 교체. 다른 기기·살아 있는 옛 세션은 `busy`/`old_session_alive` 거부
- 실패 잠금: 5회/60초 → 5분(토큰 인증 실패만 집계)
- 로컬 API: 루프백 + 로컬 토큰 + **`CF-Connecting-IP`/`CF-Ray` 헤더가 하나라도 있으면 403** (터널 경유 요청 전부 거부)
- 명령: 폰 연결이 살아 있을 때만 전달(202), 없으면 503 — **큐 없음**. 전송 실패는 502, 자동 재전송 없음
- 감사 로그: `state/audit.jsonl` — `ts, command_id, method, result, detail` 만
- 알려진 한계: WebSocket 구현은 최소 RFC6455(핑/텍스트/클로즈)만, 대용량 스트리밍 없음. Windows 서비스 설치 스크립트·자동 재바인드(Tailscale IP 변경 감시)는 4단계에서 추가.
