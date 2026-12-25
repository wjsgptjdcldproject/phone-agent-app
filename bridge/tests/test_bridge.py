"""phone-agent-bridge 코어 정책 단위 테스트(표준 unittest).

실행: python3 -m unittest discover -s bridge/tests -v
"""
import asyncio
import json
import os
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


if __name__ == "__main__":
    unittest.main(verbosity=2)
