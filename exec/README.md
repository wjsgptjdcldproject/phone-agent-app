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

python3 -m unittest discover -s exec/tests -v   # 9 tests OK
```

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
