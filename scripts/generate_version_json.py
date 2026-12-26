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
    "v0.1.12 — 저전력 상시 대기 모드(Idle Standby ↔ Active Execution): 평소 명령이 없는 대기(ARMED idle)에는 FLAG_KEEP_SCREEN_ON 해제 · 지속 폴링 0 · WSS 연결/하트비트만 저전력으로 유지하고, 실제 명령(open_app·tap_node·tree·screenshot 등)이 들어온 순간부터 20초(StandbyPolicy.ACTIVE_WINDOW_MS)만 Active(화면 유지·오버레이 활성)로 전환한 뒤 무조작이면 다시 저전력 대기로 복귀. status·hello·stop 은 깨우지 않음 · 화면이 꺼진 ARMED 대기는 세션(STOP 핸들·FGS·WSS) 유지(명령은 4006 screen_off 거부)",
    "네트워크 변경 콜백(onAvailable) 시 직전 망 키와 무관하게 즉시 WSS 재연결 · 지수 백오프 초기화(ReconnectTriggerPolicy v0.1.12 · ReverseWssClient.doReconnectNow attempt=0)",
    "재부팅 자동 복귀(BOOT_COMPLETED · BootReceiver): 사용자가 에이전트를 ON 으로 켜 둔 상태였다면(resumeAfterBoot) 재부팅 뒤 저전력 대기로 자동 복귀 — OFF·STOP·자동 OFF 로 끈 경우 절대 복귀 안 함 · 잠금화면이면 PAUSED_LOCKED 로 두고 잠금 해제 전까지 세션을 열지 않음(잠금·생체인증 우회 0) · 접근성 서비스가 늦게 붙으면 연결 시점에 복귀",
    "keyword_guard 과차단 개선(보안선 유지): 일반 앱(허용 목록 안)의 채팅 목록 미리보기 같은 산문 안에서만 민감 키워드가 일치하면 tree·screenshot 읽기 전용 조회를 허용하되 일치 노드를 마스킹(tree: redacted=[redacted] 표식 · screenshot: 일치 노드 영역을 비트맵에서 검게 덮음) — 탭·롱프레스·스와이프·입력·키·open_app 은 계속 4005 keyword_guard 차단",
    "편집 필드·힌트·짧은 액션 라벨(송금·결제하기 등 버튼)·미분류 키워드는 ACTIONABLE 로 읽기 포함 전부 차단(fail-closed) · 민감 앱 패키지(은행·카드·인증·결제)는 패키지 단계에서 먼저 차단(BLOCKED_APP/HARD_BLOCKED) · 비밀번호 필드는 PASSWORD_FIELD 유지 · 차단 시 원문 없이 진단 메타데이터(error.data: reason·keyword_category·keyword_scope·matched_condition·action) 포함",
    "자동 OFF 설정에 「항상」(0 = 자동 OFF 없음 · 저전력 상시 대기) 추가 · 홈에 대기 모드(저전력 대기/활성) 표시 · status 응답에 standby·keep_screen_on·active_window_ms·active_window_remaining_ms 추가 · STOP 핸들(우측 상단 엣지 접힘/펼침) 구조 유지",
    "테스트 +35 — StandbyPolicyTest · BootRestorePolicyTest · RedactionPolicyTest · KeywordGuardV012Test · TreeSummaryRedactionTest · ProtocolKeywordDataTest 신규 → 앱 377 + 브리지 53 + 실행기 28",
    "package com.chunbong.phoneagent · SYSTEM_ALERT_WINDOW 없음 · 전용 서명 키(4055d388…6fa8) · versionCode 13 / 0.1.12",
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
