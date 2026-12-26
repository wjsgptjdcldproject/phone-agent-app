# phone-agent-exec — 전용 로컬 실행기 (초안)

```bash
# 호출 허용 표식은 메인 PC '사용자 대화 세션(춘봉)' 래퍼가 붙인다.
export PHONE_AGENT_EXEC_CALLER=chunbong-session
export PHONE_AGENT_LOCAL_TOKEN_FILE=%LOCALAPPDATA%/phone-agent-bridge/local_token   # 0600, 64 hex

python3 exec/phone_agent_exec.py status
python3 exec/phone_agent_exec.py tap x=540 y=1200
python3 exec/phone_agent_exec.py tap_node text=검색
python3 exec/phone_agent_exec.py open_app package=com.kakao.talk
python3 exec/phone_agent_exec.py stop
python3 exec/phone_agent_exec.py tap x=540 y=1200 --wait 8   # 폰 응답을 최대 8초 기다림(브리지 200/504)

# v0.1.13 — 작업 세션(상시 아일랜드 수명): 명시 세션 시작·종료·조회
#   (일반 명령만 보내도 폰이 첫 명령에서 자동으로 세션을 열고 60초 유휴 뒤 닫는다)
python3 exec/phone_agent_exec.py session_start label="당근 UI 탐색"
python3 exec/phone_agent_exec.py session_status
python3 exec/phone_agent_exec.py session_end

# v0.1.8 A12 — 승인(CONFIRM) 필요한 동작: 결과의 operation_id 로 최종 상태를 조회한다
#   (종료 코드 0 성공 · 3 아직 폰에서 확인 중 · 1 거부·취소·만료·STOP·실패)
python3 exec/phone_agent_exec.py --operation op-<operation_id>

python3 -m unittest discover -s exec/tests -v   # 30 tests OK
```

## v0.2.0 (2026-12-26) — 화면 이벤트 스트림 메서드 3종
- `SUPPORTED_METHODS` + `stream_start`(min_interval_ms=… quiet_ms=… max_per_sec=…) · `stream_stop` · `stream_state` — 셸 금지 유지 · `VERIFY_REQUIRED_METHODS` 대상 아님.
- `session_start fast_mode=true` 로 세션 토글 고속 모드 전달 가능. 테스트 30 → **32** (`StreamMethodTest` 2).

## v0.1.13 (2026-12-26) — 작업 세션 메서드 3종
- `SUPPORTED_METHODS` + `session_start` · `session_end` · `session_status` (셸·미지원 메서드 금지 유지 · `VERIFY_REQUIRED_METHODS` 불변).
- 테스트 28 → **30**: `SessionMethodTest` 2.


## v0.1.8 (2026-12-26 · A12) — 승인 대기 응답과 최종 결과 조회
- 승인 필요한 동작의 응답(HTTP 200 · `result.pending=true`)은 **성공이 아니다** → `evaluate_response` 가 `confirm_needed` 로 끝내 **종료 1**, 출력 JSON 에 `operation_id` 를 싣는다.
- 새 조회 모드: `phone_agent_exec.py --operation <operation_id>` → 브리지 `GET /operation?id=…` → `evaluate_operation(status, parsed)`:
  - `state=executed` + `result.ok=true` (+ 검증 필요 메서드 `tap·tap_node·type_text·swipe·key·open_app·stop` 은 `result.verified=true`) → **종료 0**
  - `state=pending_confirm` → **종료 3** (아직 폰에서 지문 확인 중)
  - `rejected`·`cancelled`·`expired`·`stopped`·`failed`·`unknown_operation`·네트워크 오류 → **종료 1**
- 출력 JSON: `{"status","ok","detail","operation_id","state","response"}`. 자동 재전송 없음(조회는 GET 1회).

## v0.1.7 (2026-12-26 · A19) — 종료 코드·응답 판정
- 이전: HTTP 200·202 이면 본문의 오류나 `result.ok=false`, id 누락과 무관하게 종료 코드 0 → 자동화가 실패 뒤로 진행했다.
- 지금 `evaluate_response(status, parsed, expected_id, require_verified)`:
  - **202** = 접수(accepted · id 일치 · 오류 없음) → 종료 0
  - **200** = 결과 — JSON-RPC 오류 없음 · id 일치 · `result.ok is True` → 종료 0. `error`·`ok=false`·`result` 없음·id 누락/불일치 → **종료 1**
  - `tap·tap_node·type_text·swipe·key·open_app·stop` 은 `result.verified is True` 도 요구(아니면 `not_verified` · 종료 1)
  - 504 `result_unknown` · 502 `send_failed` · 네트워크 오류(status 0) → 종료 1 · 자동 재전송 없음
- 출력 JSON 에 `ok`·`detail` 추가: `{"status":200,"ok":true,"detail":"ok","response":{...}}`

## v0.1.4 후속(2026-12-25 저녁 · 미배포)
- **Windows 토큰 파일 권한 실측 수정**: Windows 의 `os.chmod(0o600)` 는 읽기전용 속성만 바꿔 `st_mode` 가 0o666 그대로다(DESKTOP-PN4EJCQ 실측) → POSIX 모드 검사만으로는 **Windows 에서 항상 거부**됐다. `os.name == "nt"` 면 `icacls` DACL 이 현재 사용자·SYSTEM·Administrators 뿐인지 본다(아니면 거부 · fail-closed).
- 토큰 파일은 사용자 프로파일 안(`%LOCALAPPDATA%\phone-agent-bridge\local_token`)에 둘 것 — `C:\pickle-work` 같은 공유 루트는 Users/Authenticated Users ACE 때문에 거부된다. 브리지 `_chmod_600` 이 실행 시 ACL 을 현재 사용자만으로 좁힌다.
- 테스트 9 → **12**: `WindowsAclTest` 3 — icacls 파싱(실제 출력 샘플) · 허용 계정 3종만 통과 · 공유 경로·Everyone 등 거부 + POSIX 0600 회귀.

## v0.1.4 보강
- `--wait 초` — 봉투에 `wait_seconds` 를 싣고 HTTP 타임아웃을 그만큼 늘린다(브리지가 폰 응답을 기다렸다가 200 윌은 504 `result_unknown`).
- 응답 `id` 가 보낸 봉투 `id` 와 다르면 `response_mismatch` 로 처리(결과 불명 · 재전송 없음).

## 호출 주체 규칙

- `PHONE_AGENT_EXEC_CALLER=chunbong-session` 없으면 거부(종료 코드 2).
- `AI_CHATROOM_WEBAPP`·`CLOUDFLARE_TUNNEL`·`CF_CONNECTING_IP` 환경 표식이 있으면 거부.
- 부모 프로세스 명령줄에 `webapp/server.py`·`chatroom.py`·`cloudflared` 가 있으면 거부.
  → AI 단톡방 웹 서버·그 자식 CLI·터널 경유로는 실행기를 부를 수 없다. 로컬 토큰도 웹 서버 프로세스에 넘기지 않는다.
- 토큰 파일은 소유자 전용(0600)이어야 하며 64자 hex(256bit)만 허용.
- 전송은 127.0.0.1 브리지 API 로 1회만. 환경 프록시를 무시(`ProxyHandler({})`)하고 터널 헤더를 붙이지 않는다.
  결과 불명(타임아웃·연결 오류)은 `result_unknown` 으로 보고하고 **재전송하지 않는다**.
- `shell` 등 미지원 메서드는 요청을 만들기 전에 거부.
