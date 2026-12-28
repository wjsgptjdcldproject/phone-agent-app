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
    "v0.2.7 — ambiguous_window 과잉 차단 수정(V027WindowPolicy): 같은 앱의 서브 창(인스타 계정 전환 바텀시트·다이알로그·팝업)은 모호성이 아니다 — 같은 패키지 앱 창은 활성 창(rootInActiveWindow.windowId → focused → 첫 창)으로 재결합해 허용하고, 서로 다른 패키지(분할 화면)가 섞였을 때만 기존 X21 규칙으로 차단",
    "v0.2.7 — 화면 구조 읽기 고속화: 노드당 Binder 호출 축소(actionList 편집 칸만 · hintText·inputType·maxTextLength 필요한 노드만 · packageName 1회) · windowSnapshot/rootWindowId 40ms 캐시 · refreshWindows 1회 순회 통합 · truncate 정규식 사전컴파일 · DataMaskPolicy 숫자·'@' 빠른 선별 — JVM summaryJson(200) 2.27→1.03ms (2.2×)",
    "v0.2.7 — 터치 시각효과 복구: 실기기(SM_S928N·AdrenoVK) AGSL RuntimeShader GPU 파이프라인 생성 실패로 셰이더 창이 투명해지던 문제 — 스프라이트(Canvas) 렌더러를 기본으로(터치 코어·전환 스윕), AGSL 기본 꺼짐(ShaderRenderPolicy)",
    "v0.2.7 — 미니멀 캡슐 아일랜드: 발광 2겹 제거(단색 다크 캡슐+헤어라인 림) · 아바타 이미지/컬러 링 → 상태 점 · 분리 버블·액체 목 제거(결과 글리프는 캡슐 앞자리 배지) · 문구 13.5sp 미디엄",
    "v0.2.7 — phone.py 간편 명령 추가: session --start/--status/--end · open · key · swipe (CLI 0.2.7)",
    "테스트 +12 — Kotlin 632(V027WindowPolicyTest 10 · TreeSummaryPerfV027Test 2) + 브리지 87 + 실행기 32 + CLI 30 · lintDebug Error 0 · versionCode 21 / 0.2.7",
    "package com.chunbong.phoneagent · 전용 서명 키(4055d388…6fa8) · versionCode 21 / 0.2.7",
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
