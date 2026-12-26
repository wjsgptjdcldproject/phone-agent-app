"""phone-agent-exec 단위 테스트(표준 unittest).

실행: python3 -m unittest discover -s exec/tests -v
"""
import json
import os
import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import phone_agent_exec as pexec  # noqa: E402


class CallerGateTest(unittest.TestCase):
    def test_only_user_conversation_session_is_allowed(self):
        # 표식 없음 → 거부
        with self.assertRaises(pexec.ExecError):
            pexec.assert_caller_allowed({}, "")
        # 다른 값 → 거부
        with self.assertRaises(pexec.ExecError):
            pexec.assert_caller_allowed({pexec.CALLER_ENV: "webapp"}, "")
        # 허용 표식 + 금지 표식 없음 → 통과
        pexec.assert_caller_allowed({pexec.CALLER_ENV: pexec.ALLOWED_CALLER}, "")

    def test_chatroom_webapp_and_child_cli_are_rejected(self):
        env = {pexec.CALLER_ENV: pexec.ALLOWED_CALLER}
        # AI 단톡방 웹 서버 환경 표식
        with self.assertRaises(pexec.ExecError):
            pexec.assert_caller_allowed(dict(env, AI_CHATROOM_WEBAPP="1"), "")
        with self.assertRaises(pexec.ExecError):
            pexec.assert_caller_allowed(dict(env, CLOUDFLARE_TUNNEL="1"), "")
        # 부모 프로세스가 단톡방 웹 서버·터널이면 거부
        for parent in (
            "python3 webapp/server.py --port 8080",
            "python.exe C:\\pickle-work\\ai-chatroom\\chatroom.py",
            "cloudflared tunnel run",
        ):
            with self.assertRaises(pexec.ExecError):
                pexec.assert_caller_allowed(env, parent)
        # 대화 세션 부모(허용)
        pexec.assert_caller_allowed(env, "python3 chunbong_session.py")


class TokenAndEnvelopeTest(unittest.TestCase):
    def test_token_file_must_be_owner_only_256bit(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "local_token"
            token = "ab" * 32
            path.write_text(token, encoding="utf-8")
            os.chmod(path, 0o600)
            self.assertEqual(token, pexec.read_local_token(path))
            # 권한이 열려 있으면 거부
            os.chmod(path, 0o644)
            with self.assertRaises(pexec.ExecError):
                pexec.read_local_token(path)
            os.chmod(path, 0o600)
            # 형식 오류
            path.write_text("short", encoding="utf-8")
            with self.assertRaises(pexec.ExecError):
                pexec.read_local_token(path)
            with self.assertRaises(pexec.ExecError):
                pexec.read_local_token(Path(tmp) / "missing")

    def test_envelope_has_command_id_seq_expiry_and_no_shell(self):
        env = pexec.build_envelope("tap", {"x": 540, "y": 1200}, seq=7, now=1000.0, ttl_seconds=30)
        self.assertEqual("tap", env["method"])
        self.assertEqual(7, env["seq"])
        self.assertEqual(1030 * 1000, env["expiresAtMs"])
        self.assertEqual(32, len(env["commandId"]))
        self.assertEqual(32, len(env["id"]))
        self.assertNotEqual(env["commandId"], env["id"])
        with self.assertRaises(pexec.ExecError):
            pexec.build_envelope("shell", {}, seq=1)
        with self.assertRaises(pexec.ExecError):
            pexec.build_envelope("island", {}, seq=1)


class WindowsAclTest(unittest.TestCase):
    """v0.1.4 후속 — Windows(nt) 토큰 파일 권한 검사.

    실측(DESKTOP-PN4EJCQ · 2026-12-25): os.chmod(0o600) 후에도 st_mode 0o666 이라 POSIX 검사만으로는
    항상 'permissions too open' 으로 거부됐다 → icacls DACL 을 본다. 아래 샘플은 실제 icacls 출력(ASCII 부분).
    """

    PROFILE_DEFAULT = (
        "C:\\Users\\wjsgp\\AppData\\Local\\phone-agent-audit-probe\\local_token NT AUTHORITY\\SYSTEM:(I)(F)\n"
        "                                                                 BUILTIN\\Administrators:(I)(F)\n"
        "                                                                 DESKTOP-PN4EJCQ\\wjsgp:(I)(F)\n"
        "\n1 \uac1c\uc758 \ud30c\uc77c\uc744 \ucc98\ub9ac\ud588\uc2b5\ub2c8\ub2e4.\n"
    )
    TIGHTENED = (
        "C:\\Users\\wjsgp\\AppData\\Local\\phone-agent-audit-probe\\tight DESKTOP-PN4EJCQ\\wjsgp:(F)\n"
        "\n1 \uac1c\uc758 \ud30c\uc77c\uc744 \ucc98\ub9ac\ud588\uc2b5\ub2c8\ub2e4.\n"
    )
    OPEN_WORKDIR = (
        "C:\\pickle-work\\_win_tok_probe\\local_token BUILTIN\\Administrators:(I)(F)\n"
        "                                          NT AUTHORITY\\SYSTEM:(I)(F)\n"
        "                                          BUILTIN\\Users:(I)(RX)\n"
        "                                          NT AUTHORITY\\Authenticated Users:(I)(M)\n"
    )

    def test_parse_icacls_entries_reads_accounts_only(self):
        entries = pexec.parse_icacls_entries(self.PROFILE_DEFAULT)
        self.assertEqual(
            ["NT AUTHORITY\\SYSTEM", "BUILTIN\\Administrators", "DESKTOP-PN4EJCQ\\wjsgp"],
            [a for a, _ in entries],
        )
        # 경로는 계정으로 잡히지 않는다
        self.assertTrue(all("AppData" not in a for a, _ in entries))
        # 머리말·요약 줄만 있으면 엔트리 0
        self.assertEqual([], pexec.parse_icacls_entries("1 \uac1c\uc758 \ud30c\uc77c\uc744 \ucc98\ub9ac\ud588\uc2b5\ub2c8\ub2e4.\n"))
        self.assertEqual([], pexec.parse_icacls_entries(""))

    def test_windows_acl_private_allows_only_user_system_administrators(self):
        # %LOCALAPPDATA% 기본 상속 ACL = SYSTEM·Administrators·현재 사용자 → 통과
        self.assertTrue(pexec.windows_acl_is_private(pexec.parse_icacls_entries(self.PROFILE_DEFAULT), "wjsgp"))
        # icacls /inheritance:r /grant:r "user:F" 후 = 사용자 한 줄 → 통과
        self.assertTrue(pexec.windows_acl_is_private(pexec.parse_icacls_entries(self.TIGHTENED), "wjsgp"))
        # 사용자 이름 대소문자 무시
        self.assertTrue(pexec.windows_acl_is_private(pexec.parse_icacls_entries(self.PROFILE_DEFAULT), "WJSGP"))
        # C:\\pickle-work 같은 공유 경로 = Users·Authenticated Users 가 있으니 거부(fail-closed)
        self.assertFalse(pexec.windows_acl_is_private(pexec.parse_icacls_entries(self.OPEN_WORKDIR), "wjsgp"))
        # 다른 사용자 계정만 있는 경우 · ACE 없음 · 빈 사용자명 → 거부
        other = [("DESKTOP-PN4EJCQ\\someoneelse", "(F)")]
        self.assertFalse(pexec.windows_acl_is_private(other, "wjsgp"))
        self.assertFalse(pexec.windows_acl_is_private([], "wjsgp"))
        self.assertFalse(pexec.windows_acl_is_private(pexec.parse_icacls_entries(self.TIGHTENED), ""))
        self.assertFalse(pexec.windows_acl_is_private([("Everyone", "(F)")], "wjsgp"))
        # 전체 제어가 아닌 읽기 ACE 라도 허용 계정 밖이면 거부
        self.assertFalse(pexec.windows_acl_is_private([("BUILTIN\\Users", "(RX)")], "wjsgp"))

    def test_windows_acl_check_is_only_for_nt_and_posix_mode_still_enforced(self):
        # POSIX 경로는 종전 그대로(0600 만 통과) — 이 작업실(Linux)에서 회귀 확인
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "local_token"
            path.write_text("ab" * 32, encoding="utf-8")
            os.chmod(path, 0o600)
            self.assertEqual("ab" * 32, pexec.read_local_token(path))
            os.chmod(path, 0o640)
            with self.assertRaises(pexec.ExecError):
                pexec.read_local_token(path)


class MockBridge(BaseHTTPRequestHandler):
    seen_headers = []
    require_no_tunnel = True
    responded = {"ok": True}
    reply_id_override = None
    # v0.1.7 A19 — 응답 종류 선택: accepted(202) | result_ok(200) | result_fail(200) | rpc_error(200) | no_id(200) | not_verified(200)
    # v0.1.8 A12 — pending_confirm: 승인 대기 중간 응답(pending=true + operation_id)
    respond_kind = "accepted"
    # v0.1.8 A12 — GET /operation?id= 결과 선택: executed_ok | executed_unverified | pending | cancelled | unknown
    operation_kind = "executed_ok"
    operation_method = "tap"

    def log_message(self, *args):
        return

    def do_GET(self):
        if not self.path.startswith("/operation"):
            self.send_response(404); self.end_headers(); return
        if not self.headers.get("X-Phone-Agent-Token"):
            self.send_response(403); self.end_headers(); return
        op_id = self.path.split("id=")[1] if "id=" in self.path else ""
        kind = MockBridge.operation_kind

        def executed(verified, method="tap"):
            return {"jsonrpc": "2.0", "id": op_id, "result": {"ok": True, "verified": verified, "evidence": "postverify:ui_changed", "error": "", "state": "executed", "operation_id": op_id, "command_id": "cmd-1"}}

        if kind == "unknown":
            status, out = 404, {"ok": False, "error": "unknown_operation"}
        elif kind == "pending":
            status, out = 200, {"ok": True, "operation": {"operation_id": op_id, "command_id": "cmd-1", "method": "tap", "state": "pending_confirm", "result": {"jsonrpc": "2.0", "id": "cmd-1", "result": {"pending": True, "operation_id": op_id, "state": "pending_confirm"}}}}
        elif kind == "cancelled":
            status, out = 200, {"ok": True, "operation": {"operation_id": op_id, "command_id": "cmd-1", "method": "tap", "state": "cancelled", "result": {"jsonrpc": "2.0", "id": op_id, "result": {"ok": False, "verified": False, "evidence": "confirm_cancelled", "error": "confirm_cancelled", "state": "cancelled", "operation_id": op_id}}}}
        elif kind == "executed_unverified":
            status, out = 200, {"ok": True, "operation": {"operation_id": op_id, "command_id": "cmd-1", "method": MockBridge.operation_method, "state": "executed", "result": executed(False, MockBridge.operation_method)}}
        else:
            status, out = 200, {"ok": True, "operation": {"operation_id": op_id, "command_id": "cmd-1", "method": "tap", "state": "executed", "result": executed(True)}}
        payload = json.dumps(out).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_POST(self):
        MockBridge.seen_headers.append({k.lower(): v for k, v in self.headers.items()})
        length = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(length).decode("utf-8"))
        if self.path != "/command":
            self.send_response(404); self.end_headers(); return
        if pexec  and any(h in MockBridge.seen_headers[-1] for h in ("cf-connecting-ip", "cf-ray")):
            self.send_response(403); self.end_headers(); self.wfile.write(b'{"error":"forbidden"}'); return
        if not self.headers.get("X-Phone-Agent-Token"):
            self.send_response(403); self.end_headers(); return
        rid = MockBridge.reply_id_override or body["id"]
        kind = MockBridge.respond_kind
        if kind == "pending_confirm":
            # v0.1.8 A12 — 승인 대기 중간 응답: 원래 요청 id + operation_id(최종 결과는 이 id 로 따로).
            status, out = 200, {"jsonrpc": "2.0", "id": rid, "result": {"ok": False, "verified": False, "evidence": "confirm_required", "error": "confirm_needed", "pending": True, "state": "pending_confirm", "operation_id": "op-1234", "command_id": rid, "method": "tap", "expires_at_ms": 1766000000000}}
        elif kind == "result_ok":
            status, out = 200, {"jsonrpc": "2.0", "id": rid, "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
        elif kind == "not_verified":
            status, out = 200, {"jsonrpc": "2.0", "id": rid, "result": {"ok": True, "verified": False, "evidence": "gesture_completed", "error": ""}}
        elif kind == "result_fail":
            status, out = 200, {"jsonrpc": "2.0", "id": rid, "result": {"ok": False, "verified": False, "evidence": "", "error": "stopped"}}
        elif kind == "rpc_error":
            status, out = 200, {"jsonrpc": "2.0", "id": rid, "error": {"code": -32603, "message": "internal_error"}}
        elif kind == "no_id":
            status, out = 200, {"jsonrpc": "2.0", "result": {"ok": True, "verified": True}}
        else:
            status, out = 202, {"jsonrpc": "2.0", "id": rid, "result": {"accepted": True}}
        payload = json.dumps(out).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


class SendCommandTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), MockBridge)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def setUp(self):
        MockBridge.seen_headers.clear()
        MockBridge.reply_id_override = None
        MockBridge.respond_kind = "accepted"

    def test_wait_seconds_is_added_only_when_requested(self):
        env = pexec.build_envelope("tap", {"x": 1}, seq=1, now=1000.0, wait_seconds=8)
        self.assertEqual(8.0, env["wait_seconds"])
        self.assertEqual(1030 * 1000, env["expiresAtMs"])
        env2 = pexec.build_envelope("tap", {"x": 1}, seq=1, now=1000.0)
        self.assertNotIn("wait_seconds", env2)
        env3 = pexec.build_envelope("tap", {"x": 1}, seq=1, now=1000.0, wait_seconds=0)
        self.assertNotIn("wait_seconds", env3)

    def test_response_id_mismatch_is_treated_as_unknown(self):
        MockBridge.reply_id_override = "someone-elses-id"
        status, body = pexec.send_command(f"http://127.0.0.1:{self.port}", "ab" * 32, "tap", {"x": 10, "y": 20})
        self.assertEqual(0, status)
        self.assertEqual("response_mismatch", body["error"])
        MockBridge.reply_id_override = None
        status2, body2 = pexec.send_command(f"http://127.0.0.1:{self.port}", "ab" * 32, "tap", {"x": 10, "y": 20})
        self.assertEqual(202, status2)
        self.assertTrue(body2["result"]["accepted"])

    def test_exec_sends_no_tunnel_headers_and_no_proxy(self):
        os.environ["HTTP_PROXY"] = "http://203.0.113.9:3128"  # 환경 프록시가 있어도 무시해야 한다
        try:
            status, body = pexec.send_command(f"http://127.0.0.1:{self.port}", "ab" * 32, "tap", {"x": 10, "y": 20})
        finally:
            os.environ.pop("HTTP_PROXY", None)
        self.assertEqual(202, status)
        self.assertTrue(body["result"]["accepted"])
        headers = MockBridge.seen_headers[-1]
        self.assertNotIn("cf-connecting-ip", headers)
        self.assertNotIn("cf-ray", headers)
        self.assertEqual("ab" * 32, headers["x-phone-agent-token"])
        self.assertEqual("127.0.0.1", headers.get("host", "").split(":")[0])

    def test_result_unknown_is_not_resent(self):
        # 연결 실패(닫힌 포트) → 한 번만 시도하고 result_unknown 반환(재전송 0)
        status, body = pexec.send_command("http://127.0.0.1:1", "ab" * 32, "tap", {"x": 1, "y": 2}, timeout=1.0)
        self.assertEqual(0, status)
        self.assertEqual("result_unknown", body["error"])

    def test_forbidden_method_never_reaches_network(self):
        before = len(MockBridge.seen_headers)
        with self.assertRaises(pexec.ExecError):
            pexec.send_command(f"http://127.0.0.1:{self.port}", "ab" * 32, "shell", {"cmd": "id"})
        self.assertEqual(before, len(MockBridge.seen_headers))


class EvaluateResponseTest(unittest.TestCase):
    """v0.1.7 A19 — HTTP 200·202 여도 본문 오류·ok=false·미검증·id 누락이면 성공이 아니다."""

    EID = "cmd-eval-1"

    def test_202_is_accepted(self):
        parsed = {"jsonrpc": "2.0", "id": self.EID, "result": {"accepted": True, "seq": 1, "command_id": self.EID}}
        self.assertEqual((True, "accepted"), pexec.evaluate_response(202, parsed, self.EID))
        # accepted=false 는 접수 실패
        bad = {"jsonrpc": "2.0", "id": self.EID, "result": {"accepted": False}}
        self.assertEqual((False, "not_accepted"), pexec.evaluate_response(202, bad, self.EID))

    def test_200_success_requires_ok_and_verified_when_required(self):
        good = {"jsonrpc": "2.0", "id": self.EID, "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
        self.assertEqual((True, "ok"), pexec.evaluate_response(200, good, self.EID, require_verified=True))
        unverified = {"jsonrpc": "2.0", "id": self.EID, "result": {"ok": True, "verified": False, "evidence": "", "error": ""}}
        self.assertEqual((False, "not_verified"), pexec.evaluate_response(200, unverified, self.EID, require_verified=True))
        # 검증이 필요 없는 조회(tree 등)는 verified 없이도 ok=true 면 성공
        self.assertTrue(pexec.evaluate_response(200, unverified, self.EID, require_verified=False)[0])

    def test_200_rpc_error_or_ok_false_is_failure(self):
        rpc_err = {"jsonrpc": "2.0", "id": self.EID, "error": {"code": -32603, "message": "internal_error"}}
        self.assertEqual((False, "internal_error"), pexec.evaluate_response(200, rpc_err, self.EID))
        failed = {"jsonrpc": "2.0", "id": self.EID, "result": {"ok": False, "verified": False, "error": "stopped"}}
        self.assertEqual((False, "stopped"), pexec.evaluate_response(200, failed, self.EID, require_verified=True))
        missing_result = {"jsonrpc": "2.0", "id": self.EID}
        self.assertEqual((False, "missing_result"), pexec.evaluate_response(200, missing_result, self.EID))

    def test_id_missing_or_mismatch_or_non_object_fails(self):
        no_id = {"jsonrpc": "2.0", "result": {"ok": True, "verified": True}}
        self.assertEqual((False, "response_mismatch"), pexec.evaluate_response(200, no_id, self.EID))
        other = {"jsonrpc": "2.0", "id": "other", "result": {"ok": True, "verified": True}}
        self.assertEqual((False, "response_mismatch"), pexec.evaluate_response(200, other, self.EID))
        self.assertEqual((False, "invalid_response"), pexec.evaluate_response(200, "not json", self.EID))
        self.assertEqual((False, "invalid_response"), pexec.evaluate_response(200, None, self.EID))

    def test_non_success_http_status_and_network_errors_fail(self):
        self.assertEqual((False, "result_unknown"), pexec.evaluate_response(0, {"error": "result_unknown", "detail": "x"}, self.EID))
        send_failed = {"jsonrpc": "2.0", "id": self.EID, "error": {"code": -32001, "message": "send_failed"}}
        self.assertEqual((False, "send_failed"), pexec.evaluate_response(502, send_failed, self.EID))
        timeout = {"jsonrpc": "2.0", "id": self.EID, "error": {"code": -32003, "message": "result_unknown"}}
        self.assertEqual((False, "result_unknown"), pexec.evaluate_response(504, timeout, self.EID))


class MainExitCodeTest(unittest.TestCase):
    """v0.1.7 A19 — 실행기 종료 코드: 200 본문 오류·ok=false 면 비영(1), 접수(202)·성공(200 ok)이면 0."""

    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), MockBridge)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.tmp = tempfile.TemporaryDirectory()
        cls.token_file = Path(cls.tmp.name) / "local_token"
        cls.token_file.write_text("ab" * 32, encoding="utf-8")
        os.chmod(cls.token_file, 0o600)

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.tmp.cleanup()

    def setUp(self):
        MockBridge.reply_id_override = None
        MockBridge.respond_kind = "accepted"
        os.environ[pexec.CALLER_ENV] = pexec.ALLOWED_CALLER

    def tearDown(self):
        os.environ.pop(pexec.CALLER_ENV, None)

    def _run(self, method="tap"):
        import contextlib
        import io

        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            rc = pexec.main([
                method, "x=1", "y=2",
                "--base-url", f"http://127.0.0.1:{self.port}",
                "--token-file", str(self.token_file),
                "--wait", "1",
            ])
        return rc, json.loads(out.getvalue())

    def test_202_accepted_exits_zero(self):
        rc, out = self._run()
        self.assertEqual(0, rc)
        self.assertTrue(out["ok"])
        self.assertEqual("accepted", out["detail"])

    def test_200_ok_verified_exits_zero(self):
        MockBridge.respond_kind = "result_ok"
        rc, out = self._run()
        self.assertEqual(0, rc)
        self.assertEqual("ok", out["detail"])

    def test_200_rpc_error_exits_nonzero(self):
        MockBridge.respond_kind = "rpc_error"
        rc, out = self._run()
        self.assertEqual(1, rc)
        self.assertEqual("internal_error", out["detail"])

    def test_200_ok_false_exits_nonzero(self):
        MockBridge.respond_kind = "result_fail"
        rc, out = self._run()
        self.assertEqual(1, rc)
        self.assertEqual("stopped", out["detail"])

    def test_200_unverified_action_exits_nonzero(self):
        MockBridge.respond_kind = "not_verified"
        rc, out = self._run("tap")
        self.assertEqual(1, rc)
        self.assertEqual("not_verified", out["detail"])
        # 검증이 필요 없는 조회 메서드는 verified=false 여도 ok=true 면 성공
        rc2, out2 = self._run("tree")
        self.assertEqual(0, rc2)

    def test_200_missing_id_exits_nonzero(self):
        MockBridge.respond_kind = "no_id"
        rc, out = self._run()
        self.assertEqual(1, rc)
        self.assertEqual("response_mismatch", out["detail"])


class ConfirmOperationExecTest(unittest.TestCase):
    """v0.1.8 A12 — 승인 대기 중간 응답은 '확인 필요' 로 끝나고, 최종 결과는 operation_id 로 조회한다."""

    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), MockBridge)
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.tmp = tempfile.TemporaryDirectory()
        cls.token_file = Path(cls.tmp.name) / "local_token"
        cls.token_file.write_text("ab" * 32, encoding="utf-8")
        os.chmod(cls.token_file, 0o600)

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.tmp.cleanup()

    def setUp(self):
        MockBridge.respond_kind = "pending_confirm"
        MockBridge.operation_kind = "executed_ok"
        MockBridge.operation_method = "tap"
        os.environ[pexec.CALLER_ENV] = pexec.ALLOWED_CALLER

    def tearDown(self):
        os.environ.pop(pexec.CALLER_ENV, None)

    def _run(self, argv):
        import contextlib
        import io
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            rc = pexec.main(argv + ["--base-url", f"http://127.0.0.1:{self.port}", "--token-file", str(self.token_file)])
        return rc, json.loads(out.getvalue())

    # ---- 순수 판정
    def test_extract_operation_id_only_for_pending_result(self):
        pending = {"id": "cmd-1", "result": {"pending": True, "operation_id": "op-1"}}
        self.assertEqual("op-1", pexec.extract_operation_id(pending))
        self.assertIsNone(pexec.extract_operation_id({"id": "cmd-1", "result": {"ok": True}}))
        self.assertIsNone(pexec.extract_operation_id({"error": "x"}))
        self.assertIsNone(pexec.extract_operation_id("nope"))

    def test_evaluate_response_treats_pending_as_confirm_needed_not_success(self):
        parsed = {"jsonrpc": "2.0", "id": "cmd-1", "result": {"ok": False, "verified": False, "pending": True, "operation_id": "op-1", "error": "confirm_needed"}}
        ok, detail = pexec.evaluate_response(200, parsed, "cmd-1", require_verified=True)
        self.assertFalse(ok)
        self.assertEqual("confirm_needed", detail)

    def test_evaluate_operation_maps_states_to_exit_codes(self):
        def op(state, ok=True, verified=True, method="tap"):
            return {"ok": True, "operation": {"operation_id": "op-1", "method": method, "state": state, "result": {"jsonrpc": "2.0", "id": "op-1", "result": {"ok": ok, "verified": verified, "error": "" if ok else "gesture_timeout"}}}}
        self.assertEqual((0, "ok"), pexec.evaluate_operation(200, op("executed")))
        self.assertEqual((3, "pending_confirm"), pexec.evaluate_operation(200, op("pending_confirm")))
        self.assertEqual((1, "cancelled"), pexec.evaluate_operation(200, op("cancelled", ok=False, verified=False)))
        self.assertEqual((1, "rejected"), pexec.evaluate_operation(200, op("rejected", ok=False, verified=False)))
        self.assertEqual((1, "expired"), pexec.evaluate_operation(200, op("expired", ok=False, verified=False)))
        self.assertEqual((1, "stopped"), pexec.evaluate_operation(200, op("stopped", ok=False, verified=False)))
        # 실행됐지만 검증 필요 메서드(tap)에서 verified=false → 실패
        self.assertEqual((1, "not_verified"), pexec.evaluate_operation(200, op("executed", verified=False, method="tap")))
        # 검증이 필요 없는 조회 메서드(tree)는 verified=false 여도 성공
        self.assertEqual((0, "ok"), pexec.evaluate_operation(200, op("executed", verified=False, method="tree")))
        # 동작 자체 실패(ok=false)면 executed 여도 실패
        self.assertEqual((1, "gesture_timeout"), pexec.evaluate_operation(200, op("executed", ok=False, verified=False)))
        # 404·네트워크 오류
        self.assertEqual((1, "unknown_operation"), pexec.evaluate_operation(404, {"ok": False, "error": "unknown_operation"}))
        self.assertEqual((1, "result_unknown"), pexec.evaluate_operation(0, {"error": "result_unknown"}))

    # ---- CLI 종료 코드
    def test_pending_response_exits_one_and_prints_operation_id(self):
        rc, out = self._run(["tap", "x=1", "y=2", "--wait", "1"])
        self.assertEqual(1, rc)
        self.assertEqual("confirm_needed", out["detail"])
        self.assertEqual("op-1234", out["operation_id"])
        self.assertFalse(out["ok"])

    def test_operation_query_exit_codes(self):
        rc, out = self._run(["--operation", "op-1234"])
        self.assertEqual(0, rc)
        self.assertEqual("ok", out["detail"])
        self.assertEqual("executed", out["state"])
        self.assertEqual("op-1234", out["operation_id"])

        MockBridge.operation_kind = "pending"
        rc, out = self._run(["--operation", "op-1234"])
        self.assertEqual(3, rc)
        self.assertEqual("pending_confirm", out["detail"])

        MockBridge.operation_kind = "cancelled"
        rc, out = self._run(["--operation", "op-1234"])
        self.assertEqual(1, rc)
        self.assertEqual("cancelled", out["detail"])

        MockBridge.operation_kind = "executed_unverified"
        MockBridge.operation_method = "tap"
        rc, out = self._run(["--operation", "op-1234"])
        self.assertEqual(1, rc)
        self.assertEqual("not_verified", out["detail"])

        MockBridge.operation_kind = "unknown"
        rc, out = self._run(["--operation", "op-none"])
        self.assertEqual(1, rc)
        self.assertEqual("unknown_operation", out["detail"])


class SessionMethodTest(unittest.TestCase):
    """v0.1.13 — 작업 세션 메서드 3종 허용(기존 메서드·셸 금지 유지)."""

    def test_session_methods_are_supported_and_shell_still_rejected(self):
        for m in ("session_start", "session_end", "session_status"):
            self.assertIn(m, pexec.SUPPORTED_METHODS)
            params = {"label": "당근 UI 탐색"} if m == "session_start" else {}
            env = pexec.build_envelope(m, params, seq=1)
            self.assertEqual(m, env["method"])
            if m == "session_start":
                self.assertEqual("당근 UI 탐색", env["params"]["label"])
        with self.assertRaises(pexec.ExecError):
            pexec.build_envelope("shell", {}, seq=1)
        # 세션 시작·종료는 동작 검증(verified) 강제 대상이 아니다
        self.assertNotIn("session_start", pexec.VERIFY_REQUIRED_METHODS)
        self.assertNotIn("session_end", pexec.VERIFY_REQUIRED_METHODS)
        self.assertNotIn("session_status", pexec.VERIFY_REQUIRED_METHODS)

    def test_session_responses_pass_evaluate_response(self):
        ok = {"jsonrpc": "2.0", "id": "sid-1", "result": {"ok": True, "verified": True, "evidence": "session", "session_active": True}}
        self.assertEqual((True, "ok"), pexec.evaluate_response(200, ok, "sid-1", require_verified=False))
        acc = {"jsonrpc": "2.0", "id": "sid-1", "result": {"accepted": True}}
        self.assertEqual((True, "accepted"), pexec.evaluate_response(202, acc, "sid-1"))
        err = {"jsonrpc": "2.0", "id": "sid-1", "error": {"code": 4006, "message": "screen_off"}}
        self.assertEqual((False, "screen_off"), pexec.evaluate_response(200, err, "sid-1"))


class StreamMethodTest(unittest.TestCase):
    """v0.2.0 — 화면 이벤트 스트림(변화 diff 구독) 메서드 3종 허용 · 셸 금지 유지 · 검증 강제 대상 아님."""

    def test_stream_methods_are_supported_and_build_envelopes(self):
        for m in ("stream_start", "stream_stop", "stream_state"):
            self.assertIn(m, pexec.SUPPORTED_METHODS)
        env = pexec.build_envelope("stream_start", {"min_interval_ms": 120, "quiet_ms": 80, "max_per_sec": 8}, seq=7)
        self.assertEqual("stream_start", env["method"])
        self.assertEqual(120, env["params"]["min_interval_ms"])
        self.assertEqual(8, env["params"]["max_per_sec"])
        env2 = pexec.build_envelope("stream_stop", {}, seq=8)
        self.assertEqual("stream_stop", env2["method"])
        with self.assertRaises(pexec.ExecError):
            pexec.build_envelope("shell", {}, seq=1)
        for m in ("stream_start", "stream_stop", "stream_state"):
            self.assertNotIn(m, pexec.VERIFY_REQUIRED_METHODS)

    def test_stream_and_tree_responses_pass_evaluate_response(self):
        ok = {"jsonrpc": "2.0", "id": "st-1", "result": {"ok": True, "verified": True, "evidence": "stream_start", "active": True, "rev": 1}}
        self.assertEqual((True, "ok"), pexec.evaluate_response(200, ok, "st-1", require_verified=False))
        # tree 응답(텍스트 포함 · rev · needs_screenshot)
        tree = {"jsonrpc": "2.0", "id": "tr-1", "result": {"ok": True, "verified": True, "evidence": "tree", "rev": 3, "needs_screenshot": False}}
        self.assertEqual((True, "ok"), pexec.evaluate_response(200, tree, "tr-1", require_verified=False))


if __name__ == "__main__":
    unittest.main(verbosity=2)
