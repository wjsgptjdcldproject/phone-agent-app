#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""phone.py — 폰-에이전트-앱(v0.2.5+) **고정 직통 CLI** (표준 라이브러리만 · 단일 파일).

매번 스크립트를 복사·세팅하지 않고 브리지 로컬 API(127.0.0.1:18765)로 바로 명령을 보낸다.
  · 토큰: 환경변수 PHONE_AGENT_LOCAL_TOKEN / PHONE_AGENT_LOCAL_TOKEN_FILE
          또는 기본 경로 (%LOCALAPPDATA%\\phone-agent-bridge\\local_token · ~/.config/phone-agent-bridge/local_token)
  · 주소: PHONE_AGENT_BRIDGE_URL (기본 http://127.0.0.1:18765) — 루프백 전용 · 프록시 사용 안 함
  · 오류는 숫자 코드와 의미(4005 보안 차단 · 4012 전경 이탈 등)를 함께 보여 준다.

사용 예:
  phone.py status
  phone.py session --start --label "인스타 계정 점검" --package com.instagram.android   # 작업 세션 시작(한 줄)
  phone.py session --start --label "당근 탐색" --package com.towneers.www --fast --idle-ms 90000
  phone.py session --status          # 세션 스냅샷 (별칭: status --session)
  phone.py session --end             # 세션 종료(아일랜드 내림)
  phone.py open com.instagram.android  # 앱 열기 (open_app)
  phone.py key back | home | recents | enter
  phone.py swipe 720 2400 720 600 --ms 300
  phone.py tree
  phone.py shot --w 540 --q 60 --out /tmp/shot.jpg
  phone.py tap --text "노트북" --role button --exact
  phone.py tap --id search-focusable-input
  phone.py tap --text "검색" --index 5
  phone.py tap 660 410
  phone.py type --id search-focusable-input --text "노트북" --clear
  phone.py type --index 1 --text "노트북"
  phone.py wait --text "검색 결과" --timeout-ms 3000
  phone.py wait --idle --quiet-ms 400 --timeout-ms 5000
  phone.py batch --steps '[{"method":"tap_node","params":{"text":"노트북","role":"button"}},{"method":"wait_for_text","params":{"text":"검색 결과"}},{"method":"type_text","params":{"resourceId":"search-focusable-input","text":"노트북","clear":true}},{"method":"key","params":{"key":"enter"}}]'
  phone.py batch --file steps.json
  phone.py batch --tap "노트북" --wait-text "검색 결과" --type "노트북" --enter   # 단축형

터널 직결 모드 (Cloudflare Access 서비스 토큰):
  PHONE_AGENT_BRIDGE_URL=https://phone-gate.trendpicklog.com
  PHONE_AGENT_ACCESS_ID=<서비스 토큰 Client Id> · PHONE_AGENT_ACCESS_SECRET=<서비스 토큰 Client Secret>
  → 로컬 토큰 없이 CF-Access-Client-Id / CF-Access-Client-Secret 헤더로 게이트(터널)에 붙는다.
  (원격 https URL 인데 서비스 토큰이 없으면 안내 오류로 멈춘다 · 로컬 127.0.0.1 모드는 그대로)

공통 옵션: --json (원문 JSON) · --url URL · --token-file PATH · --wait-seconds S · --quiet
          · --access-id ID · --access-secret-file PATH (터널 모드 수동 지정)
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

DEFAULT_URL = "http://127.0.0.1:18765"
TOKEN_ENV = "PHONE_AGENT_LOCAL_TOKEN"
TOKEN_FILE_ENV = "PHONE_AGENT_LOCAL_TOKEN_FILE"
URL_ENV = "PHONE_AGENT_BRIDGE_URL"
ACCESS_ID_ENV = "PHONE_AGENT_ACCESS_ID"
ACCESS_SECRET_ENV = "PHONE_AGENT_ACCESS_SECRET"
CLI_VERSION = "0.2.7"
USER_AGENT = "phone-agent-cli/" + CLI_VERSION   # Cloudflare 가 Python-urllib 기본 UA 를 1010 으로 막아 전용 UA 를 보낸다
MAX_WAIT_SECONDS = 30.0

# 숫자 오류 코드 → (이름, 한 줄 설명)
ERROR_HINTS: Dict[int, Tuple[str, str]] = {
    -32700: ("parse_error", "브리지가 요청 JSON 을 읽지 못함 — phone.py 버그"),
    -32600: ("invalid_request", "요청 형식 오류"),
    -32601: ("method_not_found", "브리지가 모르는 메서드 — 폰 앱/브리지 버전을 맞춰라"),
    -32602: ("invalid_params", "파라미터 오류(필수 값 누락·형식)"),
    -32000: ("phone_not_connected", "폰이 브리지에 연결돼 있지 않음 — 폰 앱 ON·Tailscale 확인"),
    -32001: ("send_failed", "폰으로 전송 실패(소켓 오류) — 결과 불명 · 자동 재전송 안 함"),
    -32002: ("command_expired", "명령 만료"),
    -32003: ("result_unknown", "응답을 받지 못함(타임아웃/세션 교체) — 결과 불명 · 자동 재전송 안 함"),
    4001: ("unauthenticated", "폰 인증 실패(페어링 필요)"),
    4002: ("replay_rejected", "리플레이 거부(순번·중복)"),
    4003: ("confirm_active", "폰 확인 대기 중 — 폰에서 승인/취소 필요"),
    4004: ("not_allowed", "허용 안 됨(또는 대기 시간 초과 등 의미 오류 — error.message 확인)"),
    4005: ("blocked_security", "보안 차단 — keyword_guard / hard_blocked / blocked_app / capture_secure / password_field"),
    4006: ("screen_off", "화면 꺼짐"),
    4007: ("locked", "잠금 상태(잠금 우회 안 함)"),
    4008: ("rate_limited", "요청 제한(30회/분) 또는 동작 중(busy) · capture_throttled"),
    4009: ("result_unknown", "결과 불명(후검증 불일치)"),
    4010: ("stopped", "STOP 으로 중지됨"),
    4011: ("frame_too_large", "프레임 상한 초과"),
    4012: ("foreground_escaped", "전경 이탈 즉시 중단 — session_epoch 취소(복귀 유예 0) · 새 session_start 필요"),
}

HTTP_HINTS: Dict[int, str] = {
    400: "요청 형식 오류(브리지/게이트)",
    401: "Access JWT 검증 실패 — 서비스 토큰(CF-Access-Client-Id/Secret) 확인",
    403: "로컬 토큰 불일치(또는 터널 헤더 거부) · 원격 게이트면 서비스 토큰/허용 경로 확인",
    404: "브리지에 없는 경로",
    409: "같은 id 로 이미 대기 중(duplicate_id)",
    413: "본문이 1MiB 상한 초과(게이트)",
    429: "요청 제한(레이트리밋/동시 요청) — 잠시 후 재시도",
    502: "폰 전송 실패(send_failed) 또는 게이트→브리지 불통",
    503: "폰 미연결(phone_not_connected) — 폰 앱 ON·Tailscale 확인",
    504: "응답 대기 초과(result_unknown) — 결과 불명 · 자동 재전송 안 함",
}

RPC_SEMANTIC = {
    "wait_timeout": "wait_for_text / wait_idle 시간 초과",
    "batch_timeout": "batch 전체 시간 초과 — 남은 단계 중단",
    "nested_batch": "batch 단계 안에 batch 는 넣을 수 없음",
    "invalid_step": "batch 단계 형식/메서드 오류",
    "too_many_steps": "batch 단계 20개 초과",
    "batch_empty": "batch steps 가 비어 있음",
    "confirm_required": "단계가 폰 승인(CONFIRM)을 요구함 — batch 중단",
    "node_not_found": "대상 노드 없음",
    "target_changed": "화면이 바뀜(대상 재확인 실패)",
    "ambiguous_target": "후보가 여럿이라 모호함(더 좁혀라: exact · role · id)",
    "stale_snapshot": "expected_rev 가 오래됨 — tree 새로 읽기",
    "target_not_actionable": "클릭 불가 라벨",
    "composite_field_blocked": "복합 편집기(검색=발송) 차단",
    "sheet_context_unverified": "가격 시트 문맥 미확인",
    "no_focused_editable": "포커스된 입력 칸 없음",
    "editable_ambiguous": "입력 칸 후보가 여러 개",
    "focus_mismatch": "포커스가 다른 칸에 있음",
    "bounds_unstable": "대상 경계가 안정되지 않음",
    "typed_mismatch": "입력 값 후검증 불일치",
    "other_field_changed": "다른 칸이 바뀜",
    "submit_not_allowed": "이 칸은 제출 금지",
    "ime_action_unsupported": "IME 제출 미지원 칸",
    "submit_unverified": "제출 후 화면 전환 미확인",
    "bootstrap_violation": "BOOTSTRAP 구간 — 승인 open_app 1회 외 조작 금지",
    "foreground_unknown": "BOOTSTRAP 재관찰 3회 안에 대상 앱 미확인",
    "ambiguous_window": "동일 앱 복수 창 — 모호",
    "webview_document_unverified": "웹뷰 문서 세대 불일치 — 쓰기 차단",
    "sensitive_field": "민감 필드(비밀번호) 입력/탭 차단",
    "keyword_guard": "민감 키워드 가드",
    "hard_blocked": "하드 차단 앱/표면",
    "blocked_app": "차단 앱(금융·결제·인증)",
    "capture_secure": "보안 화면(캡처 불가)",
    "password_field": "비밀번호 필드",
    "not_allowlisted": "허용 목록 밖 앱",
    "screen_off": "화면 꺼짐",
    "locked": "잠금",
    "stopped": "STOP",
    "busy": "다른 동작 실행 중",
    "agent_off": "에이전트 OFF",
    "service_not_connected": "접근성 서비스 미연결",
}


class CliError(Exception):
    def __init__(self, message: str, exit_code: int = 3):
        super().__init__(message)
        self.exit_code = exit_code


# ------------------------------------------------------------------ 설정
def find_token(token_arg: Optional[str] = None, token_file: Optional[str] = None) -> str:
    if token_arg:
        return token_arg.strip()
    env_token = os.environ.get(TOKEN_ENV)
    if env_token and env_token.strip():
        return env_token.strip()
    path: Optional[Path] = None
    tf = token_file or os.environ.get(TOKEN_FILE_ENV)
    if tf:
        path = Path(tf)
    else:
        if os.name == "nt":
            base = os.environ.get("LOCALAPPDATA") or str(Path.home())
            path = Path(base) / "phone-agent-bridge" / "local_token"
        else:
            path = Path.home() / ".config" / "phone-agent-bridge" / "local_token"
    if not path.exists():
        raise CliError(
            "브리지 로컬 토큰을 찾지 못했습니다: %s\n"
            "  · 호스트 PC 에서 실행하거나 토큰 파일 경로를 --token-file / %s 로 지정하세요(또는 %s)." % (path, TOKEN_FILE_ENV, TOKEN_ENV),
            exit_code=2,
        )
    token = path.read_text(encoding="utf-8").strip()
    if not token:
        raise CliError("로컬 토큰 파일이 비어 있습니다: %s" % path, exit_code=2)
    return token


def bridge_url(url_arg: Optional[str] = None) -> str:
    url = (url_arg or os.environ.get(URL_ENV) or DEFAULT_URL).strip().rstrip("/")
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise CliError("브리지 주소가 올바르지 않습니다: %s (예: http://127.0.0.1:18765)" % url, exit_code=2)
    return url


def is_loopback_url(url: str) -> bool:
    host = (urllib.parse.urlparse(url).hostname or "").lower()
    return host in ("127.0.0.1", "localhost", "::1")


def find_access(access_id_arg: Optional[str] = None, secret_file: Optional[str] = None) -> Optional[Tuple[str, str]]:
    """Cloudflare Access 서비스 토큰(터널 직결 모드). 없으면 None."""
    aid = (access_id_arg or os.environ.get("PHONE_AGENT_ACCESS_ID") or "").strip()
    if secret_file:
        p = Path(secret_file)
        if not p.exists():
            raise CliError("Access 서비스 토큰 Secret 파일이 없습니다: %s" % p, exit_code=2)
        sec = p.read_text(encoding="utf-8").strip()
    else:
        sec = (os.environ.get("PHONE_AGENT_ACCESS_SECRET") or "").strip()
    if not aid and not sec:
        return None
    if not aid or not sec:
        raise CliError(
            "Cloudflare Access 서비스 토큰이 한쪽만 있습니다 — PHONE_AGENT_ACCESS_ID 와 PHONE_AGENT_ACCESS_SECRET 둘 다 필요합니다"
            " (격리된 vault 시크릿이면 env 로 읽히지 않는지 확인).",
            exit_code=2,
        )
    return aid, sec


class Bridge:
    """브리지 HTTP API 클라이언트 — 프록시 없음.

    로컬 모드: X-Phone-Agent-Token(로컬 토큰) 으로 127.0.0.1:18765 에 직접.
    터널 모드: CF-Access-Client-Id/Secret 헤더로 https 게이트(Cloudflare Access)에 직결 — 로컬 토큰은 보내지 않는다.
    """

    def __init__(self, base_url: str, token: Optional[str], timeout: float = 40.0,
                 access: Optional[Tuple[str, str]] = None):
        self.base_url = base_url
        self.token = token
        self.access = access
        self.timeout = timeout
        self._opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def _auth_headers(self) -> Dict[str, str]:
        h: Dict[str, str] = {"Content-Type": "application/json; charset=utf-8", "User-Agent": USER_AGENT}
        if self.access:
            h["CF-Access-Client-Id"] = self.access[0]
            h["CF-Access-Client-Secret"] = self.access[1]
        else:
            h["X-Phone-Agent-Token"] = self.token or ""
        return h

    def _request(self, method: str, path: str, body: Optional[Dict[str, Any]] = None, timeout: Optional[float] = None) -> Tuple[int, Any, str]:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
        req = urllib.request.Request(
            self.base_url + path, data=data, method=method, headers=self._auth_headers(),
        )
        try:
            with self._opener.open(req, timeout=timeout or self.timeout) as resp:
                raw = resp.read().decode("utf-8", "replace")
                return resp.status, _try_json(raw), raw
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", "replace")
            return e.code, _try_json(raw), raw
        except Exception as e:  # 연결 실패
            hint = "PHONE_AGENT_BRIDGE_URL/게이트(터널) 상태 확인" if self.access else "호스트 PC 브리지(18765) 실행·방화벽·PHONE_AGENT_BRIDGE_URL 확인"
            raise CliError("브리지에 연결할 수 없습니다 (%s): %s\n  · %s" % (self.base_url, e, hint), exit_code=3)

    def get(self, path: str) -> Tuple[int, Any, str]:
        return self._request("GET", path)

    def command(self, method: str, params: Dict[str, Any], wait_seconds: float = 20.0, cmd_id: Optional[str] = None) -> Tuple[int, Any, str]:
        wait_seconds = max(0.0, min(float(wait_seconds), MAX_WAIT_SECONDS))
        payload: Dict[str, Any] = {
            "id": cmd_id or ("cli-" + uuid.uuid4().hex[:12]),
            "method": method,
            "params": params,
            "wait_seconds": wait_seconds,
        }
        return self._request("POST", "/command", payload, timeout=wait_seconds + 8.0)


def _try_json(raw: str) -> Any:
    try:
        return json.loads(raw)
    except Exception:
        return None


# ------------------------------------------------------------------ 표시
def describe_error(code: Optional[int], message: Optional[str], data: Any = None) -> str:
    lines: List[str] = []
    name, hint = ERROR_HINTS.get(code if code is not None else 0, ("", ""))
    head = "오류 %s" % (code if code is not None else "?")
    if name:
        head += " (%s)" % name
    if message:
        head += " · %s" % message
    lines.append(head)
    sem = RPC_SEMANTIC.get((message or "").strip())
    if sem:
        lines.append("   의미: %s" % sem)
    if hint:
        lines.append("   안내: %s" % hint)
    if isinstance(data, dict) and data:
        keep = {k: data[k] for k in ("reason", "keyword_category", "keyword_scope", "matched_condition", "guard_tier", "guard_rule",
                                      "expected", "actual", "at_step", "epoch_invalidated", "termination", "content_bytes", "action") if k in data}
        if keep:
            lines.append("   data: " + json.dumps(keep, ensure_ascii=False))
    return "\n".join(lines)


def print_response(method: str, http_status: int, body: Any, raw: str, as_json: bool, extra: Optional[Dict[str, Any]] = None) -> int:
    """브리지 응답을 사람이 읽게 출력하고 종료 코드를 돌려준다(0 ok · 1 명령 오류 · 3 통신 오류)."""
    if as_json:
        out: Dict[str, Any] = {"method": method, "http_status": http_status, "response": body if body is not None else raw}
        if extra:
            out.update(extra)
        print(json.dumps(out, ensure_ascii=False))
        return 0 if _is_ok(http_status, body) else 1

    if http_status != 200:
        # 202(접수만) · 4xx/5xx
        msg = ""
        err_code = None
        if isinstance(body, dict):
            err = body.get("error")
            if isinstance(err, dict):
                err_code = err.get("code")
                msg = err.get("message") or ""
            elif isinstance(body.get("error"), str):
                msg = body["error"]
            elif "message" in body:
                msg = str(body.get("message"))
        hint = HTTP_HINTS.get(http_status, "")
        print("브리지 HTTP %s %s" % (http_status, ("— " + hint) if hint else ""), file=sys.stderr)
        if err_code is not None:
            print(describe_error(err_code, msg, body.get("error", {}).get("data") if isinstance(body, dict) and isinstance(body.get("error"), dict) else None), file=sys.stderr)
        elif msg:
            print("   %s" % msg, file=sys.stderr)
        return 1 if http_status in (200, 202, 400, 404, 409) else 3

    if not isinstance(body, dict):
        print(raw)
        return 0 if http_status == 200 else 1

    err = body.get("error")
    if isinstance(err, dict):
        print(describe_error(err.get("code"), err.get("message"), err.get("data")), file=sys.stderr)
        return 1
    result = body.get("result")
    if not isinstance(result, dict):
        print(raw)
        return 0

    ok = result.get("ok")
    verified = result.get("verified")
    if method == "tree":
        nodes_raw = result.get("nodes")
        nodes = []
        if isinstance(nodes_raw, str):
            try:
                nodes = json.loads(nodes_raw)
            except Exception:
                nodes = []
        elif isinstance(nodes_raw, list):
            nodes = nodes_raw
        print("tree · pkg=%s · rev=%s · count=%s · read_mode=%s%s" % (
            result.get("package", "?"), result.get("rev", "?"), result.get("count", len(nodes)), result.get("read_mode", "?"),
            " · needs_screenshot" if result.get("needs_screenshot") else ""))
        for n in nodes:
            flags = _flag_words(n.get("f", 0))
            t = n.get("t") or n.get("d") or ""
            print("  i=%-3s %-22s %-42s %s%s" % (
                n.get("i"), _short_cls(n.get("cls", "")), ("%s" % t)[:42], n.get("bounds"),
                (" [" + ",".join(flags) + "]") if flags else ""))
        if result.get("keyword_guard"):
            print("  키워드 L1 마스킹: %s" % json.dumps({k: result["keyword_guard"].get(k) for k in ("tier", "keyword_scope", "keyword_category") if k in result["keyword_guard"]}, ensure_ascii=False))
        return 0

    if method == "screenshot":
        if result.get("unchanged"):
            print("screenshot · unchanged(%s) · rev=%s" % (result.get("matched"), result.get("rev")))
            return 0
        if result.get("mode") == "text":
            print("screenshot · 텍스트 모드 강등(redacted) · rev=%s · 이유=%s" % (result.get("rev"), result.get("redaction_reason")))
            return 0
        data = result.get("data")
        path = (extra or {}).get("out")
        if data and path:
            try:
                raw_bytes = base64.b64decode(data)
                Path(path).write_bytes(raw_bytes)
                print("screenshot 저장: %s · %s bytes · rev=%s · frame_hash=%s%s" % (
                    path, len(raw_bytes), result.get("rev"), (result.get("frame_hash") or "")[:12],
                    " · 키워드 L1 마스킹 %s영역" % result.get("keyword_guard", {}).get("masked_regions", "?") if result.get("keyword_guard") else ""))
            except Exception as e:
                print("screenshot 디코드/저장 실패: %s" % e, file=sys.stderr)
                return 1
        else:
            print("screenshot · rev=%s · base64 %s자 · frame_hash=%s" % (result.get("rev"), len(data or ""), (result.get("frame_hash") or "")[:12]))
        return 0

    if method in ("session_start", "session_end"):
        keys = ["ok", "verified", "evidence", "session_active", "session_label", "session_epoch", "session_phase",
                "fast_mode", "session_idle_remaining_ms", "session_command_count", "session_expected_package",
                "state", "link", "termination_reason", "on_foreground_escape"]
        parts = []
        for k in keys:
            if k in result and result.get(k) not in (None, "", []):
                parts.append("%s=%s" % (k, result.get(k)))
        print("%s · %s" % (method, " · ".join(parts)))
        return 0 if ok is not False else 1

    if method == "status" or method == "session_status" or "state" in result and "link" in result:
        keys = ["state", "link", "version", "session_active", "session_phase", "fast_mode", "paired", "allowlist_count", "rev",
                "session_label", "session_idle_remaining_ms", "last_error", "last_session_end_reason", "last_disconnect_reason"]
        print("%s · %s" % (method, " · ".join("%s=%s" % (k, result.get(k)) for k in keys if k in result)))
        return 0

    if method == "batch":
        ok_all = bool(result.get("ok"))
        print("batch · %s · total=%s executed=%s · elapsed=%sms · rev=%s" % (
            "OK" if ok_all else "FAILED", result.get("total"), result.get("executed"), result.get("elapsed_ms"), result.get("rev")))
        for s in result.get("steps") or []:
            mark = "✓" if s.get("ok") else "✗"
            line = "  %s [%s] %s%s%s" % (mark, s.get("i"), s.get("method"), (" id=" + s["id"]) if s.get("id") else "",
                                         (" · %s" % (s.get("evidence") or s.get("message") or s.get("error") or "")) if (s.get("evidence") or s.get("message") or s.get("error")) else "")
            print(line)
        if result.get("failed_step") is not None:
            print("  실패 지점: step=%s method=%s id=%s" % (result.get("failed_step"), result.get("failed_method"), result.get("failed_step_id")))
            print(describe_error(result.get("failed_code"), result.get("failed_error"), result.get("failed_data")), file=sys.stderr)
        d = result.get("delta")
        if isinstance(d, dict):
            print("  delta · changed=%s (+%s −%s ~%s) · %s→%s%s" % (
                d.get("changed"), d.get("added_count"), d.get("removed_count"), d.get("changed_count"),
                d.get("before_count"), d.get("after_count"), " · truncated" if d.get("truncated") else ""))
            for a in (d.get("added") or [])[:12]:
                print("    + i=%s %s %s" % (a.get("i"), _short_cls(a.get("cls", "")), (a.get("t") or a.get("d") or "")[:40]))
            for c in (d.get("changed_nodes") or [])[:12]:
                print("    ~ i=%s %s fields=%s %s" % (c.get("i"), _short_cls(c.get("cls", "")), ",".join(c.get("fields") or []), (c.get("t") or c.get("d") or "")[:30]))
            for r in (d.get("removed") or [])[:12]:
                print("    − i=%s %s" % (r.get("i"), _short_cls(r.get("cls", ""))))
        return 0 if ok_all else 1

    if method == "wait_for_text":
        n = result.get("node") or {}
        print("wait_for_text · matched i=%s (%s) · %s · reads=%s · %sms · rev=%s" % (
            result.get("index"), result.get("matched_by"), (n.get("t") or n.get("d") or "")[:40], result.get("reads"), result.get("elapsed_ms"), result.get("rev")))
        return 0

    if method == "wait_idle":
        print("wait_idle · idle=%s · quiet=%sms · changed=%s · reads=%s · %sms · rev=%s" % (
            result.get("idle"), result.get("quiet_ms"), result.get("changed"), result.get("reads"), result.get("elapsed_ms"), result.get("rev")))
        return 0

    # 동작 결과 공통(tap · tap_node · type_text · key · open_app …)
    parts = ["%s=%s" % (k, result.get(k)) for k in ("ok", "verified", "evidence", "error") if k in result]
    for k in ("selected_index", "matched_by", "score", "candidates", "typed_into", "value_verified", "field_role", "submitted",
              "ime_action", "already_open", "elapsed_ms", "mode", "rev"):
        if k in result and result.get(k) not in (None, ""):
            v = result[k]
            if isinstance(v, dict):
                v = json.dumps(v, ensure_ascii=False)
            parts.append("%s=%s" % (k, v))
    print("%s · %s" % (method, " · ".join(parts)))
    if ok is False and result.get("error"):
        print(describe_error(None, str(result.get("error"))), file=sys.stderr)
    return 0 if ok is not False else 1


def _is_ok(http_status: int, body: Any) -> bool:
    if http_status != 200:
        return False
    if not isinstance(body, dict):
        return False
    if isinstance(body.get("error"), dict):
        return False
    res = body.get("result")
    if isinstance(res, dict) and res.get("ok") is False:
        return False
    return True


def _short_cls(cls: str) -> str:
    return cls.rsplit(".", 1)[-1][:22]


def _flag_words(f: int) -> List[str]:
    names = [(1, "click"), (2, "edit"), (4, "checked"), (8, "selected"), (16, "focus"), (32, "scroll"), (64, "long"), (128, "pwd"), (256, "offscreen")]
    return [n for bit, n in names if f & bit]


# ------------------------------------------------------------------ 명령
def _params_from_ns(ns: argparse.Namespace, keys: List[str]) -> Dict[str, Any]:
    out: Dict[str, Any] = {}
    for k in keys:
        v = getattr(ns, k, None)
        if v is not None:
            out[k] = v
    return out


def cmd_status(cli: Bridge, ns: argparse.Namespace) -> int:
    method = "session_status" if ns.session else "status"
    hs, body, raw = cli.get("/session/status" if ns.session else "/status")
    if hs != 200:
        return print_response(method, hs, body, raw, ns.json)
    if ns.json:
        print(json.dumps({"http_status": hs, "response": body}, ensure_ascii=False))
        return 0
    if isinstance(body, dict):
        keys = ["ok", "connected", "paired", "host", "session_active", "session_label", "disconnect_reason", "last_seen_at", "ui_rev", "ui_pkg"]
        line = " · ".join("%s=%s" % (k, body.get(k)) for k in keys if k in body)
        print("bridge · %s" % line)
        sess = body.get("session") if ns.session else None
        if isinstance(sess, dict):
            print("session · " + " · ".join("%s=%s" % (k, sess.get(k)) for k in ("active", "label", "idle_remaining_ms", "command_count", "last_method") if k in sess))
    else:
        print(raw)
    return 0


def cmd_session(cli: Bridge, ns: argparse.Namespace) -> int:
    """v0.2.7 — 작업 세션 한 줄 호출: --start(기본) · --status · --end.

    --start: label · --package(여러 개 가능, expected_package + on_foreground_escape=abort) · --fast/--normal · --idle-ms
    --status: GET /session/status (폰 명령 없음)  ·  --end: session_end (아일랜드 내림)
    """
    if ns.status:
        ns.session = True   # /session/status 스냅샷
        return cmd_status(cli, ns)
    if ns.end:
        hs, body, raw = cli.command("session_end", {}, wait_seconds=ns.wait_seconds if ns.wait_seconds else 10.0)
        return print_response("session_end", hs, body, raw, ns.json)
    params: Dict[str, Any] = {}
    if ns.label is not None:
        params["label"] = ns.label
    if ns.idle_ms is not None:
        params["idle_timeout_ms"] = int(ns.idle_ms)
    if ns.fast:
        params["fast_mode"] = True
    elif ns.normal:
        params["fast_mode"] = False
    if ns.package:
        params["expected_package"] = list(ns.package)
        params["on_foreground_escape"] = "abort"
    hs, body, raw = cli.command("session_start", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 12.0)
    return print_response("session_start", hs, body, raw, ns.json)


def cmd_open(cli: Bridge, ns: argparse.Namespace) -> int:
    """v0.2.7 — 앱 열기(open_app). 패키지 이름 한 줄."""
    hs, body, raw = cli.command("open_app", {"package": ns.package}, wait_seconds=ns.wait_seconds if ns.wait_seconds else 15.0)
    return print_response("open_app", hs, body, raw, ns.json)


def cmd_key(cli: Bridge, ns: argparse.Namespace) -> int:
    """v0.2.7 — 키: back · home · recents · enter."""
    key = (ns.key or "").strip().lower()
    if key not in ("back", "home", "recents", "enter"):
        raise CliError("key 는 back · home · recents · enter 중 하나여야 합니다", exit_code=2)
    hs, body, raw = cli.command("key", {"key": key}, wait_seconds=ns.wait_seconds if ns.wait_seconds else 12.0)
    return print_response("key", hs, body, raw, ns.json)


def cmd_swipe(cli: Bridge, ns: argparse.Namespace) -> int:
    """v0.2.7 — 좌표 스와이프: x y x2 y2 [--ms 300]."""
    c = ns.coords
    if len(c) != 4:
        raise CliError("swipe 는 x y x2 y2 네 좌표가 필요합니다", exit_code=2)
    params: Dict[str, Any] = {"x": int(c[0]), "y": int(c[1]), "x2": int(c[2]), "y2": int(c[3])}
    if ns.ms is not None:
        params["duration_ms"] = int(ns.ms)
    hs, body, raw = cli.command("swipe", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 12.0)
    return print_response("swipe", hs, body, raw, ns.json)


def cmd_tree(cli: Bridge, ns: argparse.Namespace) -> int:
    params: Dict[str, Any] = {}
    hs, body, raw = cli.command("tree", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 10.0)
    return print_response("tree", hs, body, raw, ns.json)


def cmd_shot(cli: Bridge, ns: argparse.Namespace) -> int:
    params: Dict[str, Any] = {}
    if ns.w is not None:
        params["maxWidth"] = int(ns.w)
    if ns.q is not None:
        params["quality"] = int(ns.q)
    if ns.if_none_match is not None:
        params["if_none_match"] = ns.if_none_match
    hs, body, raw = cli.command("screenshot", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 15.0)
    out = ns.out
    if out is None and not ns.json:
        out = "shot_%s.jpg" % time.strftime("%Y%m%d-%H%M%S")
    return print_response("screenshot", hs, body, raw, ns.json, extra={"out": out})


def _tap_params(ns: argparse.Namespace) -> Tuple[str, Dict[str, Any]]:
    """tap 인자 → (method, params). 좌표면 `tap`, 노드 지정이면 `tap_node`(확장)."""
    if ns.coords:
        if len(ns.coords) != 2:
            raise CliError("좌표는 x y 두 개여야 합니다 (또는 --text/--id/--desc/--index/--role 사용)", exit_code=2)
        return "tap", {"x": int(ns.coords[0]), "y": int(ns.coords[1])}
    params: Dict[str, Any] = {}
    if ns.index is not None:
        params["index"] = int(ns.index)
    if ns.text is not None:
        params["text"] = ns.text
    if ns.desc is not None:
        params["desc"] = ns.desc
    if ns.resource_id is not None:
        params["resourceId"] = ns.resource_id
    if ns.content_desc is not None:
        params["contentDesc"] = ns.content_desc
    if ns.role is not None:
        params["role"] = ns.role
    if ns.exact:
        params["exact"] = True
    if ns.prefer is not None:
        params["prefer"] = ns.prefer
    if ns.exclude:
        params["exclude"] = [x.strip() for x in ns.exclude.split(",") if x.strip()]
    if ns.expected_rev is not None:
        params["expected_rev"] = int(ns.expected_rev)
    if ns.no_fresh:
        params["fresh"] = False
    if not params:
        raise CliError("tap 대상이 없습니다 — x y 좌표 · --text · --desc · --id · --content-desc · --role · --index 중 하나", exit_code=2)
    return "tap_node", params


def cmd_tap(cli: Bridge, ns: argparse.Namespace) -> int:
    method, params = _tap_params(ns)
    hs, body, raw = cli.command(method, params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 12.0)
    return print_response(method, hs, body, raw, ns.json)


def cmd_type(cli: Bridge, ns: argparse.Namespace) -> int:
    params: Dict[str, Any] = {"text": ns.text}
    if ns.index is not None:
        params["index"] = int(ns.index)
    if ns.resource_id is not None:
        params["resourceId"] = ns.resource_id
    if ns.content_desc is not None:
        params["contentDesc"] = ns.content_desc
    if ns.field_role is not None:
        params["field_role"] = ns.field_role
    if ns.clear:
        params["clear"] = True
    if ns.submit:
        params["submit"] = True
    if ns.expected_rev is not None:
        params["expected_rev"] = int(ns.expected_rev)
    if ns.no_fresh:
        params["fresh"] = False
    hs, body, raw = cli.command("type_text", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else 15.0)
    return print_response("type_text", hs, body, raw, ns.json)


def cmd_wait(cli: Bridge, ns: argparse.Namespace) -> int:
    if ns.idle:
        params: Dict[str, Any] = {}
        if ns.quiet_ms is not None:
            params["quiet_ms"] = int(ns.quiet_ms)
        if ns.timeout_ms is not None:
            params["timeout_ms"] = int(ns.timeout_ms)
        method = "wait_idle"
    else:
        text = ns.text
        if text is None:
            raise CliError("wait — --text T(글자 대기) 또는 --idle(화면 안정 대기) 중 하나가 필요합니다", exit_code=2)
        params = {"text": text}
        if ns.exact:
            params["exact"] = True
        if ns.package:
            params["package"] = ns.package
        if ns.timeout_ms is not None:
            params["timeout_ms"] = int(ns.timeout_ms)
        method = "wait_for_text"
    hs, body, raw = cli.command(method, params, wait_seconds=ns.wait_seconds if ns.wait_seconds else max(1.0, min(MAX_WAIT_SECONDS, (ns.timeout_ms or 3000) / 1000.0 + 4.0)))
    return print_response(method, hs, body, raw, ns.json)


def cmd_batch(cli: Bridge, ns: argparse.Namespace) -> int:
    params: Dict[str, Any] = {}
    steps: List[Dict[str, Any]] = []
    if ns.file:
        try:
            spec = json.loads(Path(ns.file).read_text(encoding="utf-8"))
        except Exception as e:
            raise CliError("--file 을 읽지 못했습니다: %s (%s)" % (ns.file, e), exit_code=2)
        if isinstance(spec, list):
            steps = spec
        elif isinstance(spec, dict):
            steps = list(spec.get("steps") or [])
            for k in ("timeout_ms", "delta", "on_error"):
                if k in spec:
                    params[k] = spec[k]
        else:
            raise CliError("--file JSON 은 steps 배열 또는 {steps:[...]} 객체여야 합니다", exit_code=2)
    if ns.steps:
        try:
            inline = json.loads(ns.steps)
        except Exception as e:
            raise CliError("--steps JSON 파싱 실패: %s" % e, exit_code=2)
        if isinstance(inline, dict):
            inline = inline.get("steps")
        if not isinstance(inline, list):
            raise CliError("--steps 는 JSON 배열이어야 합니다", exit_code=2)
        steps.extend(inline)
    # 단축형 — --tap / --wait-text / --type / --enter …
    if ns.tap:
        steps.append({"method": "tap_node", "params": {"text": ns.tap}})
    if ns.wait_text:
        steps.append({"method": "wait_for_text", "params": {"text": ns.wait_text}})
    if ns.type is not None:
        tp: Dict[str, Any] = {"text": ns.type}
        if ns.type_id:
            tp["resourceId"] = ns.type_id
        if ns.type_clear:
            tp["clear"] = True
        steps.append({"method": "type_text", "params": tp})
    if ns.enter:
        steps.append({"method": "key", "params": {"key": "enter"}})
    if ns.idle:
        steps.append({"method": "wait_idle", "params": {}})
    if not steps:
        raise CliError("batch steps 가 비어 있습니다 — --steps · --file · 단축형(--tap/--wait-text/--type/--enter) 중 하나", exit_code=2)
    params["steps"] = steps
    if ns.timeout_ms is not None:
        params["timeout_ms"] = int(ns.timeout_ms)
    if ns.on_error is not None:
        params["on_error"] = ns.on_error
    if ns.no_delta:
        params["delta"] = False
    hs, body, raw = cli.command("batch", params, wait_seconds=ns.wait_seconds if ns.wait_seconds else MAX_WAIT_SECONDS)
    return print_response("batch", hs, body, raw, ns.json)


# ------------------------------------------------------------------ 파서
def build_parser() -> argparse.ArgumentParser:
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--json", action="store_true", help="원문 JSON 출력")
    common.add_argument("--url", default=None, help="브리지 주소 (기본 %s · env %s)" % (DEFAULT_URL, URL_ENV))
    common.add_argument("--token", default=None, help="로컬 토큰 직접 지정(기본은 파일)")
    common.add_argument("--token-file", default=None, help="로컬 토큰 파일 경로")
    common.add_argument("--wait-seconds", type=float, default=None, help="브리지 응답 대기(최대 30초)")
    common.add_argument("--quiet", action="store_true", help="사용 안 함(호환)")
    common.add_argument("--access-id", dest="access_id", default=None, help="Cloudflare Access 서비스 토큰 Client Id (env PHONE_AGENT_ACCESS_ID)")
    common.add_argument("--access-secret-file", dest="access_secret_file", default=None, help="서비스 토큰 Client Secret 파일 경로 (기본 env PHONE_AGENT_ACCESS_SECRET)")

    ap = argparse.ArgumentParser(prog="phone.py", description="폰-에이전트-앱 고정 직통 CLI (브리지 18765)", parents=[common])
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("status", parents=[common], help="브리지·폰 연결 상태")
    p.add_argument("--session", action="store_true", help="세션 스냅샷까지(GET /session/status)")
    p.set_defaults(func=cmd_status)

    p = sub.add_parser("session", parents=[common], help="작업 세션 한 줄 — --start(기본) · --status · --end")
    p.add_argument("--start", action="store_true", help="세션 시작(기본 동작)")
    p.add_argument("--status", action="store_true", help="세션 상태(GET /session/status)")
    p.add_argument("--end", action="store_true", help="세션 종료(session_end)")
    p.add_argument("--label", default=None, help="세션 라벨(아일랜드 대기 문구)")
    p.add_argument("--package", action="append", default=None, help="expected_package (여러 번 지정 가능 · 예: com.instagram.android)")
    p.add_argument("--fast", action="store_true", help="세션 동안 고속 모드(fast_mode=true)")
    p.add_argument("--normal", action="store_true", help="세션 동안 일반 모드(fast_mode=false)")
    p.add_argument("--idle-ms", dest="idle_ms", type=int, default=None, help="유휴 자동 종료 ms(기본 60000)")
    p.add_argument("--session", action="store_true", help="(--status 와 함께) 세션 스냅샷 표시")
    p.set_defaults(func=cmd_session)

    p = sub.add_parser("open", parents=[common], help="앱 열기 — 패키지 이름 하나")
    p.add_argument("package", help="패키지 이름 (예: com.instagram.android)")
    p.set_defaults(func=cmd_open)

    p = sub.add_parser("key", parents=[common], help="키 — back · home · recents · enter")
    p.add_argument("key", help="back | home | recents | enter")
    p.set_defaults(func=cmd_key)

    p = sub.add_parser("swipe", parents=[common], help="좌표 스와이프 — x y x2 y2 [--ms]")
    p.add_argument("coords", nargs="*", help="x y x2 y2")
    p.add_argument("--ms", type=int, default=None, help="스와이프 지속 ms(기본 300)")
    p.set_defaults(func=cmd_swipe)

    p = sub.add_parser("tree", parents=[common], help="의미 트리 읽기 (light tree)")
    p.set_defaults(func=cmd_tree)

    p = sub.add_parser("shot", parents=[common], help="스크린샷(JPEG) 캡처 — 저용량 maxWidth·quality")
    p.add_argument("--w", "--width", dest="w", type=int, default=None, help="최대 폭 px (240..1440 · 예 540)")
    p.add_argument("--q", "--quality", dest="q", type=int, default=None, help="JPEG 품질 (30..90 · 예 60)")
    p.add_argument("--out", default=None, help="저장 파일 경로(기본 shot_<시각>.jpg)")
    p.add_argument("--if-none-match", dest="if_none_match", default=None, help="rev 또는 frame_hash — 무변경이면 이미지 없이 unchanged")
    p.set_defaults(func=cmd_shot)

    p = sub.add_parser("tap", parents=[common], help="노드/좌표 탭 — --text/--id/--desc/--role/--index 또는 x y")
    p.add_argument("coords", nargs="*", help="x y (좌표)")
    p.add_argument("--text", default=None, help="노드 텍스트(정확→부분)")
    p.add_argument("--desc", default=None, help="노드 contentDescription 부분 일치")
    p.add_argument("--content-desc", dest="content_desc", default=None, help="contentDescription 필터")
    p.add_argument("--id", dest="resource_id", default=None, help="리소스 id(전체 또는 꼬리 조각)")
    p.add_argument("--role", default=None, help="역할(button·editable·checkbox·switch·text·image·tab·chip·any)")
    p.add_argument("--index", type=int, default=None, help="tree 응답의 i")
    p.add_argument("--exact", action="store_true", help="정확 일치만")
    p.add_argument("--prefer", default=None, help="actionable(기본)·editable·exact_only")
    p.add_argument("--exclude", default=None, help="제외 쉼표 목록(예 editable)")
    p.add_argument("--expected-rev", dest="expected_rev", type=int, default=None, help="이 rev 가 아니면 stale_snapshot")
    p.add_argument("--no-fresh", dest="no_fresh", action="store_true", help="캐시 스냅샷 허용")
    p.set_defaults(func=cmd_tap)

    p = sub.add_parser("type", parents=[common], help="입력 — --text(넣을 글자) + --id/--index/--field-role")
    p.add_argument("--text", required=True, help="넣을 글자")
    p.add_argument("--id", dest="resource_id", default=None, help="리소스 id 로 대상 칸 지정")
    p.add_argument("--content-desc", dest="content_desc", default=None, help="contentDescription 으로 대상 칸 지정")
    p.add_argument("--index", type=int, default=None, help="대상 칸 index")
    p.add_argument("--field-role", dest="field_role", default=None, help="search_query · min_price · max_price")
    p.add_argument("--clear", action="store_true", help="기존 값 지우고 입력")
    p.add_argument("--submit", action="store_true", help="검색 제출(IME)까지")
    p.add_argument("--expected-rev", dest="expected_rev", type=int, default=None, help="이 rev 가 아니면 stale_snapshot")
    p.add_argument("--no-fresh", dest="no_fresh", action="store_true", help="캐시 스냅샷 허용")
    p.set_defaults(func=cmd_type)

    p = sub.add_parser("wait", parents=[common], help="폰 내부 대기 — --text(글자) 또는 --idle(안정)")
    p.add_argument("--text", default=None, help="기다릴 글자")
    p.add_argument("--exact", action="store_true", help="정확 일치만")
    p.add_argument("--package", default=None, help="이 전경 패키지일 때만 매칭")
    p.add_argument("--idle", action="store_true", help="wait_idle — 화면이 조용해질 때까지")
    p.add_argument("--quiet-ms", dest="quiet_ms", type=int, default=None, help="wait_idle 조용한 창(50..5000 · 기본 400)")
    p.add_argument("--timeout-ms", dest="timeout_ms", type=int, default=None, help="대기 상한(50..30000)")
    p.set_defaults(func=cmd_wait)

    p = sub.add_parser("batch", parents=[common], help="연속 실행 — steps JSON 1회 요청(실패 지점 + 직후 트리 델타)")
    p.add_argument("--steps", default=None, help="단계 JSON 배열")
    p.add_argument("--file", default=None, help="단계 JSON 파일(steps 배열 또는 {steps:[...]})")
    p.add_argument("--timeout-ms", dest="timeout_ms", type=int, default=None, help="전체 상한(100..28000 · 기본 20000)")
    p.add_argument("--on-error", dest="on_error", default=None, choices=["stop", "continue"], help="실패 시 중단/계속(기본 stop)")
    p.add_argument("--no-delta", dest="no_delta", action="store_true", help="직후 트리 델타 생략")
    # 단축형
    p.add_argument("--tap", default=None, help="단축: tap_node text")
    p.add_argument("--wait-text", dest="wait_text", default=None, help="단축: wait_for_text text")
    p.add_argument("--type", dest="type", default=None, help="단축: type_text (넣을 글자)")
    p.add_argument("--type-id", dest="type_id", default=None, help="단축: type_text 대상 resourceId")
    p.add_argument("--type-clear", dest="type_clear", action="store_true", help="단축: type_text clear")
    p.add_argument("--enter", action="store_true", help="단축: key enter")
    p.add_argument("--idle", action="store_true", help="단축: wait_idle")
    p.set_defaults(func=cmd_batch)
    return ap


def main(argv: Optional[List[str]] = None) -> int:
    ap = build_parser()
    ns = ap.parse_args(argv)
    try:
        url = bridge_url(ns.url)
        remote = not is_loopback_url(url)
        access = find_access(ns.access_id, ns.access_secret_file)
        if remote:
            if not access:
                raise CliError(
                    "원격 브리지 URL(%s)에는 Cloudflare Access 서비스 토큰이 필요합니다 —"
                    " env PHONE_AGENT_ACCESS_ID / PHONE_AGENT_ACCESS_SECRET (또는 --access-id/--access-secret-file)" % url,
                    exit_code=2,
                )
            token = None
        else:
            access = None       # 로컬 루프백은 항상 로컬 토큰 모드 (기존 동작 그대로)
            token = find_token(ns.token, ns.token_file)
        if ns.wait_seconds is not None and ns.wait_seconds > MAX_WAIT_SECONDS:
            ns.wait_seconds = MAX_WAIT_SECONDS
        cli = Bridge(url, token, timeout=(ns.wait_seconds or 30.0) + 8.0, access=access)
        return ns.func(cli, ns)
    except CliError as e:
        if getattr(ns, "json", False):
            print(json.dumps({"ok": False, "error": str(e), "exit_code": e.exit_code}, ensure_ascii=False))
        else:
            print(str(e), file=sys.stderr)
        return e.exit_code
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main())
