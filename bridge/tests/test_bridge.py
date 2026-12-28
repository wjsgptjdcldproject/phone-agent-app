"""phone-agent-bridge 코어 정책 단위 테스트(표준 unittest).

실행: python3 -m unittest discover -s bridge/tests -v
"""
import asyncio
import json
import os
import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import phone_agent_bridge as bridge  # noqa: E402


class FakeClock:
    def __init__(self):
        self.t = 1_000_000.0

    def __call__(self):
        return self.t

    def advance(self, seconds):
        self.t += seconds


class BridgeCoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)

    def tearDown(self):
        self.tmp.cleanup()

    # ---- 로컬 토큰·로컬 API 인증(터널 격리)
    def test_local_token_is_256bit_owner_only(self):
        token = self.core.local_token
        self.assertEqual(64, len(token))
        mode = os.stat(self.core.local_token_path).st_mode & 0o777
        self.assertEqual(0o600, mode)

    def test_local_api_rejects_tunnel_headers_and_non_loopback_and_wrong_token(self):
        token = self.core.local_token
        self.assertTrue(self.core.local_api_allowed("127.0.0.1", ["host", "content-type"], token))
        # Cloudflare 터널 헤더가 붙은 요청 → 거부 (단톡방 /api/send 지시 → 브리지 명령 0건)
        self.assertFalse(self.core.local_api_allowed("127.0.0.1", ["CF-Connecting-IP", "CF-Ray"], token))
        self.assertFalse(self.core.local_api_allowed("127.0.0.1", ["cf-connecting-ip"], token))
        # 비루프백(내 PC LAN·Tailnet 주소 포함) → 거부
        self.assertFalse(self.core.local_api_allowed("100.108.55.25", [], token))
        self.assertFalse(self.core.local_api_allowed("192.168.219.140", [], token))
        self.assertFalse(self.core.local_api_allowed(None, [], token))
        # 토큰 불일치·누락
        self.assertFalse(self.core.local_api_allowed("127.0.0.1", [], token + "0"))
        self.assertFalse(self.core.local_api_allowed("127.0.0.1", [], None))

    def test_command_not_queued_when_phone_not_connected(self):
        status, body = self.core.submit_command("tap", {"x": 1, "y": 2})
        self.assertEqual(503, status)
        self.assertEqual("phone_not_connected", body["error"]["message"])
        self.assertEqual(0, self.core.forwarded_commands)

    def test_unknown_method_and_shell_rejected(self):
        status, _ = self.core.submit_command("shell", {"cmd": "ls"})
        self.assertEqual(400, status)
        self.assertEqual(0, self.core.forwarded_commands)

    # ---- 페어링
    def test_pair_code_is_one_time_and_expires_after_120s(self):
        code, exp = self.core.new_pair_code()
        self.assertEqual(6, len(code))
        self.assertEqual(int(self.clock() + 120), exp)
        ok, reason = self.core.complete_pairing(code, "a" * 64, "Galaxy", "f" * 64)
        self.assertTrue(ok, reason)
        self.assertIsNotNone(self.core.pairing.token_hash)
        # 저장은 해시만 — 원문 토큰 없음
        saved = json.loads(self.core.pair_path.read_text(encoding="utf-8"))
        self.assertEqual(bridge.hash_token("a" * 64), saved["token_hash"])
        self.assertNotIn("a" * 64, self.core.pair_path.read_text(encoding="utf-8"))
        # 재사용 불가
        code2, _ = self.core.new_pair_code()
        ok2, reason2 = self.core.complete_pairing(code2, "b" * 64, "Galaxy", "f" * 64)
        self.assertFalse(ok2)
        self.assertEqual("already_paired", reason2)
        # TTL 만료
        core2 = bridge.BridgeCore(Path(self.tmp.name) / "second", clock=self.clock)
        code3, _ = core2.new_pair_code()
        self.clock.advance(121)
        ok3, reason3 = core2.complete_pairing(code3, "c" * 64, "Galaxy", "f" * 64)
        self.assertFalse(ok3)
        self.assertEqual("bad_pair_code", reason3)

    def test_bad_pair_code_burns_code(self):
        code, _ = self.core.new_pair_code()
        ok, reason = self.core.complete_pairing("WRONG1", "a" * 64, "Galaxy", "f" * 64)
        self.assertFalse(ok)
        self.assertEqual("bad_pair_code", reason)
        # 한 번 시도로 폐기
        ok2, _ = self.core.complete_pairing(code, "a" * 64, "Galaxy", "f" * 64)
        self.assertFalse(ok2)

    # ---- 단일 연결·재연결
    def _paired_core(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
        return self.core

    def test_single_authenticated_connection_and_same_device_reconnect(self):
        core = self._paired_core()
        sent = []
        ok, reason = core.register_session("cd" * 32, "Galaxy", sent.append)
        self.assertTrue(ok, reason)
        first = core.session
        # 다른 기기 토큰 → 거부(busy), 실패 카운트 미산입
        ok2, reason2 = core.register_session("cf" * 32, "Other", sent.append)
        self.assertFalse(ok2)
        self.assertEqual("bad_token", reason2)  # 토큰이 다르면 토큰 인증 실패
        # 같은 기기 재연결: 옛 세션이 살아 있으면 거부
        ok3, reason3 = core.register_session("cd" * 32, "Galaxy", sent.append, old_alive_probe=lambda: True)
        self.assertFalse(ok3)
        self.assertEqual("old_session_alive", reason3)
        self.assertIs(core.session, first)
        # 옛 세션이 죽었으면(≤2초 무응답) 교체
        ok4, reason4 = core.register_session("cd" * 32, "Galaxy", sent.append, old_alive_probe=lambda: False)
        self.assertTrue(ok4, reason4)
        self.assertIsNot(core.session, first)
        self.assertFalse(first.alive)

    def test_auth_lockout_counts_only_token_failures(self):
        core = self._paired_core()
        # 중복 연결 거부·네트워크 오류는 집계하지 않는다
        for _ in range(50):
            core.record_non_auth_rejection()
        self.assertFalse(core.auth_locked())
        for i in range(4):
            self.assertFalse(core.verify_phone_token("wrong"))
            self.assertFalse(core.auth_locked())
        self.assertFalse(core.verify_phone_token("wrong"))  # 5번째
        self.assertTrue(core.auth_locked())
        self.assertAlmostEqual(300.0, core.auth_lock_remaining(), delta=0.01)
        # 잠금 중에는 올바른 토큰도 거부
        self.assertFalse(core.verify_phone_token("cd" * 32))
        # 5분 뒤 해제 → 정상 토큰 통과
        self.clock.advance(300)
        self.assertFalse(core.auth_locked())
        self.assertTrue(core.verify_phone_token("cd" * 32))
        # 60초 창 밖 실패는 누적되지 않는다
        core2 = bridge.BridgeCore(Path(self.tmp.name) / "gate2", clock=self.clock)
        code, _ = core2.new_pair_code()
        core2.complete_pairing(code, "ce" * 32, "Galaxy", "f" * 64)
        for _ in range(4):
            core2.verify_phone_token("wrong")
            self.clock.advance(20)
        core2.verify_phone_token("wrong")
        self.assertFalse(core2.auth_locked())

    def test_command_forwarded_only_when_connected_and_no_resend(self):
        core = self._paired_core()
        sent = []
        ok, _ = core.register_session("cd" * 32, "Galaxy", sent.append)
        self.assertTrue(ok)
        status, body = core.submit_command("tap", {"x": 540, "y": 1200})
        self.assertEqual(202, status)
        self.assertEqual(1, len(sent))
        envelope = json.loads(sent[0])
        self.assertEqual("tap", envelope["method"])
        self.assertEqual(540, envelope["params"]["x"])
        self.assertEqual(1, envelope["params"]["_seq"])
        self.assertIn("_expires_at_ms", envelope["params"])
        # 결과 불명(전송 예외) → 자동 재전송 없음
        def boom(_):
            raise ConnectionError("socket gone")
        core.session.sender = boom
        status2, _ = core.submit_command("tap", {"x": 1, "y": 1})
        self.assertEqual(502, status2)
        self.assertEqual(2, core.forwarded_commands)  # 두 번째 시도 1회뿐, 재전송 0
        # 연결 죽으면 다음 명령은 503(큐 없음)
        status3, _ = core.submit_command("tap", {"x": 1, "y": 1})
        self.assertEqual(503, status3)
        self.assertEqual(2, core.forwarded_commands)

    def test_audit_log_records_command_id_and_result_only(self):
        core = self._paired_core()
        core.register_session("cd" * 32, "Galaxy", lambda _: None)
        # 무작위 uuid command_id 가 우연히 "540" 을 포함하면 간헐 실패하므로 고정 req_id 를 쓴다(v0.1.3 CI 안정화).
        core.submit_command("tap", {"x": 540, "y": 1200}, req_id="auditreq0001")
        lines = core.audit_path.read_text(encoding="utf-8").strip().splitlines()
        self.assertEqual(1, len(lines))
        entry = json.loads(lines[0])
        self.assertEqual({"ts", "command_id", "method", "result", "detail"}, set(entry.keys()))
        self.assertEqual("auditreq0001", entry["command_id"])
        self.assertEqual("tap", entry["method"])
        self.assertEqual("forwarded", entry["result"])
        self.assertEqual("", entry["detail"])
        self.assertNotIn("540", json.dumps(entry))  # 좌표·화면 내용 미저장
        self.assertNotIn("1200", json.dumps(entry))

    # ------------------------------------------------------------ v0.1.4 프로토콜·오류 응답·타임아웃
    def test_submit_command_enforces_exec_expiry_and_validates_params(self):
        core = self._paired_core()
        sent = []
        core.register_session("cd" * 32, "Galaxy", sent.append)
        # params 가 객체가 아니면 400 -32602, 전송 0
        status, body = core.submit_command("tap", ["x", 1])
        self.assertEqual(400, status)
        self.assertEqual(-32602, body["error"]["code"])
        self.assertEqual(0, core.forwarded_commands)
        # 이미 지난 실행기 마감(expiresAtMs) → 400 command_expired, 전송 0
        status, body = core.submit_command("tap", {"x": 1, "y": 2}, expires_at_ms=(self.clock() - 1) * 1000)
        self.assertEqual(400, status)
        self.assertEqual(bridge.RPC_ERR_COMMAND_EXPIRED, body["error"]["code"])
        self.assertEqual("command_expired", body["error"]["message"])
        self.assertEqual(0, core.forwarded_commands)
        # 형식 오류
        status, body = core.submit_command("tap", {"x": 1}, expires_at_ms="soon")
        self.assertEqual(400, status)
        self.assertEqual(-32602, body["error"]["code"])
        status, body = core.submit_command("tap", {"x": 1}, req_id="   ")
        self.assertEqual(400, status)
        self.assertEqual(-32600, body["error"]["code"])
        # 실행기 마감이 브리지 TTL(30초)보다 이르면 그 시각을 쓴다
        exp = self.clock() + 5
        status, _ = core.submit_command("tap", {"x": 1, "y": 2}, req_id="cmd-exp-1", expires_at_ms=exp * 1000)
        self.assertEqual(202, status)
        env = json.loads(sent[-1])
        self.assertEqual(int(exp * 1000), env["params"]["_expires_at_ms"])
        self.assertEqual("cmd-exp-1", env["params"]["_command_id"])
        # 더 긴 마감은 브리지 TTL 30초로 캡
        now = self.clock()
        status, _ = core.submit_command("tap", {"x": 1, "y": 2}, expires_at_ms=(now + 3600) * 1000)
        self.assertEqual(202, status)
        env = json.loads(sent[-1])
        self.assertEqual(int((now + 30) * 1000), env["params"]["_expires_at_ms"])

    def test_complete_pairing_rejects_malformed_token_without_burning_code(self):
        code, _ = self.core.new_pair_code()
        ok, reason = self.core.complete_pairing(code, "zz", "Galaxy", "f" * 64)
        self.assertFalse(ok)
        self.assertEqual("bad_token_format", reason)
        self.assertIsNone(self.core.pairing.token_hash)
        self.assertTrue(bridge.is_valid_phone_token("ab" * 32))
        self.assertFalse(bridge.is_valid_phone_token("g" * 64))
        self.assertFalse(bridge.is_valid_phone_token("ab" * 31))
        # 형식이 틀린 토큰은 코드를 태우지 않는다 → 올바른 토큰으로 같은 코드 재시도 성공
        ok2, reason2 = self.core.complete_pairing(code, "a" * 64, "Galaxy", "f" * 64)
        self.assertTrue(ok2, reason2)

    def test_phone_reply_resolves_waiter_and_timeout_leaves_result_unknown(self):
        async def run():
            core = self._paired_core()
            core.register_session("cd" * 32, "Galaxy", lambda _: None)
            loop = asyncio.get_running_loop()
            fut = core.begin_wait("cmd-wait-1", loop)
            status, _ = core.submit_command("tap", {"x": 1, "y": 2}, req_id="cmd-wait-1")
            self.assertEqual(202, status)
            # 다른 id 응답은 무시
            self.assertFalse(core.deliver_phone_reply({"jsonrpc": "2.0", "id": "other", "result": {"ok": True}}))
            self.assertFalse(fut.done())
            reply = {"jsonrpc": "2.0", "id": "cmd-wait-1", "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
            self.assertTrue(core.deliver_phone_reply(reply))
            got = await asyncio.wait_for(fut, timeout=1.0)
            self.assertEqual("cmd-wait-1", got["id"])
            self.assertTrue(got["result"]["ok"])
            # 같은 응답이 또 와도 대기자가 없으면 False(중복 전달 0)
            self.assertFalse(core.deliver_phone_reply(reply))
            # 폰이 응답을 안 보내면 타임아웃 → result_unknown, 대기 맵에서 제거
            fut2 = core.begin_wait("cmd-wait-2", loop)
            core.submit_command("tap", {"x": 1, "y": 2}, req_id="cmd-wait-2")
            with self.assertRaises(asyncio.TimeoutError):
                await asyncio.wait_for(fut2, timeout=0.05)
            core.cancel_wait("cmd-wait-2")
            self.assertNotIn("cmd-wait-2", core._pending)
        asyncio.run(run())


class BridgePureFunctionsTest(unittest.TestCase):
    def test_bind_address_must_be_tailnet_only(self):
        self.assertTrue(bridge.is_allowed_bind_address("100.108.55.25"))
        for bad in ("0.0.0.0", "::", "", "*", "192.168.219.140", "127.0.0.1", "8.8.8.8", "100.63.0.1", "100.128.0.1"):
            self.assertFalse(bridge.is_allowed_bind_address(bad), bad)

    def test_tunnel_headers_case_insensitive(self):
        self.assertTrue(bridge.has_tunnel_headers(["CF-Connecting-IP"]))
        self.assertTrue(bridge.has_tunnel_headers(["cf-ray", "host"]))
        self.assertFalse(bridge.has_tunnel_headers(["host", "content-type"]))

    def test_pairing_uri_format_matches_phone_parser(self):
        uri = bridge.pairing_uri(bridge.BRIDGE_HOST, 8443, "AB" * 32, "ABC123", 1800000120)
        self.assertTrue(uri.startswith("phoneagent://pair?v=1&host="))
        self.assertIn("desktop-pn4ejcq.tail829baf.ts.net", uri)
        self.assertIn("port=8443", uri)
        self.assertIn("fp=" + "ab" * 32, uri)
        self.assertIn("code=ABC123", uri)
        self.assertIn("exp=1800000120", uri)

    def test_self_signed_cert_has_only_magicdns_san(self):
        with tempfile.TemporaryDirectory() as tmp:
            cert_path, key_path, fp = bridge.ensure_self_signed_cert(Path(tmp), bridge.BRIDGE_HOST)
            self.assertEqual(64, len(fp))
            self.assertEqual([bridge.BRIDGE_HOST], bridge.cert_san_names(cert_path))
            self.assertEqual(fp, bridge.cert_fingerprint(cert_path))
            mode = os.stat(key_path).st_mode & 0o777
            self.assertEqual(0o600, mode)
            # 두 번째 호출은 기존 인증서 재사용(지문 동일)
            _, _, fp2 = bridge.ensure_self_signed_cert(Path(tmp), bridge.BRIDGE_HOST)
            self.assertEqual(fp, fp2)

    def test_websocket_accept_key_rfc6455_example(self):
        # RFC 6455 예제: "dGhlIHNhbXBsZSBub25jZQ==" → "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
        self.assertEqual("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", bridge.MinimalWebSocket.accept_key("dGhlIHNhbXBsZSBub25jZQ=="))


class BridgeHardeningTest(unittest.TestCase):
    """v0.1.4 후속 — id 형식·중복 대기·잘린 WebSocket 프레임·Windows ACL 명령."""

    def test_rpc_id_must_be_non_blank_string_within_128(self):
        self.assertTrue(bridge.is_valid_rpc_id("hello-1"))
        self.assertTrue(bridge.is_valid_rpc_id("c" * 128))
        for bad in (None, "", "   ", 1, [], {}, "c" * 129):
            self.assertFalse(bridge.is_valid_rpc_id(bad), repr(bad))

    def test_windows_tighten_command_uses_icacls_inheritance_remove(self):
        cmd = bridge.windows_acl_tighten_command(Path(r"C:\Users\wjsgp\AppData\Local\phone-agent-bridge\local_token"), "wjsgp")
        self.assertEqual("icacls", cmd[0])
        self.assertIn("/inheritance:r", cmd)
        self.assertIn("/grant:r", cmd)
        self.assertEqual("wjsgp:F", cmd[-1])

    def test_truncated_websocket_frame_ends_recv_text_instead_of_raising(self):
        async def run():
            # 헤더는 텍스트 5바이트라고 하는데 2바이트만 오고 EOF → IncompleteReadError 가 새면 recv_text 가 터졌다
            reader = asyncio.StreamReader()
            reader.feed_data(bytes([0x81, 0x05]) + b"ab")
            reader.feed_eof()

            class DummyWriter:
                def write(self, data):
                    pass

                async def drain(self):
                    pass

                def close(self):
                    pass

            ws = bridge.MinimalWebSocket(reader, DummyWriter())
            self.assertIsNone(await ws.recv_text(timeout=1.0))

            # 정상 프레임은 그대로 읽는다(회귀 확인)
            reader2 = asyncio.StreamReader()
            reader2.feed_data(bytes([0x81, 0x02]) + b"hi")
            reader2.feed_eof()
            ws2 = bridge.MinimalWebSocket(reader2, DummyWriter())
            self.assertEqual("hi", await ws2.recv_text(timeout=1.0))

        asyncio.run(run())

    def test_begin_wait_rejects_duplicate_command_id(self):
        async def run():
            with tempfile.TemporaryDirectory() as tmp:
                core = bridge.BridgeCore(Path(tmp), clock=FakeClock())
                loop = asyncio.get_running_loop()
                f1 = core.begin_wait("dup-1", loop)
                self.assertIsNotNone(f1)
                self.assertIsNone(core.begin_wait("dup-1", loop))  # 덮어쓰지 않는다
                self.assertIs(core._pending["dup-1"], f1)
                core.cancel_wait("dup-1")
                self.assertIsNotNone(core.begin_wait("dup-1", loop))  # 해제 후에는 다시 가능

        asyncio.run(run())


class BridgeHttpApiTest(unittest.IsolatedAsyncioTestCase):
    """로컬 API(127.0.0.1) 실제 HTTP — 토큰·터널 헤더·1MiB 상한·오류 응답·wait/504.

    기존 테스트는 BridgeCore 정책만 봤고 `_handle_http` 경로(본문 상한·JSON-RPC 400·wait_seconds)는 공백이었다.
    """

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _raw(self, head: str, body: bytes = b"") -> tuple:
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        writer.write(head.encode("ascii") + b"\r\n\r\n" + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        status = int(head_b.split(b" ")[1])
        return status, json.loads(payload.decode("utf-8"))

    async def http(self, method: str, path: str, token=None, body: bytes = b"", extra=None):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        for k, v in (extra or {}).items():
            headers.append(f"{k}: {v}")
        return await self._raw(f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers), body)

    def _pair_and_connect(self, sent):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("cd" * 32, "Galaxy", sent.append)
        self.assertTrue(ok, reason)

    async def test_http_requires_loopback_token_and_no_tunnel_headers(self):
        # 토큰 없음 · 틀린 토큰 · 터널 헤더 → 403
        for kwargs in (
            dict(token=None),
            dict(token="0" * 64),
            dict(token=self.token, extra={"CF-Connecting-IP": "203.0.113.5"}),
            dict(token=self.token, extra={"cf-ray": "abc"}),
        ):
            status, body = await self.http("GET", "/status", **kwargs)
            self.assertEqual(403, status, kwargs)
            self.assertEqual("forbidden", body["error"])
        status, body = await self.http("GET", "/status", token=self.token)
        self.assertEqual(200, status)
        self.assertFalse(body["connected"])
        self.assertFalse(body["paired"])
        self.assertEqual(4, self.core.rejected_requests)

    async def test_http_body_over_one_mib_rejected(self):
        # 헤더만 보내고 본문을 안 보내도 서버는 Content-Length 만 보고 400 — 상한 덕에 메모리를 잡지 않는다
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = (
            "POST /command HTTP/1.1\r\nHost: 127.0.0.1\r\n"
            f"X-Phone-Agent-Token: {self.token}\r\nContent-Length: {1024 * 1024 + 1}\r\n\r\n"
        )
        writer.write(head.encode("ascii"))
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        self.assertIn(b" 400 ", raw.split(b"\r\n")[0])
        self.assertIn(b"bad_content_length", raw)
        self.assertEqual(0, self.core.forwarded_commands)

    async def test_http_jsonrpc_format_errors(self):
        # 잘못된 Content-Length · 깨진 JSON · 비객체 · 모르는 메서드 · params 비객체 · 잘못된 wait
        status, body = await self._raw(
            f"POST /command HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Phone-Agent-Token: {self.token}\r\nContent-Length: abc"
        )
        self.assertEqual(400, status)
        self.assertEqual("bad_content_length", body["error"])

        status, body = await self.http("POST", "/command", token=self.token, body=b"not json")
        self.assertEqual((400, -32700), (status, body["error"]["code"]))
        status, body = await self.http("POST", "/command", token=self.token, body=b"[1,2]")
        self.assertEqual((400, -32600), (status, body["error"]["code"]))
        status, body = await self.http("POST", "/command", token=self.token, body=json.dumps({"method": "shell"}).encode())
        self.assertEqual((400, -32601), (status, body["error"]["code"]))
        status, body = await self.http("POST", "/command", token=self.token, body=json.dumps({"method": "tap", "params": [1]}).encode())
        self.assertEqual((400, -32602), (status, body["error"]["code"]))
        status, body = await self.http("POST", "/command", token=self.token, body=json.dumps({"method": "tap", "wait_seconds": -1}).encode())
        self.assertEqual((400, -32602), (status, body["error"]["code"]))
        status, body = await self.http("POST", "/command", token=self.token, body=json.dumps({"method": "tap", "id": "  "}).encode())
        self.assertEqual((400, -32600), (status, body["error"]["code"]))
        # 404 경로
        status, body = await self.http("GET", "/nope", token=self.token)
        self.assertEqual((404, "not_found"), (status, body["error"]))
        self.assertEqual(0, self.core.forwarded_commands)

    async def test_http_command_without_phone_returns_503_no_queue(self):
        body = json.dumps({"id": "cmd-503", "method": "tap", "params": {"x": 1, "y": 2}}).encode()
        status, res = await self.http("POST", "/command", token=self.token, body=body)
        self.assertEqual(503, status)
        self.assertEqual("phone_not_connected", res["error"]["message"])
        self.assertEqual(0, self.core.forwarded_commands)

    async def test_http_wait_returns_phone_reply_and_rejects_duplicate_id(self):
        sent = []
        self._pair_and_connect(sent)
        # 1) wait_seconds=2 로 보내고 폰 응답을 시늉한다 → 200 + 폰 응답 그대로
        req = json.dumps({"id": "cmd-http-wait", "method": "tap", "params": {"x": 9, "y": 8}, "wait_seconds": 2}).encode()
        task = asyncio.create_task(self.http("POST", "/command", token=self.token, body=req))
        for _ in range(100):
            if sent:
                break
            await asyncio.sleep(0.01)
        self.assertEqual(1, len(sent))
        envelope = json.loads(sent[0])
        self.assertEqual("cmd-http-wait", envelope["id"])
        reply = {"jsonrpc": "2.0", "id": "cmd-http-wait", "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
        self.assertTrue(self.core.deliver_phone_reply(reply))
        status, res = await asyncio.wait_for(task, timeout=5)
        self.assertEqual(200, status)
        self.assertEqual("cmd-http-wait", res["id"])
        self.assertTrue(res["result"]["ok"])
        # 2) 같은 id 로 이미 대기 중이면 409 duplicate_id (덮어쓰지 않는다)
        fut = self.core.begin_wait("dup-wait", asyncio.get_running_loop())
        self.assertIsNotNone(fut)
        dup = json.dumps({"id": "dup-wait", "method": "tap", "params": {}, "wait_seconds": 1}).encode()
        status, res = await self.http("POST", "/command", token=self.token, body=dup)
        self.assertEqual(409, status)
        self.assertEqual("duplicate_id", res["error"]["message"])
        self.assertIs(self.core._pending["dup-wait"], fut)
        self.core.cancel_wait("dup-wait")

    async def test_http_wait_timeout_returns_504_result_unknown(self):
        sent = []
        self._pair_and_connect(sent)
        req = json.dumps({"id": "cmd-timeout", "method": "tap", "params": {}, "wait_seconds": 0.15}).encode()
        status, res = await self.http("POST", "/command", token=self.token, body=req)
        self.assertEqual(504, status)
        self.assertEqual(bridge.RPC_ERR_RESULT_UNKNOWN, res["error"]["code"])
        self.assertEqual("result_unknown", res["error"]["message"])
        self.assertNotIn("cmd-timeout", self.core._pending)  # 대기 맵 정리
        self.assertEqual(1, len(sent))  # 재전송 0

    async def test_http_wait_async_send_failure_returns_502_send_failed(self):
        # v0.1.6 PA-b1 — ws.send_text fire-and-forget 예외 수집: drain 실패 시 대기자를 504 타임아웃까지
        # 붙잡지 않고 502 send_failed 로 즉시 깨운다.
        async def failing_send(text):
            raise bridge.WebSocketClosed("drain failed")

        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("cd" * 32, "Galaxy", lambda text: asyncio.create_task(failing_send(text)))
        self.assertTrue(ok, reason)
        req = json.dumps({"id": "cmd-async-fail", "method": "tap", "params": {"x": 1, "y": 1}, "wait_seconds": 5}).encode()
        status, res = await asyncio.wait_for(self.http("POST", "/command", token=self.token, body=req), timeout=3)
        self.assertEqual(502, status)
        self.assertEqual(bridge.RPC_ERR_SEND_FAILED, res["error"]["code"])
        self.assertEqual("send_failed", res["error"]["message"])
        self.assertFalse(self.core.session.alive)
        self.assertNotIn("cmd-async-fail", self.core._pending)
        lines = [json.loads(l) for l in self.core.audit_path.read_text(encoding="utf-8").strip().splitlines()]
        self.assertIn("send_failed", [l["result"] for l in lines])
        # 세션이 죽었으니 다음 명령은 503(큐 없음 · 자동 재전송 없음)
        next_req = json.dumps({"id": "cmd-next", "method": "tap", "params": {}}).encode()
        status2, _res2 = await self.http("POST", "/command", token=self.token, body=next_req)
        self.assertEqual(503, status2)


class BridgeAsyncSendFailureTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.6 PA-b1 — fire-and-forget 전송 태스크의 예외 수집(대기자 없는 202 경로)."""

    async def test_async_send_exception_is_collected_without_waiter(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name))
            code, _ = core.new_pair_code()
            core.complete_pairing(code, "ef" * 32, "Galaxy", "f" * 64)

            async def failing_send(text):
                raise ConnectionResetError("drain failed")

            ok, reason = core.register_session("ef" * 32, "Galaxy", lambda text: asyncio.create_task(failing_send(text)))
            self.assertTrue(ok, reason)
            status, _body = core.submit_command("tap", {"x": 1, "y": 2}, req_id="async-no-wait")
            self.assertEqual(202, status)
            for _ in range(5):
                await asyncio.sleep(0)
            # 예외가 사라지지 않고 수집돼 세션 무효화 + 감사 로그 send_failed 가 남는다
            self.assertFalse(core.session.alive)
            lines = [json.loads(l) for l in core.audit_path.read_text(encoding="utf-8").strip().splitlines()]
            self.assertEqual(["forwarded", "send_failed"], [l["result"] for l in lines])
            self.assertEqual("async-no-wait", lines[-1]["command_id"])
            # 다음 명령은 503(자동 재전송·큐 없음)
            status2, _ = core.submit_command("tap", {"x": 1, "y": 2})
            self.assertEqual(503, status2)

            # 성공하는 비동기 전송은 조용히 통과하고 세션을 유지한다(회귀 방지)
            async def ok_send(text):
                return None

            ok2, reason2 = core.register_session("ef" * 32, "Galaxy", lambda text: asyncio.create_task(ok_send(text)))
            self.assertTrue(ok2, reason2)
            status3, _ = core.submit_command("tap", {"x": 1, "y": 2}, req_id="async-ok")
            self.assertEqual(202, status3)
            for _ in range(5):
                await asyncio.sleep(0)
            self.assertTrue(core.session.alive)
            lines = [json.loads(l) for l in core.audit_path.read_text(encoding="utf-8").strip().splitlines()]
            self.assertEqual("forwarded", lines[-1]["result"])
        finally:
            tmp.cleanup()


class BridgeWebSocketFlowTest(unittest.IsolatedAsyncioTestCase):
    """WSS 핸들러 실제 흐름(평문 스트림으로 대체) — hello 페어링·인증 응답 id·명령 봉투·폰 응답 전달."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        cert_path, key_path, _fp = bridge.ensure_self_signed_cert(Path(self.tmp.name) / "tls", bridge.BRIDGE_HOST)
        self.server = bridge.BridgeServer(self.core, cert_path, key_path, "100.108.55.25", 0, 0)
        self._orig_tailnet = bridge.is_tailnet_ipv4
        bridge.is_tailnet_ipv4 = lambda ip: True  # 루프백에서도 핸들러를 태우기 위한 테스트 한정 대체
        self.ws_srv = await asyncio.start_server(self.server._handle_ws, host="127.0.0.1", port=0)
        self.port = self.ws_srv.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        bridge.is_tailnet_ipv4 = self._orig_tailnet
        self.ws_srv.close()
        await self.ws_srv.wait_closed()
        self.tmp.cleanup()

    @staticmethod
    def _client_frame(text: str) -> bytes:
        data = text.encode("utf-8")
        mask = b"\x12\x34\x56\x78"
        n = len(data)
        if n < 126:
            head = bytes([0x81, 0x80 | n])
        elif n < 65536:
            head = bytes([0x81, 0x80 | 126]) + struct.pack(">H", n)
        else:
            head = bytes([0x81, 0x80 | 127]) + struct.pack(">Q", n)
        return head + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data))

    @staticmethod
    async def _server_frame(reader) -> tuple:
        head = await asyncio.wait_for(reader.readexactly(2), timeout=5)
        opcode = head[0] & 0x0F
        n = head[1] & 0x7F
        if n == 126:
            n = struct.unpack(">H", await reader.readexactly(2))[0]
        elif n == 127:
            n = struct.unpack(">Q", await reader.readexactly(8))[0]
        payload = await reader.readexactly(n)
        return opcode, payload

    async def _connect(self):
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        writer.write(
            b"GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
            b"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
        )
        await writer.drain()
        resp = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=5)
        self.assertIn(b"101 Switching Protocols", resp)
        return reader, writer

    async def test_hello_pairs_device_authenticates_and_relays_reply(self):
        code, _ = self.core.new_pair_code()
        reader, writer = await self._connect()
        try:
            hello = {
                "jsonrpc": "2.0", "id": "hello-1", "method": "hello",
                "params": {"version": 1, "token": "ab" * 32, "device": "Galaxy", "code": code},
            }
            writer.write(self._client_frame(json.dumps(hello)))
            await writer.drain()
            opcode, payload = await self._server_frame(reader)
            self.assertEqual(0x1, opcode)
            ack = json.loads(payload.decode("utf-8"))
            # 폰 HelloAck 이 알아보는 형식 — id == hello-1 · 성공 result(error 로 판단하지 않음)
            self.assertEqual("hello-1", ack["id"])
            self.assertTrue(ack["result"]["ok"])
            self.assertIsNone(ack.get("error"))
            self.assertTrue(self.core.pairing.token_hash)
            # 페어링 완료 — 다음 연결부터 hello id 로 인증된다
            # 명령 봉투 → 폰 응답 전달
            fut = self.core.begin_wait("ws-cmd-1", asyncio.get_running_loop())
            status, res = self.core.submit_command("tap", {"x": 1, "y": 2}, req_id="ws-cmd-1")
            self.assertEqual(202, status)
            opcode2, payload2 = await self._server_frame(reader)
            self.assertEqual(0x1, opcode2)
            env = json.loads(payload2.decode("utf-8"))
            self.assertEqual("ws-cmd-1", env["id"])
            self.assertEqual(1, env["params"]["_seq"])
            self.assertEqual("ws-cmd-1", env["params"]["_command_id"])
            self.assertIn("_expires_at_ms", env["params"])
            reply = {"jsonrpc": "2.0", "id": "ws-cmd-1", "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
            writer.write(self._client_frame(json.dumps(reply)))
            await writer.drain()
            got = await asyncio.wait_for(fut, timeout=5)
            self.assertEqual("ws-cmd-1", got["id"])
            self.assertTrue(got["result"]["ok"])
        finally:
            writer.close()
            await writer.wait_closed()

    async def test_hello_without_id_is_closed_4001(self):
        code, _ = self.core.new_pair_code()
        reader, writer = await self._connect()
        try:
            hello = {"jsonrpc": "2.0", "method": "hello", "params": {"token": "ab" * 32, "device": "Galaxy", "code": code}}
            writer.write(self._client_frame(json.dumps(hello)))
            await writer.drain()
            opcode, payload = await self._server_frame(reader)
            self.assertEqual(0x8, opcode)  # close 프레임
            self.assertEqual(4001, struct.unpack(">H", payload[:2])[0])
            self.assertIsNone(self.core.session)
            self.assertIsNone(self.core.pairing.token_hash)  # 페어링도 진행되지 않는다
        finally:
            writer.close()
            await writer.wait_closed()

    async def test_sender_rejects_oversized_frame_synchronously(self):
        # v0.1.6 PA-b1 — 프레임 상한(4MiB) 초과는 fire-and-forget 태스크가 아니라 sender 호출 시점에 즉시 예외
        # → submit_command 가 502 send_failed 로 응답한다.
        code, _ = self.core.new_pair_code()
        reader, writer = await self._connect()
        try:
            hello = {"jsonrpc": "2.0", "id": "hello-1", "method": "hello",
                     "params": {"version": 1, "token": "ab" * 32, "device": "Galaxy", "code": code}}
            writer.write(self._client_frame(json.dumps(hello)))
            await writer.drain()
            opcode, payload = await self._server_frame(reader)
            self.assertEqual(0x1, opcode)
            sender = self.core.session.sender
            with self.assertRaises(ConnectionError):
                sender("x" * (bridge.MAX_FRAME_BYTES + 1))
        finally:
            writer.close()
            await writer.wait_closed()

    async def test_command_when_phone_socket_closed_fails_send(self):
        sent = []
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, _ = self.core.register_session("ab" * 32, "Galaxy", sent.append)
        self.assertTrue(ok)
        # 닫힌 소켓을 시늉하는 sender — submit_command 가 502 send_failed 로 처리하고 세션을 놓는다
        class ClosedWs:
            closed = True

        ws = ClosedWs()

        def sender_task(text):
            if ws.closed:
                raise ConnectionError("websocket closed")
            sent.append(text)

        self.core.session.sender = sender_task
        status, body = self.core.submit_command("tap", {"x": 1, "y": 1}, req_id="closed-1")
        self.assertEqual(502, status)
        self.assertEqual(bridge.RPC_ERR_SEND_FAILED, body["error"]["code"])
        self.assertFalse(self.core.session.alive)


class BridgeWaiterOwnershipTest(unittest.TestCase):
    """v0.1.7 A10 — 대기 Future 소유권 확인(비대기 요청·시간 초과 정리가 다른 대기자를 지우지 않는다)."""

    def test_cancel_wait_only_removes_matching_future(self):
        async def run():
            with tempfile.TemporaryDirectory() as tmp:
                core = bridge.BridgeCore(Path(tmp), clock=FakeClock())
                loop = asyncio.get_running_loop()
                f1 = core.begin_wait("cw-1", loop)
                self.assertTrue(core.has_pending("cw-1"))
                core.cancel_wait("cw-1", object())  # 남의 Future → 유지
                self.assertIs(core._pending["cw-1"], f1)
                self.assertTrue(core.has_pending("cw-1"))
                core.cancel_wait("cw-1", f1)         # 내 Future → 제거
                self.assertNotIn("cw-1", core._pending)
                self.assertFalse(core.has_pending("cw-1"))
                self.assertFalse(core.has_pending("never"))

        asyncio.run(run())


class BridgeA10HttpTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.7 A10 — HTTP: 같은 id 의 비대기 요청이 기존 대기자를 제거하지 않고 409 로 거절된다."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("cd" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _post(self, body: dict) -> tuple:
        data = json.dumps(body).encode("utf-8")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = (
            "POST /command HTTP/1.1\r\nHost: 127.0.0.1\r\n"
            f"X-Phone-Agent-Token: {self.token}\r\nContent-Length: {len(data)}\r\n\r\n"
        )
        writer.write(head.encode("ascii") + data)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    async def test_non_wait_request_with_same_id_keeps_existing_waiter(self):
        fut = self.core.begin_wait("shared-id", asyncio.get_running_loop())
        self.assertIsNotNone(fut)
        status, res = await self._post({"id": "shared-id", "method": "tap", "params": {"x": 1, "y": 1}})
        self.assertEqual(409, status)
        self.assertEqual("duplicate_id", res["error"]["message"])
        self.assertIs(self.core._pending["shared-id"], fut)   # 대기자 유지(이전에는 cancel_wait 이 지웠다)
        self.assertEqual(0, len(self.sent))                    # 폰으로 보내지도 않았다
        reply = {"jsonrpc": "2.0", "id": "shared-id", "result": {"ok": True, "verified": True, "evidence": "gesture_completed", "error": ""}}
        self.assertTrue(self.core.deliver_phone_reply(reply))
        got = await asyncio.wait_for(fut, timeout=2)
        self.assertTrue(got["result"]["ok"])

    async def test_normal_non_wait_request_still_accepted(self):
        status, res = await self._post({"id": "plain-1", "method": "tap", "params": {"x": 1, "y": 1}})
        self.assertEqual(202, status)
        self.assertEqual("plain-1", res["id"])
        self.assertEqual(1, len(self.sent))


class BridgeA18HeartbeatTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.7 A18 — heartbeat 는 pong 수신을 실제 생존 증거로 본다(ping 송신 시각 갱신 금지)."""

    class FakeWs:
        def __init__(self):
            self.closed = False
            self.pings = []
            self.closes = []

        async def ping(self, payload=b"hb"):
            self.pings.append(payload)

        async def close(self, code=1000, reason=""):
            self.closes.append((code, reason))
            self.closed = True

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)

    async def asyncTearDown(self):
        self.tmp.cleanup()

    async def test_no_pong_drops_session_even_though_ping_was_sent(self):
        ws = self.FakeWs()
        ok, reason = self.core.register_session("cd" * 32, "Galaxy", lambda t: None)
        self.assertTrue(ok, reason)
        session = self.core.session
        session.ws = ws
        server = bridge.BridgeServer(
            self.core, Path(self.tmp.name) / "x.pem", Path(self.tmp.name) / "y.pem", "100.108.55.25", 8443,
            heartbeat_seconds=0.02, pong_timeout_seconds=0.05,
        )
        task = asyncio.create_task(server._heartbeat_loop())
        try:
            await asyncio.sleep(0.2)
            self.assertGreaterEqual(len(ws.pings), 1)        # ping 은 보냈다
            self.assertIsNone(self.core.session)              # 그러나 pong 이 없어 세션은 끊겼다
            self.assertFalse(session.alive)
            self.assertTrue(any(c == 4001 for c, _ in ws.closes))
        finally:
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    async def test_pong_matching_ping_keeps_session_alive_and_moves_last_seen(self):
        core = self.core
        ws = self.FakeWs()
        ok, reason = core.register_session("cd" * 32, "Galaxy", lambda t: None)
        self.assertTrue(ok, reason)
        session = core.session
        session.ws = ws

        async def ping_and_pong(payload=b"hb"):
            ws.pings.append(payload)
            asyncio.get_running_loop().call_later(0.005, lambda p=payload: core.record_pong(session, p))

        ws.ping = ping_and_pong  # type: ignore
        server = bridge.BridgeServer(
            core, Path(self.tmp.name) / "x.pem", Path(self.tmp.name) / "y.pem", "100.108.55.25", 8443,
            heartbeat_seconds=0.02, pong_timeout_seconds=0.05,
        )
        before = session.last_seen
        self.clock.advance(3)
        task = asyncio.create_task(server._heartbeat_loop())
        try:
            await asyncio.sleep(0.2)
            self.assertGreaterEqual(len(ws.pings), 1)
            self.assertIs(core.session, session)              # pong 을 받았으니 유지
            self.assertTrue(session.alive)
            self.assertGreater(session.last_seen, before)     # last_seen 은 pong 수신 시각으로만 움직인다
            self.assertIsNotNone(session.last_pong_at)
        finally:
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    def test_record_pong_ignores_replaced_session(self):
        async def run():
            with tempfile.TemporaryDirectory() as tmp:
                core = bridge.BridgeCore(Path(tmp), clock=FakeClock())
                code, _ = core.new_pair_code()
                core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
                ok, _ = core.register_session("cd" * 32, "Galaxy", lambda t: None)
                self.assertTrue(ok)
                old = core.session
                ok2, r2 = core.register_session("cd" * 32, "Galaxy", lambda t: None, old_alive_probe=lambda: False)
                self.assertTrue(ok2, r2)
                self.assertIsNot(core.session, old)
                frozen = old.last_seen
                core.record_pong(old, b"hb")   # 교체된 옛 세션의 pong 는 무시
                self.assertEqual(frozen, old.last_seen)
                self.assertIsNone(old.last_pong_token)
                # 현재 세션의 pong 는 기록된다
                core.record_pong(core.session, b"tok")
                self.assertEqual("tok", core.session.last_pong_token)

        asyncio.run(run())


class BridgeA18ReconnectProbeTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.7 A18 — 재연결 시 옛 세션에 탐침 ping → pong 이 와야 살아 있음으로 보고 새 연결을 거부한다."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        cert_path, key_path, _fp = bridge.ensure_self_signed_cert(Path(self.tmp.name) / "tls", bridge.BRIDGE_HOST)
        self.server = bridge.BridgeServer(self.core, cert_path, key_path, "100.108.55.25", 0, 0)
        self.server.reconnect_probe_timeout_seconds = 0.2
        self._orig_tailnet = bridge.is_tailnet_ipv4
        bridge.is_tailnet_ipv4 = lambda ip: True
        self.ws_srv = await asyncio.start_server(self.server._handle_ws, host="127.0.0.1", port=0)
        self.port = self.ws_srv.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        bridge.is_tailnet_ipv4 = self._orig_tailnet
        self.ws_srv.close()
        await self.ws_srv.wait_closed()
        self.tmp.cleanup()

    @staticmethod
    def _client_frame(text: str) -> bytes:
        data = text.encode("utf-8")
        mask = b"\x12\x34\x56\x78"
        n = len(data)
        head = bytes([0x81, 0x80 | n]) if n < 126 else bytes([0x81, 0x80 | 126]) + struct.pack(">H", n)
        return head + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data))

    @staticmethod
    def _client_control(opcode: int, payload: bytes) -> bytes:
        mask = b"\x21\x43\x65\x87"
        n = len(payload)
        return bytes([0x80 | opcode, 0x80 | n]) + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(payload))

    @staticmethod
    async def _server_frame(reader) -> tuple:
        head = await asyncio.wait_for(reader.readexactly(2), timeout=5)
        opcode = head[0] & 0x0F
        n = head[1] & 0x7F
        if n == 126:
            n = struct.unpack(">H", await reader.readexactly(2))[0]
        elif n == 127:
            n = struct.unpack(">Q", await reader.readexactly(8))[0]
        payload = await reader.readexactly(n)
        return opcode, payload

    async def _connect(self):
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        writer.write(
            b"GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
            b"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
        )
        await writer.drain()
        resp = await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=5)
        self.assertIn(b"101 Switching Protocols", resp)
        return reader, writer

    async def _hello(self, writer, code, token="ab" * 32):
        hello = {"jsonrpc": "2.0", "id": "hello-1", "method": "hello",
                 "params": {"version": 1, "token": token, "device": "Galaxy", "code": code}}
        writer.write(self._client_frame(json.dumps(hello)))
        await writer.drain()

    async def test_pong_answer_marks_old_session_alive_and_new_connection_is_refused(self):
        code, _ = self.core.new_pair_code()
        reader1, writer1 = await self._connect()
        reader2 = writer2 = None
        try:
            await self._hello(writer1, code)
            op, _ack = await self._server_frame(reader1)
            self.assertEqual(0x1, op)
            first = self.core.session
            self.assertIsNotNone(first)
            reader2, writer2 = await self._connect()
            await self._hello(writer2, code)
            # 옛 소켓에 탐침 ping 이 간다
            op1, p1 = await self._server_frame(reader1)
            self.assertEqual(0x9, op1)
            self.assertTrue(p1.startswith(b"probe-"))
            # 옛 연결이 같은 payload 의 pong 을 돌려주면 → 살아 있음 → 새 연결 4001 old_session_alive
            writer1.write(self._client_control(0xA, p1))
            await writer1.drain()
            op2, p2 = await self._server_frame(reader2)
            self.assertEqual(0x8, op2)
            self.assertEqual(4001, struct.unpack(">H", p2[:2])[0])
            self.assertIs(self.core.session, first)
        finally:
            for w in (writer2, writer1):
                if w is not None:
                    w.close()
                    await w.wait_closed()

    async def test_no_pong_replaces_old_session_and_closes_old_socket(self):
        code, _ = self.core.new_pair_code()
        reader1, writer1 = await self._connect()
        reader2 = writer2 = None
        try:
            await self._hello(writer1, code)
            op, _ack = await self._server_frame(reader1)
            self.assertEqual(0x1, op)
            first = self.core.session
            reader2, writer2 = await self._connect()
            await self._hello(writer2, code)
            op1, p1 = await self._server_frame(reader1)   # 탐침 ping — pong 을 주지 않는다
            self.assertEqual(0x9, op1)
            # 기한(0.2s) 뒤 교체 → 새 연결은 hello ack 를 받는다
            op2, payload2 = await self._server_frame(reader2)
            self.assertEqual(0x1, op2)
            ack = json.loads(payload2.decode("utf-8"))
            self.assertEqual("hello-1", ack["id"])
            self.assertIsNot(self.core.session, first)
            self.assertFalse(first.alive)
            # 옛 소켓은 닫힌다(교체 close 4001 replaced)
            op3, payload3 = await asyncio.wait_for(self._server_frame(reader1), timeout=5)
            self.assertEqual(0x8, op3)
            self.assertEqual(4001, struct.unpack(">H", payload3[:2])[0])
        finally:
            for w in (writer2, writer1):
                if w is not None:
                    w.close()
                    await w.wait_closed()

    async def test_replaced_session_waiters_fail_with_result_unknown(self):
        code, _ = self.core.new_pair_code()
        reader1, writer1 = await self._connect()
        reader2 = writer2 = None
        try:
            await self._hello(writer1, code)
            op, _ack = await self._server_frame(reader1)
            self.assertEqual(0x1, op)
            fut = self.core.begin_wait("inflight-1", asyncio.get_running_loop())
            status, _res = self.core.submit_command("tap", {"x": 1, "y": 1}, req_id="inflight-1")
            self.assertEqual(202, status)
            op_env, _env = await self._server_frame(reader1)   # 폰으로 간 명령 봉투
            self.assertEqual(0x1, op_env)
            reader2, writer2 = await self._connect()
            await self._hello(writer2, code)
            op1, _p1 = await self._server_frame(reader1)       # 탐침 ping, pong 없음
            self.assertEqual(0x9, op1)
            got = await asyncio.wait_for(fut, timeout=5)       # 옛 대기자는 결과 불명으로 깨운다
            self.assertEqual(bridge.RPC_ERR_RESULT_UNKNOWN, got["error"]["code"])
            self.assertEqual("session_replaced", got["error"]["message"])
            op2, _payload2 = await self._server_frame(reader2)
            self.assertEqual(0x1, op2)                          # 새 세션 hello ack
        finally:
            for w in (writer2, writer1):
                if w is not None:
                    w.close()
                    await w.wait_closed()


class BridgeA14PairingEndpointTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.7 A14 — 실행 중인 인스턴스가 POST /pairing/new 로 1회용 페어 코드를 발급한다."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        cert_path, key_path, fp = bridge.ensure_self_signed_cert(Path(self.tmp.name) / "tls", bridge.BRIDGE_HOST)
        self.fp = fp
        self.server = bridge.BridgeServer(self.core, cert_path, key_path, "100.108.55.25", 8443, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _post(self, path: str, token=None) -> tuple:
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        headers = ["Host: 127.0.0.1", "Content-Length: 0"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        writer.write((f"POST {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n").encode("ascii"))
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    async def test_pairing_new_issues_a_useful_code_from_the_running_instance(self):
        status, body = await self._post("/pairing/new", token=self.token)
        self.assertEqual(200, status)
        self.assertTrue(body["ok"])
        self.assertEqual(self.core.pair_code, body["code"])
        self.assertEqual(6, len(body["code"]))
        self.assertIn("phoneagent://pair?", body["uri"])
        self.assertIn("code=" + body["code"], body["uri"])
        self.assertIn("fp=" + self.fp, body["uri"])
        self.assertEqual(int(self.clock() + bridge.PAIR_CODE_TTL_SECONDS), body["expires_at"])
        # 이 코드는 지금 실행 중인 인스턴스의 상태로 실제 페어링된다(문서 순서: 서버 먼저 → 코드 발급)
        ok, reason = self.core.complete_pairing(body["code"], "ab" * 32, "Galaxy", self.fp)
        self.assertTrue(ok, reason)

    async def test_pairing_new_requires_local_token(self):
        status, body = await self._post("/pairing/new")
        self.assertEqual(403, status)
        status2, _ = await self._post("/pairing/new", token="0" * 64)
        self.assertEqual(403, status2)
        self.assertIsNone(self.core.pair_code)

    def test_print_pairing_cli_is_sample_only_and_exits_nonzero(self):
        import contextlib
        import io

        with tempfile.TemporaryDirectory() as tmp:
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = bridge.main(["--state-dir", str(Path(tmp) / "state"), "--print-pairing"])
            self.assertEqual(2, rc)  # 출력 전용 코드는 실행 중 서버에 전달되지 않는다 → 견본으로만 표시
            self.assertIn("SAMPLE ONLY", err.getvalue())
            self.assertIn("phoneagent://pair?", out.getvalue())
            self.assertIn("/pairing/new", err.getvalue())


class BridgeA12ConfirmOperationTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.8 A12 — 승인 대기 중간 응답(command id)과 최종 결과(operation_id)를 구분해 기록·조회한다."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "cd" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("cd" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _request(self, method: str, path: str, body: bytes = b"", token=None) -> tuple:
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        headers.append(f"X-Phone-Agent-Token: {token if token is not None else self.token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        writer.write((f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers)).encode("ascii") + b"\r\n\r\n" + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _pending_reply(self, command_id: str, op_id: str = "op-abc123", method: str = "tap") -> dict:
        return {
            "jsonrpc": "2.0", "id": command_id,
            "result": {
                "ok": False, "verified": False, "evidence": "confirm_required", "error": "confirm_needed",
                "pending": True, "state": "pending_confirm", "operation_id": op_id,
                "command_id": command_id, "method": method, "expires_at_ms": 1_766_000_000_000,
            },
        }

    def _final_reply(self, op_id: str, command_id: str, state: str = "executed", ok: bool = True, verified: bool = True, error: str = "") -> dict:
        return {
            "jsonrpc": "2.0", "id": op_id,
            "result": {
                "ok": ok, "verified": verified, "evidence": ("postverify:ui_changed" if state == "executed" else state),
                "error": error, "state": state, "operation_id": op_id, "command_id": command_id,
            },
        }

    # ---- 순수 판별
    def test_pending_operation_of_requires_pending_flag_and_distinct_operation_id(self):
        good = bridge.pending_operation_of(self._pending_reply("cmd-1"))
        self.assertEqual("op-abc123", good["operation_id"])
        self.assertEqual("cmd-1", good["command_id"])
        self.assertEqual("tap", good["method"])
        # pending 이 아니면 아님
        self.assertIsNone(bridge.pending_operation_of({"jsonrpc": "2.0", "id": "cmd-1", "result": {"ok": True}}))
        # operation_id 가 없거나 접두사가 다르면 아님
        bad = self._pending_reply("cmd-1")
        bad["result"]["operation_id"] = "cmd-1"   # 같은 id 재사용 금지
        self.assertIsNone(bridge.pending_operation_of(bad))
        bad["result"]["operation_id"] = "abc"
        self.assertIsNone(bridge.pending_operation_of(bad))
        self.assertIsNone(bridge.pending_operation_of("not a dict"))

    # ---- 코어 기록
    def test_pending_then_final_reply_updates_operation_state(self):
        self.assertEqual("pending", self.core.record_phone_reply(self._pending_reply("cmd-1")))
        op = self.core.operation_status("op-abc123")
        self.assertEqual("pending_confirm", op["state"])
        self.assertEqual("cmd-1", op["command_id"])
        # 최종 결과는 operation_id 를 id 로 온다 — 같은 command id 가 아니다.
        self.assertEqual("final", self.core.record_phone_reply(self._final_reply("op-abc123", "cmd-1")))
        op = self.core.operation_status("op-abc123")
        self.assertEqual("executed", op["state"])
        self.assertEqual("op-abc123", op["result"]["id"])
        self.assertTrue(op["result"]["result"]["ok"])
        self.assertEqual("op-abc123", op["result"]["result"]["operation_id"])
        # 모르는 id 는 None · 등록 안 된 최종 응답은 'none'
        self.assertIsNone(self.core.operation_status("op-nope"))
        self.assertEqual("none", self.core.record_phone_reply(self._final_reply("op-unknown", "cmd-x")))

    def test_cancel_expire_reject_states_are_recorded_as_final(self):
        for i, state in enumerate(("rejected", "cancelled", "expired", "stopped", "failed")):
            cmd = f"cmd-{i}"
            op_id = f"op-{i}"
            self.core.record_phone_reply(self._pending_reply(cmd, op_id=op_id))
            self.assertEqual("final", self.core.record_phone_reply(self._final_reply(op_id, cmd, state=state, ok=False, verified=False, error=state)))
            op = self.core.operation_status(op_id)
            self.assertEqual(state, op["state"])
            self.assertFalse(op["result"]["result"]["ok"])
            self.assertEqual(state, op["result"]["result"]["error"])

    def test_unrecognised_final_state_falls_back_to_failed(self):
        self.core.record_phone_reply(self._pending_reply("cmd-9", op_id="op-9"))
        reply = self._final_reply("op-9", "cmd-9")
        reply["result"]["state"] = "weird"
        self.assertEqual("final", self.core.record_phone_reply(reply))
        self.assertEqual("failed", self.core.operation_status("op-9")["state"])

    def test_pending_operation_expires_after_ttl(self):
        self.core.record_phone_reply(self._pending_reply("cmd-1"))
        self.assertEqual("pending_confirm", self.core.operation_status("op-abc123")["state"])
        self.clock.advance(bridge.OPERATION_TTL_SECONDS + 1.0)
        op = self.core.operation_status("op-abc123")
        self.assertEqual("expired", op["state"])
        self.assertEqual("confirm_expired", op["result"]["result"]["error"])

    def test_observe_phone_reply_delivers_pending_to_waiter_and_records(self):
        loop = asyncio.new_event_loop()
        try:
            fut = self.core.begin_wait("cmd-wait", loop)
            self.assertIsNotNone(fut)
            self.assertTrue(self.core.observe_phone_reply(self._pending_reply("cmd-wait", op_id="op-wait")))
            got = fut.result()
            self.assertTrue(got["result"]["pending"])
            self.assertEqual("op-wait", got["result"]["operation_id"])
            self.assertEqual("pending_confirm", self.core.operation_status("op-wait")["state"])
            # 최종 응답은 대기자가 없다(이미 pending 응답으로 끝났다) — 그래도 기록은 된다.
            self.assertFalse(self.core.observe_phone_reply(self._final_reply("op-wait", "cmd-wait")))
            self.assertEqual("executed", self.core.operation_status("op-wait")["state"])
        finally:
            loop.close()

    # ---- HTTP 흐름: wait 요청 → pending 200 → GET /operation → 최종 executed
    async def test_http_wait_gets_pending_reply_and_operation_query_returns_final(self):
        body = json.dumps({"id": "cmd-http-1", "method": "tap", "params": {"x": 1, "y": 2}, "wait_seconds": 2}).encode()

        async def phone():
            for _ in range(200):
                if self.sent:
                    break
                await asyncio.sleep(0.01)
            env = json.loads(self.sent[-1])
            self.assertEqual("cmd-http-1", env["id"])
            self.core.observe_phone_reply(self._pending_reply("cmd-http-1", op_id="op-http-1"))

        task = asyncio.create_task(phone())
        status, res = await self._request("POST", "/command", body=body)
        await task
        self.assertEqual(200, status)
        self.assertTrue(res["result"]["pending"])
        self.assertEqual("op-http-1", res["result"]["operation_id"])
        self.assertEqual("cmd-http-1", res["id"])
        self.assertEqual("tap", res["result"]["method"])

        # 최종 결과 전: 대기 중
        status, op = await self._request("GET", "/operation?id=op-http-1")
        self.assertEqual(200, status)
        self.assertEqual("pending_confirm", op["operation"]["state"])

        # 폰이 승인 뒤 최종 결과를 operation_id 로 보냄
        self.core.observe_phone_reply(self._final_reply("op-http-1", "cmd-http-1"))
        status, op = await self._request("GET", "/operation?id=op-http-1")
        self.assertEqual(200, status)
        self.assertTrue(op["ok"])
        self.assertEqual("executed", op["operation"]["state"])
        self.assertEqual("op-http-1", op["operation"]["result"]["id"])
        self.assertTrue(op["operation"]["result"]["result"]["verified"])

        # 모르는 id → 404 · 토큰 없음 → 403 (GET /operation 도 로컬 인증 필요)
        status, body404 = await self._request("GET", "/operation?id=op-none")
        self.assertEqual(404, status)
        self.assertEqual("unknown_operation", body404["error"])
        status, _ = await self._request("GET", "/operation?id=op-http-1", token="0" * 64)
        self.assertEqual(403, status)
        status, _ = await self._request("GET", "/operation")
        self.assertEqual(404, status)


class BridgeV013SessionAndDiagnosisTest(unittest.TestCase):
    """v0.1.13 — 작업 세션 메서드 · 브리지 세션 사본 · 정직한 끊김 사유/마지막 수신 시각 · 라벨 정제."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)

    def tearDown(self):
        self.tmp.cleanup()

    def _connect(self, sent=None):
        sent = [] if sent is None else sent
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", sent.append)
        self.assertTrue(ok, reason)
        return sent

    def test_session_methods_are_supported_and_validation_keeps_shell_blocked(self):
        for m in ("session_start", "session_end", "session_status"):
            self.assertIn(m, bridge.SUPPORTED_METHODS)
        status, _ = self.core.submit_command("shell", {"cmd": "ls"})
        self.assertEqual(400, status)
        # 폰 미연결 → 큐 없음 503
        status, body = self.core.submit_command("session_start", {"label": "당근 UI 탐색"})
        self.assertEqual(503, status)
        self.assertEqual("phone_not_connected", body["error"]["message"])

    def test_first_command_auto_starts_session_and_idle_expires_after_sixty_seconds(self):
        self._connect()
        # 세션 밖 첫 명령 → 자동 세션 시작
        status, _ = self.core.submit_command("tree", {})
        self.assertEqual(202, status)
        snap = self.core.session_snapshot()
        self.assertTrue(snap["active"])
        self.assertEqual("", snap["label"])
        self.assertEqual("tree", snap["last_method"])
        self.assertEqual(1, snap["command_count"])
        self.assertEqual(bridge.SESSION_IDLE_TIMEOUT_MS, snap["idle_timeout_ms"])
        self.assertEqual(bridge.SESSION_IDLE_TIMEOUT_MS, snap["idle_remaining_ms"])
        # status·session_status 는 세션을 시작·연장하지 않는다
        self.core.submit_command("status", {})
        self.core.submit_command("session_status", {})
        snap = self.core.session_snapshot()
        self.assertEqual(1, snap["command_count"])
        self.assertEqual(bridge.SESSION_IDLE_TIMEOUT_MS, snap["idle_remaining_ms"])
        # 59초까지는 유지
        self.clock.advance(59)
        self.assertTrue(self.core.session_snapshot()["active"])
        self.assertEqual(1000, self.core.session_snapshot()["idle_remaining_ms"])
        # 60초 → 유휴 만료
        self.clock.advance(1)
        snap = self.core.session_snapshot()
        self.assertFalse(snap["active"])
        self.assertEqual(0, snap["idle_remaining_ms"])

    def test_session_start_sets_label_and_commands_extend_and_session_end_clears(self):
        self._connect()
        status, _ = self.core.submit_command("session_start", {"label": "  당근 UI 탐색\n", "idle_timeout_ms": 90000})
        self.assertEqual(202, status)
        snap = self.core.session_snapshot()
        self.assertTrue(snap["active"])
        self.assertEqual("당근 UI 탐색", snap["label"])
        self.assertEqual(90000, snap["idle_timeout_ms"])
        self.clock.advance(30)
        self.assertEqual(60000, self.core.session_snapshot()["idle_remaining_ms"])
        # 다음 실제 명령이 유휴를 연장한다
        self.core.submit_command("tap_node", {"index": 3})
        self.assertEqual(90000, self.core.session_snapshot()["idle_remaining_ms"])
        self.assertEqual(2, self.core.session_snapshot()["command_count"])
        self.assertEqual("tap_node", self.core.session_snapshot()["last_method"])
        # session_end → 종료
        status, _ = self.core.submit_command("session_end", {})
        self.assertEqual(202, status)
        self.assertFalse(self.core.session_snapshot()["active"])
        self.assertEqual("", self.core.session_snapshot()["label"])

    def test_label_sanitize_and_idle_timeout_clamp(self):
        self.assertEqual("당근 UI 탐색", bridge.sanitize_session_label("  당근 \n UI\t탐색 "))
        self.assertEqual("", bridge.sanitize_session_label("   "))
        self.assertEqual("", bridge.sanitize_session_label(None))
        self.assertEqual(24, len(bridge.sanitize_session_label("가" * 40)))
        self.assertNotIn("{", bridge.sanitize_session_label("a{b}c"))
        self.assertEqual(60000, bridge.SESSION_IDLE_TIMEOUT_MS)
        self.assertEqual(60000, bridge.clamp_session_idle_timeout_ms(None))
        self.assertEqual(60000, bridge.clamp_session_idle_timeout_ms(0))
        self.assertEqual(60000, bridge.clamp_session_idle_timeout_ms(-1))
        self.assertEqual(10000, bridge.clamp_session_idle_timeout_ms(500))
        self.assertEqual(90000, bridge.clamp_session_idle_timeout_ms(90000))
        self.assertEqual(300000, bridge.clamp_session_idle_timeout_ms(10 ** 9))

    def test_honest_disconnect_reason_and_last_seen_are_recorded(self):
        self._connect()
        self.assertIsNotNone(self.core.last_seen_at)
        self.assertEqual(self.core.connected_at, self.clock())
        self.clock.advance(5)
        self.core.note_phone_seen()
        self.assertEqual(self.clock(), self.core.connection_snapshot()["last_seen_at"])
        self.core.submit_command("open_app", {"package": "com.towneers.www"})
        self.assertTrue(self.core.session_snapshot()["active"])
        # 끊김 사유별로 구분되고 세션 사본도 내려간다
        for reason in ("pong_timeout", "replaced", "client_closed", "send_failed", "server_stop"):
            self.core.note_disconnect(reason)
            conn = self.core.connection_snapshot()
            self.assertEqual(reason, conn["disconnect_reason"])
            self.assertEqual(self.clock(), conn["last_disconnect_at"])
            self.assertFalse(self.core.session_snapshot()["active"])
        # 세션 정리 시에도 사유가 기록된다
        self._connect()
        self.core.unregister_session(self.core.session.session_id, "pong_timeout")
        self.assertFalse(self.core.connection_snapshot()["connected"])
        self.assertEqual("pong_timeout", self.core.connection_snapshot()["disconnect_reason"])


class BridgeV013HttpSessionTest(unittest.IsolatedAsyncioTestCase):
    """v0.1.13 — 로컬 API `/session/start` · `/session/end` · `/session/status` + `/status` 진단 필드."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _http(self, method, path, token=None, body=b""):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n"
        writer.write(head.encode("ascii") + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _connect(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def test_session_endpoints_require_local_token_and_forward_to_phone(self):
        # 토큰 없음 → 403
        status, _ = await self._http("GET", "/session/status")
        self.assertEqual(403, status)
        status, _ = await self._http("POST", "/session/start", body=b"{}")
        self.assertEqual(403, status)
        # 폰 미연결 → 503 (큐 없음)
        status, body = await self._http("POST", "/session/start", token=self.token, body=json.dumps({"label": "당근 UI 탐색"}).encode())
        self.assertEqual(503, status)
        self.assertEqual("phone_not_connected", body["error"]["message"])
        self.assertEqual(0, self.core.forwarded_commands)

        self._connect()
        status, body = await self._http("POST", "/session/start", token=self.token, body=json.dumps({"label": "당근 UI 탐색"}).encode())
        self.assertEqual(202, status)
        self.assertTrue(body["ok"] and body["accepted"])
        self.assertEqual("session_start", body["method"])
        self.assertTrue(body["session"]["active"])
        self.assertEqual("당근 UI 탐색", body["session"]["label"])
        self.assertTrue(body["connection"]["connected"])
        # 폰으로 나간 봉투는 session_start RPC + label + 리플레이 필드
        env = json.loads(self.sent[-1])
        self.assertEqual("session_start", env["method"])
        self.assertEqual("당근 UI 탐색", env["params"]["label"])
        for k in ("_seq", "_command_id", "_expires_at_ms"):
            self.assertIn(k, env["params"])

        status, snap = await self._http("GET", "/session/status", token=self.token)
        self.assertEqual(200, status)
        self.assertTrue(snap["connected"])
        self.assertTrue(snap["session"]["active"])
        self.assertEqual("당근 UI 탐색", snap["session"]["label"])
        self.assertIn("last_seen_at", snap)
        self.assertIn("disconnect_reason", snap)

        status, body = await self._http("POST", "/session/end", token=self.token, body=b"{}")
        self.assertEqual(202, status)
        self.assertEqual("session_end", body["method"])
        self.assertFalse(body["session"]["active"])
        self.assertEqual("session_end", json.loads(self.sent[-1])["method"])
        status, snap = await self._http("GET", "/session/status", token=self.token)
        self.assertFalse(snap["session"]["active"])

    async def test_session_endpoints_validate_body(self):
        self._connect()
        status, body = await self._http("POST", "/session/start", token=self.token, body=b"not json")
        self.assertEqual((400, -32700), (status, body["error"]["code"]))
        status, body = await self._http("POST", "/session/start", token=self.token, body=b"[1]")
        self.assertEqual((400, -32600), (status, body["error"]["code"]))
        status, body = await self._http("POST", "/session/start", token=self.token, body=json.dumps({"idle_timeout_ms": "soon"}).encode())
        self.assertEqual((400, -32602), (status, body["error"]["code"]))
        self.assertEqual(0, self.core.forwarded_commands)

    async def test_status_reports_last_seen_session_and_disconnect_reason(self):
        self._connect()
        status, body = await self._http("GET", "/status", token=self.token)
        self.assertEqual(200, status)
        self.assertTrue(body["connected"])
        self.assertEqual(self.clock(), body["last_seen_at"])
        self.assertIsNone(body["disconnect_reason"])
        self.assertFalse(body["session_active"])
        # 일반 명령 → 세션 자동 시작 · /status 에도 보인다
        self.core.submit_command("tree", {})
        status, body = await self._http("GET", "/status", token=self.token)
        self.assertTrue(body["session_active"])
        self.assertEqual("", body["session_label"])
        # 끊김 → 정직한 사유
        self.core.note_disconnect("pong_timeout")
        status, body = await self._http("GET", "/status", token=self.token)
        self.assertEqual("pong_timeout", body["disconnect_reason"])
        self.assertEqual(self.clock(), body["last_disconnect_at"])
        self.assertFalse(body["session_active"])


class BridgeV020EventsPureTest(unittest.TestCase):
    """v0.2.0 — ui_diff 파싱 · app-map 힌트 변환 · 스트림 메서드 허용(순수 정책)."""

    def test_stream_methods_are_supported_and_validation_keeps_shell_blocked(self):
        for m in ("stream_start", "stream_stop", "stream_state"):
            self.assertIn(m, bridge.SUPPORTED_METHODS)
        self.assertNotIn("shell", bridge.SUPPORTED_METHODS)
        # stream_state · stream_stop 은 세션을 열지 않는다 · stream_start 는 연다
        self.assertIn("stream_state", bridge.NON_ACTIVITY_METHODS)
        self.assertIn("stream_stop", bridge.NON_ACTIVITY_METHODS)
        self.assertNotIn("stream_start", bridge.NON_ACTIVITY_METHODS)

    def test_parse_ui_diff_validates_and_summarises(self):
        ev = bridge.parse_ui_diff({
            "rev": 17, "t": 1766740000123, "pkg": "com.towneers.www", "reason": "window_state",
            "settled": True, "total": 41,
            "added": [{"i": 22, "t": "노트북"}], "changed": [{"i": 9}], "removed": [12, 13],
        })
        self.assertEqual(17, ev["rev"])
        self.assertEqual("com.towneers.www", ev["pkg"])
        self.assertEqual(4, ev["changed_count"])
        self.assertEqual(41, ev["total"])
        self.assertEqual(1, len(ev["added"]))
        # rev 없음·문자열·음수·비객체 → None
        self.assertIsNone(bridge.parse_ui_diff({"rev": "abc"}))
        self.assertIsNone(bridge.parse_ui_diff({"rev": -1}))
        self.assertIsNone(bridge.parse_ui_diff({"rev": True}))
        self.assertIsNone(bridge.parse_ui_diff("nope"))
        # 배열이 아니면 빈 목록으로 정규화
        ev2 = bridge.parse_ui_diff({"rev": 1, "added": "x", "changed": None, "removed": 5})
        self.assertEqual(0, ev2["changed_count"])
        self.assertEqual([], ev2["added"])

    def test_app_map_hint_from_v1_map_and_hint_schema(self):
        v1 = {
            "schema": "phone-agent-app-map/v1", "package": "com.towneers.www",
            "screens": {
                "home": {"title": "홈 (중고거래 피드)", "clickables_sample": ["검색", "알림", {"text": "전체"}]},
                "empty": {"title": "빈 화면"},
            },
        }
        hint = bridge.app_map_hint_from_map(v1)
        self.assertEqual("com.towneers.www", hint["package"])
        self.assertEqual(1, len(hint["screens"]))  # 앵커 없는 화면은 뺀다
        self.assertEqual("홈 (중고거래 피드)", hint["screens"][0]["name"])
        self.assertEqual(["검색", "알림", "전체"], hint["screens"][0]["anchors"])
        # 배열 스키마도 받는다
        hint2 = bridge.app_map_hint_from_map({"package": "p.q", "screens": [{"name": "results", "anchors": ["검색 결과", "정렬"]}]})
        self.assertEqual("results", hint2["screens"][0]["name"])
        self.assertEqual(["검색 결과", "정렬"], hint2["screens"][0]["anchors"])
        # 잘못된 입력
        self.assertIsNone(bridge.app_map_hint_from_map("x"))
        self.assertIsNone(bridge.app_map_hint_from_map({"package": "p", "screens": {}}))

    def test_note_ui_diff_updates_ring_and_snapshot(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name), clock=FakeClock())
            self.assertEqual(0, core.ui_rev)
            ev = core.note_ui_diff({"rev": 5, "pkg": "com.a", "added": [{"i": 1}], "changed": [], "removed": [], "total": 3})
            self.assertEqual(5, ev["rev"])
            self.assertEqual(5, core.ui_rev)
            self.assertEqual("com.a", core.ui_pkg)
            self.assertEqual(1, len(core.ui_events_since(4)))
            self.assertEqual(0, len(core.ui_events_since(5)))
            # 더 작은 rev 는 ui_rev 를 되돌리지 않는다
            core.note_ui_diff({"rev": 3, "pkg": "com.b", "added": [], "changed": [], "removed": []})
            self.assertEqual(5, core.ui_rev)
            self.assertIsNone(core.note_ui_diff({"rev": "bad"}))
            snap = core.ui_snapshot()
            self.assertEqual(5, snap["rev"])
            self.assertEqual(2, snap["events"])
        finally:
            tmp.cleanup()

    def test_tree_reply_refreshes_ui_pkg_from_phone_foreground(self):
        """v0.2.1 (F4) — `tree` 응답의 result.package(폰이 읽은 실제 전경)로 ui_pkg 를 보정한다.

        v0.2.0 은 `ui_diff` 스트림 이벤트로만 ui_pkg 를 갱신해, 스트림이 없으면 다른 앱 전경에서도
        마지막 패키지(당근) 힌트가 자동 첨부돼 오분류됐다.
        """
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name), clock=FakeClock())
            core.ui_pkg = "com.towneers.www"  # 스트림이 끊겨 스테일된 값
            core.store_app_map({"package": "com.towneers.www", "screens": [{"name": "홈", "anchors": ["관심목록"]}]})
            core.store_app_map({"package": "com.pickle.client", "screens": [{"name": "대화", "anchors": ["대화"]}]})
            # 폰 tree 응답이 실제 전경 패키지를 알려 준다
            core.observe_phone_reply({"jsonrpc": "2.0", "id": "t1", "result": {
                "ok": True, "verified": True, "evidence": "tree", "package": "com.pickle.client"}})
            self.assertEqual("com.pickle.client", core.ui_pkg)
            # tree 가 아닌 응답은 건드리지 않는다
            core.observe_phone_reply({"jsonrpc": "2.0", "id": "t2", "result": {
                "ok": True, "evidence": "screenshot", "package": "com.towneers.www"}})
            self.assertEqual("com.pickle.client", core.ui_pkg)
            # 빈 패키지 tree 응답은 기존 값을 지우지 않는다
            core.observe_phone_reply({"jsonrpc": "2.0", "id": "t3", "result": {
                "ok": True, "evidence": "tree", "package": "  "}})
            self.assertEqual("com.pickle.client", core.ui_pkg)
            # 이후 tree 자동 힌트는 전경 패키지(픽클)의 맵으로 붙는다
            code, _ = core.new_pair_code()
            core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
            sent = []
            ok, reason = core.register_session("ab" * 32, "Galaxy", sent.append)
            self.assertTrue(ok, reason)
            status, _ = core.submit_command("tree", {})
            self.assertEqual(202, status)
            env = json.loads(sent[-1])
            self.assertEqual("com.pickle.client", env["params"]["app_map_hint"]["package"])
            self.assertEqual("대화", env["params"]["app_map_hint"]["screens"][0]["name"])
        finally:
            tmp.cleanup()

    def test_submit_command_attaches_app_map_hint_to_tree_only_when_missing(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name), clock=FakeClock())
            code, _ = core.new_pair_code()
            core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
            sent = []
            ok, reason = core.register_session("ab" * 32, "Galaxy", sent.append)
            self.assertTrue(ok, reason)
            core.note_ui_diff({"rev": 1, "pkg": "com.towneers.www", "added": [], "changed": [], "removed": []})
            code_, res = core.store_app_map({"package": "com.towneers.www", "screens": [{"name": "home", "anchors": ["검색", "알림"]}]})
            self.assertEqual(200, code_)
            # tree → app_map_hint 자동 첨부
            status, _ = core.submit_command("tree", {})
            self.assertEqual(202, status)
            env = json.loads(sent[-1])
            self.assertEqual("home", env["params"]["app_map_hint"]["screens"][0]["name"])
            # 이미 hint 를 보냈으면 덮지 않는다
            core.submit_command("tree", {"hint": {"package": "x", "screens": [{"name": "s", "anchors": ["a"]}]}})
            env2 = json.loads(sent[-1])
            self.assertEqual("x", env2["params"]["hint"]["package"])
            self.assertNotIn("app_map_hint", env2["params"])
            # tree 외 메서드에는 붙지 않는다
            core.submit_command("tap_node", {"text": "검색"})
            env3 = json.loads(sent[-1])
            self.assertNotIn("app_map_hint", env3["params"])
            # stream_start 는 세션을 시작한다(activity) · stream_stop/state 는 아니다
            core.activity_session["active"] = False
            core.submit_command("stream_state", {})
            self.assertFalse(core.activity_session["active"])
            core.submit_command("stream_start", {})
            self.assertTrue(core.activity_session["active"])
            core.submit_command("stream_stop", {})
            self.assertTrue(core.activity_session["active"])  # 해제는 세션을 만들지도 끝내지도 않는다(명령 규칙상 유지)
            # app_map 조회
            self.assertEqual("home", core.app_map_for("com.towneers.www")["screens"][0]["name"])
            self.assertIsNone(core.app_map_for("unknown.pkg"))
        finally:
            tmp.cleanup()

    def test_tree_attaches_app_map_catalog_for_first_tree_after_app_switch(self):
        """v0.2.2 (N-3) — 앱 전환 직후 ui_pkg 가 스테일이어도 폰이 실제 전경 패키지 힌트를 첫 tree 에서 고른다.

        브리지는 tree 요청에 ui_pkg 기반 `app_map_hint` 외에 저장된 전체 힌트 카탈로그 `app_map_hints` 배열을 붙인다.
        """
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name), clock=FakeClock())
            code, _ = core.new_pair_code()
            core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
            sent = []
            ok, reason = core.register_session("ab" * 32, "Galaxy", sent.append)
            self.assertTrue(ok, reason)
            self.assertEqual(200, core.store_app_map({"package": "com.towneers.www", "screens": [{"name": "home", "anchors": ["검색"]}]})[0])
            self.assertEqual(200, core.store_app_map({"package": "com.kakao.talk", "screens": [{"name": "채팅 목록", "anchors": ["채팅", "친구"]}]})[0])
            # ui_pkg 는 아직 당근(직전 화면) — 폰은 이제 카카오톡으로 전환한 상황
            core.ui_pkg = "com.towneers.www"
            status, _ = core.submit_command("tree", {})
            self.assertEqual(202, status)
            env = json.loads(sent[-1])
            self.assertEqual("com.towneers.www", env["params"]["app_map_hint"]["package"])
            catalog = env["params"]["app_map_hints"]
            self.assertEqual(2, len(catalog))
            self.assertEqual({"com.towneers.www", "com.kakao.talk"}, {h["package"] for h in catalog})
            kakao = [h for h in catalog if h["package"] == "com.kakao.talk"][0]
            self.assertEqual("채팅 목록", kakao["screens"][0]["name"])
            # 카탈로그는 tree 외 메서드에는 붙지 않는다
            core.submit_command("tap_node", {"text": "채팅"})
            env2 = json.loads(sent[-1])
            self.assertNotIn("app_map_hints", env2["params"])
            # 저장된 힌트가 없으면 카탈로그 생략
            core.app_maps.clear()
            core.submit_command("tree", {})
            env3 = json.loads(sent[-1])
            self.assertNotIn("app_map_hints", env3["params"])
            self.assertNotIn("app_map_hint", env3["params"])
        finally:
            tmp.cleanup()


class BridgeV020HttpEventsTest(unittest.IsolatedAsyncioTestCase):
    """v0.2.0 — GET /events 롱폴 · /ui/state · /app-map · /session/start fast_mode."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _http(self, method, path, token=None, body=b""):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n"
        writer.write(head.encode("ascii") + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _connect(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def test_events_requires_token_returns_since_and_long_polls(self):
        status, _ = await self._http("GET", "/events?since=0")
        self.assertEqual(403, status)
        status, body = await self._http("GET", "/events?since=abc", token=self.token)
        self.assertEqual(400, status)
        self.assertEqual("invalid_since", body["error"])
        status, body = await self._http("GET", "/events?since=0&timeout_ms=abc", token=self.token)
        self.assertEqual(400, status)
        # 이벤트 없음 → timeout 50ms 뒤 timeout:true
        t0 = asyncio.get_running_loop().time()
        status, body = await self._http("GET", "/events?since=0&timeout_ms=50", token=self.token)
        self.assertEqual(200, status)
        self.assertTrue(body["timeout"])
        self.assertEqual([], body["events"])
        self.assertGreaterEqual(asyncio.get_running_loop().time() - t0, 0.03)
        # 이벤트가 있으면 즉시 반환
        self.core.note_ui_diff({"rev": 4, "pkg": "com.towneers.www", "reason": "content", "added": [{"i": 1, "t": "검색"}], "changed": [], "removed": [], "total": 12})
        status, body = await self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token)
        self.assertEqual(200, status)
        self.assertFalse(body["timeout"])
        self.assertEqual(4, body["rev"])
        self.assertEqual(1, body["count"])
        self.assertEqual("검색", body["events"][0]["added"][0]["t"])
        # since 가 최신이면 다시 대기(이벤트 없음) → timeout
        status, body = await self._http("GET", "/events?since=4&timeout_ms=30", token=self.token)
        self.assertTrue(body["timeout"])
        self.assertEqual(0, body["count"])

    async def test_long_poll_wakes_when_phone_pushes_ui_diff(self):
        self._connect()
        loop = asyncio.get_running_loop()

        async def poll():
            return await self._http("GET", "/events?since=0&timeout_ms=2000", token=self.token)

        task = asyncio.create_task(poll())
        await asyncio.sleep(0.05)
        self.assertTrue(self.core.note_ui_diff({"rev": 9, "pkg": "com.kakao.talk", "reason": "window_state", "added": [{"i": 0, "t": "채팅"}], "changed": [], "removed": []}))
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertFalse(body["timeout"])
        self.assertEqual(9, body["rev"])
        self.assertEqual("com.kakao.talk", body["pkg"])
        self.assertEqual(1, body["count"])

    async def test_ui_state_and_app_map_endpoints(self):
        status, body = await self._http("GET", "/ui/state", token=self.token)
        self.assertEqual(200, status)
        self.assertEqual(0, body["rev"])
        # app-map 없음 → 404
        status, _ = await self._http("GET", "/app-map?package=com.towneers.www", token=self.token)
        self.assertEqual(404, status)
        # POST /app-map (v1 스키마) → 200 · GET 으로 힌트 조회
        v1 = {"schema": "phone-agent-app-map/v1", "package": "com.towneers.www",
              "screens": {"home": {"title": "홈", "clickables_sample": ["검색", "알림"]}}}
        status, body = await self._http("POST", "/app-map", token=self.token, body=json.dumps(v1, ensure_ascii=False).encode())
        self.assertEqual(200, status)
        self.assertTrue(body["ok"])
        self.assertEqual(1, body["screens"])
        self.assertEqual(["검색", "알림"], body["hint"]["screens"][0]["anchors"])
        status, body = await self._http("GET", "/app-map?package=com.towneers.www", token=self.token)
        self.assertEqual(200, status)
        self.assertEqual("홈", body["hint"]["screens"][0]["name"])
        # 잘못된 app-map → 400
        status, body = await self._http("POST", "/app-map", token=self.token, body=b"not json")
        self.assertEqual(400, status)
        status, body = await self._http("POST", "/app-map", token=self.token, body=b"{}")
        self.assertEqual(400, status)

    async def test_session_start_forwards_fast_mode_and_validates(self):
        self._connect()
        status, body = await self._http("POST", "/session/start", token=self.token, body=json.dumps({"label": "고속 탐색", "fast_mode": True}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("session_start", env["method"])
        self.assertIs(True, env["params"]["fast_mode"])
        self.assertEqual("고속 탐색", env["params"]["label"])
        status, body = await self._http("POST", "/session/start", token=self.token, body=json.dumps({"fast_mode": "yes"}).encode())
        self.assertEqual(400, status)
        self.assertEqual("invalid_fast_mode", body["error"]["message"])
        # /status 에 ui 요약 필드
        status, body = await self._http("GET", "/status", token=self.token)
        self.assertEqual(200, status)
        self.assertIn("ui_rev", body)
        self.assertIn("ui_pkg", body)
        self.assertIn("ui_events", body)


class BridgeV020WsNotificationTest(unittest.IsolatedAsyncioTestCase):
    """v0.2.0 — WSS 로 올라온 `ui_diff` notification(id 없음)을 응답 대기자에게 보내지 않고 이벤트로 기록한다."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        cert_path, key_path, _fp = bridge.ensure_self_signed_cert(Path(self.tmp.name) / "tls", bridge.BRIDGE_HOST)
        self.server = bridge.BridgeServer(self.core, cert_path, key_path, "100.108.55.25", 0, 0)
        self._orig_tailnet = bridge.is_tailnet_ipv4
        bridge.is_tailnet_ipv4 = lambda ip: True
        self.ws_srv = await asyncio.start_server(self.server._handle_ws, host="127.0.0.1", port=0)
        self.port = self.ws_srv.sockets[0].getsockname()[1]

    async def asyncTearDown(self):
        bridge.is_tailnet_ipv4 = self._orig_tailnet
        self.ws_srv.close()
        await self.ws_srv.wait_closed()
        self.tmp.cleanup()

    @staticmethod
    def _client_frame(text: str) -> bytes:
        data = text.encode("utf-8")
        mask = b"\x12\x34\x56\x78"
        n = len(data)
        if n < 126:
            head = bytes([0x81, 0x80 | n])
        elif n < 65536:
            head = bytes([0x81, 0x80 | 126]) + struct.pack(">H", n)
        else:
            head = bytes([0x81, 0x80 | 127]) + struct.pack(">Q", n)
        return head + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data))

    @staticmethod
    async def _server_frame(reader) -> tuple:
        head = await asyncio.wait_for(reader.readexactly(2), timeout=5)
        opcode = head[0] & 0x0F
        n = head[1] & 0x7F
        if n == 126:
            n = struct.unpack(">H", await reader.readexactly(2))[0]
        elif n == 127:
            n = struct.unpack(">Q", await reader.readexactly(8))[0]
        payload = await reader.readexactly(n)
        return opcode, payload

    async def test_ui_diff_notification_is_recorded_not_treated_as_reply(self):
        code, _ = self.core.new_pair_code()
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        try:
            writer.write(
                b"GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                b"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
            )
            await writer.drain()
            await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), timeout=5)
            hello = {"jsonrpc": "2.0", "id": "hello-1", "method": "hello",
                     "params": {"version": 1, "token": "ab" * 32, "device": "Galaxy", "code": code}}
            writer.write(self._client_frame(json.dumps(hello)))
            await writer.drain()
            _op, payload = await self._server_frame(reader)
            self.assertEqual("hello-1", json.loads(payload.decode("utf-8"))["id"])
            # 폰이 ui_diff notification(id 없음) 푸시
            note = {"jsonrpc": "2.0", "method": "ui_diff", "params": {
                "rev": 11, "t": 1, "pkg": "com.towneers.www", "reason": "content", "settled": True, "total": 5,
                "added": [{"i": 0, "t": "노트북"}], "changed": [], "removed": []}}
            writer.write(self._client_frame(json.dumps(note, ensure_ascii=False)))
            await writer.drain()
            # 브리지 코어가 이벤트로 기록할 때까지 잠깐 대기
            for _ in range(50):
                if self.core.ui_rev == 11:
                    break
                await asyncio.sleep(0.02)
            self.assertEqual(11, self.core.ui_rev)
            self.assertEqual("com.towneers.www", self.core.ui_pkg)
            self.assertEqual(1, len(self.core.ui_events_since(0)))
            # 그 뒤 정상 응답은 대기자에게 그대로 전달된다
            fut = self.core.begin_wait("after-note", asyncio.get_running_loop())
            status, _res = self.core.submit_command("status", {}, req_id="after-note")
            self.assertEqual(202, status)
            _op2, env_payload = await self._server_frame(reader)
            self.assertEqual("after-note", json.loads(env_payload.decode("utf-8"))["id"])
            reply = {"jsonrpc": "2.0", "id": "after-note", "result": {"ok": True, "verified": True, "evidence": "status", "error": ""}}
            writer.write(self._client_frame(json.dumps(reply)))
            await writer.drain()
            got = await asyncio.wait_for(fut, timeout=5)
            self.assertEqual("after-note", got["id"])
        finally:
            writer.close()
            await writer.wait_closed()


class BridgeV024Pr2TerminationPureTest(unittest.TestCase):
    """v0.2.4 PR-2 — X30 롱폴 반환 직전 재확인 정책(순수)."""

    def test_poll_termination_code_priority(self):
        self.assertEqual(("locked", "owner_revoked", "session_changed"), bridge.PROGRESS_TERMINATION_CODES)
        self.assertIsNone(bridge.poll_termination_code(False, True, True))
        self.assertEqual("locked", bridge.poll_termination_code(True, True, True))
        self.assertEqual("locked", bridge.poll_termination_code(True, False, False))
        self.assertEqual("owner_revoked", bridge.poll_termination_code(False, False, True))
        self.assertEqual("owner_revoked", bridge.poll_termination_code(False, False, False))
        self.assertEqual("session_changed", bridge.poll_termination_code(False, True, False))

    def test_ui_poll_termination_states(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            clock = FakeClock()
            core = bridge.BridgeCore(Path(tmp.name), clock=clock)
            # 결합된 진행 스트림이 없으면(구형 폴링) 종료 판정 없음
            self.assertIsNone(core.ui_poll_termination(None, False))
            owner, was_active = core.bind_progress_owner()
            self.assertIsNone(owner)
            self.assertFalse(was_active)
            self.assertIsNone(core.ui_poll_termination(owner, was_active))
            # 세션 연결 → 소유 결합
            code, _ = core.new_pair_code()
            core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
            ok, reason = core.register_session("ab" * 32, "Galaxy", [].append)
            self.assertTrue(ok, reason)
            owner, was_active = core.bind_progress_owner()
            self.assertIsNotNone(owner)
            self.assertFalse(was_active)
            self.assertIsNone(core.ui_poll_termination(owner, was_active))          # 정상
            # 인증 실패 잠금(5회) → locked
            for _ in range(bridge.AUTH_MAX_FAILURES):
                core.record_token_failure()
            self.assertEqual("locked", core.ui_poll_termination(owner, was_active))
            clock.t += bridge.AUTH_LOCKOUT_SECONDS + 1
            self.assertIsNone(core.ui_poll_termination(owner, was_active))          # 잠금 해제 후 정상
            # 다른 세션으로 교체 → owner_revoked
            old = core.session
            core.unregister_session(old.session_id, "replaced")
            ok, reason = core.register_session("ab" * 32, "Galaxy", [].append)
            self.assertTrue(ok, reason)
            self.assertEqual("owner_revoked", core.ui_poll_termination(owner, was_active))
            # 연결 끊김 → session_changed
            core.unregister_session(core.session.session_id, "client_closed")
            self.assertEqual("session_changed", core.ui_poll_termination(owner, was_active))
        finally:
            tmp.cleanup()

    def test_discard_ui_buffer_clears_events_and_keeps_rev(self):
        tmp = tempfile.TemporaryDirectory()
        try:
            core = bridge.BridgeCore(Path(tmp.name), clock=FakeClock())
            core.note_ui_diff({"rev": 4, "pkg": "com.a", "added": [{"i": 1, "t": "x"}], "changed": [], "removed": []})
            core.note_ui_diff({"rev": 5, "pkg": "com.a", "added": [], "changed": [], "removed": []})
            self.assertEqual(2, len(core.ui_events))
            self.assertEqual(2, core.discard_ui_buffer())
            self.assertEqual(0, len(core.ui_events))
            self.assertEqual([], core.ui_events_since(0))
            self.assertEqual(5, core.ui_rev)   # rev 는 되돌리지 않는다(재재생 금지)
        finally:
            tmp.cleanup()


class BridgeV024Pr2EventsLongPollTest(unittest.IsolatedAsyncioTestCase):
    """v0.2.4 PR-2 — GET /events 롱폴 반환 직전 잠금·소유권·세션 재확인(X30 · 내용 버퍼 폐기 · 본문 0바이트)."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _http(self, method, path, token=None, body=b""):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n"
        writer.write(head.encode("ascii") + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _connect(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)
        return self.core.session

    def _event(self, rev):
        return {"rev": rev, "pkg": "com.towneers.www", "added": [{"i": 1, "t": "검색"}], "changed": [], "removed": []}

    async def test_events_long_poll_returns_locked_termination_and_discards_buffer(self):
        self._connect()
        status, _ = self.core.submit_command("stream_start", {})
        self.assertEqual(202, status)
        self.assertTrue(self.core.activity_session["active"])
        task = asyncio.create_task(self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token))
        await asyncio.sleep(0.05)
        # 대기 중 잠금(인증 실패 5회 → 잠금)
        for _ in range(bridge.AUTH_MAX_FAILURES):
            self.core.record_token_failure()
        self.core.note_ui_diff(self._event(7))          # 이벤트가 도착해 깨어나도 철회가 우선
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertTrue(body["terminated"])
        self.assertEqual("locked", body["termination"])
        self.assertEqual([], body["events"])
        self.assertEqual(0, body["count"])
        self.assertEqual(0, body["content_bytes"])
        self.assertNotIn("pkg", body)
        # 내용 버퍼 폐기 · rev 는 되돌리지 않는다
        self.assertEqual(0, len(self.core.ui_events))
        self.assertEqual(7, self.core.ui_rev)

    async def test_events_long_poll_returns_owner_revoked_when_session_replaced(self):
        old = self._connect()
        self.core.submit_command("stream_start", {})
        task = asyncio.create_task(self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token))
        await asyncio.sleep(0.05)
        self.core.unregister_session(old.session_id, "replaced")
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)
        self.assertNotEqual(old.session_id, self.core.session.session_id)
        self.core.note_ui_diff(self._event(3))
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertTrue(body["terminated"])
        self.assertEqual("owner_revoked", body["termination"])
        self.assertEqual([], body["events"])
        self.assertEqual(0, body["content_bytes"])
        self.assertEqual(0, len(self.core.ui_events))

    async def test_events_long_poll_returns_session_changed_when_phone_disconnects(self):
        sess = self._connect()
        self.core.submit_command("stream_start", {})
        task = asyncio.create_task(self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token))
        await asyncio.sleep(0.05)
        self.core.unregister_session(sess.session_id, "client_closed")
        self.core.note_ui_diff(self._event(4))
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertTrue(body["terminated"])
        self.assertEqual("session_changed", body["termination"])
        self.assertEqual([], body["events"])
        self.assertEqual(0, body["content_bytes"])

    async def test_events_long_poll_returns_session_changed_when_activity_session_ends(self):
        self._connect()
        self.core.submit_command("stream_start", {})
        self.assertTrue(self.core.activity_session["active"])
        task = asyncio.create_task(self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token))
        await asyncio.sleep(0.05)
        self.core.submit_command("session_end", {})
        self.assertFalse(self.core.activity_session["active"])
        self.core.note_ui_diff(self._event(5))
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertTrue(body["terminated"])
        self.assertEqual("session_changed", body["termination"])
        self.assertEqual([], body["events"])
        self.assertEqual(0, body["content_bytes"])

    async def test_bound_poll_returns_events_when_not_revoked(self):
        self._connect()
        self.core.submit_command("stream_start", {})
        task = asyncio.create_task(self._http("GET", "/events?since=0&timeout_ms=1000", token=self.token))
        await asyncio.sleep(0.05)
        self.core.note_ui_diff(self._event(9))
        status, body = await asyncio.wait_for(task, timeout=2)
        self.assertEqual(200, status)
        self.assertNotIn("terminated", body)
        self.assertFalse(body["timeout"])
        self.assertEqual(1, body["count"])
        self.assertEqual(9, body["rev"])
        self.assertEqual("검색", body["events"][0]["added"][0]["t"])

    async def test_unbound_poll_keeps_legacy_timeout_without_termination(self):
        # 폰 연결·활동 세션 없이 들어온 폴링 — 구형 동작 유지(timeout:true · terminated 없음)
        status, body = await self._http("GET", "/events?since=0&timeout_ms=30", token=self.token)
        self.assertEqual(200, status)
        self.assertTrue(body["timeout"])
        self.assertNotIn("terminated", body)
        self.assertEqual([], body["events"])


class BridgeV024Pr3SessionExpectedPackageTest(unittest.IsolatedAsyncioTestCase):
    """v0.2.4 PR-3 (X25 전반) — /session/start 전경 계약 passthrough · /command 확장 파라미터 passthrough."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _http(self, method, path, token=None, body=b""):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n"
        writer.write(head.encode("ascii") + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _connect(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def test_session_start_forwards_expected_package_and_abort(self):
        self._connect()
        body_req = {"label": "research:노트북:150000-300000", "expected_package": ["com.towneers.www"],
                    "on_foreground_escape": "abort"}
        status, body = await self._http("POST", "/session/start", token=self.token,
                                        body=json.dumps(body_req).encode())
        self.assertEqual(202, status)
        self.assertTrue(body["ok"] and body["accepted"])
        # 폰으로 나간 session_start 봉투에 계약이 그대로 실린다
        env = json.loads(self.sent[-1])
        self.assertEqual("session_start", env["method"])
        self.assertEqual(["com.towneers.www"], env["params"]["expected_package"])
        self.assertEqual("abort", env["params"]["on_foreground_escape"])
        # 브리지 세션 사본에도 남는다
        self.assertEqual(["com.towneers.www"], body["session"]["expected_package"])
        self.assertEqual("abort", body["session"]["on_foreground_escape"])
        status, snap = await self._http("GET", "/session/status", token=self.token)
        self.assertEqual(200, status)
        self.assertEqual(["com.towneers.www"], snap["session"]["expected_package"])
        # session_end → 전경 계약 해제
        status, end = await self._http("POST", "/session/end", token=self.token, body=b"{}")
        self.assertEqual(202, status)
        self.assertEqual([], end["session"]["expected_package"])
        self.assertIsNone(end["session"]["on_foreground_escape"])

    async def test_session_start_rejects_invalid_expected_package_contract(self):
        self._connect()
        bad_bodies = [
            {"expected_package": ["com.towneers.www"]},                          # on_foreground_escape 없음
            {"expected_package": ["com.towneers.www"], "on_foreground_escape": "ignore"},
            {"expected_package": [], "on_foreground_escape": "abort"},           # 빈 배열
            {"expected_package": "com.towneers.www", "on_foreground_escape": "abort"},
            {"expected_package": ["", "  "], "on_foreground_escape": "abort"},   # 빈 패키지
            {"expected_package": [123], "on_foreground_escape": "abort"},
        ]
        for bad in bad_bodies:
            status, body = await self._http("POST", "/session/start", token=self.token,
                                            body=json.dumps(bad).encode())
            self.assertEqual(400, status, bad)
            self.assertEqual(-32602, body["error"]["code"], bad)
        self.assertEqual(0, self.core.forwarded_commands)

    async def test_command_forwards_pr3_target_input_params_untouched(self):
        self._connect()
        tap_params = {"text": "노트북", "exact": True, "prefer": "actionable", "exclude": ["editable"],
                      "fresh": True, "expected_rev": 68}
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-tap", "method": "tap_node", "params": tap_params}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("tap_node", env["method"])
        for k, v in tap_params.items():
            self.assertEqual(v, env["params"][k], k)
        type_params = {"index": 3, "text": "300000", "clear": True, "submit": False, "fresh": True,
                       "expected_rev": 88, "field_role": "max_price"}
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-type", "method": "type_text", "params": type_params}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("type_text", env["method"])
        for k, v in type_params.items():
            self.assertEqual(v, env["params"][k], k)
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-enter", "method": "key", "params": {"key": "enter"}}).encode())
        self.assertEqual(202, status)
        self.assertEqual("enter", json.loads(self.sent[-1])["params"]["key"])


class BridgeV025FastMethodsTest(unittest.IsolatedAsyncioTestCase):
    """v0.2.5 — 고속·정밀 3종(batch · wait_for_text · wait_idle) 허용 · 활동 명령 · 파라미터 passthrough."""

    async def asyncSetUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.clock = FakeClock()
        self.core = bridge.BridgeCore(Path(self.tmp.name), clock=self.clock)
        self.token = self.core.local_token
        dummy = Path(self.tmp.name) / "dummy.pem"
        self.server = bridge.BridgeServer(self.core, dummy, dummy, "100.108.55.25", 0, 0)
        self.http_server = await asyncio.start_server(self.server._handle_http, host="127.0.0.1", port=0)
        self.port = self.http_server.sockets[0].getsockname()[1]
        self.sent = []

    async def asyncTearDown(self):
        self.http_server.close()
        await self.http_server.wait_closed()
        self.tmp.cleanup()

    async def _http(self, method, path, token=None, body=b""):
        headers = ["Host: 127.0.0.1", f"Content-Length: {len(body)}"]
        if token is not None:
            headers.append(f"X-Phone-Agent-Token: {token}")
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = f"{method} {path} HTTP/1.1\r\n" + "\r\n".join(headers) + "\r\n\r\n"
        writer.write(head.encode("ascii") + body)
        await writer.drain()
        raw = await asyncio.wait_for(reader.read(), timeout=5)
        writer.close()
        head_b, _, payload = raw.partition(b"\r\n\r\n")
        return int(head_b.split(b" ")[1]), json.loads(payload.decode("utf-8"))

    def _connect(self):
        code, _ = self.core.new_pair_code()
        self.core.complete_pairing(code, "ab" * 32, "Galaxy", "f" * 64)
        ok, reason = self.core.register_session("ab" * 32, "Galaxy", self.sent.append)
        self.assertTrue(ok, reason)

    async def test_v025_methods_are_supported_and_open_activity_session(self):
        for m in ("batch", "wait_for_text", "wait_idle"):
            self.assertIn(m, bridge.SUPPORTED_METHODS)
            self.assertNotIn(m, bridge.NON_ACTIVITY_METHODS)
        self.assertNotIn("shell", bridge.SUPPORTED_METHODS)
        # 폰 미연결 → 큐 없음 503
        status, body = self.core.submit_command("batch", {"steps": [{"method": "tree"}]})
        self.assertEqual(503, status)
        self.assertEqual("phone_not_connected", body["error"]["message"])
        # 연결 뒤 — 활동 명령으로 세션 시작 · 그대로 전달
        self._connect()
        status, _ = self.core.submit_command("wait_for_text", {"text": "검색 결과", "timeout_ms": 2500})
        self.assertEqual(202, status)
        snap = self.core.session_snapshot()
        self.assertTrue(snap["active"])
        self.assertEqual("wait_for_text", snap["last_method"])

    async def test_batch_and_waits_forward_params_untouched(self):
        self._connect()
        batch_params = {
            "timeout_ms": 12000,
            "delta": True,
            "on_error": "stop",
            "steps": [
                {"method": "tap_node", "params": {"text": "노트북", "role": "button", "resourceId": "search-focusable-input"}, "id": "pick"},
                {"method": "wait_for_text", "params": {"text": "검색 결과", "timeout_ms": 2000}},
                {"method": "type_text", "params": {"resourceId": "search-focusable-input", "text": "노트북", "clear": True}},
                {"method": "key", "params": {"key": "enter"}},
                {"method": "wait_idle", "params": {"quiet_ms": 300}},
            ],
        }
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-batch", "method": "batch", "params": batch_params}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("batch", env["method"])
        self.assertEqual(5, len(env["params"]["steps"]))
        self.assertEqual(batch_params["steps"][0]["params"]["resourceId"], env["params"]["steps"][0]["params"]["resourceId"])
        self.assertEqual(12000, env["params"]["timeout_ms"])
        # wait_for_text — text · exact · package · timeout_ms 그대로
        wft = {"text": "완료", "exact": True, "package": "com.towneers.www", "timeout_ms": 4000}
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-wft", "method": "wait_for_text", "params": wft}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("wait_for_text", env["method"])
        for k, v in wft.items():
            self.assertEqual(v, env["params"][k], k)
        # wait_idle — quiet_ms · timeout_ms 그대로
        wi = {"quiet_ms": 500, "timeout_ms": 6000}
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-wi", "method": "wait_idle", "params": wi}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual("wait_idle", env["method"])
        for k, v in wi.items():
            self.assertEqual(v, env["params"][k], k)
        # screenshot — maxWidth · quality 별칭도 그대로 통과
        shot = {"maxWidth": 540, "quality": 60}
        status, _ = await self._http("POST", "/command", token=self.token,
                                     body=json.dumps({"id": "c-shot", "method": "screenshot", "params": shot}).encode())
        self.assertEqual(202, status)
        env = json.loads(self.sent[-1])
        self.assertEqual(540, env["params"]["maxWidth"])
        self.assertEqual(60, env["params"]["quality"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
