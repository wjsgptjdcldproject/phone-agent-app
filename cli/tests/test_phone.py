# -*- coding: utf-8 -*-
"""phone.py 고정 직통 CLI 단위 테스트 — 가짜 브리지(127.0.0.1 임시 포트)로 요청·출력·오류 코드를 검증한다."""
from __future__ import annotations

import base64
import contextlib
import io
import json
import os
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import phone  # noqa: E402


class FakeBridge:
    """브리지 로컬 API 흉내 — 마지막 요청과 응답을 기록한다."""

    def __init__(self):
        self.requests = []
        self.responses = {}   # (method, path) or path → (status, body)
        self.token = "t" * 64
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _handle(self, http_method):
                length = int(self.headers.get("Content-Length", "0") or 0)
                raw = self.rfile.read(length) if length else b""
                body = json.loads(raw.decode("utf-8")) if raw else None
                fake.requests.append({
                    "http": http_method, "path": self.path, "token": self.headers.get("X-Phone-Agent-Token"),
                    "body": body, "content_type": self.headers.get("Content-Type"),
                    "cf_id": self.headers.get("CF-Access-Client-Id"),
                    "cf_secret": self.headers.get("CF-Access-Client-Secret"),
                })
                key = self.path
                status, resp = fake.responses.get(key, (404, {"error": "not_found"}))
                data = json.dumps(resp, ensure_ascii=False).encode("utf-8")
                self.send_response(status)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                self._handle("GET")

            def do_POST(self):
                self._handle("POST")

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def url(self):
        return "http://127.0.0.1:%d" % self.port

    def close(self):
        self.server.shutdown()
        self.server.server_close()

    def last_command(self):
        return self.requests[-1]["body"]


def rpc_ok(cmd_id, result):
    return {"jsonrpc": "2.0", "id": cmd_id, "result": result}


def rpc_err(cmd_id, code, message, data=None):
    e = {"code": code, "message": message}
    if data is not None:
        e["data"] = data
    return {"jsonrpc": "2.0", "id": cmd_id, "error": e}


class PhoneCliTest(unittest.TestCase):

    def setUp(self):
        self.fb = FakeBridge()
        self.tmp = tempfile.TemporaryDirectory()
        self.token_file = Path(self.tmp.name) / "local_token"
        self.token_file.write_text(self.fb.token, encoding="utf-8")
        self.env = os.environ.copy()
        for k in (phone.TOKEN_ENV, phone.TOKEN_FILE_ENV, phone.URL_ENV, phone.ACCESS_ID_ENV, phone.ACCESS_SECRET_ENV):
            self.env.pop(k, None)
        self.env[phone.TOKEN_FILE_ENV] = str(self.token_file)
        self.env[phone.URL_ENV] = self.fb.url()
        self._old_env = os.environ.copy()
        os.environ.clear()
        os.environ.update(self.env)

    def tearDown(self):
        os.environ.clear()
        os.environ.update(self._old_env)
        self.fb.close()
        self.tmp.cleanup()

    def run_cli(self, argv):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            rc = phone.main(argv)
        return rc, out.getvalue(), err.getvalue()

    # ── status ───────────────────────────────────────────────────────
    def test_status_reads_bridge_status_and_session(self):
        self.fb.responses["/status"] = (200, {"ok": True, "connected": True, "paired": True, "host": "desk.ts.net",
                                              "session_active": False, "disconnect_reason": "client_closed", "ui_rev": 3, "ui_pkg": "com.pickle.client"})
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(0, rc)
        self.assertEqual("GET", self.fb.requests[-1]["http"])
        self.assertEqual(self.fb.token, self.fb.requests[-1]["token"])
        self.assertIn("connected=True", out)
        self.assertIn("session_active=False", out)
        # --session → /session/status
        self.fb.responses["/session/status"] = (200, {"ok": True, "connected": True, "session": {"active": True, "label": "작업", "idle_remaining_ms": 5000, "command_count": 2, "last_method": "tree"}})
        rc, out, _ = self.run_cli(["status", "--session"])
        self.assertEqual(0, rc)
        self.assertEqual("/session/status", self.fb.requests[-1]["path"])
        self.assertIn("active=True", out)

    # ── tree ─────────────────────────────────────────────────────────
    def test_tree_prints_compact_nodes(self):
        nodes = [
            {"i": 0, "pkg": "com.towneers.www", "cls": "android.widget.Button", "clickable": True, "editable": False, "bounds": [0, 127, 191, 330], "f": 1, "d": "뒤로가기"},
            {"i": 1, "pkg": "com.towneers.www", "cls": "android.widget.EditText", "clickable": True, "editable": True, "bounds": [228, 142, 1095, 315], "f": 19, "t": "노트북"},
        ]
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "tree", "nodes": json.dumps(nodes, ensure_ascii=False),
                                                           "truncated": False, "count": 2, "rev": 12, "package": "com.towneers.www", "needs_screenshot": False, "read_mode": "app_tree"}))
        rc, out, err = self.run_cli(["tree"])
        self.assertEqual(0, rc)
        body = self.fb.last_command()
        self.assertEqual("tree", body["method"])
        self.assertEqual({}, body["params"])
        self.assertGreater(body["wait_seconds"], 0)
        self.assertIn("tree · pkg=com.towneers.www · rev=12 · count=2", out)
        self.assertIn("i=1", out)
        self.assertIn("노트북", out)
        self.assertIn("[click,edit,focus]", out)

    # ── shot ─────────────────────────────────────────────────────────
    def test_shot_sends_maxwidth_quality_and_saves_jpeg(self):
        jpeg = b"\xff\xd8\xff\xe0FAKEJPEG"
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "screenshot", "mime": "image/jpeg",
                                                           "data": base64.b64encode(jpeg).decode("ascii"), "rev": 9, "frame_hash": "abcdef0123456789",
                                                           "max_width": 540, "quality": 60}))
        out_file = Path(self.tmp.name) / "s.jpg"
        rc, out, err = self.run_cli(["shot", "--w", "540", "--q", "60", "--out", str(out_file)])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("screenshot", body["method"])
        self.assertEqual({"maxWidth": 540, "quality": 60}, body["params"])
        self.assertEqual(jpeg, out_file.read_bytes())
        self.assertIn("screenshot 저장", out)
        self.assertIn("rev=9", out)

    def test_shot_unchanged_does_not_write_file(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "screenshot_unchanged", "unchanged": True,
                                                           "matched": "frame_hash", "rev": 9, "frame_hash": "abcdef0123456789"}))
        out_file = Path(self.tmp.name) / "s2.jpg"
        rc, out, _ = self.run_cli(["shot", "--if-none-match", "abcdef0123456789", "--out", str(out_file)])
        self.assertEqual(0, rc)
        self.assertFalse(out_file.exists())
        self.assertIn("unchanged", out)
        self.assertEqual("abcdef0123456789", self.fb.last_command()["params"]["if_none_match"])

    # ── tap ──────────────────────────────────────────────────────────
    def test_tap_builds_tap_node_params_with_role_and_exact(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "gesture+postverify", "error": "",
                                                           "selected_index": 5, "matched_by": "content_description_exact", "score": 250, "candidates": 1, "elapsed_ms": 231}))
        rc, out, err = self.run_cli(["tap", "--text", "노트북", "--role", "button", "--exact", "--id", "search-focusable-input", "--expected-rev", "12", "--no-fresh"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("tap_node", body["method"])
        self.assertEqual({"text": "노트북", "role": "button", "exact": True, "resourceId": "search-focusable-input", "expected_rev": 12, "fresh": False}, body["params"])
        self.assertIn("selected_index=5", out)
        self.assertIn("matched_by=content_description_exact", out)

    def test_tap_coordinates_uses_tap_method(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "gesture", "error": "", "elapsed_ms": 250}))
        rc, out, err = self.run_cli(["tap", "660", "410"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("tap", body["method"])
        self.assertEqual({"x": 660, "y": 410}, body["params"])

    def test_tap_without_target_is_usage_error(self):
        rc, out, err = self.run_cli(["tap"])
        self.assertEqual(2, rc)
        self.assertEqual(0, len(self.fb.requests))

    # ── v0.2.7 session · open · key · swipe ────────────────────────
    def test_session_start_one_line_with_packages_fast_idle(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "session", "session_active": True, "session_label": "인스타 점검",
                                                           "session_epoch": 3, "session_phase": "ACTIVE", "fast_mode": True, "session_expected_package": ["com.instagram.android"]}))
        rc, out, err = self.run_cli(["session", "--start", "--label", "인스타 점검", "--package", "com.instagram.android", "--fast", "--idle-ms", "90000"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("session_start", body["method"])
        self.assertEqual({"label": "인스타 점검", "idle_timeout_ms": 90000, "fast_mode": True,
                          "expected_package": ["com.instagram.android"], "on_foreground_escape": "abort"}, body["params"])
        self.assertIn("session_active=True", out)
        self.assertIn("session_epoch=3", out)

    def test_session_default_start_and_end_and_status(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "session", "session_active": True}))
        rc, out, err = self.run_cli(["session"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("session_start", body["method"])
        self.assertEqual({}, body["params"])
        rc, out, err = self.run_cli(["session", "--end"])
        self.assertEqual("session_end", self.fb.last_command()["method"])
        self.fb.responses["/session/status"] = (200, {"ok": True, "connected": True, "session": {"active": True, "label": "작업"}})
        rc, out, err = self.run_cli(["session", "--status"])
        self.assertEqual(0, rc)
        self.assertEqual("/session/status", self.fb.requests[-1]["path"])
        self.assertIn("active=True", out)

    def test_open_key_swipe_commands(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "gesture+postverify", "error": "", "elapsed_ms": 90}))
        rc, out, err = self.run_cli(["open", "com.instagram.android"])
        self.assertEqual(0, rc, err)
        self.assertEqual("open_app", self.fb.last_command()["method"])
        self.assertEqual({"package": "com.instagram.android"}, self.fb.last_command()["params"])
        rc, out, err = self.run_cli(["key", "back"])
        self.assertEqual("key", self.fb.last_command()["method"])
        self.assertEqual({"key": "back"}, self.fb.last_command()["params"])
        rc, out, err = self.run_cli(["key", "nope"])
        self.assertEqual(2, rc)
        rc, out, err = self.run_cli(["swipe", "720", "2400", "720", "600", "--ms", "250"])
        self.assertEqual(0, rc, err)
        self.assertEqual("swipe", self.fb.last_command()["method"])
        self.assertEqual({"x": 720, "y": 2400, "x2": 720, "y2": 600, "duration_ms": 250}, self.fb.last_command()["params"])
        rc, out, err = self.run_cli(["swipe", "1", "2"])
        self.assertEqual(2, rc)

    # ── type ─────────────────────────────────────────────────────────
    def test_type_sends_resource_id_and_clear(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "typed", "error": "",
                                                           "typed_into": {"i": 1, "bounds": [228, 142, 1095, 315], "before_text_len": 0},
                                                           "value_verified": True, "other_fields_unchanged": True, "field_role": "search_query", "elapsed_ms": 88}))
        rc, out, err = self.run_cli(["type", "--id", "search-focusable-input", "--text", "노트북", "--clear"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("type_text", body["method"])
        self.assertEqual({"text": "노트북", "resourceId": "search-focusable-input", "clear": True}, body["params"])
        self.assertIn("value_verified=True", out)
        self.assertIn("field_role=search_query", out)

    # ── wait ─────────────────────────────────────────────────────────
    def test_wait_text_and_idle_methods(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "wait_for_text", "matched": True, "matched_by": "text_partial",
                                                           "index": 4, "node": {"i": 4, "cls": "TextView", "b": [0, 0, 10, 10], "f": 0, "t": "검색 결과 3개"},
                                                           "package": "com.towneers.www", "reads": 2, "rev": 30, "elapsed_ms": 412}))
        rc, out, err = self.run_cli(["wait", "--text", "검색 결과", "--timeout-ms", "3000", "--package", "com.towneers.www"])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("wait_for_text", body["method"])
        self.assertEqual({"text": "검색 결과", "package": "com.towneers.www", "timeout_ms": 3000}, body["params"])
        self.assertIn("matched i=4", out)
        self.assertIn("검색 결과 3개", out)
        # wait_idle
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "wait_idle", "idle": True, "quiet_ms": 400,
                                                           "reads": 2, "changed": False, "rev": 30, "elapsed_ms": 455}))
        rc, out, _ = self.run_cli(["wait", "--idle", "--quiet-ms", "400", "--timeout-ms", "5000"])
        self.assertEqual(0, rc)
        body = self.fb.last_command()
        self.assertEqual("wait_idle", body["method"])
        self.assertEqual({"quiet_ms": 400, "timeout_ms": 5000}, body["params"])
        self.assertIn("idle=True", out)

    # ── batch ────────────────────────────────────────────────────────
    def test_batch_inline_steps_and_shorthand(self):
        steps = [{"method": "tap_node", "params": {"text": "노트북", "role": "button"}}, {"method": "wait_for_text", "params": {"text": "검색 결과"}}]
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "batch", "total": 2, "executed": 2,
                                                           "failed_step": None, "failed_step_id": None, "failed_method": None, "failed_code": None, "failed_error": None,
                                                           "steps": [{"i": 0, "method": "tap_node", "ok": True, "verified": True, "evidence": "ok"},
                                                                     {"i": 1, "method": "wait_for_text", "ok": True, "verified": True, "evidence": "wait_for_text"}],
                                                           "delta": {"changed": True, "before_count": 10, "after_count": 12, "added_count": 2, "removed_count": 0, "changed_count": 1,
                                                                     "added": [{"i": 10, "cls": "android.widget.TextView", "t": "검색 결과 3개"}], "removed": [], "changed_nodes": [], "truncated": False},
                                                           "rev": 31, "elapsed_ms": 1200}))
        rc, out, err = self.run_cli(["batch", "--steps", json.dumps(steps)])
        self.assertEqual(0, rc, err)
        body = self.fb.last_command()
        self.assertEqual("batch", body["method"])
        self.assertEqual(steps, body["params"]["steps"])
        self.assertIn("batch · OK", out)
        self.assertIn("delta · changed=True", out)
        self.assertIn("검색 결과 3개", out)
        # 단축형 — tap · wait · type · enter · idle
        rc, out, _ = self.run_cli(["batch", "--tap", "노트북", "--wait-text", "검색 결과", "--type", "노트북", "--type-id", "search-focusable-input", "--type-clear", "--enter", "--idle", "--timeout-ms", "15000"])
        self.assertEqual(0, rc)
        body = self.fb.last_command()
        self.assertEqual(15000, body["params"]["timeout_ms"])
        methods = [s["method"] for s in body["params"]["steps"]]
        self.assertEqual(["tap_node", "wait_for_text", "type_text", "key", "wait_idle"], methods)
        self.assertEqual("search-focusable-input", body["params"]["steps"][2]["params"]["resourceId"])
        self.assertTrue(body["params"]["steps"][2]["params"]["clear"])
        self.assertEqual("enter", body["params"]["steps"][3]["params"]["key"])

    def test_batch_file_and_failed_step_exit1(self):
        spec_file = Path(self.tmp.name) / "steps.json"
        spec_file.write_text(json.dumps({"timeout_ms": 9000, "on_error": "stop", "delta": True,
                                         "steps": [{"method": "type_into", "params": {"resourceId": "search-focusable-input", "text": "x", "clear": True}},
                                                   {"method": "ime_enter"}]}), encoding="utf-8")
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": False, "verified": False, "evidence": "batch", "total": 2, "executed": 1,
                                                           "failed_step": 0, "failed_step_id": None, "failed_method": "type_text", "failed_code": -32602, "failed_error": "node_not_found", "failed_data": None,
                                                           "steps": [{"i": 0, "method": "type_text", "ok": False, "verified": False, "code": -32602, "message": "node_not_found"}],
                                                           "delta": {"changed": False, "before_count": 3, "after_count": 3, "added_count": 0, "removed_count": 0, "changed_count": 0,
                                                                     "added": [], "removed": [], "changed_nodes": [], "truncated": False},
                                                           "rev": 31, "elapsed_ms": 300}))
        rc, out, err = self.run_cli(["batch", "--file", str(spec_file)])
        self.assertEqual(1, rc)
        body = self.fb.last_command()
        self.assertEqual(9000, body["params"]["timeout_ms"])
        self.assertEqual(["type_into", "ime_enter"], [s["method"] for s in body["params"]["steps"]])
        self.assertIn("batch · FAILED", out)
        self.assertIn("실패 지점: step=0", out)
        self.assertIn("-32602", err)
        self.assertIn("invalid_params", err)
        self.assertIn("node_not_found", err)
        self.assertIn("대상 노드 없음", err)

    # ── 오류 코드 표시 ───────────────────────────────────────────────
    def test_error_4005_shows_code_meaning_and_data(self):
        self.fb.responses["/command"] = (200, rpc_err("x", 4005, "hard_blocked"))
        rc, out, err = self.run_cli(["tree"])
        self.assertEqual(1, rc)
        self.assertIn("4005", err)
        self.assertIn("blocked_security", err)
        self.assertIn("hard_blocked", err)
        self.assertIn("보안 차단", err)
        self.assertIn("하드 차단", err)

    def test_error_4005_keyword_guard_shows_data_metadata(self):
        self.fb.responses["/command"] = (200, rpc_err("x", 4005, "keyword_guard",
                                                        {"reason": "keyword_guard", "keyword_category": "payment", "keyword_scope": "actionable",
                                                         "matched_condition": "keyword_in_action_label", "action": "tap"}))
        rc, out, err = self.run_cli(["tap", "--text", "결제하기"])
        self.assertEqual(1, rc)
        self.assertIn("keyword_guard", err)
        self.assertIn("keyword_category", err)
        self.assertIn("payment", err)

    def test_error_4012_foreground_escaped_shows_expected_actual(self):
        self.fb.responses["/command"] = (200, rpc_err("x", 4012, "foreground_escaped",
                                                        {"reason": "foreground_escaped", "expected": ["com.towneers.www"], "actual": "com.sec.android.app.launcher",
                                                         "at_step": "window_changed", "epoch_invalidated": True}))
        rc, out, err = self.run_cli(["tap", "--text", "노트북"])
        self.assertEqual(1, rc)
        self.assertIn("4012", err)
        self.assertIn("foreground_escaped", err)
        self.assertIn("전경 이탈", err)
        self.assertIn("com.sec.android.app.launcher", err)
        self.assertIn("epoch_invalidated", err)

    def test_wait_timeout_semantic_hint(self):
        self.fb.responses["/command"] = (200, rpc_err("x", 4004, "wait_timeout"))
        rc, out, err = self.run_cli(["wait", "--text", "없는 글자", "--timeout-ms", "50"])
        self.assertEqual(1, rc)
        self.assertIn("4004", err)
        self.assertIn("wait_timeout", err)
        self.assertIn("시간 초과", err)

    def test_http_503_phone_not_connected(self):
        self.fb.responses["/command"] = (503, rpc_err("x", -32000, "phone_not_connected"))
        rc, out, err = self.run_cli(["tree"])
        self.assertEqual(3, rc)
        self.assertIn("503", err)
        self.assertIn("phone_not_connected", err)
        self.assertIn("폰 미연결", err)

    def test_json_flag_prints_raw(self):
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "verified": True, "evidence": "tree", "nodes": "[]", "count": 0, "rev": 1, "package": "p"}))
        rc, out, _ = self.run_cli(["tree", "--json"])
        self.assertEqual(0, rc)
        parsed = json.loads(out)
        self.assertEqual("tree", parsed["method"])
        self.assertEqual(200, parsed["http_status"])
        self.assertEqual("tree", parsed["response"]["result"]["evidence"])

    # ── 설정 오류 ────────────────────────────────────────────────────
    def test_missing_token_file_exits_2(self):
        os.environ[phone.TOKEN_FILE_ENV] = str(Path(self.tmp.name) / "nope")
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(2, rc)
        self.assertIn("로컬 토큰", err)
        self.assertEqual(0, len(self.fb.requests))

    def test_token_env_used_and_no_proxy_headers(self):
        os.environ.pop(phone.TOKEN_FILE_ENV, None)
        os.environ[phone.TOKEN_ENV] = self.fb.token
        self.fb.responses["/status"] = (200, {"ok": True, "connected": True})
        rc, out, _ = self.run_cli(["status"])
        self.assertEqual(0, rc)
        self.assertEqual(self.fb.token, self.fb.requests[-1]["token"])

    def test_unreachable_bridge_exits_3(self):
        os.environ[phone.URL_ENV] = "http://127.0.0.1:1"
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(3, rc)
        self.assertIn("연결할 수 없습니다", err)

    # ── 터널(Cloudflare Access 서비스 토큰) 모드 ──────────────────────
    def test_tunnel_mode_uses_access_headers_without_local_token(self):
        # 0.0.0.0 은 루프백 판정 밖 → 원격 URL 경로 (테스트 서버는 127.0.0.1 바인딩으로 그대로 닿는다)
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        os.environ.pop(phone.TOKEN_FILE_ENV, None)
        os.environ.pop(phone.TOKEN_ENV, None)
        os.environ[phone.ACCESS_ID_ENV] = "id-123.access"
        os.environ[phone.ACCESS_SECRET_ENV] = "sec-456"
        self.fb.responses["/status"] = (200, {"ok": True, "connected": False})
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(0, rc, err)
        req = self.fb.requests[-1]
        self.assertEqual("id-123.access", req["cf_id"])
        self.assertEqual("sec-456", req["cf_secret"])
        self.assertIsNone(req["token"])

    def test_tunnel_mode_command_path_works(self):
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        os.environ.pop(phone.TOKEN_FILE_ENV, None)
        os.environ[phone.ACCESS_ID_ENV] = "id-123.access"
        os.environ[phone.ACCESS_SECRET_ENV] = "sec-456"
        self.fb.responses["/command"] = (200, rpc_ok("x", {"ok": True, "matched": "정확", "index": 2, "evidence": "text"}))
        rc, out, err = self.run_cli(["tap", "--text", "검색"])
        self.assertEqual(0, rc, err)
        req = self.fb.requests[-1]
        self.assertEqual("id-123.access", req["cf_id"])
        self.assertEqual("tap_node", req["body"]["method"])

    def test_tunnel_mode_missing_access_exits_2(self):
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(2, rc)
        self.assertIn("서비스 토큰", err)
        self.assertEqual(0, len(self.fb.requests))

    def test_tunnel_mode_half_access_exits_2(self):
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        os.environ[phone.ACCESS_ID_ENV] = "only-id"
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(2, rc)
        self.assertIn("한쪽만", err)

    def test_tunnel_mode_access_secret_file(self):
        sec_file = Path(self.tmp.name) / "access_secret"
        sec_file.write_text("file-secret\n", encoding="utf-8")
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        self.fb.responses["/status"] = (200, {"ok": True})
        rc, out, err = self.run_cli(["status", "--access-id", "file-id", "--access-secret-file", str(sec_file)])
        self.assertEqual(0, rc, err)
        req = self.fb.requests[-1]
        self.assertEqual("file-id", req["cf_id"])
        self.assertEqual("file-secret", req["cf_secret"])
        self.assertIsNone(req["token"])

    def test_local_mode_ignores_access_env(self):
        # 로컬 루프백 URL 이면 서비스 토큰 env 가 있어도 기존 로컬 토큰 모드 그대로
        os.environ[phone.ACCESS_ID_ENV] = "id-123.access"
        os.environ[phone.ACCESS_SECRET_ENV] = "sec-456"
        self.fb.responses["/status"] = (200, {"ok": True, "connected": True})
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(0, rc, err)
        req = self.fb.requests[-1]
        self.assertEqual(self.fb.token, req["token"])
        self.assertIsNone(req["cf_id"])

    def test_tunnel_mode_401_shows_access_hint(self):
        os.environ[phone.URL_ENV] = "http://0.0.0.0:%d" % self.fb.port
        os.environ.pop(phone.TOKEN_FILE_ENV, None)
        os.environ[phone.ACCESS_ID_ENV] = "id-123.access"
        os.environ[phone.ACCESS_SECRET_ENV] = "bad"
        self.fb.responses["/status"] = (401, {"error": "bad_signature", "message": "JWT 서명 불일치"})
        rc, out, err = self.run_cli(["status"])
        self.assertEqual(3, rc)
        self.assertIn("Access", err)


if __name__ == "__main__":
    unittest.main(verbosity=2)
