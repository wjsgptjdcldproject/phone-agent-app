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


if __name__ == "__main__":
    unittest.main(verbosity=2)
