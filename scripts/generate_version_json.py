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
    "v0.2.3 — 「C · 펄 글래스 오로라」 AGSL 적용: 터치 코어를 진주빛 광원 렌즈(Ø172px≈57dp) + 1.5px 콘익 오로라 림 + 2겹 리플(420ms)로 바꿨습니다 — Android 13+ AGSL RuntimeShader 1프로그램 3패스(블룸·플래시 / 진주 광원 오브 / 림·글린트·리플), 터치점 중심 232dp bounding 창에서만 그려 가볍게 유지 · Android 12 이하는 같은 셰이더에서 구운 스프라이트 폴백 · 유리판은 빛 테두리·이동 커서·배너만 담당(코어 창 실패 시 v0.2.1 포인터 자동 폴백)",
    "v0.2.3 — open_app 직전 옛 화면 스크린샷 1장을 재사용한 좌→우 앱 전환 스윕 720ms: front(p)=20+1100·p^0.92 · ±13px 사인 경계 리본 · 옛 화면 +58px 패럴랙스 · 투명 굴절 유리광 밴드(물결 4줄·오로라 스트릭 5줄·진주 글린트 12점) · 보안 화면·스로틀 창은 밴드만(옛 화면 없음) · Android 12 이하는 밴드 스프라이트 폴백 · 새 명령·STOP·화면 꺼짐·잠금·세션 종료·오류에서 즉시 취소",
    "타임라인 불변 — v0.2.1 TouchTracePolicy(고속 리드 80ms · 등장 90ms · 총 950ms · 페이드 650→950ms · 탭 플래시 240ms)와 v0.2.2 N-1~N-6 수정분 무변경 · 브리지·실행기 변화 없음 · 새 권한 없음(SYSTEM_ALERT_WINDOW 없음)",
    "테스트 +18 — Kotlin 515(AuroraPearlPolicyTest 8 · ControllerV023RegressionTest 10) + 브리지 73 + 실행기 32 · lintDebug Error 0 · validators OK",
    "package com.chunbong.phoneagent · 전용 서명 키(4055d388…6fa8) · versionCode 18 / 0.2.3",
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
