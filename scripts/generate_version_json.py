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
    "v0.1.5 — 치명 크래시 F-A 수정: 자동 권한 온보딩 첫 실행이 IllegalArgumentException(Can only use lower 16 bits for requestCode)로 죽던 문제 — androidx.fragment 1.8.9 를 명시 고정해 FragmentActivity 의 requestCode 검증을 제거(activity 1.9.3 호환). 알림→카메라→배터리→접근성 권한 대화상자가 한 단계씩 순차 표시",
    "치명 크래시 F-B 수정: 접근성 서비스가 시스템에 의해 해제(onUnbind/onDestroy)되는 순간 STOP 알약 창을 새로 addView 하던 BadTokenException 제거 — 해제 중에는 새 창을 절대 addView 하지 않고 기존 창만 안전 제거(addView/updateViewLayout try/catch · 서비스 해제 가드 · lifecycle 로그)",
    "설정 화면에 「페어링 해제 (초기화)」 버튼 추가 — QA 브리지·서버 교체 시 앱 데이터 삭제 없이 다시 페어링(지문·토큰·페어코드만 삭제, 허용 앱·테마·설정 유지)",
    "에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게: 활성 작동 중(ON·동작·CONFIRM)에만 STOP 오버레이 창에 FLAG_KEEP_SCREEN_ON 을 켜고 STOP·OFF·화면 꺼짐·잠금·접근성 서비스 해제 순간 즉시 해제(별도 권한 없음 · 대기 중 배터리 소모 0)",
    "package com.chunbong.phoneagent · SYSTEM_ALERT_WINDOW 없음 · 전용 서명 키 · versionCode 6 / 0.1.5 — SM_S928N 실기기 재검증(권한 revoke 후 첫 실행 크래시 0 · 에이전트 ON 후 브리지 AUTHENTICATED 유지 · STOP·가로 회전·원격 stop)",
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
