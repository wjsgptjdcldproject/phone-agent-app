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
    "v0.2.2 — SM_S928N v0.2.1 실기기 QA 결함 N-1~N-6 수정: N-1 연속 screenshot 333ms 스로틀의 capture_secure(4005) 오판 제거 — captureOnce 도 ScreenshotProbePolicy 하나로 380ms 안전 간격 대기 + errorCode 3(INTERVAL_TIME_SHORT) 1회 재시도 + 로그, 재시도 후에도 스로틀이면 4005 가 아니라 재시도 가능한 4008 capture_throttled 로 구분 · N-2 open_app 첫 호출 verified:false(foreground_mismatch) 수정 — 전경 확정 최소 관측 창 900ms(FastModePolicy 350ms 창은 앱 첫 전환 ~500ms 에 짧았다) + 이벤트 대기 재판정 + 기한 직전 강제 창 재확인 · N-3 앱 전환 직후 첫 tree 에 app_map 힌트 적용 — 브리지가 전체 힌트 카탈로그(app_map_hints)를 함께 보내고 폰이 패키지별 캐시 후 전경 패키지로 선택 · N-4 no-op(no_change) 탭의「확인하지 못했어요」경고 카드 제거 — 조용한 한 줄 「변화 없음 · 그대로예요」+ 자동 펼침 금지 + 중립(!) 아이콘 · N-5 if_none_match unchanged 응답의 rev 불필요 +1 제거(peekSemanticTree — 같은 rev 로 계속 스킵) · N-6 안전 여유 마진 확대(SAFE_GAP_MS 350→380ms · 서버 최소 333ms + 47ms) · 가벼운 트리 연산(정렬·중간 map·O(n²) 검사 제거, 한 번의 순회로 보임/화면 밖 분리)",
    "브리지 v0.2.2 (N-3): tree 요청에 저장된 app-map 전체 힌트 카탈로그 app_map_hints(최대 8개 앱) 자동 첨부(기존 app_map_hint 는 그대로) · 실행기 변화 없음 · 새 메서드·새 권한·새 저장소 없음(SYSTEM_ALERT_WINDOW 없음)",
    "테스트 +15 — Kotlin 497(ScreenshotProbePolicy 6 · ControllerV022Regression 7 · PostVerifyPolicy +2 · ActionPhrases +1 · IslandLayoutTest +1 · HybridReadPolicy +1 · SemanticTreePolicy +1) + 브리지 73(+1) + 실행기 32 · lintDebug Error 0 · validators OK",
    "package com.chunbong.phoneagent · 전용 서명 키(4055d388…6fa8) · versionCode 17 / 0.2.2",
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
