#!/usr/bin/env python3
"""phone-agent-exec — 전용 로컬 실행기 초안(메인 PC).

역할(마스터 플랜 v1.2 §3·§5-1·§6·§10):
  · **로컬 토큰 단독 보유** — 브리지 로컬 API(127.0.0.1:18765) 호출용 256bit 토큰 파일을 이 실행기만 읽는다.
  · **호출 허용 주체 = 메인 PC의 사용자 대화 세션(춘봉)만.**
    AI 단톡방 웹 서버(`webapp/server.py`·`chatroom.py`)·그 자식 CLI 프로세스·Cloudflare 터널 경유 호출은 거부한다.
  · 터널 헤더(CF-Connecting-IP·CF-Ray)를 절대 붙이지 않고, 환경 프록시도 쓰지 않는다(ProxyHandler({})).
  · 명령 봉투: commandId(uuid) · seq · expiresAtMs · method · params. `shell` 없음.
  · v0.1.13 — 작업 세션: `phone_agent_exec.py session_start label="당근 UI 탐색"` / `session_end` / `session_status`.
    (명시 세션 없이 보통 명령만 보내도 폰이 첫 명령에서 자동으로 세션을 열고 유지(60초)한다.)
  · 결과 불명 변이(타임아웃·네트워크 오류)는 자동 재전송하지 않는다 — 한 번만 보내고 결과를 그대로 보고한다.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import stat
import subprocess
import sys
import time
import urllib.error
import urllib.parse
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
    # v0.1.13 — 작업 세션(상시 아일랜드 수명): session_start(label=… · idle_timeout_ms=… · fast_mode=true|false) · session_end · session_status
    "session_start", "session_end", "session_status",
    # v0.2.0 — 화면 이벤트 스트림(변화 diff 구독): stream_start(min_interval_ms=… quiet_ms=… max_per_sec=…) · stream_stop · stream_state
    "stream_start", "stream_stop", "stream_state",
    # v0.2.5 — 고속·정밀: batch(steps[] 연속 실행 · 직후 트리 델타) · wait_for_text · wait_idle(폰 내부 이벤트 기반 대기)
    "batch", "wait_for_text", "wait_idle",
)
DEFAULT_TTL_SECONDS = 30.0
# v0.1.7 A19 — 결과를 받은 뒤 "검증(verified)"까지 확인해야 하는 동작 메서드.
VERIFY_REQUIRED_METHODS = ("tap", "tap_node", "type_text", "swipe", "key", "open_app", "stop")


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


# ---- 토큰 파일 권한 — POSIX 0600 / Windows ACL(icacls) ------------------------------------
# icacls 한 줄 예시(실측 DESKTOP-PN4EJCQ · 2026-12-25):
#   C:\Users\wjsgp\AppData\Local\phone-agent-bridge\local_token NT AUTHORITY\SYSTEM:(I)(F)
#                                                                  BUILTIN\Administrators:(I)(F)
#                                                                  DESKTOP-PN4EJCQ\wjsgp:(I)(F)
_ACL_ENTRY_RE = re.compile(
    r"((?:NT AUTHORITY|[A-Za-z0-9_.\-]+)\\[^\s:()]+|[A-Za-z0-9_.\-]+):((?:\([A-Za-z, ]+\))+)",
    re.IGNORECASE,
)
_WINDOWS_PRIVATE_ACCOUNTS = {
    "system", "nt authority\\system", "administrators", "builtin\\administrators",
}


def parse_icacls_entries(output: str) -> Sequence[Tuple[str, str]]:
    """icacls 출력에서 (계정, 권한플래그) 목록을 뽑는다 — 순수 함수(테스트 대상).
    경로·머리말·"처리한 파일" 요약 줄은 `계정:(...)` 패턴이 아니므로 무시된다."""
    return [(m.group(1), m.group(2)) for m in _ACL_ENTRY_RE.finditer(output or "")]


def windows_acl_is_private(entries: Sequence[Tuple[str, str]], username: str) -> bool:
    """DACL 이 현재 사용자·SYSTEM·Administrators 뿐인가 — 순수 함수(테스트 대상 · fail-closed).
    · 계정은 `<도메인|컴퓨터>\\<user>` 또는 `user` — 실측상 USERDOMAIN 은 WORKGROUP 이라 접두사로 판단하지 않는다.
    · ACE 가 하나도 없거나 파싱 실패·다른 계정(Everyone·Users·Authenticated Users 등)이 있으면 False.
    """
    user = (username or "").strip().lower()
    if not user or not entries:
        return False
    for account, _perms in entries:
        a = account.strip().lower()
        if a in _WINDOWS_PRIVATE_ACCOUNTS:
            continue
        if a == user or a.endswith("\\" + user):
            continue
        return False
    return True


def read_windows_acl(path: Path) -> str:
    """icacls 로 파일 DACL 출력을 읽는다. 실패하면 빈 문자열(→ windows_acl_is_private False = 거부)."""
    try:
        r = subprocess.run(["icacls", str(path)], capture_output=True, timeout=15)
    except Exception:
        return ""
    return (r.stdout or b"").decode("utf-8", errors="replace")


def read_local_token(path: Path) -> str:
    """로컬 토큰 읽기 — 소유자 전용이어야 한다. 아니면 거부.

    · POSIX: 파일 모드 0600 (group/other 비트 0).
    · Windows(v0.1.4 후속): `os.chmod` 는 읽기전용 속성만 바꿔 실측 st_mode 가 0o666 그대로다 →
      POSIX 모드 검사를 쓰면 항상 거부되므로, 대신 icacls DACL 이 현재 사용자·SYSTEM·Administrators 뿐인지 본다(fail-closed).
      브리지가 파일을 만들 때 icacls /inheritance:r /grant:r "<user>:F" 로 좁히고, 사용자 프로필(%LOCALAPPDATA%) 아래
      기본 상속 ACL 도 실측상 같은 세 계정만 갖는다.
    """
    p = Path(path)
    if not p.exists():
        raise ExecError(f"local token not found: {p}")
    if os.name == "nt":
        entries = parse_icacls_entries(read_windows_acl(p))
        if not windows_acl_is_private(entries, os.environ.get("USERNAME", "")):
            raise ExecError(
                "local token ACL too open on Windows: only current user / SYSTEM / Administrators may have access "
                f"(icacls '{p}' /inheritance:r /grant:r \"%USERNAME%\":F)"
            )
    else:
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


def post_envelope(
    base_url: str,
    token: str,
    envelope: Dict[str, Any],
    timeout: float = 10.0,
) -> Tuple[int, Any]:
    """브리지 로컬 API 로 봉투 1개를 전송한다. **자동 재전송 없음.** 터널 헤더를 붙이지 않는다."""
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
    wait_seconds = envelope.get("wait_seconds") if isinstance(envelope.get("wait_seconds"), (int, float)) else 0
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
    return post_envelope(base_url, token, envelope, timeout=timeout)


def extract_operation_id(parsed: Any) -> Optional[str]:
    """v0.1.8 A12 — 승인 대기 중간 응답(result.pending is True)의 operation_id. 없으면 None."""
    if not isinstance(parsed, dict):
        return None
    r = parsed.get("result")
    if isinstance(r, dict) and r.get("pending") is True and isinstance(r.get("operation_id"), str):
        return r["operation_id"]
    return None


def evaluate_response(status: int, parsed: Any, expected_id: str, require_verified: bool = False) -> Tuple[bool, str]:
    """v0.1.7 A19 — 응답 구조·id·오류·결과를 검사해 성공 여부를 판정한다(순수 함수 · 테스트 대상).

    이전 실행기는 HTTP 200·202 이면 본문의 오류나 result.ok=false, id 누락과 무관하게 종료 코드 0 을 돌려,
    자동화가 실패 뒤 후속 작업으로 넘어갔다. 지금은:
      · 202 = 접수(accepted) — 단, id 가 있어야 하고 오류가 없어야 한다.
      · 200 = 결과 응답 — JSON-RPC 오류 없음 · id 일치 · result.ok 가 True 여야 한다.
      · [require_verified] 이면 result.verified 도 True 여야 한다(검증 필요 동작).
      · 그 밖의 HTTP 상태·비객체·id 누락 → 실패.
    반환: (ok, detail)
    """
    if not isinstance(parsed, dict):
        return False, "invalid_response"
    if status not in (200, 202):
        err = parsed.get("error")
        if isinstance(err, str):
            return False, err
        if isinstance(err, dict) and err.get("message"):
            return False, str(err.get("message"))
        return False, f"http_status_{status}"
    if parsed.get("id") != expected_id:
        return False, "response_mismatch"
    if isinstance(parsed.get("error"), dict) and parsed["error"]:
        return False, str(parsed["error"].get("message") or "rpc_error")
    result = parsed.get("result")
    if status == 202:
        if isinstance(result, dict) and result.get("accepted") is False:
            return False, "not_accepted"
        return True, "accepted"
    if not isinstance(result, dict):
        return False, "missing_result"
    # v0.1.8 A12 — 승인 대기 중간 응답: 성공이 아니라 "확인 필요" 로 끝낸다(최종 결과는 --operation 조회).
    if result.get("pending") is True:
        return False, "confirm_needed"
    if result.get("ok") is not True:
        return False, str(result.get("error") or "action_failed")
    if require_verified and result.get("verified") is not True:
        return False, "not_verified"
    return True, "ok"


def fetch_operation(base_url: str, token: str, operation_id: str, timeout: float = 10.0) -> Tuple[int, Any]:
    """v0.1.8 A12 — 브리지 GET /operation?id=<operation_id> 로 승인 작업의 최종 상태를 조회한다(자동 재시도 없음)."""
    url = f"{base_url.rstrip('/')}/operation?id={urllib.parse.quote(operation_id)}"
    req = urllib.request.Request(url, method="GET", headers={"X-Phone-Agent-Token": token})
    try:
        with _opener_no_proxy().open(req, timeout=timeout) as resp:
            return resp.status, _maybe_json(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as err:
        return err.code, _maybe_json(err.read().decode("utf-8", errors="replace"))
    except Exception as exc:
        return 0, {"error": "result_unknown", "detail": str(exc)[:160]}


def evaluate_operation(status: int, parsed: Any) -> Tuple[int, str]:
    """v0.1.8 A12 — 승인 작업 조회 결과의 (종료 코드, detail).

    · 200 + state=executed + result.ok True (+ 검증 필요 메서드면 verified True) → 0 'ok'
    · 200 + state=pending_confirm → 3 'pending_confirm' (아직 폰에서 확인 중)
    · 그 밖의 상태(거부·취소·만료·STOP·실패) · 404 · 네트워크 오류 → 1
    """
    if not isinstance(parsed, dict):
        return 1, "invalid_response"
    if status != 200 or parsed.get("ok") is not True:
        err = parsed.get("error")
        if isinstance(err, str):
            return 1, err
        return 1, f"http_status_{status}"
    op = parsed.get("operation")
    if not isinstance(op, dict):
        return 1, "missing_operation"
    state = op.get("state")
    if state == "pending_confirm":
        return 3, "pending_confirm"
    if state == "executed":
        written = op.get("result")
        res = written.get("result") if isinstance(written, dict) else None
        method = op.get("method") or ""
        require_verified = (method in VERIFY_REQUIRED_METHODS) if method else True
        ok = isinstance(res, dict) and res.get("ok") is True
        verified = isinstance(res, dict) and res.get("verified") is True
        if ok and (verified or not require_verified):
            return 0, "ok"
        return 1, "not_verified" if ok else str((res or {}).get("error") or "action_failed")
    return 1, str(state or "failed")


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
    parser.add_argument("method", nargs="?", choices=SUPPORTED_METHODS)
    parser.add_argument("args", nargs="*", help="key=value 쌍 (예: x=540 y=1200)")
    parser.add_argument("--operation", default=None, help="승인 대기 작업(operation_id)의 최종 결과 조회")
    parser.add_argument("--base-url", default=f"http://{BRIDGE_LOCAL_HOST}:{BRIDGE_LOCAL_PORT}")
    parser.add_argument("--token-file", default=None)
    parser.add_argument("--seq", type=int, default=int(time.time()))
    parser.add_argument("--wait", type=float, default=0.0, help="폰 응답을 이 초까지 기다린다(0=즉시 202, 최대 30)")
    args = parser.parse_args(argv)

    if args.operation is None and not args.method:
        parser.error("method 가 필요합니다(또는 --operation <operation_id>)")
    try:
        assert_caller_allowed(parent_cmdline=read_parent_cmdline())
        token = read_local_token(Path(args.token_file) if args.token_file else default_token_path())
        if args.operation:
            # v0.1.8 A12 — 승인 작업 최종 결과 조회(0 ok · 3 확인 중 · 1 실패).
            status, body = fetch_operation(args.base_url, token, args.operation)
            code, detail = evaluate_operation(status, body)
            state = body.get("operation", {}).get("state") if isinstance(body, dict) and isinstance(body.get("operation"), dict) else None
            print(json.dumps({"status": status, "ok": code == 0, "detail": detail, "operation_id": args.operation, "state": state, "response": body}, ensure_ascii=False))
            return code
        envelope = build_envelope(
            args.method, _parse_kv(args.args), seq=args.seq,
            wait_seconds=args.wait if args.wait > 0 else None,
        )
        status, body = post_envelope(args.base_url, token, envelope)
        # v0.1.7 A19 — HTTP 200·202 여도 본문 오류·ok=false·미검증·id 누락이면 비영 종료.
        ok, detail = evaluate_response(
            status, body, envelope["id"], require_verified=args.method in VERIFY_REQUIRED_METHODS,
        )
        operation_id = extract_operation_id(body)
    except ExecError as exc:
        print(json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False), file=sys.stderr)
        return 2
    print(json.dumps({"status": status, "ok": ok, "detail": detail, "operation_id": operation_id, "response": body}, ensure_ascii=False))
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
