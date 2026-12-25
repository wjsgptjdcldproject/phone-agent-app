#!/usr/bin/env python3
"""phone-agent-exec — 전용 로컬 실행기 초안(메인 PC).

역할(마스터 플랜 v1.2 §3·§5-1·§6·§10):
  · **로컬 토큰 단독 보유** — 브리지 로컬 API(127.0.0.1:18765) 호출용 256bit 토큰 파일을 이 실행기만 읽는다.
  · **호출 허용 주체 = 메인 PC의 사용자 대화 세션(춘봉)만.**
    AI 단톡방 웹 서버(`webapp/server.py`·`chatroom.py`)·그 자식 CLI 프로세스·Cloudflare 터널 경유 호출은 거부한다.
  · 터널 헤더(CF-Connecting-IP·CF-Ray)를 절대 붙이지 않고, 환경 프록시도 쓰지 않는다(ProxyHandler({})).
  · 명령 봉투: commandId(uuid) · seq · expiresAtMs · method · params. `shell` 없음.
  · 결과 불명 변이(타임아웃·네트워크 오류)는 자동 재전송하지 않는다 — 한 번만 보내고 결과를 그대로 보고한다.
"""
from __future__ import annotations

import argparse
import json
import os
import stat
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from typing import Any, Dict, Mapping, Optional, Sequence, Tuple

BRIDGE_LOCAL_HOST = "127.0.0.1"
BRIDGE_LOCAL_PORT = 18765
LOCAL_TOKEN_ENV = "PHONE_AGENT_LOCAL_TOKEN_FILE"
CALLER_ENV = "PHONE_AGENT_EXEC_CALLER"
ALLOWED_CALLER = "chunbong-session"
FORBIDDEN_ENV_MARKERS = ("AI_CHATROOM_WEBAPP", "CHATROOM_WEBAPP", "CLOUDFLARE_TUNNEL", "CF_CONNECTING_IP")
FORBIDDEN_PARENT_MARKERS = ("webapp/server.py", "webapp\\server.py", "chatroom.py", "cloudflared")
SUPPORTED_METHODS = (
    "status", "tree", "screenshot", "tap", "tap_node", "type_text", "swipe", "key", "open_app", "stop",
)
DEFAULT_TTL_SECONDS = 30.0


class ExecError(Exception):
    """실행기 거부·실패(호출 주체·토큰·전송)."""


def assert_caller_allowed(env: Optional[Mapping[str, str]] = None, parent_cmdline: Optional[str] = None) -> None:
    """호출 허용 주체 검사.

    · env `PHONE_AGENT_EXEC_CALLER` == "chunbong-session" 이어야 한다(대화 세션 래퍼가 설정).
    · 단톡방 웹 서버 표식(AI_CHATROOM_WEBAPP 등)이 하나라도 있으면 거부.
    · 부모 프로세스 명령줄이 웹 서버·터널이면 거부.
    """
    e = dict(os.environ if env is None else env)
    if e.get(CALLER_ENV) != ALLOWED_CALLER:
        raise ExecError(f"caller not allowed: {CALLER_ENV} must be '{ALLOWED_CALLER}' (main PC user conversation session only)")
    for marker in FORBIDDEN_ENV_MARKERS:
        if e.get(marker):
            raise ExecError(f"caller not allowed: forbidden env marker {marker}")
    if parent_cmdline:
        low = parent_cmdline.lower()
        for marker in FORBIDDEN_PARENT_MARKERS:
            if marker.lower() in low:
                raise ExecError(f"caller not allowed: parent process is not the user conversation session ({marker})")


def read_parent_cmdline() -> str:
    try:
        ppid = os.getppid()
        raw = Path(f"/proc/{ppid}/cmdline").read_bytes()
        return raw.replace(b"\x00", b" ").decode("utf-8", errors="replace")
    except Exception:
        return ""


def default_token_path() -> Path:
    env = os.environ.get(LOCAL_TOKEN_ENV)
    if env:
        return Path(env)
    if os.name == "nt":
        base = Path(os.environ.get("LOCALAPPDATA", str(Path.home())))
        return base / "phone-agent-bridge" / "local_token"
    return Path.home() / ".config" / "phone-agent-bridge" / "local_token"


def read_local_token(path: Path) -> str:
    """로컬 토큰 읽기 — 파일은 소유자 전용(0600)이어야 한다. 아니면 거부."""
    p = Path(path)
    if not p.exists():
        raise ExecError(f"local token not found: {p}")
    mode = stat.S_IMODE(p.stat().st_mode)
    if mode & 0o077:
        raise ExecError(f"local token permissions too open: {oct(mode)} (must be owner-only 0600)")
    token = p.read_text(encoding="utf-8").strip()
    if len(token) != 64 or any(c not in "0123456789abcdef" for c in token):
        raise ExecError("local token format invalid (expected 64 hex chars / 256bit)")
    return token


def build_envelope(
    method: str,
    params: Optional[Dict[str, Any]],
    seq: int,
    now: Optional[float] = None,
    ttl_seconds: float = DEFAULT_TTL_SECONDS,
    wait_seconds: Optional[float] = None,
) -> Dict[str, Any]:
    """명령 봉투 — commandId(uuid)·seq·expiresAtMs·method·params. `shell` 등 미지원 메서드는 거부."""
    if method not in SUPPORTED_METHODS:
        raise ExecError(f"method not allowed: {method}")
    now = time.time() if now is None else now
    env: Dict[str, Any] = {
        "jsonrpc": "2.0",
        "id": uuid.uuid4().hex,
        "commandId": uuid.uuid4().hex,
        "seq": int(seq),
        "expiresAtMs": int((now + ttl_seconds) * 1000),
        "method": method,
        "params": dict(params or {}),
    }
    # --wait 초: 브리지가 폰 응답을 이 시간까지 기다려 준다(최대 30초, 브리지가 자체 상한).
    if wait_seconds is not None and wait_seconds > 0:
        env["wait_seconds"] = float(wait_seconds)
    return env


def _opener_no_proxy() -> urllib.request.OpenerDirector:
    return urllib.request.build_opener(urllib.request.ProxyHandler({}))


def send_command(
    base_url: str,
    token: str,
    method: str,
    params: Optional[Dict[str, Any]] = None,
    seq: int = 1,
    timeout: float = 10.0,
    wait_seconds: Optional[float] = None,
) -> Tuple[int, Any]:
    """브리지 로컬 API 로 명령 1회 전송. **자동 재전송 없음.** 터널 헤더를 붙이지 않는다.

    v0.1.4: wait_seconds 를 주면 브리지가 폰 응답을 기다리고(응답 200), 시간이 넘으면 504 result_unknown 을 돌려준다.
    HTTP 타임아웃은 그 대기 시간만큼 늘린다. 응답 id 가 보낸 봉투 id 와 다르면 응답 불명으로 처리한다.
    """
    envelope = build_envelope(method, params, seq, wait_seconds=wait_seconds)
    data = json.dumps(envelope, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/command",
        data=data,
        method="POST",
        headers={
            "Content-Type": "application/json; charset=utf-8",
            "X-Phone-Agent-Token": token,
        },
    )
    effective_timeout = timeout + (float(wait_seconds) if wait_seconds and wait_seconds > 0 else 0.0)
    try:
        with _opener_no_proxy().open(req, timeout=effective_timeout) as resp:
            body = resp.read().decode("utf-8", errors="replace")
            status, parsed = resp.status, _maybe_json(body)
    except urllib.error.HTTPError as err:
        body = err.read().decode("utf-8", errors="replace")
        status, parsed = err.code, _maybe_json(body)
    except Exception as exc:
        # 결과 불명 — 재전송하지 않는다.
        return 0, {"error": "result_unknown", "detail": str(exc)[:160]}
    if status in (200, 202) and isinstance(parsed, dict) and "id" in parsed and parsed.get("id") != envelope["id"]:
        return 0, {"error": "response_mismatch", "detail": f"expected id {envelope['id']}, got {parsed.get('id')}"}
    return status, parsed


def _maybe_json(body: str) -> Any:
    try:
        return json.loads(body)
    except Exception:
        return {"raw": body[:400]}


def _parse_kv(items: Sequence[str]) -> Dict[str, Any]:
    out: Dict[str, Any] = {}
    for item in items:
        key, _, value = item.partition("=")
        if not key:
            continue
        try:
            out[key] = json.loads(value) if value.lower() in ("true", "false") or value.lstrip("-").isdigit() else value
        except Exception:
            out[key] = value
    return out


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="phone-agent-exec — 메인 PC 전용 실행기(로컬 토큰 단독 보유)")
    parser.add_argument("method", choices=SUPPORTED_METHODS)
    parser.add_argument("args", nargs="*", help="key=value 쌍 (예: x=540 y=1200)")
    parser.add_argument("--base-url", default=f"http://{BRIDGE_LOCAL_HOST}:{BRIDGE_LOCAL_PORT}")
    parser.add_argument("--token-file", default=None)
    parser.add_argument("--seq", type=int, default=int(time.time()))
    parser.add_argument("--wait", type=float, default=0.0, help="폰 응답을 이 초까지 기다린다(0=즉시 202, 최대 30)")
    args = parser.parse_args(argv)

    try:
        assert_caller_allowed(parent_cmdline=read_parent_cmdline())
        token = read_local_token(Path(args.token_file) if args.token_file else default_token_path())
        status, body = send_command(
            args.base_url, token, args.method, _parse_kv(args.args), seq=args.seq,
            wait_seconds=args.wait if args.wait > 0 else None,
        )
    except ExecError as exc:
        print(json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False), file=sys.stderr)
        return 2
    print(json.dumps({"status": status, "response": body}, ensure_ascii=False))
    return 0 if status in (200, 202) else 1


if __name__ == "__main__":
    raise SystemExit(main())
