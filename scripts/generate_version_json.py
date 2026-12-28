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
    "v0.2.5 — 고속·정밀 업데이트: batch 연속 실행 — 여러 단계(tap_node → wait_for_text → type_text → key enter …)를 1회 요청으로 폰 안에서 순차 실행하고 실패 지점과 직후 트리 델타만 돌려줍니다(최대 20단계 · 별칭 type_into · ime_enter · wait · 중첩 batch 금지)",
    "v0.2.5 — 폰 내부 이벤트 기반 대기 wait_for_text · wait_idle: 외부 폴링 왕복 없이 폰 안에서 화면 글자를 기다리거나 화면이 조용해질 때까지(quiet_ms) 기다렸다가 결과를 돌려줍니다(시간 초과 4004 wait_timeout)",
    "v0.2.5 — 정밀 node 타깃팅: tap_node 에 role(button·editable·checkbox·switch·text·image·tab·chip) · resourceId · contentDesc 필터 추가, EditText 오인 방지(기본 actionable 은 editable 배제 · role=editable 은 editable 만), type_text 는 resourceId·contentDesc 로 입력 칸을 지정하고 입력 직전 트리를 다시 확인합니다",
    "v0.2.5 — 고속 저용량 캡처: screenshot 에 maxWidth(240~1440 · 예 540) · quality(30~90 · 예 60) 별칭 추가(기본 720px·70 불변 · 기존 max_w·q 호환)",
    "v0.2.5 — 4005/recents 가드 개선: 최근 앱·홈 화면으로 바뀌었을 때 tree·screenshot 이 4005 hard_blocked 로 막히던 오판 수정 — 홈(런처) 표면은 관찰과 내비게이션 키(back·home·recents)만 허용, SystemUI 표면은 내비게이션 키 탈출만 허용, 금융·결제·인증 등 차단·하드 차단 패키지 차단은 그대로 유지",
    "v0.2.5 — 고정 직통 CLI phone.py 추가(status · tree · shot --w 540 --q 60 · tap · type · batch · wait · 오류 코드 4005·4012 등 표시) · v0.2.4 PR-1~3 포함(전경 이탈 4012 · 대상 지정 입력 · BOOTSTRAP)",
    "테스트 +30 — Kotlin 617(V025FastPolicyTest 13 · V025NavGuardPolicyTest 7 · ControllerV025RegressionTest 10) + 브리지 87 + 실행기 32 + CLI 20 · lintDebug Error 0 · versionCode 19 / 0.2.5",
    "package com.chunbong.phoneagent · 전용 서명 키(4055d388…6fa8) · versionCode 19 / 0.2.5",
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
