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
    "v0.2.1 — 심화 QA F1~F5 수정: F1 유리판 스테일 자동 제거 차단(표시 세대 showSeq · mainHandler.removeCallbacks · stop() 뒤 frameToken 으로 예약 프레임 재무장 금지 → 실패 뒤 연쇄 unknown 소멸) · F2 capture_secure 오탐 제거(AOSP 333ms 스크린샷 간격 스로틀 ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT 는 보안 신호 아님 · 350ms 안이면 프로브 생략 · SECURE_WINDOW(6) 등만 차단) · F3 DispatchGate 거절 원인 분리(preview_lost · service_changed + logcat 'denied stage=…' / 'gate denied reason=…') · F4 app_map 전경 패키지 대조(tree 응답 package · HybridReadPolicy.hintMatchesForeground/resolveHint · bestMatch 패키지 검증 · 브리지 tree 응답으로 ui_pkg 보정 → 다른 앱 화면 당근 힌트 오분류 차단) · F5 screenshot if_none_match rev 비교 순서 교정(fresh 읽기 전 revBefore 캡처 + 화면 다이제스트 동일 확인 → unchanged:true, matched: rev|frame_hash)",
    "터치 흔적 UX (혜성 님 확정 — 다이나믹 아일랜드 톤): 선명한 글래스/글로우 터치 포인터(방사형 액센트 발광 헤일로 + 밝은 글래스 코어 + 크리스프 링 + 탭 순간 플래시) + 2중 퍼지는 글로우 리플 링 · 전체 가시 0.85~1.1초(950ms: 90ms 빠른 등장 → 탭 순간 리플 확장 → 끝 300ms 부드러운 페이드아웃 → 60ms 뒤 창 제거) · 다음 터치가 오면 새 표시 세대로 이전 잔상을 깔끔히 갈아 끼움 · 실행 타임라인 불변(고속 모드 리드 80ms·재확인 40ms 그대로 — 실행과 시각 잔상 완전 분리) · 좌상단 (0,0)·화면 전체 테두리 금지 유지",
    "브리지: tree 응답의 result.package 로 ui_pkg 보정(스트림 없이도 스테일 해소) · 실행기 변화 없음 · 새 메서드·새 권한·새 저장소 없음(SYSTEM_ALERT_WINDOW 없음)",
    "테스트 +19 — Kotlin 482(TouchTracePolicy 6 · ScreenshotProbePolicy 4 · ControllerV021Regression 6 · DispatchGate +1 · HybridReadPolicy +1 · FrameHashPolicy +1) + 브리지 72(+1) + 실행기 32 · lintDebug Error 0 · validators OK",
    "package com.chunbong.phoneagent · 전용 서명 키(4055d388…6fa8) · versionCode 16 / 0.2.1",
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
