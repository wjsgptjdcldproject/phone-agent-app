#!/usr/bin/env python3
"""`/phone-agent/` 사이트 분리 검증 — 라이브 `ai-chatroom-download` 무변동 + version.json 스키마.

검사 항목(마스터 플랜 v1.2 §9):
 ① 루트 `version.json`·`index.html`·기존 public 파일이 라이브와 **바이트 동일**(충돌 0)
 ② 변경은 `phone-agent/**` 추가 + `_headers` 의 `/phone-agent/*` 규칙 1건뿐
 ③ `/phone-agent/version.json` 스키마(app_name·package·latest_version·tag·apk 등)와 URL/SHA-256
 ④ `/phone-agent/index.html` — 설치 전 안내(Play Protect 2단계·Auto Blocker·adb 대체) 포함,
    외부 스크립트·인라인 스크립트 0(CSP `script-src 'self'`)

사용:
  python3 scripts/validate_phone_agent_site.py --site-dir ../phone-agent-download-site \
      --live-public ../ai-chatroom-download-site/public
  python3 scripts/validate_phone_agent_site.py --manifest-only site-bundle/phone-agent/version.json
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

PKG = "com.chunbong.phoneagent"
APP_NAME = "폰-에이전트-앱"
HEADER_BLOCK = """# [/phone-agent/] 폰-에이전트-앱 전용 경로 (피클과 아이들과 분리) — 추가 규칙 1건
/phone-agent/*
  Cache-Control: no-cache
  X-Content-Type-Options: nosniff
"""
REQUIRED_INDEX_TOKENS = [
    "Play Protect",
    "자세히",
    "그래도 설치",
    "보안 위험 자동 차단",
    "adb install",
    "version.json",
    "phone-agent",
]
HEX64 = re.compile(r"^[0-9a-f]{64}$")


def sha256(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def validate_manifest(manifest_path: Path, errors: list[str], require_released: bool = False) -> dict:
    if not manifest_path.exists():
        errors.append(f"version.json 없음: {manifest_path}")
        return {}
    try:
        m = json.loads(manifest_path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        errors.append(f"version.json 파싱 실패: {exc}")
        return {}
    if m.get("schema_version") != 1:
        errors.append("schema_version != 1")
    if m.get("app_name") != APP_NAME:
        errors.append(f"app_name != {APP_NAME}: {m.get('app_name')!r}")
    if m.get("package") != PKG:
        errors.append(f"package != {PKG}: {m.get('package')!r}")
    if m.get("scope") != "phone-agent":
        errors.append("scope != phone-agent (루트 /version.json 과 분리 표시)")
    ver = m.get("latest_version") or ""
    if not re.match(r"^\d+\.\d+\.\d+$", ver):
        errors.append(f"latest_version 형식 오류: {ver!r}")
    if m.get("tag") != f"v{ver}":
        errors.append(f"tag 는 v{ver} 여야 합니다: {m.get('tag')!r}")
    if not isinstance(m.get("version_code"), int) or m["version_code"] < 1:
        errors.append("version_code 양의 정수 아님")
    for key in ("min_supported_version", "force_update", "build_status", "repository", "apk", "release_notes"):
        if key not in m:
            errors.append(f"필수 키 없음: {key}")
    status = m.get("build_status")
    if status not in ("prepared", "released"):
        errors.append(f"build_status 알 수 없음: {status!r}")
    if require_released and status != "released":
        errors.append("릴리스 검증인데 build_status != released")
    apk = m.get("apk") or {}
    repo = m.get("repository") or ""
    tag = m.get("tag") or ""
    if status == "released":
        expected_url = f"https://github.com/{repo}/releases/download/{tag}/phone-agent-v{ver}.apk"
        if apk.get("url") != expected_url:
            errors.append(f"apk.url 불일치: {apk.get('url')!r} != {expected_url!r}")
        if not HEX64.match(str(apk.get("sha256") or "")):
            errors.append("apk.sha256 이 hex 64 가 아닙니다")
        if not isinstance(apk.get("size_bytes"), int) or apk["size_bytes"] <= 0:
            errors.append("apk.size_bytes 양의 정수 아님")
        if not m.get("released_at"):
            errors.append("released_at 없음")
    else:
        # prepared: APK 자리표시 허용(공개 전)
        if apk.get("sha256") not in (None, "pending"):
            errors.append("prepared 인데 sha256 이 채워졌습니다 — released 로 바꿔 주세요")
    if not isinstance(m.get("release_notes"), list) or not m["release_notes"]:
        errors.append("release_notes 비어 있음")
    return m


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--site-dir", default=None, help="스테이징 사이트 루트(public/ 포함)")
    ap.add_argument("--live-public", default=None, help="라이브 사이트 public/ 폴더")
    ap.add_argument("--manifest-only", default=None, help="version.json 단독 검사")
    ap.add_argument("--require-released", action="store_true")
    args = ap.parse_args()

    errors: list[str] = []

    if args.manifest_only:
        validate_manifest(Path(args.manifest_only), errors, require_released=args.require_released)
        if errors:
            print("FAIL — version.json")
            for e in errors:
                print(" -", e)
            return 1
        print(f"OK — {args.manifest_only} 스키마·URL·SHA 검증 통과")
        return 0

    if not args.site_dir or not args.live_public:
        ap.error("--site-dir 와 --live-public 이 필요합니다(또는 --manifest-only)")
    staging = Path(args.site_dir) / "public"
    live = Path(args.live_public)
    if not staging.exists() or not live.exists():
        print(f"경로 없음: {staging} / {live}")
        return 1

    live_files = sorted(p.relative_to(live).as_posix() for p in live.rglob("*") if p.is_file())
    stage_files = sorted(p.relative_to(staging).as_posix() for p in staging.rglob("*") if p.is_file())

    # ① 기존 파일 바이트 동일(루트 version.json 포함) — phone-agent/** 는 이 앱 전용 경로라 재배포(릴리스 갱신) 허용
    for rel in live_files:
        if rel == "_headers" or rel.startswith("phone-agent/"):
            continue
        sp = staging / rel
        if not sp.exists():
            errors.append(f"라이브 파일 누락: {rel}")
        elif sha256(sp) != sha256(live / rel):
            errors.append(f"라이브 파일 변동(금지): {rel}")

    # ② 추가/변경 파일은 phone-agent/** + _headers 뿐
    added = [f for f in stage_files if f not in live_files]
    unexpected = [f for f in added if not f.startswith("phone-agent/")]
    if unexpected:
        errors.append(f"허용되지 않은 추가 파일: {unexpected}")

    # ③ _headers — /phone-agent/* 규칙 정확히 1개 추가, 나머지 동일
    live_headers = (live / "_headers").read_text(encoding="utf-8")
    stage_headers = (staging / "_headers").read_text(encoding="utf-8")
    if header_block_count(stage_headers) != 1:
        errors.append("_headers 에 /phone-agent/* 규칙이 정확히 1건이 아닙니다")
    if header_block_count(live_headers) > 1:
        errors.append("라이브 _headers 에 /phone-agent/* 규칙이 2건 이상입니다")
    # 라이브에 이미 규칙이 있는 재배포와 첫 배포(규칙 없음) 둘 다: 규칙 블록을 뺀 나머지만 같으면 된다
    if strip_phone_agent_block(stage_headers) != strip_phone_agent_block(live_headers):
        errors.append("_headers 의 기존 내용이 변했습니다(/phone-agent/* 규칙 외 diff 0 이어야 함)")

    # ④ version.json
    manifest = validate_manifest(staging / "phone-agent" / "version.json", errors, require_released=args.require_released)

    # ⑤ index.html — 설치 전 안내·CSP 안전
    index = staging / "phone-agent" / "index.html"
    if not index.exists():
        errors.append("phone-agent/index.html 없음")
    else:
        html = index.read_text(encoding="utf-8")
        for tok in REQUIRED_INDEX_TOKENS:
            if tok not in html:
                errors.append(f"index.html 필수 안내 없음: {tok!r}")
        if re.search(r"<script[^>]*>(?!\s*</script>)", html):
            errors.append("index.html 에 인라인 스크립트 금지(CSP script-src 'self')")
        if re.search(r"<script[^>]+src=[\"']https?://", html):
            errors.append("index.html 에 외부 스크립트 금지")
        if re.search(r"<style[^>]*>", html):
            errors.append("index.html 에 인라인 스타일 금지(CSP style-src 'self')")
        if "app.js" not in html or "styles.css" not in html:
            errors.append("index.html 이 app.js · styles.css 를 참조하지 않습니다")

    if errors:
        print("FAIL — /phone-agent/ 사이트 검증 실패")
        for e in errors:
            print(" -", e)
        return 1
    print(
        "OK — /phone-agent/ 사이트 검증 통과 · "
        f"라이브 파일 {len(live_files)}개 바이트 동일 · 추가 {len(added)}개(전부 phone-agent/) · "
        f"_headers 규칙 1건 · version.json status={manifest.get('build_status')}"
    )
    return 0


def header_block_count(text: str) -> int:
    count = 0
    lines = text.splitlines()
    i = 0
    while i < len(lines):
        if lines[i].strip() == "/phone-agent/*":
            count += 1
        i += 1
    return count


def strip_phone_agent_block(text: str) -> str:
    out = []
    lines = text.splitlines()
    i = 0
    while i < len(lines):
        if lines[i].strip().startswith("# [/phone-agent/]"):
            i += 1
            while i < len(lines) and (lines[i].startswith("/phone-agent/") or lines[i].startswith("  ")):
                i += 1
            continue
        out.append(lines[i])
        i += 1
    return "\n".join(out).rstrip("\n") + "\n"


if __name__ == "__main__":
    sys.exit(main())
