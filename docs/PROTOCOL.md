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
- **v0.1.13 — 작업 세션(Activity Session) = 상시 아일랜드 수명**: `session_start`(라벨 예: `당근 UI 탐색` · 선택 `idle_timeout_ms`) **또는** 세션 밖 첫 실제 명령(open_app · tree · screenshot · tap · tap_node · swipe · key · type_text · long_press)이 들어오면 세션이 시작된다 — 아일랜드가 바로 올라와 **계속 떠 있고**, 마지막 명령 뒤 **60초(`ActivitySessionPolicy.SESSION_IDLE_TIMEOUT_MS`, 10~300초 범위)** 동안 대기 문구(`춘봉 작업 중 · 12초`)를 보여 준다. `session_end` · 유휴 만료 · `STOP` · **WSS 연결 단절** · 화면 꺼짐 · 잠금 · OFF 에서 아일랜드가 내려간다. `FLAG_KEEP_SCREEN_ON` 은 활성 세션 중에만 켜고 세션 종료·단절 시 즉시 해제. `status`·`hello`·`stop`·`session_status` 는 세션을 시작·연장하지 않는다.
- **v0.1.13 — 재연결 강건성**: OkHttp `pingInterval` 30초→**15초**(half-open TCP 빠른 감지) · `doReconnectNow` 는 콜백 폭주를 750ms 디바운스하되 `CONNECTING` 이 3초 넘게 끌면 half-open 시도를 버리고 새 소켓으로 교체 · 화면 켜짐 시 미인증이면 즉시 `reconnectNow` · `PAUSED_LOCKED` 이지만 실제 잠금이 풀렸으면(USER_PRESENT 놓침) `SCREEN_ON` 에서 복구 · 끊김 사유를 `ReverseWssClient.lastDisconnectReason` 에 기록(close reason 우선: `pong_timeout`·`replaced`·`auth_failed` … · 없으면 예외 종류: `timeout`·`socketexception`·`unknownhostexception` …).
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

## 4. 메서드 (v1 최소 집합 — `Protocol.METHODS`, 20개)

| method | params | 응답 `result` | 비고 |
|---|---|---|---|
| `hello` | version, token, device, caps, (code) | accepted | 인증 |
| `status` | — | state, link, version, protocol, allowlist_count, screen, paired, blocked_loaded, blocked_count, hard_blocked_count, keyword_count, **standby(idle\|active), keep_screen_on, active_window_ms, active_window_remaining_ms**, **session_active, session_label, session_idle_timeout_ms, session_idle_remaining_ms, session_elapsed_ms, session_command_count, session_started_at_ms, last_command, last_error, last_session_end_reason, last_disconnect_reason, last_disconnect_at_ms, wss_last_disconnect_reason**(v0.1.13) | 상태 · 세션을 시작·연장하지 않음 |
| `session_start` | label?, idle_timeout_ms?, **fast_mode?**(v0.2.0), **expected_package? · on_foreground_escape?**(v0.2.4 PR-1) | session_active, session_label, session_idle_timeout_ms, session_idle_remaining_ms, session_elapsed_ms, session_command_count, session_fast_mode, fast_mode, **session_epoch, capabilities(11키), termination_reason, session_expected_package, on_foreground_escape**(v0.2.4 PR-1), last_command, last_error, state, link … | **v0.1.13** 작업 세션 시작(라벨·유휴 시간). 이미 활성이면 문구만 바꾸고 유휴 연장 · **v0.2.0 `fast_mode:true|false` 세션 토글 고속 모드(세션 동안만)** · **B-1 수정: dispatchCommand 분기 추가(정상 응답)** · **v0.2.4 PR-1: `expected_package` 있으면 비어 있지 않은 문자열 배열 + `on_foreground_escape="abort"` 필수(아니면 `-32602 invalid_params` · 세션 미시작) · 없으면 구형(v0.2.3) legacy=true(전경 제한 없음) · epoch 증가** |
| `session_end` | — | 위와 같은 세션 스냅샷(active=false) | **v0.1.13** 세션 종료 → 아일랜드 즉시 내려감(창 제거) |
| `session_status` | — | 세션 스냅샷(위와 같은 키 + `capabilities` 11키) | **v0.1.13** 상태 조회 · 깨우지 않음 · 세션을 시작·연장하지 않음 · **v0.2.4 PR-1** `capabilities`(9 필수 + 2 선택) · `session_epoch` · `termination_reason` 추가 |
| `tree` | hint? / app_map_hint? | nodes(요약 JSON 문자열), truncated, count, text_nodes, **rev**, **package**(v0.2.1 — 폰이 읽은 실제 전경 패키지), **needs_screenshot**, **read_mode**, **app_map**(v0.2.0 · 전경 패키지 대조), **keyword_guard**(L1 · `tier:"L1"` · `labels`), **timings** | **v0.2.0** 초경량 의미 트리 — 노드에 `t`(마스킹 텍스트)·`d`(설명)·`f`(플래그 비트)·`id`·`kw`(L1 카테고리 라벨) 포함 · 래퍼 축소·중복 제거·보이는 노드 우선·캡 200 · 데이터 모양 `[redacted:<kind>]` · 비밀번호 필드 텍스트 제외 · 텍스트를 못 읽는 예외 화면이면 `needs_screenshot:true` · **v0.2.1 — `app_map` 은 전경 패키지와 다른 앱의 힌트를 무시한다(패키지 대조 필수 · V3 오분류 차단)** · **v0.2.2 (N-3) — `app_map_hints`(전체 힌트 카탈로그) 를 params 로 받으면 패키지별로 캐시해 앱 전환 직후 첫 `tree` 에도 전경 패키지 힌트가 붙는다** |
| `screenshot` | if_none_match?, max_w?, q?, crop?, **maxWidth?, quality?**(v0.2.5) | mime, data(base64 JPEG), **rev**, **frame_hash**, **max_width · quality**(v0.2.5), **unchanged**(해시 스킵 · v0.2.0 · `matched` v0.2.1), **mode:"text"**(못 덮으면 텍스트 모드 강등), keyword_guard(L1 · `masked_regions`·`skipped_invisible`) | 요청 시 1회성 · 즉시 폐기 · 설정 토글. **v0.2.0 — `if_none_match`(rev 또는 frame_hash)와 같으면 이미지 없이 `unchanged:true` · 워커 스레드 인코딩 · 마스킹 불가 시 4005 대신 텍스트 모드(데드엔드 금지)** · **v0.2.1 — rev 스킵은 fresh 읽기(rev+1) 전에 캡처한 rev + 화면 다이제스트 동일까지 확인해 동작한다(F5)** · **v0.2.2 (N-1) — 333ms 스로틀(ERROR_INTERVAL_TIME_SHORT 3)은 380ms 안전 대기 후 1회 재시도, 재시도까지 실패하면 4005 capture_secure 가 아니라 4008 `capture_throttled`** · **v0.2.2 (N-5) — `unchanged:true` 응답은 peek 읽기(rev 유지)라 같은 rev 로 계속 스킵된다** · **v0.2.5 — `maxWidth`(240..1440) · `quality`(30..90) 별칭 추가(기본값 720px · 70 불변 · 기존 `max_w` · `q` 와 둘 다 오면 기존 키 우선 · `V025FastPolicy.shotOptions`)** |
| `tap` | x, y | ok, verified, evidence, error, elapsed_ms | 250ms 리드타임 강제 |
| `tap_node` | index (번호 · `tree` 응답의 `i`) 또는 text 또는 x,y · **확장(v0.2.4 PR-3)**: prefer · exact · exclude · fresh · expected_rev · desc · **v0.2.5**: role · resourceId · contentDesc | 같음 · `selected_index` · `matched_by` · `score` · `candidates` · `label_index?` · `node_filters?` | **index 우선** → 텍스트(정확→부분 · text/contentDescription) → 좌표(하위 호환). 경계 0 노드·범위 밖 index 는 `node_not_found` (`NodeTarget`) · **v0.2.5 — role(`button`\|`editable`\|`checkbox`\|`switch`\|`text`\|`image`\|`tab`\|`chip`\|`any`) · resourceId(전체 id 또는 꼬리 조각) · contentDesc 필터 AND 매칭(`V025NodePolicy` · `V024TargetPolicy.resolveTapNode` candidateFilter) · `role=editable` 이면 기본 prefer 가 editable 로 바뀐다 |
| `long_press` | x, y, duration_ms | 같음 | 엔진(`dispatchCommand`·`AccessibilityBackend.longPress`)에는 있으나 **v1 `Protocol.METHODS`·브리지 `SUPPORTED_METHODS`·실행기에 없음** → 받으면 `-32601 method_not_found`(마스터 플랜 v1 최소 집합 아님 · 예약 — 2026-12-25 문서 정정) |
| `swipe` | x, y, x2, y2, duration_ms | 같음 | |
| `type_text` | text · **확장(v0.2.4 PR-3)**: index · clear · submit · field_role · fresh · expected_rev · **v0.2.5**: resourceId · contentDesc | 같음 · `typed_into` · `value_verified` · `other_fields_unchanged` | 아일랜드 문구는 항상 `검색창에 입력 중…`(내용 미표시) · **v0.2.5 — `index`·`field_role` 없이 `resourceId`·`contentDesc` 로 편집 칸 지정(유일해야 함 · 0개 `node_not_found` · 2개+ `ambiguous_target`) · 입력 직전 트리 재확인(`confirmTree` · `sameInputTarget` — 클래스·id·경계·텍스트·포커스 다르면 `target_changed`)** |
| `key` | key: back/home/recents | 같음 | **v0.1.13 — `back`·`home` 은 안전 탈출 화이트리스트(키워드 일치 화면에서도 허용) · `recents` 는 아님** |
| `open_app` | package | 같음 · **v0.1.13: 대상이 이미 전경이면 `already_open:true` 즉시 성공**(startActivity 생략) | 대상 패키지로 판정 · **v0.1.13 — 허용 목록 안 일반 앱(비차단·비하드차단)으로의 `open_app` 은 키워드 일치 화면에서도 허용** |
| `stop` | — | stopped | STOP 하드 킬(작업 세션도 종료) |
| `stream_start` | types?, min_interval_ms?, quiet_ms?, max_per_sec?, diff?, mask? | active, rev, emitted, pending, event_seq, min_interval_ms, quiet_ms, max_per_sec, types | **v0.2.0** AccessibilityEvent 스트림(변화 diff) 구독 시작 · 구독 없으면 비용 0 · 세션 종료 시 자동 해제 |
| `stream_stop` | — | stream 스냅샷(active=false) | **v0.2.0** 구독 해제 · 세션을 새로 열지 않는다 |
| `stream_state` | — | stream 스냅샷 | **v0.2.0** 구독 상태 조회 · 세션을 시작·연장하지 않음 |
| `batch` | steps[ {method|op, params?, id?, on_error?} ] · on_error?(stop|continue) · delta? · timeout_ms? | ok, verified, evidence:"batch", total, executed, failed_step, failed_step_id, failed_method, failed_code, failed_error, failed_data?, steps[ {i, id?, method, ok, verified, evidence?, error?, elapsed_ms?, rev?, selected_index?, matched_by?, count?, code?, message@@} ], **delta**{changed, before_count, after_count, added_count, removed_count, changed_count, added[], removed[], changed_nodes[], truncated}, rev, elapsed_ms, mode, timings | **v0.2.5** 연속 실행 — 여러 단계를 1회 요청으로 폰 안에서 순차 실행(`dispatchCommand` 경로 그대로 — 가드·후검증 유지). 별칭 `type_into`→`type_text` · `ime_enter`→`key{key:"enter"}` · `wait`→`wait_for_text|wait_idle`. 단계 1..20 · `timeout_ms` 100..28000(기본 20000) · 중첩 `batch` → `-32602 nested_batch` · 세션·스트림·중지·모르는 메서드 → `-32602 invalid_step` · 빈 목록 → `-32602 batch_empty` · 20개 초과 → `-32602 too_many_steps`. 실패 지점은 `failed_step` 등으로 · 단계 응답의 `nodes`(전체 트리)·`data`(스크린샷 base64)는 싣지 않는다 · 직후 트리 델타 `delta`(색인 기준 · 데이터 모양 마스킹 · 비밀번호 텍스트 0 · 목록 40개 상한 · `changed` 불리언 + `changed_nodes[]`) · 단계 전후 전경·이탈 재검사(이탈 → 4012) · CONFIRM 필요 단계 → `confirm_required` 로 중단 |
| `wait_for_text` | text(필수 · for_text 별칭) · exact? · package? · timeout_ms? | ok, verified, evidence:"wait_for_text", matched:true, matched_by(text_exact\|text_partial\|content_description_exact\|content_description_partial), index, node{i, cls, id?, b[], f, t?, d?, password?}, package, reads, rev, elapsed_ms | **v0.2.5** 폰 내부 이벤트 기반 대기(외부 폴링 왕복 0) — UI 이벤트(`awaitUiEvent`)가 오면 즉시 깨어 새 트리를 읽어 매칭(`V025FastPolicy.findTextMatch` — 비밀번호 필드·화면 밖 제외 · 정확→부분) · 이벤트가 없어도 250ms 조각마다 재확인 · `timeout_ms` 50..30000(기본 3000) · 시간 초과 → **`4004 wait_timeout`** · 전경 이탈 → 4012 · 잠금 `4007` · 화면 꺼짐 `4006` |
| `wait_idle` | quiet_ms? · timeout_ms? | ok, verified, evidence:"wait_idle", idle:true, quiet_ms, reads, changed, rev, elapsed_ms | **v0.2.5** 폰 내부 이벤트 기반 대기 — `quiet_ms`(50..5000 · 기본 400) 동안 UI 이벤트가 없고 트리 다이제스트(`PostVerifyPolicy.digestOf`)가 직전과 같으면 `idle:true` · `timeout_ms` 50..30000(기본 5000) · 시간 초과 → **`4004 wait_timeout`** · 이벤트가 오면 조용한 창을 다시 잰다 |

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
| **4012** | **v0.2.4 PR-1 — `foreground_escaped` 전경 이탈 즉시 중단**(`error.data{reason, expected[], actual, at_step}`) — `Protocol.Errors.FOREGROUND_ESCAPED` · `Protocol.foregroundEscaped(...)` |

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
- 허용된 `tree`/`screenshot` 결과의 `keyword_guard`: `{applied, action, keyword_scope, keyword_category, matched_condition, masked_nodes[], masked_regions?(screenshot), skipped_invisible?(screenshot · v0.1.13), redaction:"[redacted]"}`.

### v0.1.13 — `keyword_guard` 안전 탈출 내비게이션 화이트리스트 (`SafeNavigationPolicy`)

키워드가 걸린 화면(prose·actionable **둘 다**)에서도 **입력·전송·결제·확인이 불가능한 안전한 이동**만 허용한다:

| 동작 | v0.1.12 | v0.1.13 |
|---|---|---|
| `key back` · `key home` | `4005 keyword_guard` | **허용** (탈출 2종 화이트리스트) |
| `key recents` | `4005 keyword_guard` | `4005 keyword_guard` (화이트리스트 아님) |
| `open_app` → 허용 목록 안 일반 앱(비차단·비하드차단) | `4005 keyword_guard` | **허용** (Pickle 채팅에서 “보안·금융” 얘기 중에도 일반 앱 열기 가능) |
| `open_app` → 차단·하드 차단·허용 밖 대상 | `BLOCKED_APP` / `HARD_BLOCKED` / `TARGET_NOT_ALLOWED` | 같음(패키지 검사가 먼저) |
| `tap` · `long_press` · `swipe` · `type_text` | `4005 keyword_guard` | 같음 |

보안선은 그대로다: 차단/하드 차단 패키지(금융·결제·인증) 화면에서의 back·home·open_app → `BLOCKED_APP`/`HARD_BLOCKED` · 비밀번호 필드 `PASSWORD_FIELD` · CONFIRM 대기 `CONFIRM_ACTIVE` · 잠금 `LOCKED` · 화면 꺼짐 `SCREEN_OFF` · 허용 목록 밖 앱 `NOT_ALLOWLISTED` 가 모두 키워드 규칙보다 먼저 거부된다.

### v0.1.13 — `screenshot` 마스킹: 보이는 노드만 덮고 안 보이는 노드는 건너뛴다 (`RedactionPolicy.classify/plan`)

| flagged 노드 | v0.1.12 | v0.1.13 |
|---|---|---|
| 뷰포트 안에 보임 | 검게 덮음 | 검게 덮음(`masked_regions`) |
| 0크기 · 화면 완전히 밖(교차 면적 0) | 덮을 사각형 0 → 캡처 전체 폐기(`redaction_unavailable`) | **건너뜀**(`skipped_invisible` · 캡처 정상 반환) |
| 보이는데 손상(뒤집힌 음수 크기 · NaN) · 기하/비트맵 없음 | 폐기 | **폐기**(`redaction_unavailable` · fail-closed 유지) |

`masked_regions=0, skipped_invisible≥1` 이면 "일치 노드가 있으나 지금 화면에는 보이지 않는다"는 뜻이다(원문 텍스트는 여전히 응답에 싣지 않는다).

## 6. 로컬 제어 API (메인 PC, `127.0.0.1:18765`)

- 인증: 256bit 로컬 토큰 헤더 `X-Phone-Agent-Token` (파일 `state/local_token`, 0600 — **전용 실행기만 보유**)
- 거부: 비루프백 · `CF-Connecting-IP`/`CF-Ray` 헤더가 하나라도 있음 · 토큰 불일치 → 403
- `GET /status` · `POST /command` (`{method, params, id, expiresAtMs?, wait_seconds?}`)
- **v0.1.13 — 작업 세션 엔드포인트** (같은 로컬 토큰·루프백·터널 헤더 거부 규칙):
  - `POST /session/start` body `{"label":"당근 UI 탐색", "idle_timeout_ms":60000}`(둘 다 선택) → 폰 RPC `session_start` 로 전달 → `202 {ok, accepted, id, method:"session_start", session:{active,label,idle_timeout_ms,idle_remaining_ms,command_count,last_method…}, connection:{connected,last_seen_at,disconnect_reason…}, response}` · 폰 미연결 503(큐 없음) · `idle_timeout_ms` 비숫자 400 `invalid_idle_timeout`
  - `POST /session/end` → `session_end` 전달 → 202(세션 `active:false`)
  - `GET /session/status` → `{ok, paired, host, connected, connected_at, last_seen_at, last_disconnect_at, disconnect_reason, session:{…}}` (폰으로 명령을 보내지 않는다)
  - `GET /status` 에 `connected_at` · `last_seen_at` · `last_disconnect_at` · `disconnect_reason` · `session_active` · `session_label` 추가
  - **하위 호환**: `/command` 로 평범한 명령만 보내도 첫 명령에서 세션이 자동 시작되고 유휴 60초 뒤 자동 종료된다 — 브리지 세션 사본도 같은 규칙이다.
  - 브리지가 기록하는 끊김 사유: `client_closed`(폰·네트워크가 끊음) · `pong_timeout`(heartbeat 응답 없음) · `replaced`(같은 기기의 새 연결이 대체) · `send_failed`(전송 실패) · `server_stop`(브리지 종료).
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

## 7-2. v0.1.13 변경 요약 (작업 세션 상시 아일랜드 · 실시간 동작 한 줄 · P0 3건)

| 항목 | 내용 | 구현 |
|---|---|---|
| 작업 세션 상시 아일랜드 | `session_start` 또는 첫 실제 명령 → 아일랜드 등장·지속(대기 문구 `춘봉 작업 중 · 12초` · 1초 틱) · 유휴 60초 · `session_end` · `STOP` · WSS 단절 · 화면 꺼짐 · 잠금 · OFF → 내려감 · `FLAG_KEEP_SCREEN_ON` 은 세션 중에만 | `core/ActivitySessionPolicy.kt` · `IslandDirector`(persistent) · `IslandOverlayController` · `AgentController.begin/complete/endSession` |
| 동작 한 줄 라벨 | open_app `앱 열기 · 당근` · tree `화면 구조 읽는 중` · screenshot `화면 캡처 중` · tap_node `누르기 · {대상}`(16자 · 민감 시 `[가림]`) · tap `화면 터치 중` · swipe `스크롤 중` · key back/home `뒤로 가기`/`홈으로 가기` · type_text `검색창에 입력 중` · 오류 `오류 · 사유`(3초) | `core/CommandLabelPolicy.kt` · `IslandDirector.showSessionCommand/Error` |
| keyword_guard 안전 탈출 | back · home · 허용 목록 안 일반 앱 `open_app` 은 키워드 일치 화면에서도 허용 (금융·결제·인증·허용 밖·비밀번호 필드·CONFIRM·잠금은 종전대로 먼저 거부) | `security/SafeNavigationPolicy.kt` · `AllowlistGuard` |
| screenshot 마스킹 | 보이는 일치 노드만 덮는다 · 0크기·화면 밖 노드는 건너뜀(`skipped_invisible`) · 보이는데 가릴 수 없는 경우만 fail-closed | `core/RedactionPolicy.kt(classify/plan)` · `AgentController.redactScreenshot` |
| open_app 멱등 · 런처 | 이미 전경이면 `already_open:true`(startActivity 생략 · `이미 열림 · 당근`) · 기기 기본 홈(런처)을 `launcherPackages` 로 해석해 open_app 출발점으로만 허용 | `AgentController.executePrepared` · `guard()` · `resolveHomePackages` |
| 재연결 강건성 · 정직한 진단 | ping 15초 · CONNECTING 3초 초과 재시작 · 콜백 폭주 750ms 디바운스 · 화면 켜짐 시 미인증 재연결 · PAUSED_LOCKED 복구 · 끊김 사유 기록 · `/status` 에 `last_seen_at`·`disconnect_reason` | `net/ReverseWssClient.kt` · `AgentController.onWssState/onScreenOn` · `bridge/phone_agent_bridge.py` |

## 7-3. v0.2.0 변경 요약 (4종 하이브리드 화면 읽기 · 스마트 가드 v2 · 고속 모드 · B-1~B-5)

- **메서드 +3 (14→17)**: `stream_start` · `stream_stop` · `stream_state`.
- **`tree` 응답(v0.2.0)**: 노드에 `t`(텍스트 · 데이터 모양 `[redacted:card|rrn|phone|account|number|email]` · 비밀번호 필드 제외) · `d` · `f`(1 clickable · 2 editable · 4 checked · 8 selected · 16 focused · 32 scrollable · 64 longClickable · 128 password · 256 offscreen) · `id` · `kw`(L1 카테고리 라벨) · 캡 200 · `rev` · `text_nodes` · `needs_screenshot` · `read_mode`(app_map_tree|event_diff|light_tree|screenshot_fallback) · `app_map` · `timings`.
- **`ui_diff` 알림(폰→브리지)**: `{"jsonrpc":"2.0","method":"ui_diff","params":{"rev","t","pkg","reason","settled","changed_count","total","added":[…],"changed":[…],"removed":[…  ]}}` · id 없음(notification) · 브리지는 응답 대기자에게 보내지 않고 `ui_events` 에 기록한다 · `GET /events?since=<rev>&timeout_ms=`(롱폴, ≤30000) · `GET /ui/state`.
- **app-map 캐시 힌트**: `POST /app-map`(힌트 스키마 배열 또는 `phone-agent-app-map/v1` 객체) → `state_dir/app_maps/<package>.json` · `GET /app-map?package=` · `tree` 요청에 `app_map_hint` 자동 첨부(이미 `hint` 가 있으면 그대로).
- **스마트 가드 v2**: `AllowlistGuard.decide` → `Allowed` | `Denied(reason, package, detail{tier, rule})` | **`NeedsConfirm(rule, tier:"L2", detail)`**(컨트롤러가 기존 CONFIRM/operation 흐름으로 보낸다). 차단 `error.data` 에 `guard_tier` · `guard_rule` 추가(`L2.action_button` · `L2.risk_id` · `L2.sensitive_field` · `L2.dialog_confirm` · `L2.unverified_target` · `L2.unclassified_keyword`). `keyword_guard` 메타에는 `tier:"L1"` · `labels:[{node, cat}]`.
- **고속 모드**: `session_start {fast_mode}` 또는 폰 설정 `AppSettings.fastMode` → `ActionTiming` FAST(리드 80 · 재확인 40 · 후검증 고정 대기 0 · 관측 350/40 · quiet 60 · 스냅샷 재사용 120ms). 응답에 `rev` · `events` · `settled_ms` · `mode`(fast|normal) · `elapsed_ms`(실제 경과) · `gesture_ms`.
- **B-1~B-5**: `session_start` 분기 · `open_app` 라벨 대상 앱 · 세션 명령 한 줄 유지 · 좌표 없는 동작 유리판 생략 · 350ms 잔상. 후 v0.2.1 에서 잔상 0.85~1.1초로 확장(§7-4).

## 7-4. v0.2.1 변경 요약 (심화 QA F1~F5 · 터치 흔적 UX)

- **F1 유리판 스테일 자동 제거 차단**: `GlassOverlayController` 에 표시 세대 `showSeq` — `show()` 마다 +1, 지연 자동 제거는 **자기 세대가 아직 현재이고 창이 붙어 있을 때만**(`mainHandler.postDelayed` 예약 · `removeCallbacks` 로 해제). `GlassOverlayView.stop()` 은 `frameToken++` 으로 예약된 프레임 콜백의 재무장을 막는다.
- **F2 `capture_secure` 오탐 제거**: `ScreenshotProbePolicy` — 직전 `takeScreenshot` 요청에서 **350ms**(AOSP 서버 최소 간격 333ms) 안이면 프로브를 건너뛰고, `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니라 허용한다. `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` 등 그 밖의 실패만 `capture_secure`.
- **F3 거절 사유 구분**: `StopReason.PREVIEW_LOST("preview_lost")` · `StopReason.SERVICE_CHANGED("service_changed")` — v0.2.0 의 `UNKNOWN` 두 분기를 나눈다. `ActionExecutor`/`AgentController` 가 `denied stage=recheck|beforeDispatch` · `gate denied reason=…` 를 logcat 에 남긴다. 아일랜드 문구: 「터치 표시가 사라져 취소했어요」·「접근성 연결이 바뀌어 취소했어요」.
- **F4 app_map 전경 패키지 대조**: `tree` 응답에 `package`(실제 전경) 추가 · `HybridReadPolicy.hintMatchesForeground`/`resolveHint` · `bestMatch(hint, texts, foregroundPackage)` — 전경과 다른 앱의 힌트는 무시(fail-closed). 브리지는 `tree` 응답의 `package` 로 `ui_pkg` 를 보정한다(스트림 없이도 스테일 해소).
- **F5 `if_none_match` rev 비교**: `handleScreenshot` 이 `readSemanticTree(fresh = true)` **전에** `revBefore`·`hashBefore` 를 캡처해 비교하고, rev 일치 시에는 직전 스크린샷의 의미 트리 다이제스트까지 같아야 `unchanged:true`(응답 `matched:"rev"|"frame_hash"`).
- **터치 흔적 UX(혜성 님 확정)**: `TouchTracePolicy` — 전체 가시 **950ms(0.85~1.1초)** · 등장 90ms(easeOutBack 스케일 인) · 탭 순간 글래스 점 플래시(240ms) · **2중 글로우 리플 링**(기본 `rippleRings=2`, `theme.rippleSpeedMs` 존중 360~520ms · 페이드아웃 전에 종료) · 끝 300ms smoothstep 페이드아웃 · 60ms 뒤 창 제거. **실행 타임라인 불변**(고속 모드 리드 80ms · 재확인 40ms 그대로 — 탭 시점 = `leadMs`). `CursorRenderer.drawTouchPointer`(방사형 액센트 글로우 + 글래스 코어 + 링 + 플래시) · `drawGlowRing`(넓은 발광 언더레이 + 또렷한 링). 다음 터치가 오면 새 `showSeq` 로 이전 잔상을 갈아 끼운다.

## 7-5. v0.2.2 변경 요약 (SM_S928N v0.2.1 실기기 QA N-1~N-6)

- **N-1 (P0) 캡처 경로의 스로틀 오판 제거**: `Screenshotter.captureWithRetry` 가 `ScreenshotProbePolicy` 하나로 판정한다 — 요청 전 `waitForSafeGapMs` 만큼 380ms 안전 간격까지 기다리고 · `onFailure(3)`(ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) 이면 `shouldRetryCapture` 로 **1회 재시도** · 재시도 후에도 3 이면 `StopReason.CAPTURE_THROTTLED("capture_throttled")` → **4008 RATE_LIMITED**(보안 화면 4005 아님) · `CaptureOutcome(errorCode, attempts)` · logcat `capture wait`·`capture throttled`·`capture failed — secure_or_unavailable(code=…)`. `SECURE_WINDOW(6)` 등 다른 실패는 지금처럼 4005 `capture_secure` (fail-closed).
- **N-2 `open_app` 전경 확정 대기**: `PostVerifyPolicy.observeTimeoutMs(kind, timing)` — `FOREGROUND_PACKAGE` 기준은 고속 모드라도 최소 **900ms**(`FOREGROUND_CONFIRM_MIN_TIMEOUT_MS`) · `waitsForUiEvent(kind)` 에 전경 패키지 포함(이벤트가 오면 즉시 재판정) · 기한 직전 `svc.refreshWindows()` 강제 재확인 · 로그 `open_app postverify — final recheck confirmed foreground` / `open_app postverify timeout — …`.
- **N-3 첫 `tree` app_map 힌트**: 브리지 `BridgeCore.app_map_catalog()` → `tree` 요청 params 에 `app_map_hints`(저장된 전체 힌트 · 최대 `APP_MAP_CATALOG_MAX=8`) 첨부. 폰 `AgentController.handleTree` 는 `HybridReadPolicy.parseHintCatalog` 로 패키지별 캐시(`AppMapCache`)를 채운 뒤 기존 `resolveHint(parsedHint, appMapCache.get(foreground), foreground)` 로 전경 패키지 힌트를 고른다(F4 전경 대조 불변).
- **N-4 no-op 탭 조용한 확인**: `ActionEvent.evidence` 추가(종료 이벤트에 `gesture_completed+postverify:no_change` 등) · `PostVerifyPolicy.isNoChange(evidence)` · `ActionPhrases.noChange()` — 「변화 없음 · 그대로예요」/ 제목 「변화 없음」 · `IslandAutoExpand.isQuietNoChange` → 카드 자동 펼침 금지 · `IslandOverlayController` 결과 아이콘 중립(!) · 흰 링. 일반 미확인 실패 문구(「완료 확인 못 함 · 다시 시도 안 함」)는 그대로.
- **N-5 `unchanged` 의 rev 유지**: `AgentAccessibilityService.peekSemanticTree()` — fresh 읽기이지만 `snapshotRev` 를 올리지 않는다 · `handleScreenshot` 이 `peekSemanticTree` 로 무변경을 확인해 `unchanged:true` 응답의 `rev` 가 같은 값으로 유지된다 · 실제 캡처로 이어지면 `afterTree` fresh 읽기가 rev 를 +1.
- **N-6 안전 창**: `ScreenshotProbePolicy.SAFE_GAP_MS` **380ms**(`SAFE_MARGIN_MS=47` · 서버 최소 333ms).
- **가벼운 트리 연산**: `SemanticTreePolicy.toSemantic` — 정렬·중간 map·O(n²) 멤버십 검사 제거(한 번의 순회로 보이는 노드/화면 밖 분리, stable 정렬과 같은 순서 · 계약 불변).
- **리퀴드 오로라 디자인은 미포함** — 확정 `C · 펄 글래스 오로라` 는 `v0.2.3` 에서 AGSL 로 적용.

## 7-6. v0.2.4 PR-1 변경 요약 (계약 고정 — 격리 브랜치 `feat/v024-pr1-contracts` · 미배포)

전문: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) · 코드 정본 `core/V024Contract.kt`.

- **RPC 오류 +1**: `Protocol.Errors.FOREGROUND_ESCAPED = 4012` (4001~4011 다음 첫 빈 번호 · 저장소 전체 4012 미사용 확인) · `Protocol.foregroundEscaped(id, expected, actual, atStep)` → `code 4012 · message "foreground_escaped" · data{reason, expected[], actual, at_step}`.
- **기능 협상 `capabilities` 11키(필수 9 + 선택 2)** 를 `session_start`·`session_status` 응답에 추가 — `V024Contract.REQUIRED_CAPABILITIES`(foreground_abort · targeted_type_text · fresh_target_resolution · actionable_node_ranking · compound_field_guard · sheet_context_verification · webview_doc_binding · multi_window_binding · progress_lock_recheck) · `OPTIONAL_CAPABILITIES`(ime_enter · typed_target_evidence) · `missingRequiredCapabilities()`.
  **PR-1 기본값은 11키 전부 `false`**(`IMPLEMENTED_CAPABILITIES = emptySet()` — 새 기능 기본 비활성, 감사 §6.1) → 신규 호스트는 `capability_missing` 으로 안전 거절.
- **`session_start` 확장 계약**: `expected_package` 있으면 비어 있지 않은 문자열 배열 + `on_foreground_escape="abort"` 필수, 위반은 `-32602 invalid_params` · 세션 미시작. 없으면 구형(v0.2.3) legacy=true(전경 제한 없음). `ActivitySession.epoch`(세션 시작마다 +1) · 응답에 `session_epoch` · `capabilities` · `termination_reason` · `session_expected_package` · `on_foreground_escape` 추가(기존 키 유지).
- **취소·원장·호출 주체 계약**: X29 `mayFinalizeDone` · X30 `pollTerminationCode`(`locked`/`owner_revoked`/`session_changed` · 본문 0바이트) · 전경 이탈 복귀 유예 0 · 원장 상태(`CREATED→SENT→ACKNOWLEDGED→VERIFIED` / `REJECTED·UNKNOWN·CANCELLED·EXPIRED`) · `ledgerOutcomeForHttp`(202=ACKNOWLEDGED · 502/504=UNKNOWN · 자동 재전송 금지) · 감사 허용 키 17 · 의미 오류 코드 `SEMANTIC_ERRORS`.
- **T14 임차 기한 · T06 응답 귀속 확정 문구**: `V024Contract.LEASE_DEADLINE_CONTRACT` · `RESPONSE_ATTRIBUTION_CONTRACT` + 순수 판정 `leaseDeadline`·`mayStartAfterLeaseWait`·`mayReacquire`·`attributeResponse`.
- **신규 RPC 메서드 0** — `Protocol.METHODS` 17개 불변 · `shell` 없음 · 버전 `versionCode 18 / 0.2.3` 불변(릴리즈는 PR-6 이후).

## 7-7. v0.2.4 PR-2 변경 요약 (전경·취소 보강 — 격리 브랜치 `feat/v024-pr2-foreground-cancel` · 미배포)

전문: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) §7 · 코드 정본 `core/V024GuardPolicy.kt`.

- **4012 실제 응답 경로 연결**: `Protocol.foregroundEscaped(...)` 에 `epoch_invalidated` 추가(기본 false · PR-2 경로는 true). `session_start {expected_package, on_foreground_escape="abort"}` 세션에서 전경 이탈(창 변경·직렬화 전 재검사) 시 `session_epoch` 즉시 취소 · `termination_reason="foreground_escaped"` · 이후 같은 epoch UI 명령 0(복귀 유예 0 · 4012). IME 창은 실제 앱 창이 허용 패키지일 때만 통과(`allow_ime_window`). 구형(v0.2.3) 세션은 전경 제한 없음.
- **`tree`·`screenshot` 응답 관찰 메타**: `window_id` · `display_id` · `windows[]{window_id, display_id, package, type: application|input_method|overlay, focused}`(X21) · `doc_generation`(웹뷰 문서 세대 `doc-…` · 네이티브면 null)(X17).
- **차단 오류(의미 코드 · `message`)**: `ambiguous_window`(4004 · 동일 앱 복수 창 결합 불가/창 세대 변경) · `webview_document_unverified`(4004 · 승인 도큐먼트 세대와 다른 웹뷰 쓰기).
- **잠금 상태 시작 차단**: `session_start` 는 잠금 4007 `locked` · 화면 꺼짐 4006 `screen_off` 로 거절(세션·epoch 미생성).
- **X30 롱폴 반환 직전 재확인**: 브리지 `GET /events` 는 철회(잠금·소유권 회수·세션 종료) 시 내용 버퍼 폐기 후 `{terminated:true, termination:"locked|owner_revoked|session_changed", events:[], count:0, content_bytes:0}` 만 반환. 폰 컨트롤러는 `handleFrame` 응답 송신 직전 같은 재확인으로 내용 응답을 `error.message=종료 코드 · error.data{termination, content_bytes:0, buffer_discarded:true}` 로 대체.
- **capabilities 활성(PR-2)**: `foreground_abort` · `multi_window_binding` · `webview_doc_binding` · `progress_lock_recheck` = true. 나머지 5필수 키는 PR-3 전까지 false.

## 7-8. v0.2.4 PR-3 변경 요약 (대상·입력 — 격리 브랜치 `feat/v024-pr3-target-input` · 미배포)

전문: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) §8 · 코드 정본 `core/V024TargetPolicy.kt` · `core/V024BootstrapPolicy.kt`.

- **`tap_node` 확장**: `prefer`(`actionable` 기본 · `editable` · `exact_only`) · `exact` · `exclude` · `fresh` · `expected_rev` · `desc`. Button·결과행·칩 우선 · editable 기본 제외 · 가격 TextView 라벨 예외(`label_text_exact` · 연결 CheckBox · 라벨 중심 터치) · `stale_snapshot` · `ambiguous_target` · `target_not_actionable`. 응답에 `selected_index` · `matched_by` · `score` · `candidates` · `label_index?` 추가. 구형 요청은 기존 `NodeTarget.resolve` 그대로.
- **`type_text` 확장**: `index` · `clear` · `submit` · `field_role`(`search_query`·`min_price`·`max_price`) · `fresh` · `expected_rev` — 입력 직전 재탐색 · 키보드 상승 재배치 대응 · 포커스 유일성 · 화면 안정화(연속 2회 경계·포커스) · 안전 검사 · 값 후검증. 응답 `typed_into{i, bounds, before_text_len}` · `value_verified` · `other_fields_unchanged`.
- **`key enter`**: 검색 전용 IME 제출(ACTION_IME_ENTER · IME_ACTION_SEARCH→DONE→GO 우선순위 상수). 가격·작성 칸 `submit_not_allowed` · `ime_action_unsupported` · `submit_unverified`.
- **차단 오류(의미 코드 · 4004)**: X14 `composite_field_blocked` · X16 `sheet_context_unverified` · BOOTSTRAP `bootstrap_violation` · `foreground_unknown`.
- **BOOTSTRAP (X25 전반)**: `session_phase="BOOTSTRAP"` — 승인 `open_app(expected)` 1회만 · `tree` 비내용 최소 응답(`tree_bootstrap` · `nodes:"[]"`) · `screenshot` 캐처 전 거절 · 3회 재관찰 초과 `foreground_unknown` · 대상 앱 전경이면 ACTIVE 전이. 브리지 `/session/start` 가 `expected_package`·`on_foreground_escape` 를 passthrough.
- **capabilities 활성(PR-3)**: `targeted_type_text` · `fresh_target_resolution` · `actionable_node_ranking` · `compound_field_guard` · `sheet_context_verification` = true (필수 9키 전부 true · 선택 `ime_enter`·`typed_target_evidence` 는 false 유지).

## 7-9. v0.2.5 변경 요약 (고속·정밀 — 연속 실행 · 폰 내부 대기 · 정밀 node · 저용량 캡처 · 4005/recents 가드)

전문: `work/phone-agent-v025-2026-12-28/REPORT.md` · 코드 정본 `core/V025FastPolicy.kt` · `core/V025NodePolicy.kt` · `security/V025NavGuardPolicy.kt`.

- **메서드 +3 (17→20)**: `batch` · `wait_for_text` · `wait_idle` (`Protocol.METHODS` · 브리지 `SUPPORTED_METHODS` · 실행기 `SUPPORTED_METHODS`).
- **`batch`** — `steps[]`(최대 20)를 1회 요청으로 폰 안에서 순차 실행 · 실패 지점(`failed_step` · `failed_step_id` · `failed_method` · `failed_code` · `failed_error`)과 직후 트리 델타(`delta` — `treeDelta` · 색인 기준 added/removed/changed · 데이터 모양 마스킹 · 비밀번호 텍스트 0 · 목록 40개 상한) · 별칭 `type_into`→`type_text` · `ime_enter`→`key{key:"enter"}` · `wait`→`wait_for_text|wait_idle` · 거절 `-32602`(`nested_batch` · `invalid_step` · `batch_empty` · `too_many_steps`) · `confirm_required` · `batch_timeout`(100..28000ms) · 단계 전후 전경·이탈 재검사(이탈 → 4012).
- **`wait_for_text` · `wait_idle`** — 폰 내부 이벤트 기반 대기(`awaitUiEvent` · `eventSeq` · 250ms 조각) · 외부 폴링 왕복 0 · 시간 초과 `4004 wait_timeout` · 잠금 4007 · 화면 꺼짐 4006 · 전경 이탈 4012.
- **정밀 node 타깃팅** — `tap_node` 에 `role` · `resourceId` · `contentDesc` 필터(AND · `V025NodePolicy`) · `role=editable` 이면 prefer=editable · EditText 오인 방지(기본 actionable 은 editable 배제 · role=editable 은 editable 만) · `type_text` 에 `resourceId`·`contentDesc` 대상 지정 + **입력 직전 트리 재확인**(`confirmTree` · `sameInputTarget` → 다르면 `target_changed`).
- **고속 저용량 캡처** — `screenshot` `maxWidth`(240..1440) · `quality`(30..90) 별칭(기본값 720px · 70 불변 · `max_w` · `q` 와 둘 다 오면 기존 키 우선) · 응답 `max_width` · `quality`.
- **4005/recents 가드 개선** — 실측 결함(2026-12-28 14:08 `key recents` 뒤 `tree`·`screenshot` 가 `4005 hard_blocked`): `AllowlistGuard` 가 런처(홈) 표면의 관찰(`tree`·`screenshot`)·내비게이션 키(`key back`·`home`·`recents` — `GuardContext.navigationKey` = `SafeNavigationPolicy.isNavigationKind`)를 허용하고, `com.android.systemui` 표면은 내비게이션 키 탈출만 허용한다. `tap`·`long_press`·`swipe`·`type_text`·`key enter` · 시스템 표면 관찰은 계속 하드 차단 · 차단·하드 차단(금융·결제·인증) 패키지는 창 목록 검사에서 예외보다 먼저 거부(절대 유지).
- **계약 불변** — `V024Contract.SEMANTIC_ERRORS` 53개 · `capabilities` 11키 · 4012 등 기존 계약 그대로. v0.2.5 오류 코드(`wait_timeout` · `batch_timeout` · `nested_batch` · `invalid_step` · `batch_empty` · `too_many_steps` · `confirm_required`)는 `V025FastPolicy` 전용 상수.

## 8. 시험 기준 대응
| 기준 | 구현·테스트 |
|---|---|
| 터널 `/api/send` 지시 → 브리지 명령 0건 | `BridgeCore.local_api_allowed` 가 터널 헤더 거부 · `bridge/tests/test_bridge.py::test_local_api_rejects_tunnel_headers_and_non_loopback_and_wrong_token` · `exec/tests/test_exec.py::test_exec_sends_no_tunnel_headers_and_no_proxy` |
| STOP 후 새 동작 0건 | `KillSwitch` (`SecurityModelsTest.killSwitchStopsNewActionsUntilPhoneRearm`) · `ActionExecutor` 세대 검사 |
| 리드타임 우회 불가 | `DisplayScale.effectiveLeadTimeMs` 항상 250 · `ActionExecutor` 고정 대기 (`DisplayScaleTest`) |
| 지문 불일치 연결 거부 | `TlsPin.verify` · `ReverseWssClient` 지문 형식 오류 시 연결 안 함 (`NetSecurityTest`) |
| 화면 꺼짐 실행 거부 | `AgentStateMachine` (`AgentStateMachineTest`) · `AllowlistGuard` · `ScreenGuard` |
