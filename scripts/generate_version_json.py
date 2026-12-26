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
    "v0.2.0 — 4종 하이브리드 화면 읽기: ① app-map 캐시 힌트(tree 응답 app_map:{screen, matched, missing, complete} · 브리지 GET/POST /app-map · tree 자동 힌트) ② AccessibilityEvent 스트림(stream_start/stream_stop/stream_state · 이벤트 핸들러 즉시 반환 · 코얼레싱 120ms·초당 8회·quiet 80ms → ui_diff 알림 → 브리지 GET /events 롱폴) ③ 초경량 의미 트리(tree 노드에 t 텍스트 마스킹·d·f 플래그 비트·id 포함 · 래퍼 축소 · 보이는 노드 우선 · 캡 200 · API 33+ prefetch) ④ 예외 시에만 screenshot 1장(needs_screenshot · if_none_match 해시 스킵 · max_w·q·crop · 프로브 18MB 비트맵 복사 제거)",
    "고속 모드(폰 설정 토글 또는 session_start fast_mode · 세션 동안만): 리드 250→80ms · 재확인 270→40ms · 고정 650ms 후검증 대기 제거(이벤트 기반 settle) · 같은 스냅샷 재사용(≤120ms) · 명령당 트리 재읽기 5~6회→1회 → tap_node 180~330ms 목표(일반 모드는 기존 타임라인 그대로) · 동작 응답에 rev·events·settled_ms·mode·timings",
    "스마트 가드 v2 (L0/L1/L2): 일반 앱 산문의 민감 단어(당근 ‘노트북’ 검색 결과·채팅 목록 미리보기·나의 당근 등)는 더 이상 tap·swipe 를 4005 로 막지 않습니다 — L1 마스킹·라벨(kw)로 탐색 계속 · 스크린샷이 못 덮으면 4005 대신 텍스트 모드로 강등 · 실제 위험 동작만 CONFIRM(L2): 짧은 위험 버튼 라벨(송금·결제하기·삭제·보내기…), 위험 리소스 id, 민감 입력 필드(OTP·카드·계좌·비밀번호), 확인 대화상자 버튼 · 비밀번호 필드는 필드 단위(화면에 있어도 back/home/open_app 허용) · 차단 패키지 42·하드 차단 8·allowlist default-deny·미분류 키워드 fail-closed 유지",
    "실기기 QA B-1~B-5 수정: B-1 session_start RPC 가 -32601 method_not_found 로 떨어지던 분기 누락(아일랜드 ‘오류 · 모르는 명령’ 3초) 수정 · B-2 open_app 진행 문구가 직전 전경 앱이 아니라 대상 앱(‘당근 여는 중’) · B-3 세션 명령 한 줄이 옛 ActionPhrases 진행 문구로 덮이지 않음 · B-4 좌표 없는 동작(open_app·key·type_text·screenshot·tree)은 GlassOverlay 완전 생략(좌상단 (0,0) 번쩍임·화면 전체 테두리 제거) · B-5 실제 tap/swipe 좌표는 350ms 페이드아웃 잔상 유지 후 자동 정리(hide 즉시는 STOP·취소·화면 꺼짐·오류만)",
    "브리지: GET /events?since=<rev>&timeout_ms= 롱폴 · GET /ui/state · GET/POST /app-map · /session/start fast_mode · /status ui_rev·ui_pkg·ui_events · WSS ui_diff notification 처리 · 실행기 stream_start·stream_stop·stream_state 추가(셸 금지 유지)",
    "테스트 +67 — Kotlin 463(신규 55: FastModePolicy·PreviewOverlayPolicy·DataMaskPolicy·FrameHashPolicy·EventStreamPolicy·HybridReadPolicy·SemanticTreePolicy·SmartGuardV020·ControllerV020Regression·SessionFastMode) + 브리지 71(+10) + 실행기 32(+2) · lintDebug Error 0 · validators OK",
    "package com.chunbong.phoneagent · SYSTEM_ALERT_WINDOW 없음 · 전용 서명 키(4055d388…6fa8) · versionCode 15 / 0.2.0",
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
