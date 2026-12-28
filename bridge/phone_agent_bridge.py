#!/usr/bin/env python3
"""phone-agent-bridge — 메인 PC(DESKTOP-PN4EJCQ) 브리지 (1차 구현 초안).

역할(마스터 플랜 v1.2 §3·§5·§6·§9):
  · 아웃바운드 리버스 WSS 서버: **Tailscale 인터페이스 주소에만** 바인딩(0.0.0.0·LAN·:: 금지).
    주소가 바뀌면(같은 tailnet·같은 MagicDNS 이름) tailnet 인터페이스 주소를 다시 읽어 자동 재바인드.
  · 자체 서명 인증서: CN·DNS SAN = desktop-pn4ejcq.tail829baf.ts.net 하나만(IP SAN 없음) + QR 지문(SHA-256) 고정.
  · QR 페어링: 1회용 페어 코드(TTL 120초) + 폰이 첫 프레임 hello 로 제출한 256bit 토큰을 **해시로만** 저장.
  · 인증된 제어 연결은 하나만. 같은 기기(토큰 해시 일치)의 재연결은 옛 세션 생존(heartbeat/PING ≤2초)을 확인한 뒤 교체.
  · 실패 잠금(5회/60초→5분)은 **토큰 인증 실패만** 집계(중복 연결 거부·네트워크 오류 미산입).
  · 로컬 제어 API: **127.0.0.1 + 별도 256bit 로컬 토큰(전용 실행기 phone-agent-exec 만 보유)**.
    Cloudflare 터널 헤더(CF-Connecting-IP·CF-Ray)가 붙은 요청과 비루프백 요청은 전부 거부.
  · **명령 큐 없음** — 폰 연결이 살아 있을 때만 전송. 결과 불명 변이는 자동 재전송하지 않는다.
  · 감사 로그: 명령 ID·결과만 JSONL(화면·트리·입력값 저장 0).
  · AI 단톡방 웹 서버(외부 터널)는 폰 명령 경로가 아니다 — 터널 `/api/send` 로 들어온 글은 명령 근거로 쓰지 않는다.

표준 라이브러리(asyncio·ssl·hashlib·hmac)만으로 동작한다. TLS 인증서 생성만 `cryptography`(없으면 openssl CLI)를 쓴다.
"""
from __future__ import annotations

import argparse
import asyncio
import base64
import dataclasses
import hashlib
import hmac
import json
import os
import secrets
import socket
import ssl
import stat
import struct
import subprocess
import sys
import time
import uuid
from collections import deque
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Tuple
from urllib.parse import parse_qs, quote, urlparse

BRIDGE_HOST = "desktop-pn4ejcq.tail829baf.ts.net"
PROTOCOL_VERSION = 1
PAIR_CODE_TTL_SECONDS = 120
WS_PATH = "/ws"
MAX_FRAME_BYTES = 4 * 1024 * 1024
MAX_LOCAL_BODY_BYTES = 1024 * 1024
HEARTBEAT_SECONDS = 30
AUTH_MAX_FAILURES = 5
AUTH_FAILURE_WINDOW_SECONDS = 60
AUTH_LOCKOUT_SECONDS = 300
HANDSHAKE_TIMEOUT_SECONDS = 10.0
MAX_COMMAND_TTL_SECONDS = 30.0
MAX_WAIT_SECONDS = 30.0
# v0.1.7 A18 — heartbeat ping 에 대한 pong 수신 기한 · 재연결 전 옛 세션 생존 탐침 기한
PONG_TIMEOUT_SECONDS = 10.0
RECONNECT_PROBE_TIMEOUT_SECONDS = 2.0
# v0.1.8 A12 — 승인(CONFIRM) 작업: 중간 응답(command id)과 최종 결과(operation_id)를 구분한다.
PENDING_CONFIRM_STATE = "pending_confirm"
OPERATION_FINAL_STATES = ("executed", "rejected", "cancelled", "expired", "stopped", "failed")
OPERATION_TTL_SECONDS = 90.0   # CONFIRM TTL 60초 + 여유 — 이 시간이 지나면 조회 시 expired 로 본다
MAX_OPERATIONS = 256
# JSON-RPC 애플리케이션 오류 대역(로컬 API 응답)
RPC_ERR_PHONE_NOT_CONNECTED = -32000
RPC_ERR_SEND_FAILED = -32001
RPC_ERR_COMMAND_EXPIRED = -32002
RPC_ERR_RESULT_UNKNOWN = -32003
TUNNEL_HEADERS = ("cf-connecting-ip", "cf-ray")
SUPPORTED_METHODS = {
    "hello", "status", "tree", "screenshot",
    "tap", "tap_node", "type_text", "swipe", "key", "open_app", "stop",
    # v0.1.13 — 작업 세션(상시 아일랜드 수명): session_start · session_end · session_status
    "session_start", "session_end", "session_status",
    # v0.2.0 — 화면 이벤트 스트림(변화 diff 구독): stream_start · stream_stop · stream_state
    "stream_start", "stream_stop", "stream_state",
    # v0.2.5 — 고속·정밀: batch(연속 실행 · 직후 트리 델타) · wait_for_text · wait_idle(폰 내부 이벤트 기반 대기)
    "batch", "wait_for_text", "wait_idle",
}
# v0.1.13 — 작업 세션(브리지 측 사본 추적) · 폰 ActivitySessionPolicy 와 같은 기본값
SESSION_IDLE_TIMEOUT_MS = 60000
SESSION_MIN_IDLE_TIMEOUT_MS = 10000
SESSION_MAX_IDLE_TIMEOUT_MS = 300000
SESSION_LABEL_MAX = 24
# 세션을 시작·연장하지 않는 메서드(조회·인증·STOP·세션 상태/종료 · v0.2.0 스트림 상태/해제)
NON_ACTIVITY_METHODS = {"hello", "status", "stop", "session_status", "session_end", "stream_state", "stream_stop"}
# v0.2.0 — AccessiblityEvent 스트림(변화 diff): 브리지 링 버퍼 · 롱폴 기한 · app-map 캐시 한도
MAX_UI_EVENTS = 2000
EVENTS_DEFAULT_TIMEOUT_MS = 10000
EVENTS_MAX_TIMEOUT_MS = 30000
APP_MAP_MAX_BYTES = 512 * 1024
APP_MAP_MAX_SCREENS = 40
APP_MAP_MAX_ANCHORS = 24
APP_MAP_ANCHOR_MAX_CHARS = 40
# v0.2.2 (N-3) — tree 에 함께 보내는 전체 힌트 카탈로그(app_map_hints) 최대 앱 수
APP_MAP_CATALOG_MAX = 8
TAILNET_CGNAT = ("100.64.0.0", "100.127.255.255")  # 100.64.0.0/10


# ------------------------------------------------------------------ 순수 함수(테스트 대상)
def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def hash_token(token_hex: str) -> str:
    """브리지가 보관하는 토큰 해시(SHA-256 hex). 원문 토큰은 저장하지 않는다."""
    return hashlib.sha256(token_hex.encode("utf-8")).hexdigest()


def constant_time_equals(a: str, b: str) -> bool:
    return hmac.compare_digest(a.encode("utf-8"), b.encode("utf-8"))


def is_valid_phone_token(token: str) -> bool:
    """폰이 만든 256bit 토큰 형식(64자 hex)인지 — 페어링 때 이상한 토큰 등록을 막는다."""
    return isinstance(token, str) and len(token) == 64 and all(c in "0123456789abcdefABCDEF" for c in token)


def is_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def clamp_session_idle_timeout_ms(value: Any) -> int:
    """v0.1.13 — 세션 유휴 시간 정제: 숫자 아님·0 이하 = 기본 60초, 범위 밖은 10~300초로 자른다."""
    if not is_number(value):
        return SESSION_IDLE_TIMEOUT_MS
    v = int(value)
    if v <= 0:
        return SESSION_IDLE_TIMEOUT_MS
    return max(SESSION_MIN_IDLE_TIMEOUT_MS, min(SESSION_MAX_IDLE_TIMEOUT_MS, v))


def sanitize_session_label(raw: Any) -> str:
    """v0.1.13 — 세션 라벨 정제: 제어문자·중괄호 제거 · 공백 접기 · 24자 절단(폰의 sanitizeLabel 과 같은 규칙)."""
    if not isinstance(raw, str) or not raw.strip():
        return ""
    out: List[str] = []
    for ch in raw:
        if ch in "{}":
            continue
        if ord(ch) < 32 or ord(ch) == 127:
            out.append(" ")
        else:
            out.append(ch)
    collapsed = " ".join("".join(out).split())
    return collapsed[:SESSION_LABEL_MAX].strip()


def is_valid_rpc_id(value: Any) -> bool:
    """JSON-RPC id 형식 — 비지 않은 문자열 1~128자(Protocol.parseRequestDetailed 와 같은 규칙)."""
    return isinstance(value, str) and bool(value.strip()) and len(value) <= 128


def windows_acl_tighten_command(path: Path, username: str) -> List[str]:
    """Windows 에서 상태 파일 ACL 을 현재 사용자만으로 좁히는 icacls 명령(argv) — 순수 함수(테스트 대상).

    Windows 의 os.chmod 는 읽기전용 속성만 바꿔서 POSIX 0600 이 의미가 없다(실측: 0600 chmod 후에도 st_mode 0o666).
    icacls /inheritance:r /grant:r "<user>:F" → 실측 출력이 `<PC>\\<user>:(F)` 한 줄만 남는다.
    """
    return ["icacls", str(path), "/inheritance:r", "/grant:r", f"{username}:F"]


def new_local_token() -> str:
    return secrets.token_hex(32)  # 256bit


def is_loopback_host(host: Optional[str]) -> bool:
    return host in ("127.0.0.1", "::1", "localhost")


def has_tunnel_headers(header_names: Iterable[str]) -> bool:
    return any(str(h).strip().lower() in TUNNEL_HEADERS for h in header_names)


def is_tailnet_ipv4(ip: str) -> bool:
    """Tailscale IPv4 대역(100.64.0.0/10)인지."""
    try:
        a, b, _, _ = (int(x) for x in ip.split("."))
    except Exception:
        return False
    return a == 100 and 64 <= b <= 127


def is_allowed_bind_address(addr: str) -> bool:
    """0.0.0.0·::·LAN 주소 금지 — Tailscale 인터페이스 주소에만 바인딩."""
    if addr in ("0.0.0.0", "::", "", "*"):
        return False
    return is_tailnet_ipv4(addr)


def pairing_uri(host: str, port: int, fingerprint_hex: str, code: str, expires_at: int) -> str:
    """QR 내용. 폰 PairingPayload.encode 와 같은 형식."""
    q = (
        f"v={PROTOCOL_VERSION}&host={quote(host, safe='')}&port={port}"
        f"&fp={quote(fingerprint_hex.lower(), safe='')}&code={quote(code, safe='')}&exp={expires_at}"
    )
    return f"phoneagent://pair?{q}"


def result_object(ok: bool, verified: bool = False, evidence: str = "", error: str = "") -> Dict[str, Any]:
    return {"ok": ok, "verified": verified, "evidence": evidence, "error": error}


def rpc_ok(req_id: str, result: Dict[str, Any]) -> Dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


def rpc_error(req_id: str, code: int, message: str) -> Dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": code, "message": message}}


# v0.2.4 PR-2 — X30: 진행 이벤트 롱폴 반환 직전 재확인 종료 코드(폰 V024Contract.pollTerminationCode 와 같은 우선순위)
PROGRESS_TERMINATION_CODES = ("locked", "owner_revoked", "session_changed")


def poll_termination_code(locked: bool, ownership_valid: bool, session_active: bool) -> Optional[str]:
    """X30 — 잠금 → 소유권 회수 → 세션 종료 우선순위. 철회가 없으면 None(정상 반환).

    철회가 있으면 호출자는 내용 버퍼를 폐기하고 이 코드만 돌려준다(본문 0바이트).
    """
    if locked:
        return "locked"
    if not ownership_valid:
        return "owner_revoked"
    if not session_active:
        return "session_changed"
    return None


def pending_operation_of(reply: Any) -> Optional[Dict[str, Any]]:
    """v0.1.8 A12 — 폰의 승인 대기 중간 응답인가(순수 함수 · 테스트 대상).

    폰은 원래 요청 id 로 `result.pending is True` + `operation_id`(op- 접두) 를 **한 번만** 돌려준다.
    최종 결과는 operation_id 를 id 로 쓰는 별도 응답(state=executed|rejected|cancelled|expired|stopped|failed).
    """
    if not isinstance(reply, dict):
        return None
    result = reply.get("result")
    if not isinstance(result, dict) or result.get("pending") is not True:
        return None
    op_id = result.get("operation_id")
    if not isinstance(op_id, str) or not op_id.startswith("op-") or len(op_id) > 80:
        return None
    command_id = reply.get("id")
    if not isinstance(command_id, str) or not command_id or command_id == op_id:
        return None
    return {
        "operation_id": op_id,
        "command_id": command_id,
        "method": result.get("method") if isinstance(result.get("method"), str) else "",
        "expires_at_ms": result.get("expires_at_ms") if is_number(result.get("expires_at_ms")) else None,
    }


# ------------------------------------------------------------------ 브리지 코어(순수 상태·정책)
# ------------------------------------------------------------------ v0.2.0 ui_diff · app-map 순수 함수(테스트 대상)
def parse_ui_diff(params: Any) -> Optional[Dict[str, Any]]:
    """폰이 보낸 `ui_diff` 알림 params 를 검증·요약한다. rev 가 숫자가 아니면 None(무시)."""
    if not isinstance(params, dict):
        return None
    rev = params.get("rev")
    if isinstance(rev, bool) or not isinstance(rev, (int, float)):
        return None
    rev = int(rev)
    if rev < 0:
        return None

    def _arr(name: str) -> List[Any]:
        v = params.get(name)
        return v if isinstance(v, list) else []

    added = _arr("added")
    changed = _arr("changed")
    removed = _arr("removed")
    total = params.get("total")
    total = int(total) if isinstance(total, (int, float)) and not isinstance(total, bool) else 0
    t = params.get("t")
    t = int(t) if isinstance(t, (int, float)) and not isinstance(t, bool) else 0
    return {
        "rev": rev,
        "t": t,
        "pkg": str(params.get("pkg") or "")[:128],
        "reason": str(params.get("reason") or "")[:32],
        "settled": bool(params.get("settled", True)),
        "changed_count": len(added) + len(changed) + len(removed),
        "total": total,
        "added": added,
        "changed": changed,
        "removed": removed,
    }


def app_map_hint_from_map(map_obj: Any) -> Optional[Dict[str, Any]]:
    """app-map v1(`screens` 객체) 또는 힌트 스키마(`screens` 배열) → 폰 `app_map_hint` 압축본.

    반환: {"package": ..., "screens": [{"name": ..., "anchors": [...]}]} — 앵커가 없는 화면은 뺀다.
    """
    if not isinstance(map_obj, dict):
        return None
    pkg = str(map_obj.get("package") or "").strip()[:128]
    screens = map_obj.get("screens")
    out: List[Dict[str, Any]] = []
    if isinstance(screens, list):
        for sc in screens[:APP_MAP_MAX_SCREENS]:
            if not isinstance(sc, dict):
                continue
            name = str(sc.get("name") or "").strip()
            anchors = _anchor_list(sc.get("anchors"))
            if name and anchors:
                out.append({"name": name[:80], "anchors": anchors})
    elif isinstance(screens, dict):
        for key, sc in list(screens.items())[:APP_MAP_MAX_SCREENS]:
            if not isinstance(sc, dict):
                continue
            name = str(sc.get("title") or key or "").strip()
            anchors = _anchor_list(sc.get("anchors"))
            if not anchors:
                anchors = _anchors_from_samples(sc.get("clickables_sample"))
            if not anchors:
                anchors = _anchors_from_samples(sc.get("elements"))
            if name and anchors:
                out.append({"name": name[:80], "anchors": anchors})
    if not out:
        return None
    return {"package": pkg, "screens": out}


def _anchor_list(value: Any) -> List[str]:
    if not isinstance(value, list):
        return []
    out: List[str] = []
    for a in value:
        if isinstance(a, str):
            text = a.strip()[:APP_MAP_ANCHOR_MAX_CHARS]
            if text and text not in out:
                out.append(text)
        if len(out) >= APP_MAP_MAX_ANCHORS:
            break
    return out


def _anchors_from_samples(value: Any) -> List[str]:
    if not isinstance(value, list):
        return []
    out: List[str] = []
    for a in value:
        text = ""
        if isinstance(a, str):
            text = a
        elif isinstance(a, dict):
            for k in ("text", "label", "name", "title", "desc"):
                v = a.get(k)
                if isinstance(v, str) and v.strip():
                    text = v
                    break
        text = text.strip()[:APP_MAP_ANCHOR_MAX_CHARS]
        if text and text not in out:
            out.append(text)
        if len(out) >= APP_MAP_MAX_ANCHORS:
            break
    return out


@dataclasses.dataclass
class PairingState:
    token_hash: Optional[str] = None
    device_id: Optional[str] = None
    cert_fingerprint: Optional[str] = None
    paired_at: Optional[float] = None


@dataclasses.dataclass
class ActiveSession:
    session_id: str
    token_hash: str
    device_id: str
    sender: Callable[[str], Any]
    last_seen: float
    alive: bool = True
    # v0.1.7 A18 — 실제 생존 확인(pong) 기반 필드
    ws: Any = None
    pending_pings: Any = dataclasses.field(default_factory=set)
    last_pong_token: Optional[str] = None
    last_pong_at: Optional[float] = None
    probe_token: Optional[str] = None
    probe_future: Any = None

    def send(self, text: str) -> Any:
        """전송한다. sender 의 반환값을 그대로 돌려준다 — 비동기 전송(send_text 태스크)이면 그 awaitable 이라
        submit_command 가 예외 수집 콜백을 붙인다(v0.1.6 PA-b1). 동기 sender(list.append 등)는 None."""
        if not self.alive:
            return False
        return self.sender(text)


class BridgeCore:
    """네트워크와 분리된 정책 핵심 — 로컬 API 인증, 페어링, 단일 연결, 실패 잠금, 명령 전달(큐 없음), 감사 로그."""

    def __init__(self, state_dir: Path, clock: Callable[[], float] = time.time):
        self.state_dir = Path(state_dir)
        self.clock = clock
        self.state_dir.mkdir(parents=True, exist_ok=True)
        self.local_token_path = self.state_dir / "local_token"
        self.pair_path = self.state_dir / "pairing.json"
        self.audit_path = self.state_dir / "audit.jsonl"
        self.core_state_path = self.state_dir / "core_state.json"
        self.pair_code: Optional[str] = None
        self.pair_code_expires_at: float = 0.0
        self.pairing = self._load_pairing()
        self.local_token = self._load_or_create_local_token()
        self.session: Optional[ActiveSession] = None
        self._failure_times: List[float] = []
        self._locked_until: float = 0.0
        self._next_seq: int = 0
        self._pending: Dict[str, asyncio.Future] = {}
        # v0.1.7 A18 — 대기 Future 를 만든(전송한) 세션 소유자. 세션 교체 시 옛 대기자를 결과 불명으로 깨우기 위함.
        self._pending_owner: Dict[str, str] = {}
        # v0.1.8 A12 — 승인 작업(operation_id → 상태·결과). 최종 결과 조회(GET /operation)의 원본.
        self.operations: Dict[str, Dict[str, Any]] = {}
        self.forwarded_commands = 0  # 테스트용 카운터
        self.rejected_requests = 0
        # v0.1.13 — 정직한 연결 상태(마지막 수신 시각 · 끊김 사유) · 브리지 측 작업 세션 사본
        self.connected_at: Optional[float] = None
        self.last_seen_at: Optional[float] = None
        self.last_disconnect_at: Optional[float] = None
        self.disconnect_reason: Optional[str] = None
        self.activity_session: Dict[str, Any] = {
            "active": False, "label": "", "started_at": None, "last_command_at": None,
            "last_method": None, "command_count": 0, "idle_timeout_ms": SESSION_IDLE_TIMEOUT_MS,
            # v0.2.4 PR-3 — session_start 전경 계약 사본(§3.1 expected_package · on_foreground_escape)
            "expected_package": [], "on_foreground_escape": None,
        }
        # v0.2.0 — AccessiblityEvent 스트림(변화 diff): 링 버퍼 · 최신 rev · 롱폴 대기자 · app-map 캐시 힌트
        self.ui_events: "deque[Dict[str, Any]]" = deque(maxlen=MAX_UI_EVENTS)
        self.ui_rev: int = 0
        self.ui_pkg: str = ""
        self.ui_last_at: Optional[float] = None
        self._ui_waiters: List[asyncio.Future] = []
        self.app_maps: Dict[str, Dict[str, Any]] = {}
        self._load_app_maps()
        self._load_core_state()

    # ---- 파일
    def _load_pairing(self) -> PairingState:
        if self.pair_path.exists():
            try:
                d = json.loads(self.pair_path.read_text(encoding="utf-8"))
                return PairingState(**{k: d.get(k) for k in ("token_hash", "device_id", "cert_fingerprint", "paired_at")})
            except Exception:
                pass
        return PairingState()

    def _save_pairing(self) -> None:
        self.pair_path.write_text(json.dumps(dataclasses.asdict(self.pairing), ensure_ascii=False, indent=2), encoding="utf-8")
        _chmod_600(self.pair_path)

    def _load_or_create_local_token(self) -> str:
        if self.local_token_path.exists():
            return self.local_token_path.read_text(encoding="utf-8").strip()
        token = new_local_token()
        self.local_token_path.write_text(token, encoding="utf-8")
        _chmod_600(self.local_token_path)
        return token

    def _load_core_state(self) -> None:
        if self.core_state_path.exists():
            try:
                d = json.loads(self.core_state_path.read_text(encoding="utf-8"))
                self._next_seq = int(d.get("next_seq", 0))
            except Exception:
                pass

    def _save_core_state(self) -> None:
        self.core_state_path.write_text(json.dumps({"next_seq": self._next_seq}), encoding="utf-8")
        _chmod_600(self.core_state_path)

    # ---- 페어링
    def new_pair_code(self) -> Tuple[str, int]:
        """1회용 페어 코드(대문자 6자)·만료 epoch(초)."""
        self.pair_code = "".join(secrets.choice("ABCDEFGHJKLMNPQRSTUVWXYZ23456789") for _ in range(6))
        self.pair_code_expires_at = self.clock() + PAIR_CODE_TTL_SECONDS
        return self.pair_code, int(self.pair_code_expires_at)

    def consume_pair_code(self, code: str) -> bool:
        """1회용 — 성공하면 즉시 폐기. TTL 120초."""
        if not self.pair_code or self.clock() > self.pair_code_expires_at:
            self.pair_code = None
            return False
        ok = constant_time_equals(code.strip().upper(), self.pair_code)
        self.pair_code = None  # 한 번 시도하면 성공·실패와 무관하게 폐기
        return ok

    # ---- 인증 실패 잠금(토큰 인증 실패만 집계)
    def _evict_failures(self) -> None:
        cutoff = self.clock() - AUTH_FAILURE_WINDOW_SECONDS
        self._failure_times = [t for t in self._failure_times if t > cutoff]

    def auth_locked(self) -> bool:
        return self.clock() < self._locked_until

    def auth_lock_remaining(self) -> float:
        return max(0.0, self._locked_until - self.clock())

    def record_token_failure(self) -> bool:
        self._evict_failures()
        self._failure_times.append(self.clock())
        if len(self._failure_times) >= AUTH_MAX_FAILURES:
            self._locked_until = self.clock() + AUTH_LOCKOUT_SECONDS
            self._failure_times.clear()
        return self.auth_locked()

    def record_non_auth_rejection(self) -> None:
        """중복 연결 거부·네트워크 오류는 실패로 집계하지 않는다(자가 차단 방지)."""
        return None

    def verify_phone_token(self, token: str) -> bool:
        if self.auth_locked():
            return False
        if not self.pairing.token_hash:
            # 아직 페어링 전 — 페어 코드가 있으면 첫 연결에서 토큰 등록
            return False
        ok = constant_time_equals(hash_token(token), self.pairing.token_hash)
        if ok:
            self._failure_times.clear()
        else:
            self.record_token_failure()
        return ok

    # ---- 단일 인증 연결
    def register_session(self, token: str, device_id: str, sender: Callable[[str], Any], old_alive_probe: Optional[Callable[[], bool]] = None) -> Tuple[bool, str]:
        """폰 hello 처리. 성공 시 (True, "connected"), 거부 시 (False, reason).
        · 페어링 전 + 유효한 페어 코드 → 토큰 등록(해시만 저장)
        · 같은 기기 재연결: 옛 세션 생존 확인(≤2초) 후 교체 — 살아 있으면 새 연결 거부
        """
        if self.auth_locked():
            return False, "locked"
        token_hash = hash_token(token)
        device_id = device_id or "unknown"

        if not self.pairing.token_hash:
            # 첫 페어링은 hello params 의 code 로 별도 처리(handle_hello 참고)
            return False, "unpaired"

        if not constant_time_equals(token_hash, self.pairing.token_hash):
            self.record_token_failure()
            return False, "bad_token"

        cur = self.session
        if cur is not None and cur.alive:
            same_device = constant_time_equals(cur.token_hash, token_hash) and cur.device_id == device_id and cur.token_hash == self.pairing.token_hash
            if not same_device:
                self.record_non_auth_rejection()
                return False, "busy"
            alive = old_alive_probe() if old_alive_probe else (self.clock() - cur.last_seen <= 2.0)
            if alive:
                self.record_non_auth_rejection()
                return False, "old_session_alive"
            cur.alive = False  # 생존 확인 실패(≤2초 무응답) → 교체
            self.note_disconnect("replaced")
        session = ActiveSession(uuid.uuid4().hex, token_hash, device_id, sender, self.clock(), True)
        self.session = session
        self.connected_at = self.clock()
        self.last_seen_at = self.clock()
        self._failure_times.clear()
        self._save_core_state()
        return True, "connected"

    def complete_pairing(self, code: str, token: str, device_id: str, fingerprint: str) -> Tuple[bool, str]:
        """페어링 전 첫 hello — 1회용 코드 확인 후 토큰 해시·지문 저장."""
        if self.pairing.token_hash:
            return False, "already_paired"
        if not is_valid_phone_token(token):
            return False, "bad_token_format"
        if not self.consume_pair_code(code):
            return False, "bad_pair_code"
        self.pairing = PairingState(
            token_hash=hash_token(token), device_id=device_id or "unknown",
            cert_fingerprint=fingerprint, paired_at=self.clock(),
        )
        self._save_pairing()
        return True, "paired"

    def unregister_session(self, session_id: str, reason: Optional[str] = None) -> None:
        if self.session and self.session.session_id == session_id:
            self.session.alive = False
            self.session = None
            if reason:
                self.note_disconnect(reason)

    # ---- v0.1.13 연결 진단(정직한 끊김 사유) · 작업 세션 사본
    def note_phone_seen(self, now: Optional[float] = None) -> None:
        """폰에서 무언가(응답·pong)를 받은 마지막 시각 — `connected:false` 가 왜 그런지 토시하지 않게 구분한다."""
        self.last_seen_at = self.clock() if now is None else now

    def note_disconnect(self, reason: str, now: Optional[float] = None) -> None:
        """연결이 끊긴 사유(`pong_timeout` · `client_closed` · `replaced` · `send_failed` · `server_stop`).

        폰은 WSS 연결이 끊기면 그 작업 세션(아일랜드)을 끝낸다 — 브리지 사본도 같이 내린다.
        """
        self.last_disconnect_at = self.clock() if now is None else now
        self.disconnect_reason = (str(reason or "client_closed"))[:48]
        self.activity_session["active"] = False

    def _note_activity(self, method: str, params: Dict[str, Any], now: Optional[float] = None) -> None:
        """명령이 폰으로 나간 직후 — 브리지 측 세션 사본을 갱신한다(폰의 자동 시작/종료와 같은 규칙).
          · session_start → 라벨·유휴 시간을 설정하고 세션 시작(이미 활성이면 유휴 연장)
          · session_end   → 세션 끝
          · 실제 명령(open_app·tree·screenshot·tap·tap_node·swipe·key·type_text …) → 없으면 자동 시작 · 유휴 마감 연장
        """
        t = self.clock() if now is None else now
        s = self.activity_session
        if method == "session_end":
            s["active"] = False
            s["last_command_at"] = t
            s["last_method"] = method
            s["expected_package"] = []
            s["on_foreground_escape"] = None
            return
        if method in NON_ACTIVITY_METHODS:
            return
        if method == "session_start":
            s["idle_timeout_ms"] = clamp_session_idle_timeout_ms(params.get("idle_timeout_ms"))
            if not s["active"]:
                s["active"] = True
                s["started_at"] = t
                s["command_count"] = 0
                s["label"] = ""
                s["expected_package"] = []
                s["on_foreground_escape"] = None
            if "label" in params:
                s["label"] = sanitize_session_label(params.get("label"))
            # v0.2.4 PR-3 — 전경 계약이 실린 session_start 면 브리지 사본에도 남긴다(새 계약 = 새 목록).
            if "expected_package" in params:
                s["expected_package"] = list(params.get("expected_package") or [])
                s["on_foreground_escape"] = params.get("on_foreground_escape")
            s["last_command_at"] = t
            s["last_method"] = method
            s["command_count"] += 1
            return
        if not s["active"]:
            s["active"] = True
            s["started_at"] = t
            s["label"] = ""
            s["command_count"] = 0
            s["idle_timeout_ms"] = SESSION_IDLE_TIMEOUT_MS
        s["last_command_at"] = t
        s["last_method"] = method
        s["command_count"] += 1

    def session_snapshot(self, now: Optional[float] = None) -> Dict[str, Any]:
        """브리지 측 작업 세션 스냅샷 — 마지막 명령 뒤 유휴(기본 60초)가 지나면 active=False(폰의 자동 종료와 같은 기본값)."""
        t = self.clock() if now is None else now
        s = self.activity_session
        active = bool(s["active"])
        idle_ms = int(s["idle_timeout_ms"])
        remaining_ms = 0
        if active and s["last_command_at"] is not None:
            remain = int(idle_ms - (t - float(s["last_command_at"])) * 1000)
            if remain <= 0:
                s["active"] = False
                active = False
            else:
                remaining_ms = remain
        return {
            "active": active,
            "label": s["label"] if active else "",
            "started_at": s["started_at"] if active else None,
            "last_command_at": s["last_command_at"],
            "last_method": s["last_method"],
            "command_count": int(s["command_count"]),
            "idle_timeout_ms": idle_ms,
            "idle_remaining_ms": remaining_ms,
            # v0.2.4 PR-3 — 전경 계약 사본(활성일 때만 · 구형 세션은 빈 목록)
            "expected_package": list(s.get("expected_package") or []) if active else [],
            "on_foreground_escape": (s.get("on_foreground_escape") if active else None),
        }

    def connection_snapshot(self) -> Dict[str, Any]:
        """연결 상태 + 정직한 진단(마지막 수신 시각 · 마지막 끊김 시각·사유)."""
        return {
            "connected": bool(self.session and self.session.alive),
            "connected_at": self.connected_at,
            "last_seen_at": self.last_seen_at,
            "last_disconnect_at": self.last_disconnect_at,
            "disconnect_reason": self.disconnect_reason,
        }

    # ---- v0.2.0 AccessiblityEvent 스트림(변화 diff) · 롱폴 · app-map 캐시
    def note_ui_diff(self, params: Any, now: Optional[float] = None) -> Optional[Dict[str, Any]]:
        """폰의 `ui_diff` 알림(JSON-RPC notification)을 링 버퍼에 넣고 롱폴 대기자를 깨운다."""
        ev = parse_ui_diff(params)
        if ev is None:
            return None
        ev["received_at"] = self.clock() if now is None else now
        self.ui_events.append(ev)
        self.ui_rev = max(self.ui_rev, ev["rev"])
        if ev["pkg"]:
            self.ui_pkg = ev["pkg"]
        self.ui_last_at = ev["received_at"]
        waiters, self._ui_waiters = self._ui_waiters, []
        for fut in waiters:
            if not fut.done():
                fut.set_result(ev)
        return ev

    def ui_events_since(self, since_rev: int) -> List[Dict[str, Any]]:
        return [e for e in self.ui_events if e["rev"] > since_rev]

    def ui_snapshot(self) -> Dict[str, Any]:
        last = self.ui_events[-1] if self.ui_events else None
        return {
            "rev": self.ui_rev,
            "pkg": self.ui_pkg,
            "last_at": self.ui_last_at,
            "events": len(self.ui_events),
            "last": last,
            "stream_active": bool(self.activity_session.get("active")) and self.session is not None and bool(self.session.alive),
        }

    async def wait_ui_event(self, since_rev: int, timeout_ms: int) -> Tuple[bool, List[Dict[str, Any]]]:
        """`since_rev` 뒤의 새 ui_diff 를 최대 `timeout_ms` 동안 기다린다(롱폴). 반환 (timed_out, events)."""
        existing = self.ui_events_since(since_rev)
        if existing:
            return False, existing
        loop = asyncio.get_running_loop()
        fut: asyncio.Future = loop.create_future()
        self._ui_waiters.append(fut)
        try:
            await asyncio.wait_for(fut, timeout=max(0.0, timeout_ms / 1000.0))
            return False, self.ui_events_since(since_rev)
        except asyncio.TimeoutError:
            return True, self.ui_events_since(since_rev)
        finally:
            if fut in self._ui_waiters:
                self._ui_waiters.remove(fut)

    # ---- v0.2.4 PR-2 X30 — 진행 이벤트 롱폴 반환 직전 잠금·소유권·세션 재확인
    def bind_progress_owner(self) -> Tuple[Optional[str], bool]:
        """롱폴 입구 — 진행 이벤트 스트림의 소유 연결(session_id)과 활동 세션 상태를 캐처한다."""
        sess = self.session
        owner = sess.session_id if (sess is not None and sess.alive) else None
        was_active = bool(self.activity_session.get("active"))
        return owner, was_active

    def ui_poll_termination(self, owner_session_id: Optional[str], was_active: bool) -> Optional[str]:
        """X30 — `/events` 롱폴 반환 직전 재확인.

        · 폰 연결·활동 세션이 없던 입구(구형 폴링 · 기존 테스트)는 종료 판정을 하지 않는다(None).
        · 반등 중 잠금(인증 실패 잠금) → `locked`
        · 소유 연결이 다른 세션으로 교체됨 → `owner_revoked`
        · 연결 끊김 · 활동 세션 종료 → `session_changed`
        """
        if owner_session_id is None and not was_active:
            return None
        sess = self.session
        alive_now = bool(sess is not None and sess.alive)
        locked = self.auth_locked()
        ownership_valid = True
        if owner_session_id is not None and alive_now and sess.session_id != owner_session_id:
            ownership_valid = False
        if owner_session_id is not None and not alive_now:
            session_active = False
        else:
            session_active = alive_now and (bool(self.activity_session.get("active")) if was_active else True)
        return poll_termination_code(locked=locked, ownership_valid=ownership_valid, session_active=session_active)

    def discard_ui_buffer(self) -> int:
        """X30 — 철회된 진행 롱폴의 내용 버퍼를 폐기한다(남은 이벤트 0). ui_rev 는 되돌리지 않는다(재재생 금지)."""
        n = len(self.ui_events)
        self.ui_events.clear()
        return n

    # ---- app-map 캐시(힌트)
    def _app_maps_dir(self) -> Path:
        return self.state_dir / "app_maps"

    def _load_app_maps(self) -> None:
        d = self._app_maps_dir()
        if not d.is_dir():
            return
        for f in sorted(d.glob("*.json"))[:64]:
            try:
                obj = json.loads(f.read_text(encoding="utf-8"))
            except Exception:
                continue
            hint = app_map_hint_from_map(obj)
            if hint is None:
                continue
            key = hint.get("package") or f.stem
            self.app_maps[key] = hint

    def store_app_map(self, map_obj: Any) -> Tuple[int, Dict[str, Any]]:
        """app-map JSON(힌트 스키마 또는 v1)을 받아 `state_dir/app_maps/<package>.json` 에 저장하고 힌트를 갱신한다."""
        hint = app_map_hint_from_map(map_obj)
        if hint is None:
            return 400, {"ok": False, "error": "invalid_app_map"}
        pkg = hint.get("package") or ""
        key = pkg if pkg else "_generic"
        safe = "".join(ch for ch in key if ch.isalnum() or ch in "._-")[:96] or "_generic"
        d = self._app_maps_dir()
        d.mkdir(parents=True, exist_ok=True)
        path = d / f"{safe}.json"
        path.write_text(json.dumps(map_obj, ensure_ascii=False), encoding="utf-8")
        _chmod_600(path)
        self.app_maps[key] = hint
        return 200, {"ok": True, "package": pkg, "screens": len(hint["screens"]), "hint": hint}

    def app_map_for(self, package: Optional[str] = None) -> Optional[Dict[str, Any]]:
        key = (package or self.ui_pkg or "").strip()
        if key and key in self.app_maps:
            return self.app_maps[key]
        if "" in self.app_maps:
            return self.app_maps[""]
        if "_generic" in self.app_maps:
            return self.app_maps["_generic"]
        return None

    def app_map_hint_for(self, package: Optional[str] = None) -> Optional[Dict[str, Any]]:
        return self.app_map_for(package)

    def app_map_catalog(self, max_items: int = APP_MAP_CATALOG_MAX) -> List[Dict[str, Any]]:
        """v0.2.2 (N-3) — 저장된 모든 app-map 힌트(패키지별) 목록.

        `tree` 요청에 함께 붙여, 전경 패키지(ui_pkg)가 앱 전환 직후 스테일이어도 폰이 **실제 전경 패키지**에 맞는
        힌트를 첫 `tree` 에서 바로 고를 수 있게 한다(폰이 받은 힌트를 패키지 키로 캐시한다).
        """
        out: List[Dict[str, Any]] = []
        for _key, hint in list(self.app_maps.items())[: max(0, max_items)]:
            out.append(hint)
        return out

    # ---- 로컬 제어 API 인증
    def local_api_allowed(self, remote_host: Optional[str], header_names: Iterable[str], presented_token: Optional[str]) -> bool:
        if not is_loopback_host(remote_host):
            return False
        if has_tunnel_headers(header_names):
            return False
        if not presented_token:
            return False
        return constant_time_equals(presented_token, self.local_token)

    # ---- 명령 전달(큐 없음)
    def submit_command(
        self,
        method: str,
        params: Optional[Dict[str, Any]],
        expires_in_seconds: float = 30.0,
        req_id: Optional[str] = None,
        expires_at_ms: Optional[float] = None,
    ) -> Tuple[int, Dict[str, Any]]:
        """로컬 API → 폰. 폰이 인증된 연결로 살아 있을 때만 전송. 없으면 503(큐에 넣지 않는다).

        v0.1.4: 실행기가 보낸 만료 시각(`expiresAtMs` · `--wait`)을 존중한다.
         · 이미 지난 명령은 보내지 않고 400 `command_expired`(재전송 없음)
         · 브리지의 자체 TTL 은 최대 30초, 실행기의 만료가 더 이르면 그 시각을 쓴다.
        """
        if method not in SUPPORTED_METHODS:
            return 400, rpc_error(req_id or "", -32601, "method_not_found")
        if params is not None and not isinstance(params, dict):
            return 400, rpc_error(req_id or "", -32602, "invalid_params")
        if req_id is not None and (not isinstance(req_id, str) or not req_id.strip() or len(req_id) > 128):
            return 400, rpc_error("", -32600, "invalid_id")
        if expires_at_ms is not None and not is_number(expires_at_ms):
            return 400, rpc_error(req_id or "", -32602, "invalid_expires")
        sess = self.session
        if sess is None or not sess.alive:
            return 503, rpc_error(req_id or "", RPC_ERR_PHONE_NOT_CONNECTED, "phone_not_connected")
        now = self.clock()
        ttl = max(0.1, min(float(expires_in_seconds), MAX_COMMAND_TTL_SECONDS))
        deadline_ms = int((now + ttl) * 1000)
        if expires_at_ms is not None:
            if expires_at_ms <= now * 1000:
                return 400, rpc_error(req_id or "", RPC_ERR_COMMAND_EXPIRED, "command_expired")
            deadline_ms = min(deadline_ms, int(expires_at_ms))
        self._next_seq += 1
        seq = self._next_seq
        command_id = req_id or uuid.uuid4().hex
        # v0.1.7 A18 — 이 명령을 기다리는 대기자가 있으면 어느 세션의 것인지 기록한다.
        if str(command_id) in self._pending:
            self._pending_owner[str(command_id)] = sess.session_id
        out_params: Dict[str, Any] = dict(params or {})
        # v0.2.0 — `tree` 에 app-map 캐시 힌트를 자동으로 붙인다(에이전트가 hint 를 생략해도 화면 식별).
        if method == "tree" and "hint" not in out_params and "app_map_hint" not in out_params:
            hint = self.app_map_hint_for()
            if hint is not None:
                out_params["app_map_hint"] = hint
        # v0.2.2 (N-3) — 전경 패키지(ui_pkg)가 앱 전환 직후 스테일이어도 폰이 실제 전경 패키지의 힌트를
        #  첫 tree 에서 바로 고르도록 전체 힌트 카탈로그를 함께 보낸다(폰은 패키지별로 캐시).
        if method == "tree":
            catalog = self.app_map_catalog()
            if catalog:
                out_params["app_map_hints"] = catalog
        envelope = {
            "jsonrpc": "2.0",
            "id": command_id,
            "method": method,
            "params": dict(out_params, _seq=seq, _expires_at_ms=deadline_ms, _command_id=command_id),
        }
        self.forwarded_commands += 1
        try:
            outcome = sess.send(json.dumps(envelope, ensure_ascii=False))
        except Exception as exc:  # 소켓 오류 → 결과 불명, 자동 재전송 안 함
            sess.alive = False
            self._audit(command_id, method, "send_failed", str(exc)[:80])
            self.note_disconnect("send_failed")
            return 502, rpc_error(command_id, RPC_ERR_SEND_FAILED, "send_failed")
        # v0.1.6 PA-b1 — fire-and-forget 금지: sender 가 비동기 전송 태스크를 돌려주면
        #  예외를 여기서 수집한다(예외가 "Task exception was never retrieved" 로 사라지지 않게).
        #  실패 시 세션 무효화 · 감사 send_failed · 대기자에게 즉시 오류 응답(504 타임아웃 대신).
        if isinstance(outcome, asyncio.Future):
            outcome.add_done_callback(
                lambda fut, sid=sess.session_id, cid=command_id, m=method: self._on_async_send_done(fut, sid, cid, m)
            )
        self._audit(command_id, method, "forwarded", "")
        # v0.1.13 — 폰으로 나간 명령의 세션 사본 갱신(자동 시작 · 유휴 연장 · 세션 종료)
        self._note_activity(method, params or {})
        return 202, {"jsonrpc": "2.0", "id": command_id, "result": {"accepted": True, "seq": seq, "command_id": command_id}}

    def _on_async_send_done(self, fut: "asyncio.Future", session_id: str, command_id: str, method: str) -> None:
        """v0.1.6 PA-b1 — 비동기 전송(drain)이 던진 예외를 수집한다. fire-and-forget 으로 버리지 않는다."""
        if fut.cancelled():
            return
        exc = fut.exception()
        if exc is None:
            return
        sess = self.session
        if sess is not None and sess.session_id == session_id:
            sess.alive = False
            self.note_disconnect("send_failed")
        self._audit(command_id, method, "send_failed", str(exc)[:80])
        # 이 명령을 기다리는 로컬 호출자가 있으면 타임아웃(504 result_unknown)까지 기다리지 않고 send_failed 로 깨운다.
        self.fail_wait(command_id, RPC_ERR_SEND_FAILED, "send_failed")

    def record_pong(self, session: "ActiveSession", payload: Any) -> None:
        """v0.1.7 A18 — pong 수신 = **실제 생존 증거**.

        이전에는 heartbeat 가 ping 을 '보낸' 시각으로 last_seen 을 갱신해, 응답 없는(frozen) 소켓도 살아 있다고 봤다.
        지금은 pong 을 받았을 때만 last_seen 을 옮긴다. 같은 토큰의 생존 탐침 대기자(probe_future)도 깨운다.
        교체된 옛 세션의 pong 는 무시한다.
        """
        if self.session is not session or not session.alive:
            return
        now = self.clock()
        session.last_seen = now
        session.last_pong_at = now
        self.note_phone_seen(now)
        token = payload.decode("utf-8", errors="replace") if isinstance(payload, (bytes, bytearray)) else str(payload)
        session.last_pong_token = token
        try:
            session.pending_pings.discard(token)  # 이 ping 에 대한 pong 이 왔다
        except Exception:
            pass
        fut = session.probe_future
        if fut is not None and not fut.done() and session.probe_token == token:
            fut.set_result(True)

    def has_pending(self, command_id: str) -> bool:
        """v0.1.7 A10 — 이 id 로 지금 응답을 기다리는 호출자가 있는가."""
        fut = self._pending.get(str(command_id))
        return fut is not None and not fut.done()

    def fail_pending_for_session(self, session_id: str, code: int, message: str) -> int:
        """v0.1.7 A18 — 세션이 교체됐을 때 그 세션의 명령을 기다리던 호출자를 결과 불명으로 깨운다(남은 대기 0)."""
        owners = [cid for cid, owner in self._pending_owner.items() if owner == session_id]
        count = 0
        for cid in owners:
            self._pending_owner.pop(cid, None)
            fut = self._pending.pop(cid, None)
            if fut is not None and not fut.done():
                fut.set_result(rpc_error(cid, code, message))
                count += 1
        return count

    def fail_wait(self, command_id: str, code: int, message: str) -> bool:
        """대기 중인 호출자에게 JSON-RPC 오류 응답을 즉시 넘긴다(없으면 False)."""
        self._pending_owner.pop(str(command_id), None)
        fut = self._pending.pop(str(command_id), None)
        if fut is None or fut.done():
            return False
        fut.set_result(rpc_error(str(command_id), code, message))
        return True

    # ---- 폰 응답 대기(로컬 API `wait_seconds` — 타임아웃하면 result_unknown)
    def begin_wait(self, command_id: str, loop: asyncio.AbstractEventLoop) -> Optional[asyncio.Future]:
        """폰 응답을 기다릴 Future 를 등록한다. 반드시 `submit_command` 전에 불러야 경합이 없다.

        같은 command_id 로 이미 대기 중이면 None — 새 Future 로 덮어쓰면 먼저 온 대기자가
        영원히 응답을 못 받고 cancel_wait 이 나중 대기자를 지워 버리는 문제가 있었다(v0.1.4 후속).
        """
        key = str(command_id)
        prev = self._pending.get(key)
        if prev is not None and not prev.done():
            return None
        fut = loop.create_future()
        self._pending[key] = fut
        return fut

    def cancel_wait(self, command_id: str, fut: Optional[asyncio.Future] = None) -> None:
        """대기 제거. fut 를 주면 **그 Future 가 아직 그 자리의 주인일 때만** 지운다(v0.1.7 A10).

        이전에는 시간 초과 정리·실패 정리가 Future 소유자를 확인하지 않아, 같은 id 의 다른 호출자 대기를 지울 수 있었다.
        """
        key = str(command_id)
        if fut is not None and self._pending.get(key) is not fut:
            return
        self._pending.pop(key, None)
        self._pending_owner.pop(key, None)

    def deliver_phone_reply(self, reply: Dict[str, Any]) -> bool:
        """폰이 보낸 JSON-RPC 응답을 기다리던 Future 에 넘긴다. 해당 id 대기자가 없으면 False."""
        rid = reply.get("id") if isinstance(reply, dict) else None
        if rid is None:
            return False
        self._pending_owner.pop(str(rid), None)
        fut = self._pending.pop(str(rid), None)
        if fut is None or fut.done():
            return False
        fut.set_result(reply)
        return True

    # ---- v0.1.8 A12 승인 작업(operation) 기록·조회
    def record_phone_reply(self, reply: Any) -> str:
        """폰 응답에서 승인 작업을 기록한다.

        · `result.pending is True` + operation_id → pending_confirm 작업 등록
        · id 가 이미 등록된 operation_id          → 최종 상태(executed 등) 기록
        반환: 'pending' | 'final' | 'none'
        """
        pending = pending_operation_of(reply)
        now = self.clock()
        if pending is not None:
            op = dict(pending)
            op["state"] = PENDING_CONFIRM_STATE
            op["result"] = reply
            op["created_at"] = now
            op["updated_at"] = now
            op["expires_at"] = now + OPERATION_TTL_SECONDS
            self.operations[pending["operation_id"]] = op
            self._trim_operations()
            return "pending"
        rid = reply.get("id") if isinstance(reply, dict) else None
        if isinstance(rid, str) and rid in self.operations:
            op = self.operations[rid]
            result = reply.get("result") if isinstance(reply, dict) else None
            state = result.get("state") if isinstance(result, dict) else None
            op["state"] = state if isinstance(state, str) and state in OPERATION_FINAL_STATES else "failed"
            op["result"] = reply
            op["updated_at"] = now
            return "final"
        return "none"

    def _trim_operations(self) -> None:
        overflow = len(self.operations) - MAX_OPERATIONS
        if overflow <= 0:
            return
        for key in list(self.operations.keys())[:overflow]:
            self.operations.pop(key, None)

    def operation_status(self, operation_id: str) -> Optional[Dict[str, Any]]:
        """승인 작업의 현재 상태. TTL 이 지난 pending 은 expired 로 본다."""
        op = self.operations.get(operation_id)
        if op is None:
            return None
        if op.get("state") == PENDING_CONFIRM_STATE and self.clock() > float(op.get("expires_at", 0.0)):
            stale = dict(op)
            stale["state"] = "expired"
            stale["result"] = rpc_ok(operation_id, {
                "ok": False, "verified": False, "evidence": "confirm_expired", "error": "confirm_expired",
                "state": "expired", "operation_id": operation_id, "command_id": op.get("command_id", ""),
            })
            return stale
        return dict(op)

    def observe_phone_reply(self, reply: Dict[str, Any]) -> bool:
        """승인 작업 기록 + 대기자 전달을 함께 처리한다. (대기자에게 전달했으면 True)

        v0.2.1 (F4) — `tree` 응답의 `result.package`(폰이 읽은 **실제 전경 패키지**)로 `ui_pkg` 를 보정한다.
        v0.2.0 은 `ui_diff` 이벤트가 있을 때만 `ui_pkg` 를 갱신해 stream 이 없으면 무기한 스테일했다
        (다른 앱 화면에 당근 app-map 힌트가 자동으로 붙어 오분류).
        """
        if isinstance(reply, dict):
            self.record_phone_reply(reply)
            result = reply.get("result")
            if isinstance(result, dict) and result.get("evidence") == "tree":
                pkg = result.get("package")
                if isinstance(pkg, str) and pkg.strip():
                    self.ui_pkg = pkg.strip()
        return self.deliver_phone_reply(reply)

    def _audit(self, command_id: str, method: str, result: str, detail: str) -> None:
        line = {"ts": self.clock(), "command_id": command_id, "method": method, "result": result, "detail": detail[:80]}
        try:
            with self.audit_path.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(line, ensure_ascii=False) + "\n")
            _chmod_600(self.audit_path)
        except Exception:
            pass


def _chmod_600(path: Path) -> None:
    try:
        os.chmod(path, stat.S_IRUSR | stat.S_IWUSR)
    except Exception:
        pass
    if os.name == "nt":
        # Windows: POSIX 모드 비트가 합성값(0o666)이라 chmod 가 소용없다 → icacls 로 ACL 을 현재 사용자만 남긴다.
        # 경로당 한 번만 시도(감사 로그 append 때마다 icacls 를 부르지 않는다).
        key = str(path)
        if key not in _WINDOWS_ACL_TIGHTENED:
            user = os.environ.get("USERNAME", "")
            if user:
                try:
                    subprocess.run(windows_acl_tighten_command(path, user), capture_output=True, timeout=15)
                    _WINDOWS_ACL_TIGHTENED.add(key)
                except Exception:
                    pass


_WINDOWS_ACL_TIGHTENED: set = set()


# ------------------------------------------------------------------ TLS 인증서(자체 서명 · DNS SAN 하나만)
def ensure_self_signed_cert(cert_dir: Path, host: str = BRIDGE_HOST, days: int = 365) -> Tuple[Path, Path, str]:
    """CN·DNS SAN = host 하나만(IP SAN 없음). 반환: (cert_path, key_path, sha256 hex)."""
    cert_dir = Path(cert_dir)
    cert_dir.mkdir(parents=True, exist_ok=True)
    cert_path = cert_dir / "bridge_cert.pem"
    key_path = cert_dir / "bridge_key.pem"
    if cert_path.exists() and key_path.exists():
        fp = cert_fingerprint(cert_path)
        if cert_san_names(cert_path) == [host.lower()]:
            return cert_path, key_path, fp
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.x509.oid import NameOID
    import datetime as _dt

    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, host)])
    now = _dt.datetime.now(_dt.timezone.utc)
    cert = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - _dt.timedelta(minutes=5))
        .not_valid_after(now + _dt.timedelta(days=days))
        .add_extension(x509.SubjectAlternativeName([x509.DNSName(host)]), critical=False)
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .sign(key, hashes.SHA256())
    )
    cert_path.write_bytes(cert.public_bytes(serialization.Encoding.PEM))
    key_path.write_bytes(
        key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
    )
    _chmod_600(key_path)
    return cert_path, key_path, sha256_hex(cert.public_bytes(serialization.Encoding.DER))


def cert_fingerprint(cert_path: Path) -> str:
    from cryptography import x509
    cert = x509.load_pem_x509_certificate(Path(cert_path).read_bytes())
    from cryptography.hazmat.primitives import serialization
    return sha256_hex(cert.public_bytes(serialization.Encoding.DER))


def cert_san_names(cert_path: Path) -> List[str]:
    from cryptography import x509
    cert = x509.load_pem_x509_certificate(Path(cert_path).read_bytes())
    try:
        ext = cert.extensions.get_extension_for_class(x509.SubjectAlternativeName).value
        return [str(n).lower() for n in ext.get_values_for_type(x509.DNSName)]
    except Exception:
        return []


# ------------------------------------------------------------------ Tailscale 인터페이스 주소 탐지
def detect_tailscale_ipv4() -> Optional[str]:
    """Tailscale 인터페이스 주소 IPv4 를 읽는다(없으면 None → 시작 안 됨으로 정직하게 보고)."""
    try:
        out = os.popen("tailscale ip -4 2>/dev/null").read().strip().splitlines()
        for line in out:
            ip = line.strip()
            if is_tailnet_ipv4(ip):
                return ip
    except Exception:
        pass
    return None


# ------------------------------------------------------------------ 최소 WebSocket 구현(RFC6455 · 서버)
class WebSocketClosed(Exception):
    pass


class MinimalWebSocket:
    """stdlib 만으로 동작하는 서버 측 WebSocket(텍스트/핑/푸시). 프레임 상한 4MiB."""

    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        self.reader = reader
        self.writer = writer
        self.closed = False
        # v0.1.7 A18 — 수신한 pong(제어 프레임 0xA)을 서버에 알린다(이전에는 버렸다 → 실제 생존 확인 불가).
        self.on_pong: Optional[Callable[[bytes], None]] = None

    @staticmethod
    def accept_key(key: str) -> str:
        magic = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        return base64.b64encode(hashlib.sha1((key + magic).encode("ascii")).digest()).decode("ascii")

    async def handshake(self, headers: Dict[str, str]) -> None:
        key = headers.get("sec-websocket-key")
        if not key:
            raise WebSocketClosed("missing Sec-WebSocket-Key")
        accept = self.accept_key(key)
        resp = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        )
        self.writer.write(resp.encode("ascii"))
        await self.writer.drain()

    async def _read_frame(self) -> Tuple[int, bytes]:
        # 헤더·길이·마스크·페이로드 어느 지점에서든 연결이 끊기면 WebSocketClosed 로 통일한다(v0.1.4 후속 —
        # 이전에는 헤더 첫 2바이트만 감싸고 나머지 readexactly 는 IncompleteReadError 가 그대로 올라갔다).
        try:
            head = await self.reader.readexactly(2)
            b1, b2 = head[0], head[1]
            opcode = b1 & 0x0F
            masked = bool(b2 & 0x80)
            length = b2 & 0x7F
            if length == 126:
                length = struct.unpack(">H", await self.reader.readexactly(2))[0]
            elif length == 127:
                length = struct.unpack(">Q", await self.reader.readexactly(8))[0]
            if length > MAX_FRAME_BYTES:
                await self.close(1009, "frame_too_large")
                raise WebSocketClosed("frame too large")
            mask = await self.reader.readexactly(4) if masked else b"\x00\x00\x00\x00"
            data = bytearray(await self.reader.readexactly(length))
            if masked:
                for i in range(length):
                    data[i] ^= mask[i % 4]
            return opcode, bytes(data)
        except (asyncio.IncompleteReadError, ConnectionError) as exc:
            raise WebSocketClosed(str(exc))

    @staticmethod
    def _encode_frame(opcode: int, payload: bytes) -> bytes:
        header = bytes([0x80 | opcode])
        n = len(payload)
        if n < 126:
            header += bytes([n])
        elif n < 65536:
            header += bytes([126]) + struct.pack(">H", n)
        else:
            header += bytes([127]) + struct.pack(">Q", n)
        return header + payload

    async def recv_text(self, timeout: Optional[float] = None) -> Optional[str]:
        while not self.closed:
            fut = self._read_frame()
            try:
                opcode, data = await (asyncio.wait_for(fut, timeout) if timeout else fut)
            except asyncio.TimeoutError:
                return None
            except WebSocketClosed:
                self.closed = True
                return None
            if opcode == 0x8:  # close
                await self.close(1000, "bye")
                self.closed = True
                return None
            if opcode == 0x9:  # ping → pong
                await self._send(0xA, data)
                continue
            if opcode == 0xA:  # pong
                if self.on_pong is not None:
                    try:
                        self.on_pong(data)
                    except Exception:
                        pass
                continue
            if opcode in (0x1, 0x2):
                return data.decode("utf-8", errors="replace")
        return None

    async def _send(self, opcode: int, payload: bytes) -> None:
        if self.closed:
            raise WebSocketClosed("closed")
        self.writer.write(self._encode_frame(opcode, payload))
        await self.writer.drain()

    async def send_text(self, text: str) -> None:
        data = text.encode("utf-8")
        if len(data) > MAX_FRAME_BYTES:
            raise WebSocketClosed("frame too large")
        await self._send(0x1, data)

    async def ping(self, payload: bytes = b"hb") -> None:
        await self._send(0x9, payload)

    async def close(self, code: int = 1000, reason: str = "") -> None:
        if self.closed:
            return
        self.closed = True
        try:
            self.writer.write(self._encode_frame(0x8, struct.pack(">H", code) + reason.encode("utf-8")[:100]))
            await self.writer.drain()
        except Exception:
            pass
        try:
            self.writer.close()
        except Exception:
            pass


class BridgeServer:
    """WSS(아웃바운드 폰 연결 수용) + 로컬 127.0.0.1 HTTP API."""

    def __init__(
        self,
        core: BridgeCore,
        cert_path: Path,
        key_path: Path,
        bind_host: str,
        port: int,
        local_port: int = 18765,
        heartbeat_seconds: float = HEARTBEAT_SECONDS,
        pong_timeout_seconds: float = PONG_TIMEOUT_SECONDS,
        reconnect_probe_timeout_seconds: float = RECONNECT_PROBE_TIMEOUT_SECONDS,
    ):
        self.core = core
        self.cert_path = cert_path
        self.key_path = key_path
        self.bind_host = bind_host
        self.port = port
        self.local_port = local_port
        # v0.1.7 A18 — heartbeat·pong 기한·재연결 생존 탐침 기한(테스트에서 짧게 주입 가능)
        self.heartbeat_seconds = heartbeat_seconds
        self.pong_timeout_seconds = pong_timeout_seconds
        self.reconnect_probe_timeout_seconds = reconnect_probe_timeout_seconds
        self.ssl_ctx: Optional[ssl.SSLContext] = None
        self._ws_server: Optional[asyncio.AbstractServer] = None
        self._http_server: Optional[asyncio.AbstractServer] = None
        self._heartbeat_task: Optional[asyncio.Task] = None

    def _make_ssl(self) -> ssl.SSLContext:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.minimum_version = ssl.TLSVersion.TLSv1_2
        ctx.load_cert_chain(str(self.cert_path), str(self.key_path))
        return ctx

    async def start(self) -> None:
        if not is_allowed_bind_address(self.bind_host):
            raise RuntimeError(f"refusing to bind to non-tailnet address: {self.bind_host}")
        self.ssl_ctx = self._make_ssl()
        self._ws_server = await asyncio.start_server(self._handle_ws, host=self.bind_host, port=self.port, ssl=self.ssl_ctx)
        self._http_server = await asyncio.start_server(self._handle_http, host="127.0.0.1", port=self.local_port)
        self._heartbeat_task = asyncio.create_task(self._heartbeat_loop())

    async def stop(self) -> None:
        if self._heartbeat_task:
            self._heartbeat_task.cancel()
        for srv in (self._ws_server, self._http_server):
            if srv:
                srv.close()
        if self.core.session:
            self.core.unregister_session(self.core.session.session_id, "server_stop")

    async def _heartbeat_loop(self) -> None:
        """v0.1.7 A18 — heartbeat: ping 을 보내고 **pong 을 받았을 때만** 살아 있다고 본다.

        이전에는 `await ws.ping(); sess.last_seen = clock()` — ping 을 보내기만 해도 last_seen 을 갱신해서
        응답이 멈춘(frozen) 소켓도 살아 있는 것으로 판별했다. 지금은:
          · ping 에 식별 토큰을 실어 보내고
          · [pong_timeout_seconds] 안에 그 토큰의 pong(record_pong)을 받지 못하면 세션을 무효화하고 소켓을 닫는다.
          · last_seen 은 pong(또는 폰 메시지) 수신 시각으로만 움직인다.
        """
        while True:
            await asyncio.sleep(self.heartbeat_seconds)
            sess = self.core.session
            ws = sess.ws if sess else None
            if not (sess and sess.alive and ws is not None):
                continue
            token = uuid.uuid4().hex
            sess.pending_pings.add(token)
            try:
                await ws.ping(token.encode("utf-8"))
            except Exception:
                self.core.unregister_session(sess.session_id, "send_failed")
                continue
            asyncio.create_task(self._verify_pong(sess, token))

    async def _verify_pong(self, sess: ActiveSession, token: str) -> None:
        await asyncio.sleep(self.pong_timeout_seconds)
        if self.core.session is not sess or not sess.alive:
            return
        if token not in sess.pending_pings:
            return  # 이번 ping 에 대한 실제 pong 을 받았다(record_pong 이 토큰을 지웠다)
        # pong 없음 → 끊긴(응답 멈춘) 연결로 본다. 폰이 다시 연결하면 새 세션으로 교체된다.
        sess.pending_pings.discard(token)
        self.core.unregister_session(sess.session_id, "pong_timeout")
        if sess.ws is not None:
            try:
                await sess.ws.close(4001, "pong_timeout")
            except Exception:
                pass

    async def _probe_session_alive(self, sess: ActiveSession) -> bool:
        """v0.1.7 A18 — 새 연결이 같은 기기일 때, 옛 세션에 탐침 ping 을 보내고 pong 을 기한 안에 기다린다."""
        ws = sess.ws
        if ws is None or getattr(ws, "closed", False):
            return False
        token = "probe-" + uuid.uuid4().hex
        fut = asyncio.get_running_loop().create_future()
        sess.probe_token = token
        sess.probe_future = fut
        try:
            await ws.ping(token.encode("utf-8"))
            await asyncio.wait_for(fut, timeout=self.reconnect_probe_timeout_seconds)
            return True
        except Exception:
            return False
        finally:
            sess.probe_token = None
            if sess.probe_future is fut:
                sess.probe_future = None

    def _retire_old_session(self, old: ActiveSession) -> None:
        """v0.1.7 A18 — 교체된 옛 세션의 소켓·대기자를 함께 정리한다(옛 결과가 뒤늦게 전달되지 않게)."""
        old.alive = False
        old_ws = old.ws
        old.ws = None
        # v0.1.13 — 끊김 사유 기록: 같은 기기의 새 연결이 살아 있는 옛 세션을 대체했다.
        self.core.note_disconnect("replaced")
        self.core.fail_pending_for_session(old.session_id, RPC_ERR_RESULT_UNKNOWN, "session_replaced")
        if old_ws is not None:
            try:
                asyncio.create_task(old_ws.close(4001, "replaced"))
            except Exception:
                pass

    async def _handle_ws(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        peer = writer.get_extra_info("peername")
        # Tailnet 주소에서 온 연결만 받는다
        if not peer or not is_tailnet_ipv4(str(peer[0])):
            writer.close()
            return
        ws = MinimalWebSocket(reader, writer)
        session: Optional[ActiveSession] = None
        try:
            # 핸드셰이크 읽기에도 상한(v0.1.4) — 연결만 걸어 두고 아무것도 안 보내는 클라이언트가 태스크를 붙잡지 않게
            request_line = await asyncio.wait_for(reader.readline(), timeout=HANDSHAKE_TIMEOUT_SECONDS)
            if not request_line:
                writer.close(); return
            parts = request_line.decode("latin1").split()
            path = parts[1] if len(parts) > 1 else ""
            headers: Dict[str, str] = {}
            while True:
                line = await asyncio.wait_for(reader.readline(), timeout=HANDSHAKE_TIMEOUT_SECONDS)
                if line in (b"\r\n", b"\n", b""):
                    break
                k, _, v = line.decode("latin1").partition(":")
                headers[k.strip().lower()] = v.strip()
            if urlparse(path).path != WS_PATH:
                writer.write(b"HTTP/1.1 404 Not Found\r\n\r\n"); await writer.drain(); writer.close(); return
            await ws.handshake(headers)

            # 첫 프레임 = hello (인증 전 명령 차단)
            first = await ws.recv_text(timeout=HANDSHAKE_TIMEOUT_SECONDS)
            if not first:
                await ws.close(4001, "no_hello"); return
            try:
                msg = json.loads(first)
            except Exception:
                await ws.close(4001, "bad_hello"); return
            if not isinstance(msg, dict) or msg.get("method") != "hello":
                await ws.close(4001, "hello_required"); return
            hello_id = msg.get("id")
            if not is_valid_rpc_id(hello_id):
                # 응답 id 를 그대로 돌려줘야 폰(HelloAck: id == "hello-1")이 인증 성공을 알아본다 — 없으면 4001 로 끊는다.
                await ws.close(4001, "bad_hello"); return
            params = msg.get("params") or {}
            if not isinstance(params, dict):
                await ws.close(4001, "bad_hello"); return
            token = str(params.get("token") or "")
            device = str(params.get("device") or "unknown")
            code = str(params.get("code") or "")

            if not self.core.pairing.token_hash:
                ok, reason = self.core.complete_pairing(code, token, device, cert_fingerprint(self.cert_path))
                if not ok:
                    await ws.close(4001, reason); return

            def sender_task(text: str):
                # v0.1.6 PA-b1 — fire-and-forget 금지.
                #  · 닫힘 · 프레임 상한(4MiB)은 여기서 즉시 예외를 올려 submit_command 가 502 send_failed 로 응답한다.
                #  · 전송 태스크는 그대로 돌려줘 submit_command 가 예외 수집 콜백을 붙인다
                #    (drain 실패 → 세션 무효화 · 감사 send_failed · 대기자 즉시 오류 응답).
                if ws.closed:
                    raise ConnectionError("websocket closed")
                if len(text.encode("utf-8")) > MAX_FRAME_BYTES:
                    raise ConnectionError("frame too large")
                return asyncio.create_task(ws.send_text(text))

            # 같은 기기 재연결이면 옛 세션 생존을 **실제로 탐침**한다(v0.1.7 A18):
            #  옛 소켓에 ping 을 보내 pong 을 기한([reconnect_probe_timeout_seconds]) 안에 받으면 살아 있음 → 거부.
            #  받지 못하면 죽은 연결로 보고 교체한다(옛 소켓·옛 대기자도 함께 정리).
            old = self.core.session
            old_alive_probe = None
            if old is not None and old.alive and old.ws is not None:
                same_device_candidate = constant_time_equals(old.token_hash, hash_token(token)) and old.device_id == device
                if same_device_candidate:
                    probed_alive = await self._probe_session_alive(old)
                    old_alive_probe = (lambda alive=probed_alive: alive)
            ok, reason = self.core.register_session(token, device, sender_task, old_alive_probe=old_alive_probe)
            if not ok:
                await ws.close(4001, reason)
                return
            session = self.core.session
            session.ws = ws
            ws.on_pong = lambda payload, s=session: self.core.record_pong(s, payload)
            if old is not None and old is not session:
                self._retire_old_session(old)
            await ws.send_text(json.dumps(rpc_ok(hello_id, result_object(True, True, "authenticated"))))

            # 폰 → 브리지 응답을 로컬 API 대기자에게 전달
            while True:
                text = await ws.recv_text()
                if text is None:
                    break
                # v0.1.7 A18 — 교체된 옛 세션의 늦은 응답은 새 세션의 대기자에게 전달하지 않는다.
                if self.core.session is not session:
                    break
                session.last_seen = self.core.clock()
                self.core.note_phone_seen(session.last_seen)
                try:
                    reply = json.loads(text)
                except Exception:
                    continue
                if isinstance(reply, dict):
                    # v0.2.0 — ui_diff 는 응답이 아닌 JSON-RPC notification(폰 → 브리지 푸시 · id 없음).
                    if reply.get("method") == "ui_diff" and "id" not in reply:
                        self.core.note_ui_diff(reply.get("params"))
                        continue
                    # v0.1.8 A12 — 승인 중간 응답·최종 결과(operation_id)를 기록하고 대기자에게 전달한다.
                    self.core.observe_phone_reply(reply)
        except WebSocketClosed:
            pass
        except Exception:
            pass
        finally:
            # 예외로 끝났을 때도 세션을 확실히 놓는다(v0.1.4) — 남으면 재연결이 "old_session_alive" 로 거부된다
            # v0.1.13 — 지금 살아 있는 세션이면 폰/네트워크가 끊은 것(client_closed)으로 사유를 남긴다.
            if session is not None:
                still_current = self.core.session is session and session.alive
                self.core.unregister_session(session.session_id, "client_closed" if still_current else None)
            try:
                writer.close()
            except Exception:
                pass

    async def _handle_http(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        """로컬 제어 API(127.0.0.1 전용). 터널 헤더·비루프백·토큰 오류는 전부 거부."""
        peer = writer.get_extra_info("peername")
        remote_host = str(peer[0]) if peer else None
        try:
            request_line = await asyncio.wait_for(reader.readline(), timeout=HANDSHAKE_TIMEOUT_SECONDS)
            if not request_line:
                writer.close(); return
            parts = request_line.decode("latin1").split()
            method, path = (parts[0], parts[1]) if len(parts) >= 2 else ("", "")
            parsed_url = urlparse(path)
            path_only = parsed_url.path
            query = parse_qs(parsed_url.query) if parsed_url.query else {}
            headers: Dict[str, str] = {}
            while True:
                line = await asyncio.wait_for(reader.readline(), timeout=HANDSHAKE_TIMEOUT_SECONDS)
                if line in (b"\r\n", b"\n", b""):
                    break
                k, _, v = line.decode("latin1").partition(":")
                headers[k.strip().lower()] = v.strip()
            try:
                length = int(headers.get("content-length", "0") or 0)
            except ValueError:
                length = -1
            if length < 0 or length > MAX_LOCAL_BODY_BYTES:
                await self._respond(writer, 400, {"error": "bad_content_length"})
                return
            body = await reader.readexactly(length) if length > 0 else b""
            token = headers.get("x-phone-agent-token")

            if not self.core.local_api_allowed(remote_host, headers.keys(), token):
                self.core.rejected_requests += 1
                await self._respond(writer, 403, {"error": "forbidden"})
                return

            if method == "GET" and path_only == "/operation":
                # v0.1.8 A12 — 승인 대기 작업의 최종 결과 조회(operation_id). 로컬 토큰 필수.
                op_id = (query.get("id") or [""])[0]
                op = self.core.operation_status(op_id) if op_id else None
                if op is None:
                    await self._respond(writer, 404, {"ok": False, "error": "unknown_operation"})
                else:
                    await self._respond(writer, 200, {
                        "ok": True,
                        "operation": {
                            "operation_id": op["operation_id"],
                            "command_id": op.get("command_id"),
                            "method": op.get("method", ""),
                            "state": op["state"],
                            "result": op.get("result"),
                        },
                    })
                return
            if method == "GET" and path_only == "/status":
                conn = self.core.connection_snapshot()
                sess_snap = self.core.session_snapshot()
                await self._respond(writer, 200, {
                    "ok": True,
                    "connected": conn["connected"],
                    "paired": bool(self.core.pairing.token_hash),
                    "host": BRIDGE_HOST,
                    # v0.1.13 — 정직한 연결 진단(마지막 수신 시각 · 끊김 사유) · 작업 세션
                    "connected_at": conn["connected_at"],
                    "last_seen_at": conn["last_seen_at"],
                    "last_disconnect_at": conn["last_disconnect_at"],
                    "disconnect_reason": conn["disconnect_reason"],
                    "session_active": sess_snap["active"],
                    "session_label": sess_snap["label"],
                    # v0.2.0 — 화면 이벤트 스트림(변화 diff) 요약
                    "ui_rev": self.core.ui_rev,
                    "ui_pkg": self.core.ui_pkg,
                    "ui_events": len(self.core.ui_events),
                })
                return
            if method == "GET" and path_only == "/events":
                # v0.2.0 — AccessiblityEvent 스트림(변화 diff) 롱폴. since(rev) 뒤의 ui_diff 를 최대 timeout_ms 동안 기다린다.
                since_raw = (query.get("since") or ["0"])[0]
                timeout_raw = (query.get("timeout_ms") or [str(EVENTS_DEFAULT_TIMEOUT_MS)])[0]
                try:
                    since = int(since_raw)
                except (TypeError, ValueError):
                    await self._respond(writer, 400, {"ok": False, "error": "invalid_since"}); return
                try:
                    timeout_ms = int(timeout_raw)
                except (TypeError, ValueError):
                    await self._respond(writer, 400, {"ok": False, "error": "invalid_timeout"}); return
                timeout_ms = max(0, min(timeout_ms, EVENTS_MAX_TIMEOUT_MS))
                # v0.2.4 PR-2 — X30: 입구에서 진행 스트림 소유를 묶고, 반환 직전 잠금·소유권·세션을 재확인한다.
                owner_sid, was_active = self.core.bind_progress_owner()
                timed_out, events = await self.core.wait_ui_event(since, timeout_ms)
                termination = self.core.ui_poll_termination(owner_sid, was_active)
                if termination is not None:
                    # 철회 — 내용 버퍼 폐기 · 종료 코드만(본문 0바이트).
                    self.core.discard_ui_buffer()
                    await self._respond(writer, 200, {
                        "ok": True,
                        "since": since,
                        "rev": self.core.ui_rev,
                        "timeout": False,
                        "terminated": True,
                        "termination": termination,
                        "events": [],
                        "count": 0,
                        "content_bytes": 0,
                    })
                    return
                await self._respond(writer, 200, {
                    "ok": True,
                    "since": since,
                    "rev": self.core.ui_rev,
                    "pkg": self.core.ui_pkg,
                    "timeout": timed_out,
                    "events": events,
                    "count": len(events),
                })
                return
            if method == "GET" and path_only == "/ui/state":
                # v0.2.0 — 최신 화면 diff 상태(rev · pkg · 마지막 이벤트) — 폰 명령 없음.
                await self._respond(writer, 200, {"ok": True, **self.core.ui_snapshot()})
                return
            if method == "GET" and path_only == "/app-map":
                # v0.2.0 — app-map 캐시 힌트 조회(에이전트 화면 식별용).
                pkg = (query.get("package") or [""])[0]
                hint = self.core.app_map_for(pkg or None)
                if hint is None:
                    await self._respond(writer, 404, {"ok": False, "error": "unknown_app_map"})
                else:
                    await self._respond(writer, 200, {"ok": True, "hint": hint})
                return
            if method == "POST" and path_only == "/app-map":
                # v0.2.0 — app-map(힌트 스키마 또는 phone-agent-app-map/v1) 등록 → `tree` 요청에 자동 힌트.
                if len(body) > APP_MAP_MAX_BYTES:
                    await self._respond(writer, 400, {"ok": False, "error": "app_map_too_large"}); return
                try:
                    map_obj = json.loads(body.decode("utf-8") or "{}")
                except Exception:
                    await self._respond(writer, 400, {"ok": False, "error": "invalid_app_map"}); return
                code, res = self.core.store_app_map(map_obj)
                await self._respond(writer, code, res)
                return
            if method == "GET" and path_only == "/session/status":
                # v0.1.13 — 작업 세션 상태(브리지 사본) + 정직한 연결 진단. 폰으로 명령을 보내지 않는다.
                await self._respond(writer, 200, {
                    "ok": True,
                    "paired": bool(self.core.pairing.token_hash),
                    "host": BRIDGE_HOST,
                    **self.core.connection_snapshot(),
                    "session": self.core.session_snapshot(),
                })
                return
            if method == "POST" and path_only in ("/session/start", "/session/end"):
                # v0.1.13 — 명시적 작업 세션 시작/종료 → 폰 RPC `session_start`/`session_end` 로 전달한다.
                #  body(선택): {"label": "당근 UI 탐색", "idle_timeout_ms": 60000} — /session/start 만
                try:
                    payload = json.loads(body.decode("utf-8") or "{}") if body else {}
                except Exception:
                    await self._respond(writer, 400, rpc_error("", -32700, "parse_error")); return
                if not isinstance(payload, dict):
                    await self._respond(writer, 400, rpc_error("", -32600, "invalid_request")); return
                name = "session_start" if path_only == "/session/start" else "session_end"
                params: Dict[str, Any] = {}
                if name == "session_start":
                    if "label" in payload:
                        params["label"] = payload.get("label")
                    if "idle_timeout_ms" in payload:
                        if not is_number(payload.get("idle_timeout_ms")):
                            await self._respond(writer, 400, rpc_error("", -32602, "invalid_idle_timeout")); return
                        params["idle_timeout_ms"] = payload.get("idle_timeout_ms")
                    # v0.2.0 — 세션 토글 고속 모드(세션 동안만 · 선택)
                    if "fast_mode" in payload:
                        if not isinstance(payload.get("fast_mode"), bool):
                            await self._respond(writer, 400, rpc_error("", -32602, "invalid_fast_mode")); return
                        params["fast_mode"] = payload.get("fast_mode")
                    # v0.2.4 PR-3 (X25 전반) — 전경 계약 passthrough: expected_package[] + on_foreground_escape="abort".
                    #  폰 V024Contract.parseSessionStart 와 같은 규칙 — 위반은 400 invalid_params · 명령 전송 0.
                    if "expected_package" in payload:
                        exp = payload.get("expected_package")
                        if (not isinstance(exp, list) or not exp
                                or any(not isinstance(p, str) or not p.strip() for p in exp)):
                            await self._respond(writer, 400, rpc_error("", -32602, "invalid_params")); return
                        if payload.get("on_foreground_escape") != "abort":
                            await self._respond(writer, 400, rpc_error("", -32602, "invalid_params")); return
                        params["expected_package"] = [p.strip() for p in exp]
                        params["on_foreground_escape"] = "abort"
                command_id = uuid.uuid4().hex
                status, res = self.core.submit_command(name, params, req_id=command_id)
                if status != 202:
                    await self._respond(writer, status, res); return
                await self._respond(writer, 202, {
                    "ok": True,
                    "accepted": True,
                    "id": command_id,
                    "method": name,
                    "session": self.core.session_snapshot(),
                    "connection": self.core.connection_snapshot(),
                    "response": res,
                })
                return
            if method == "POST" and path_only == "/pairing/new":
                # v0.1.7 A14 — **실행 중인 서버 인스턴스**가 1회용 페어 코드를 발급한다.
                #  (이전 README 는 별도 프로세스에서 --print-pairing 으로 코드를 만들라고 했지만,
                #   그 프로세스가 종료되며 코드도 사라져 실행 중 서버에는 전달되지 않았다.)
                code, exp = self.core.new_pair_code()
                fp = ""
                try:
                    fp = cert_fingerprint(self.cert_path)
                except Exception:
                    fp = ""
                uri = pairing_uri(BRIDGE_HOST, self.port, fp, code, exp)
                await self._respond(writer, 200, {
                    "ok": True,
                    "uri": uri,
                    "code": code,
                    "fingerprint": fp,
                    "expires_at": exp,
                    "ttl_seconds": PAIR_CODE_TTL_SECONDS,
                })
                return
            if method == "POST" and path_only == "/command":
                try:
                    payload = json.loads(body.decode("utf-8") or "{}")
                except Exception:
                    await self._respond(writer, 400, rpc_error("", -32700, "parse_error")); return
                if not isinstance(payload, dict):
                    await self._respond(writer, 400, rpc_error("", -32600, "invalid_request")); return
                raw_id = payload.get("id")
                if raw_id is not None and (not isinstance(raw_id, str) or not raw_id.strip() or len(raw_id) > 128):
                    await self._respond(writer, 400, rpc_error("", -32600, "invalid_id")); return
                name = payload.get("method")
                if not isinstance(name, str) or name not in SUPPORTED_METHODS:
                    await self._respond(writer, 400, rpc_error(raw_id or "", -32601, "method_not_found")); return
                params = payload.get("params")
                if params is not None and not isinstance(params, dict):
                    await self._respond(writer, 400, rpc_error(raw_id or "", -32602, "invalid_params")); return
                wait_seconds = payload.get("wait_seconds", 0)
                if not is_number(wait_seconds) or wait_seconds < 0:
                    await self._respond(writer, 400, rpc_error(raw_id or "", -32602, "invalid_wait")); return
                wait_seconds = min(float(wait_seconds), MAX_WAIT_SECONDS)
                command_id = raw_id or uuid.uuid4().hex
                fut = None
                if wait_seconds > 0:
                    fut = self.core.begin_wait(command_id, asyncio.get_running_loop())
                    if fut is None:
                        await self._respond(writer, 409, rpc_error(command_id, -32600, "duplicate_id"))
                        return
                elif self.core.has_pending(command_id):
                    # v0.1.7 A10 — 비대기(wait_seconds=0) 요청이라도 같은 id 로 이미 대기 중인 호출자가 있으면 거절한다.
                    #  (이전에는 cancel_wait 이 그 대기자를 지워 정상 응답을 잃었다.)
                    await self._respond(writer, 409, rpc_error(command_id, -32600, "duplicate_id"))
                    return
                status, res = self.core.submit_command(
                    name, params or {}, req_id=command_id, expires_at_ms=payload.get("expiresAtMs"),
                )
                if status != 202:
                    if fut is not None:
                        self.core.cancel_wait(command_id, fut)  # 내가 만든 대기만 정리(v0.1.7 A10)
                    await self._respond(writer, status, res)
                    return
                if fut is None:
                    await self._respond(writer, 202, res)
                    return
                try:
                    reply = await asyncio.wait_for(fut, timeout=wait_seconds)
                    err_code = reply.get("error", {}).get("code") if isinstance(reply, dict) and isinstance(reply.get("error"), dict) else None
                    if err_code == RPC_ERR_SEND_FAILED:
                        # v0.1.6 PA-b1 — 비동기 전송 실패로 깨운 대기자는 502 send_failed.
                        await self._respond(writer, 502, reply)
                    elif err_code == RPC_ERR_RESULT_UNKNOWN:
                        # v0.1.7 A18 — 세션 교체로 결과를 알 수 없게 된 대기자 → 504 result_unknown.
                        await self._respond(writer, 504, reply)
                    else:
                        await self._respond(writer, 200, reply)
                except asyncio.TimeoutError:
                    self.core.cancel_wait(command_id, fut)
                    await self._respond(writer, 504, rpc_error(command_id, RPC_ERR_RESULT_UNKNOWN, "result_unknown"))
                return
            await self._respond(writer, 404, {"error": "not_found"})
        except Exception:
            try:
                await self._respond(writer, 500, {"error": "internal"})
            except Exception:
                pass
        finally:
            try:
                writer.close()
            except Exception:
                pass

    @staticmethod
    async def _respond(writer: asyncio.StreamWriter, status: int, obj: Dict[str, Any]) -> None:
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        reason = {200: "OK", 202: "Accepted", 400: "Bad Request", 403: "Forbidden", 404: "Not Found", 409: "Conflict", 500: "Internal Server Error", 502: "Bad Gateway", 503: "Service Unavailable", 504: "Gateway Timeout"}.get(status, "OK")
        head = (
            f"HTTP/1.1 {status} {reason}\r\n"
            "Content-Type: application/json; charset=utf-8\r\n"
            f"Content-Length: {len(body)}\r\n"
            "Connection: close\r\n\r\n"
        ).encode("ascii")
        writer.write(head + body)
        try:
            await writer.drain()
        except Exception:
            pass


# ------------------------------------------------------------------ CLI
def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="phone-agent-bridge (Tailnet 전용 WSS + 127.0.0.1 로컬 API)")
    parser.add_argument("--state-dir", default="./state")
    parser.add_argument("--port", type=int, default=8443)
    parser.add_argument("--local-port", type=int, default=18765)
    parser.add_argument("--bind-host", default=None, help="Tailscale IPv4 (미지정 시 tailscale ip -4 자동)")
    parser.add_argument("--print-pairing", action="store_true", help="1회용 페어 코드·QR 문자열을 출력하고 종료")
    args = parser.parse_args(argv)

    state_dir = Path(args.state_dir)
    cert_path, key_path, fp = ensure_self_signed_cert(state_dir / "tls")
    core = BridgeCore(state_dir)

    if args.print_pairing:
        # v0.1.7 A14 — 이 프로세스는 출력 직후 종료되므로 여기서 만든 코드는 **실행 중인 서버에 전달되지 않는다**.
        #  예전 README 는 이 출력을 실제 페어링에 쓰라고 안내해 최초 연결이 실패했다.
        #  → 견본임을 명시하고 비영 코드(2)로 끝낸다.
        #  실제 코드: ① 서버 시작 시 stdout 으로 출력되는 URI(유효 120초)
        #             ② 실행 중 재발급: POST http://127.0.0.1:<local-port>/pairing/new (로컬 토큰 필요)
        code, exp = core.new_pair_code()
        print("[SAMPLE ONLY — 이 코드로는 실행 중인 브리지에 페어링되지 않습니다]", file=sys.stderr)
        print(pairing_uri(BRIDGE_HOST, args.port, fp, code, exp))
        print(f"fingerprint={fp}")
        print(f"expires_at={exp} (TTL {PAIR_CODE_TTL_SECONDS}s)")
        print("실제 페어 코드는 ① 브리지 서버를 실행하면 시작 시 출력되는 URI(유효 120초),", file=sys.stderr)
        print(f"  또는 ② 실행 중 새 코드: curl -s -X POST -H \"X-Phone-Agent-Token: <state/local_token>\" http://127.0.0.1:{args.local_port}/pairing/new", file=sys.stderr)
        return 2

    bind_host = args.bind_host or detect_tailscale_ipv4()
    if not bind_host or not is_allowed_bind_address(bind_host):
        print("시작 안 됨: Tailscale 인터페이스 주소를 찾지 못했습니다(약한 주소로 몰래 바인딩하지 않습니다).", file=sys.stderr)
        return 2

    server = BridgeServer(core, cert_path, key_path, bind_host, args.port, args.local_port)

    async def runner() -> None:
        await server.start()
        code, exp = core.new_pair_code()
        print(pairing_uri(BRIDGE_HOST, args.port, fp, code, exp))
        print(f"listening wss://{BRIDGE_HOST}:{args.port}{WS_PATH} (bind {bind_host}) · local http://127.0.0.1:{args.local_port}")
        try:
            await asyncio.Event().wait()
        finally:
            await server.stop()

    try:
        asyncio.run(runner())
    except KeyboardInterrupt:
        return 0
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
