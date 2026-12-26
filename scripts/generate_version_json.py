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
    "v0.1.13 — 작업 세션 기반 상시 아일랜드: session_start(라벨 예: 당근 UI 탐색) 또는 세션 밖 첫 실제 명령이 오면 아일랜드가 바로 올라와 계속 떠 있고(대기 중에도 ‘춘봉 작업 중 · 12초’), 유휴 60초(session_idle_timeout_ms 로 10~300초 조정)·session_end·STOP·WSS 연결 단절·화면 꺼짐·잠금·OFF 에서 아일랜드가 깔끔하게 내려갑니다(좀비 아일랜드 0). FLAG_KEEP_SCREEN_ON 은 활성 세션 중에만 켜고 세션 종료·단절 시 즉시 해제 — 아일랜드가 내려가 있으면 ‘지금 작업 안 함’을 바로 알 수 있습니다",
    "하나하나 실시간 동작 한 줄 표시 — open_app ‘앱 열기 · 당근’(앱 이름 우선 · 없으면 패키지 축약) · tree ‘화면 구조 읽는 중’ · screenshot ‘화면 캡처 중’ · tap_node ‘누르기 · {대상}’(16자 절단 · 민감 키워드·개인정보 패턴은 [가림]) · tap ‘화면 터치 중’ · swipe ‘스크롤 중’ · key back/home ‘뒤로 가기 / 홈으로 가기’ · type_text ‘검색창에 입력 중’ · 오류는 3초 ‘오류 · 사유’ 뒤 대기 복귀",
    "브리지·실행기 로컬 API 에 /session/start · /session/end · /session/status 추가 · RPC session_start · session_end · session_status(기존 /command 명령만 보내도 첫 명령에서 자동 세션 시작 · 60초 유휴로 자동 종료 — 하위 호환 유지) · status 응답에 session_active · session_label · session_idle_remaining_ms · last_command · last_error · last_disconnect_reason 추가",
    "실전 P0 수정 1 — keyword_guard 안전 탈출 내비게이션: 키워드가 걸린 화면(prose·actionable 모두)에서도 key back·key home 과 허용 목록 안 일반 앱(비차단·비하드차단)으로의 open_app 은 허용합니다(Pickle 채팅에서 ‘보안·금융’ 얘기 중에도 다른 앱 열기 가능). 차단/하드 차단 금융·결제·인증 앱 · 허용 목록 밖 · 비밀번호 필드 · CONFIRM 대기 · 잠금 · 화면 꺼짐은 종전처럼 먼저 거부 · 화이트리스트 밖(탭·스와이프·입력·최근 앱)은 계속 4005 keyword_guard",
    "실전 P0 수정 2 — screenshot 마스킹이 0크기·화면 밖 일치 노드 때문에 캡처 전체를 버리지 않습니다: 지금 뷰포트 안에 보이는 flagged 노드만 검게 덮고, 보이지 않는 노드(0크기·교차 면적 0)는 건너뜁니다(skipped_invisible). 보이는 노드인데 가리지 못하거나 손상된 경우만 redaction_unavailable 로 fail-closed 유지",
    "실전 P0 수정 3 — open_app 멱등성: 대상 패키지가 이미 전경에 있으면 startActivity 를 다시 부르지 않고 즉시 ok:true · already_open:true · 아일랜드 ‘이미 열림 · 당근’ · 기기 기본 홈(런처) 패키지(CATEGORY_HOME)를 허용 목록에 없어도 open_app 출발점으로만 허용",
    "연결 강건성 · 정직한 진단: OkHttp pingInterval 30초→15초(half-open TCP 빨리 감지) · CONNECTING 이 3초 넘게 끌면 half-open 으로 보고 새 소켓으로 교체(콜백 폭주 중복은 750ms 디바운스) · 화면 켜짐 시 미인증이면 즉시 재연결 · PAUSED_LOCKED 인데 실제 잠금 아님(USER_PRESENT 놓침) 복구 · 끊김 사유를 정직하게 기록(pong_timeout·replaced·timeout·socketexception·client_closed·send_failed·server_stop → 아일랜드 ‘연결 끊김 · 응답 시간 초과’ 등) · 브리지 /status 에 last_seen_at · disconnect_reason · last_disconnect_at 추가",
    "테스트 +31 — ActivitySessionPolicyTest · CommandLabelPolicyTest · KeywordGuardV013Test · IslandSessionTest 신규 + RedactionPolicyTest · KeepScreenOnPolicyTest · UiSnapshotPolicyTest · ProtocolTest · KeywordGuardV012Test 갱신 → 앱 408 + 브리지 61 + 실행기 30",
    "package com.chunbong.phoneagent · SYSTEM_ALERT_WINDOW 없음 · 전용 서명 키(4055d388…6fa8) · versionCode 14 / 0.1.13",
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
