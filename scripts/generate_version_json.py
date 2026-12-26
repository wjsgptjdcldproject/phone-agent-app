#!/usr/bin/env python3
"""`/phone-agent/version.json` 생성기 — 「피클과 아이들」 루트 `/version.json` 과 절대 섞지 않는다.

스키마(마스터 플랜 v1.2 §9):
  schema_version, app_name, package, latest_version, version_code, min_supported_version,
  force_update, released_at, build_status, tag, repository,
  apk { filename, url, sha256, size_bytes }, release_notes[]

사용(CI 릴리스):
  python3 scripts/generate_version_json.py --version 0.1.1 --version-code 2 --tag v0.1.1 \
      --apk dist/phone-agent-v0.1.1.apk --released-at 2026-12-24 --status released \
      --out site-bundle/phone-agent/version.json
사용(공개 전 준비물):
  python3 scripts/generate_version_json.py --version 0.1.1 --version-code 2 --tag v0.1.1 \
      --status prepared --out public/phone-agent/version.json
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

PACKAGE = "com.chunbong.phoneagent"
APP_NAME = "폰-에이전트-앱"
DEFAULT_REPO = "wjsgptjdcldproject/phone-agent-app"
SCHEMA_VERSION = 1
DEFAULT_NOTES = [
    "v0.1.9 — E2E 핫픽스: 노드 트리 상한 확대(깊이 12→30 · 300→500노드) — KakaoTalk 등 Compose UI 가 12단계에서 잘려 텍스트 노드에 닿지 못하던 문제",
    "E2E 핫픽스: 민감 동작(CONFIRM) 판정을 화면 전체 텍스트 첫 200자 대신 「탭 지점 대상 노드」의 라벨(text·contentDescription·hint) 기준으로 — TargetIdentityPolicy.labelAt() · GuardContext.tapTargetText",
    "④ 외부망 재연결 — NetworkCallback 4콜백(onAvailable·onLost·onCapabilitiesChanged·onLinkPropertiesChanged)을 ReconnectTriggerPolicy 로 판정: VPN 아래 물리망 교체(Wi‑Fi↔LTE)·경로(DNS/interface) 변경·동작/승인 중 상태·validated 복귀까지. ReverseWssClient 는 CONNECTING 중 중복 재연결 요청 무시",
    "A24 UI 스냅샷 — AgentController.uiState(UiSnapshot: agent·link·a11yConnected·pairing·lastDisconnect) StateFlow · 해제 사유(onUnbind·억제) 기록과 disconnectNotice 표시로 접근성 연결/해제·브리지 연결·페어링 변화가 홈 화면에 즉시 반영",
    "A27 KEEP_SCREEN_ON — KeepScreenOnTracker(desired/applied) 로 updateViewLayout 실패 시 flags 롤백 + 같은 값 재시도 가능",
    "A25 자동 권한 온보딩 — AutoOnboardingState.generation·isScheduled·busy 로 지연 콜백 경합 차단",
    "⑥ 생존성 — StartupReconcilePolicy 로 기동 직후 유령 agentOn 정리 · onTaskRemoved 명시 · isBackgroundRestricted 점검과 One UI 백그라운드 사용 제한 안내",
    "A28 아일랜드 미리보기 취소(stopAll·화면 꺼짐·teardown·unbind·unpair) · A37 페어링 만료 경계를 PairingExpiryPolicy 로 통일(now >= exp)",
    "package com.chunbong.phoneagent · SYSTEM_ALERT_WINDOW 없음 · 전용 서명 키(4055d388…6fa8) · versionCode 10 / 0.1.9",
]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True, help="X.Y.Z")
    ap.add_argument("--version-code", type=int, required=True)
    ap.add_argument("--tag", required=True, help="vX.Y.Z")
    ap.add_argument("--apk", default=None, help="서명된 릴리스 APK 경로(status=released 필수)")
    ap.add_argument("--status", choices=["prepared", "released"], default="prepared")
    ap.add_argument("--released-at", default=None)
    ap.add_argument("--min-supported", default="0.1.0")
    ap.add_argument("--min-version-code", type=int, default=1)
    ap.add_argument("--force-update", action="store_true")
    ap.add_argument("--repo", default=DEFAULT_REPO)
    ap.add_argument("--notes", nargs="*", default=None)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    if not args.tag.startswith("v") or args.tag[1:] != args.version:
        print(f"tag({args.tag}) 는 v{args.version} 여야 합니다", file=sys.stderr)
        return 2

    filename = f"phone-agent-v{args.version}.apk"
    url = f"https://github.com/{args.repo}/releases/download/{args.tag}/{filename}"

    if args.status == "released":
        if not args.apk:
            print("status=released 에는 --apk 가 필요합니다", file=sys.stderr)
            return 2
        apk_path = Path(args.apk)
        if not apk_path.exists():
            print(f"APK 없음: {apk_path}", file=sys.stderr)
            return 2
        data = apk_path.read_bytes()
        apk_info = {
            "filename": filename,
            "url": url,
            "sha256": hashlib.sha256(data).hexdigest(),
            "size_bytes": len(data),
        }
    else:
        apk_info = {"filename": None, "url": None, "sha256": None, "size_bytes": None}

    manifest = {
        "schema_version": SCHEMA_VERSION,
        "app_name": APP_NAME,
        "package": PACKAGE,
        "latest_version": args.version,
        "version_code": args.version_code,
        "min_supported_version": args.min_supported,
        "min_version_code": args.min_version_code,
        "force_update": bool(args.force_update),
        "released_at": args.released_at if args.status == "released" else None,
        "build_status": args.status,
        "tag": args.tag,
        "repository": args.repo,
        "apk": apk_info,
        "release_notes": args.notes or DEFAULT_NOTES,
        # 이 파일은 /phone-agent/ 전용 — 루트 /version.json(피클과 아이들)과 무관
        "scope": "phone-agent",
    }

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {out} (status={args.status}, version={args.version}, code={args.version_code})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
