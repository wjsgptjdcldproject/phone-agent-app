# V024_CONTRACTS — 폰-에이전트 v0.2.4 PR-1 계약 고정 (격리 브랜치 `feat/v024-pr1-contracts`)

> 정본 기준선: `work/phone-agent-v024-prep-2026-12-27/CONTRACTS.md` (50KB · 605줄 · 시뮬 78/78 PASS)
> 감사: `work/codex-cgp-4window-marathon-2026-12-27/window1_cgp_r2/evidence/V024_AUDIT_EDGE30.md` §6.1 (취소·원장·소유권 계약 PR-1 앞당김 권고)
> 코드 정본: `app/src/main/java/com/chunbong/phoneagent/core/V024Contract.kt` · `core/Protocol.kt` · `core/ActivitySessionPolicy.kt`
> 테스트: `app/src/test/java/com/chunbong/phoneagent/core/ControllerV024RegressionTest.kt` (기존 515 테스트와 분리 집계)

이 문서는 **v0.2.4 PR-1** 이 저장소에 고정한 계약이다. PR-1 은 **계약만** 고정하며, 새 가드 구현은 PR-2~PR-5,
통합·실측은 PR-6 이다. **PR-1 시점의 `capabilities` 는 11키 전부 `false`**(새 기능 기본 비활성 — 감사 §6.1)이므로
신규 호스트는 `capability_missing` 으로 안전 거절한다. 기존 v0.2.3 흐름·RPC 응답 키는 그대로다(추가 키만).

---

## 1. 오류 2층 체계

| 층 | 정본 | 비고 |
|---|---|---|
| RPC 숫자 코드 | `Protocol.Errors` — 기존 4001~4011 + **`FOREGROUND_ESCAPED = 4012`** | 4012 는 저장소 전체 미사용 확인 후 첫 빈 번호로 확정 |
| 의미(문자열) 코드 | `V024Contract.SEMANTIC_ERRORS` | 미션 계층 · 응답 `error.message` · 루프 `error.code` |

- `foreground_escaped` 응답: `Protocol.foregroundEscaped(id, expected, actual, atStep)` →
  `{"code":4012,"message":"foreground_escaped","data":{"reason":"foreground_escaped","expected":["com.towneers.www"],"actual":"com.pickle.client","at_step":"tree#9"}}`.
- `DEFAULT_ERROR_NUMERIC = -32000` — 숫자 코드를 따로 못 박지 않은 요청 오류(예: `typed_mismatch`)는 `error.message` 문자열이 정본.

## 2. 기능 협상 `capabilities` (필수 9 + 선택 2 = 11키)

| 구분 | 키 | 의미 | 구현 PR |
|---|---|---|---|
| 필수(설계) | `foreground_abort` | 전경 이탈 즉시 중단 | PR-2 |
| 필수(설계) | `targeted_type_text` | 대상 지정 입력 | PR-3 |
| 필수(설계) | `fresh_target_resolution` | 강제 최신 관찰·대상 재탐색 | PR-3 |
| 필수(설계) | `actionable_node_ranking` | 실행 가능 노드 순위 | PR-3 |
| 필수(P0) | `compound_field_guard` | X14 검색=발송 복합 필드 차단 | PR-3 |
| 필수(P0) | `sheet_context_verification` | X16 할인·쿠폰 폼 오적용 차단 | PR-3 |
| 필수(P0) | `webview_doc_binding` | X17 웹뷰 문서 세대 확인 | PR-3 |
| 필수(P0) | `multi_window_binding` | X21 동일 앱 복수 창 차단 | PR-2 |
| 필수(P0) | `progress_lock_recheck` | X30 롱폴 반환 직전 잠금·소유권 재확인 | PR-2/PR-5 |
| 선택 | `ime_enter` | IME Enter — 검색 전용 폴백 | PR-3 |
| 선택 | `typed_target_evidence` | 입력 대상 증거 응답 | PR-3 |

- `session_start`·`session_status` 응답의 `capabilities` 객체에 11키가 모두 실린다(`V024Contract.sessionCapabilities()`).
- 호스트 판정: `V024Contract.missingRequiredCapabilities(caps)` 가 비어 있지 않으면 `capability_missing`(누락 키 목록) —
  미션을 열지 않고 `open_app` 도 보내지 않는다. 구형(v0.2.3) 폰은 `capabilities` 자체가 없어 같은 결과가 된다.
- **PR-1 기본값**: `V024Contract.IMPLEMENTED_CAPABILITIES = emptySet()` → 모든 키 `false`.
  PR-2~PR-5 가 가드를 실제로 구현·검증한 뒤 해당 키만 추가한다.

## 3. `session_start` 확장 계약 (§3.1)

```json
{"method":"session_start","params":{"label":"research:노트북:150000-300000","fast_mode":true,"idle_timeout_ms":180000,
 "expected_package":["com.towneers.www"],"on_foreground_escape":"abort"}}
```

- `expected_package` 있음 → 비어 있지 않은 문자열 배열 **그리고** `on_foreground_escape == "abort"` 필수.
  위반은 `-32602 invalid_params` 이고 **세션을 시작하지 않는다**(`V024Contract.parseSessionStart`).
- `expected_package` 없음(또는 null) → 구형(v0.2.3) 요청, 하위 호환으로 전경 제한 없이 허용(`legacy=true`).
  **신규 호스트는 절대 보내지 않는다.**
- `session_epoch` — 세션 시작(명시 `session_start` 또는 첫 실제 명령 자동 시작)마다 1 증가(`ActivitySession.epoch`).
  응답에 `session_epoch` · `session_expected_package` · `on_foreground_escape` · `termination_reason` 추가.
- 응답 키는 기존 `session_*` 키를 유지한 **추가**만 한다(기존 RPC 응답 형식 변경 최소화).

## 4. 취소 · 원장 · 호출 주체 계약

### 4.1 취소와 성공의 순서 (X29 · X30· T15)

- **X29** — 마지막 관찰 복귀 뒤 `DONE` 확정 직전에 취소·기한을 다시 검사한다. 취소가 먼저 확정되면 DONE 0회 · `session_end` 0회
  (`V024Contract.mayFinalizeDone(cancelled, deadlineExpired)`).
- **X30** — 진행 이벤트 롱폴은 **반환 직전**에 소유권·세션·잠금을 재확인한다. 철회면 내용 버퍼를 폐기하고 종료 코드만
  (`locked` · `owner_revoked` · `session_changed` — `V024Contract.pollTerminationCode`) 돌려준다 — 본문 0바이트.
- 전경 이탈 뒤 추가 UI 명령 허용 수 **0** (`FOREGROUND_RETURN_GRACE_COMMANDS = 0` · 복귀 유예 없음 · epoch 무효화).
- 호출 주체 불일치(요청자 ≠ 미션 소유자)는 롱폴 입구를 포함한 모든 조회에서 `caller_denied`.

### 4.2 원장 (X27 · X28 · T06 · T14)

- 원장 상태: `CREATED → SENT → ACKNOWLEDGED → VERIFIED` / 예외 `REJECTED · UNKNOWN · CANCELLED · EXPIRED`.
- HTTP 200 + `ok` + `verified` → `VERIFIED` · **202 → `ACKNOWLEDGED`(성공 아님 → `result_unknown` 안전 중단)** ·
  **502/504 → `UNKNOWN`(변이 자동 재전송 금지)** · 변이 `verified:false` → `verify_failed`
  (`V024Contract.ledgerOutcomeForHttp` · `mayAutoResend`).
- 동일 `command_id` 재등록 → `duplicate_command` · 동일 `mission_id` 재제출 → `duplicate_mission`(신규 기기 호출 0).
- 감사 로그 허용 키 17개(`V024Contract.AUDIT_ALLOWED_KEYS`): `mission_id, command_id, seq, epoch, op, method, screen_kind,
  expected_package, actual_package, elapsed_ms, node_count, candidate_count, error_code, verified, text_len, query_len, http_status`.
  원문 입력값·검색어·트리 텍스트·다른 앱 내용·스크린샷·토큰·쿠키는 기록 금지.

### 4.3 T14 임차 기한 — 확정 문구

> T14 임차 기한 — 미션 기한은 접수 시점의 단조 시계로 1회 확정하며, 장치 임차 대기·세션 시작·종료에도 같은 상한을 적용한다. 임차 대기 중 기한이 지나면 세션을 시작하지 않는다. 종료 응답이 불명이면 장치를 격리하고, 이전 세션의 정합이 확인될 때까지 재임차하지 않는다.

- 코드: `V024Contract.LEASE_DEADLINE_CONTRACT` · `leaseDeadline(admittedAtMs, maxDurationMs)`(1..600000ms 클램프) ·
  `mayStartAfterLeaseWait(deadline, nowMs, cancelled, ownershipValid)` · `mayReacquire(previousSessionResolved, terminationUnknown)`.
- 접수 시점에 기한을 1회 확정하고 임차 대기에서 깨어난 직후 **같은 기한**으로 기한·취소·소유자를 재검사한다.
- 종료 함수 예외·무응답(종료 불명)은 장치 격리 — 이전 세션 정합 확인 전 재임차 0회. 실제 실행기 반영은 PR-5.

### 4.4 T06 응답 귀속 — 확정 문구

> T06 응답 귀속 — 응답은 command_id 로만 귀속한다. 표시명·화면 텍스트·도착 순서로 귀속하거나 기능·목표를 바꾸지 않으며, command_id 가 없는 응답은 미귀속으로 남긴다.

- 코드: `V024Contract.RESPONSE_ATTRIBUTION_CONTRACT` · `attributeResponse(commandId)` →
  `ResponseAttribution(commandId, attributed)` — 공백/없음이면 `attributed=false`(미귀속).
- 동명(同名) 응답 2쌍이 역순 도착해도 4개 응답을 `command_id` 로만 연결한다. 텍스트로 기능·목표 변경 0건.

### 4.5 호출 주체

- 요청자 == 미션 소유자일 때만 허용(`V024Contract.isCallerAllowed(requester, owner)` — 불일치·공백·null → `caller_denied`), 롱폴 입구를 포함한 모든 조회에 적용.
- 로컬 토큰(127.0.0.1:18765)은 기존 `exec/phone_agent_exec.py` 단독 보유. 루프 모듈·판단 엔진은 토큰 문자열·경로를 받지 않는다.
- 메서드: 기존 `Protocol.METHODS` 17개 그대로(**신규 RPC 메서드 0** · `shell` 없음).
- 미션 스펙의 임의 좌표·명령 배열·소스코드·원격 URL·파일 경로 키는 거절 (§6 `invalid_mission`).

## 5. PR-1 이 하지 않은 것 (PR-2~PR-6 인계점)

| PR | 범위 | 남은 일 |
|---|---|---|
| PR-2 | 전경·취소 보강 | `onWindowChanged` → epoch 취소 · `handleTree/handleScreenshot` 직렬화 전 전경 검사 · payload 메타 `doc_generation`·`windows[]`·`window_id`·`display_id` · 잠금 시작 차단 · 롱폴 반환 직전 재확인 · `foreground_abort`·`multi_window_binding`·`progress_lock_recheck` 키 활성 |
| PR-3 | 대상·입력 | `tap_node` prefer/actionable/exact · `type_text` index/clear/field_role/expected_rev · `key enter` · X01·X02·X03·X04·X13·X14·X15·X16·X17·X18·X22·X23·X24 |
| PR-4 | 의도·결과 | 가격 파서 ε=0 · 정확 칩 우선 · 필터 검증·복원 · 결과 카드 파서 · X05·X07·X19·X20·T05·T10 |
| PR-5 | 실행 경로 | `phone_agent_exec.py` 상주 모드에 `PhoneAgentLoop` 연결 · X27·X28 · T14 임차 기한 실행기 반영 · T06 응답 귀속 실행기 반영 · 202/502/504 원장 |
| PR-6 | 통합·측정 | 지연 실측(§12 측정 계약) · G01~G12 증빙 · 기존 515 + 신규 테스트 · lint 0 재확인 |

## 6. 미검증 (실기기 비접촉 유지)

- 실기기 `SM_S928N`·`S9` 접촉 0 · `adb install` 0 · 브리지 재기동 0 · Release 배포/태그/푸시 0 — 이 브랜치는 로컬 격리 브랜치다.
- U08(키보드 상승 후 가격 시트 bounds) · U09(정상 필터 요약) · U10(칩 즉시 적용) · U05~U07 은 여전히 [확인 필요].
- X14/X16/X17/X21/X30 타 앱 실동작은 [미확인] — PR-2~PR-6 의 실기기 재검증은 별도 승인 후.

---

## 7. PR-2 구현 — 전경·취소 보강 (격리 브랜치 `feat/v024-pr2-foreground-cancel`)

> 코드 정본: `core/V024GuardPolicy.kt` · `core/Protocol.kt` · `core/ActivitySessionPolicy.kt` · `service/AgentController.kt` · `service/AgentAccessibilityService.kt` · `bridge/phone_agent_bridge.py`
> 테스트: `app/src/test/java/com/chunbong/phoneagent/core/ControllerV024Pr2RegressionTest.kt`

### 7.1 전경 이탈 즉시 ABORT (X25 후반 · `foreground_abort`)

- `onWindowChanged(foregroundPackage)` — 진행 세션에 `expected_package` 계약이 있고 그 밖의 창 패키지가 전경이 되면 **즉시 ABORT**:
  - 우리 오버레이(아일랜드·글래스·STOP · `context.packageName`) 창 이벤트는 이탈이 아니다.
  - 구형(v0.2.3) 세션(`expected_package` 없음)은 전경 제한 없음(하위 호환).
  - **IME 창 예외**: 창 종류가 `input_method` 이고 실제 앱 창(`rootInActiveWindow` 우선 · 없으면 포커스 앱 창) 패키지가 허용 목록 안일 때만 `allow_ime_window` — 키보드 패키지를 허용 목록에 넣지 않는다.
  - 이탈 확정: `session_epoch` 즉시 취소(종료 사유 `foreground_escaped` · `termination_reason="foreground_escaped"`) · 진행 동작 무효화(`abortInFlight`) · CONFIRM 대기 취소.
  - **복귀 유예 0** — 이탈 확정 뒤 같은 epoch 의 모든 UI·관찰 명령(`tree`·`screenshot`·`tap`·`tap_node`·`type_text`·`swipe`·`key`·`open_app`·`stream_start`)은 `Protocol.Errors.FOREGROUND_ESCAPED(4012)` · `data{reason, expected[], actual, at_step, epoch_invalidated:true}` 로 거부된다. 허용: `session_start`(새 epoch · 차단 해제)·`session_end`(차단 해제)·`session_status`·`status`·`stop`·`hello`·`stream_state`·`stream_stop`.
- **직렬화 전 재검사** — `handleTree`: 읽기 전 + `summaryJson` 직렬화 직전 2회 검사. `handleScreenshot`: 캡처(`peekSemanticTree`) 전 + `encodeJpeg` 직전 2회 검사(이탈 시 비트맵 `recycle` · 픽셀 0). 이탈 시 노드·픽셀 직렬화 0.
- **명령 준비 직전 검사** — `handleRequest` 에서 `beginCommandSession`(세션 자동 시작·touch)보다 앞서 전경 → 창 → (쓰기 명령) 문서 세대 순으로 검사.

### 7.2 관찰 메타 (X17 · X21) — `tree`·`screenshot` 응답 추가

| 키 | 타입 | 의미 |
|---|---|---|
| `window_id` | int | 활성 창 id(`rootInActiveWindow.windowId`, 없으면 포커스 앱 창, -1) |
| `display_id` | int | 그 창의 디스플레이 id(`AccessibilityWindowInfo.displayId`, API 30+) |
| `windows` | array | `{window_id, display_id, package, type: application\|input_method\|overlay, focused}` — 접근성 창 스냅샷 |
| `doc_generation` | str \| null | 웹뷰 트리일 때만 문서 세대 `doc-<SHA-256 앞 16자>`(구조·텍스트 다이제스트 · 원문 텍스트는 payload 에 새로 싣지 않는다). 네이티브 트리는 `null` |

- **X21 `multi_window_binding`** — 애플리케이션 창 후보(`type=application` + 패키지 있음 · IME·오버레이 제외)가 정확히 1개일 때 첫 관찰에서 `(window_id, display_id)` 를 결합한다. 2개 이상인데 결합이 없거나, 결합한 창과 정확히 1개가 일치하지 않으면 `ambiguous_window`(오류 `code 4004 NOT_ALLOWED` · `message="ambiguous_window"`)로 동작·직렬화를 차단한다.
- **X17 `webview_doc_binding`** — 세션 첫 웹뷰 관찰에서 `doc_generation` 을 승인·고정한다. 이후 쓰기 명령(`tap`·`tap_node`·`type_text`·`swipe`·`key`) 시 현재 트리가 웹뷰이고 문서 세대가 승인 값과 다르거나 없으면 `webview_document_unverified`(4004)로 쓰기를 차단한다. 네이티브 검색창은 문서 세대 없이 허용(양성 대조).

### 7.3 잠금 상태 시작 차단 (X25 후반)

- `V024GuardPolicy.sessionStartBlockCode(locked, interactive)` — 잠금이면 `locked`(4007) · 화면 꺼짐이면 `screen_off`(4006). `handleRequest` 의 `session_start` 분기에서 세션·epoch 를 만들지 않고 거절한다.

### 7.4 X30 롱폴 반환 직전 재확인 (`progress_lock_recheck`) — 4012 `epoch_invalidated`

- **브리지 `/events` 롱폴**: 입구에서 진행 스트림 소유 연결(`session_id`)과 활동 세션 상태를 묶고(`bind_progress_owner`), 반환 직전 `ui_poll_termination` 으로 같은 우선순위(`locked` → `owner_revoked` → `session_changed` — `poll_termination_code`)를 재확인한다. 철회면 `discard_ui_buffer()` 로 내용 버퍼를 폐기하고 **종료 코드만** 돌려준다: `{"ok":true,"terminated":true,"termination":"locked|owner_revoked|session_changed","events":[],"count":0,"content_bytes":0}`. 폰 연결·활동 세션이 없던 입구(구형 폴링)는 종료 판정을 하지 않는다(기존 `/events` 동작 유지).
- **컨트롤러 응답 반환 직전**: `handleFrame` 이 `reply` 전에 `terminateReplyIfRevoked` 로 잠금·소유권(연결 세대 `isCurrentEpoch`)·세션(`activitySession.active`)을 재확인한다. 철회면 내용 응답(ok)을 폐기하고 `error{code(locked=4007|owner_revoked=4001|session_changed=4004), message=종료 코드, data{termination, content_bytes:0, buffer_discarded:true}}` 만 돌려준다. 이미 오류(4012 등)인 응답은 그대로 보낸다.
- `Protocol.foregroundEscaped(...)` 에 `epoch_invalidated`(기본 false) 추가 — PR-2 응답 경로는 항상 `true` 로 싣는다.

### 7.5 capabilities 활성 (PR-2)

`V024Contract.IMPLEMENTED_CAPABILITIES` = **`foreground_abort` · `multi_window_binding` · `webview_doc_binding` · `progress_lock_recheck`** (실제 구현·테스트 통과 키만).
나머지 필수 5키(`targeted_type_text`·`fresh_target_resolution`·`actionable_node_ranking`·`compound_field_guard`·`sheet_context_verification`)와 선택 2키는 `false` 유지 — 호스트 `missingRequiredCapabilities` 는 위 5키를 누락으로 보고한다(PR-3 대상).

### 7.6 PR-2 가 하지 않은 것 (PR-3~PR-6 인계점)

| 항목 | 남은 일 |
|---|---|
| BOOTSTRAP 전이(X25 전반) | 세션 시작 → 승인 `open_app(expected)` 1회 → ACTIVE 전이·`bootstrap_violation`·`foreground_unknown`(3회 재관찰). 정책 함수 `V024GuardPolicy.evaluateForeground(phase=BOOTSTRAP …)` 는 고정·테스트됨 — 컨트롤러/호스트 루프 연결은 PR-3·PR-5 |
| PR-3 | `tap_node` prefer/exact · `type_text` 대상 지정(필드 역할·expected_rev) · `key enter` · X14 복합 필드 · X16 시트 문맥 · X15·X18 · 호스트 루프의 `approved_doc_generation` 승인(검색 진입 시점) 비교 |
| PR-4 | 가격 파서·칩·결과 카드 |
| PR-5 | 실행기 상주 모드 · T14 임차 기한 · T06 응답 귀속 · 202/502/504 원장 |
| PR-6 | 통합·지연 실측 · 실기기 재검증(별도 승인) |

### 7.7 PR-2 미검증

- **실기기 동작 0** — `SM_S928N` 비접촉 유지. 전경 이탈·IME 창 예외·복수 창·웹뷰 문서 세대·잠금 시작 차단·롱폴 철회는 **JVM 단위 테스트 + 브리지 파이썬 테스트 + 소스 대조**까지만 검증(실기기 RPC 왕복·타 앱 실동작은 [미확인]).
- `doc_generation` 은 실기기 WebView 문서 세대 API 가 없어 **구조·텍스트 SHA-256 다이제스트**로 근사한다 — 같은 문서면 같고 문서가 바뀌면 달라지지만, 표시 텍스트·구조가 완전히 같은 다른 문서는 구분하지 못한다([추정] 합성 기준).
- `windows[]`/`display_id` 는 접근성 창 목록(`AccessibilityWindowInfo.displayId` · API 30+) 기반이다 — 분할 화면·외부 디스플레이의 실제 동작은 [미확인].
