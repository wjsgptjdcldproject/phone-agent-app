#!/usr/bin/env python3
"""GitHub Actions 워크플로 초안 검증 — 액션 커밋 SHA 고정 · 필수 잡/스텝 · 시크릿 이름.

사용:
  python3 scripts/validate_workflows.py [--dir .github/workflows]
YAML 파서 없이(의존성 0) 줄 단위로 점검한다.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

SHA_RE = re.compile(r"^[0-9a-f]{40}$")
REQUIRED_FILES = ["android-build.yml", "build-phone-agent.yml"]

# build-phone-agent.yml (4단계 릴리스 초안)에 반드시 있어야 하는 것
REQUIRED_TOKENS = {
    "build-phone-agent.yml": [
        "on:",
        "tags: ['v*']",
        "testDebugUnitTest",
        "assembleRelease",
        "assembleDebug",
        "apksigner",
        "sha256sum",
        "generate_version_json.py",
        "validate_phone_agent_site.py",
        "verify_blocked_config.py",
        "validate_workflows.py",
        "PHONE_AGENT_KEYSTORE_BASE64",
        "PHONE_AGENT_KEYSTORE_PASSWORD",
        "PHONE_AGENT_KEY_ALIAS",
        "PHONE_AGENT_KEY_PASSWORD",
        "phone-agent-v${VERSION}.apk",
        "phone-agent/version.json",
        "phone-agent-site-bundle",
        # 라이브 사이트 자동 배포 금지(수동 승인 후)
        "NEVER_DEPLOY_LIVE",
    ],
    "android-build.yml": [
        "testDebugUnitTest",
        "assembleDebug",
        "assembleRelease",
    ],
}

# 어떤 워크플로에서도 금지되는 것
FORBIDDEN = [
    ("wrangler pages deploy", "라이브 ai-chatroom-download 덮어쓰기 자동 배포 금지"),
    ("CLOUDFLARE_API_TOKEN", "Cloudflare 배포 토큰을 워크플로에 두지 않는다"),
]

ACTION_LINE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)\s*(?:#\s*(.*))?$")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default=".github/workflows")
    args = ap.parse_args()
    wf_dir = Path(args.dir)
    errors: list[str] = []

    for name in REQUIRED_FILES:
        if not (wf_dir / name).exists():
            errors.append(f"missing workflow: {wf_dir / name}")
    if errors:
        print("\n".join(errors))
        return 1

    for name in REQUIRED_FILES:
        path = wf_dir / name
        text = path.read_text(encoding="utf-8")
        for tok in REQUIRED_TOKENS.get(name, []):
            if tok not in text:
                errors.append(f"{name}: 필수 토큰 없음 → {tok!r}")
        for bad, why in FORBIDDEN:
            # 주석(#)이 아닌 실제 실행 줄에만 금지 토큰이 없어야 한다
            if any(bad in ln.split("#", 1)[0] for ln in text.splitlines()):
                errors.append(f"{name}: 금지 토큰 {bad!r} — {why}")
        for i, line in enumerate(text.splitlines(), 1):
            m = ACTION_LINE.match(line)
            if not m:
                continue
            ref = m.group(1).strip().strip('"\'')
            if ref.startswith("./"):
                continue
            if "@" not in ref:
                errors.append(f"{name}:{i}: uses 에 @ref 없음 → {ref}")
                continue
            _, ver = ref.rsplit("@", 1)
            if not SHA_RE.match(ver):
                errors.append(f"{name}:{i}: 액션이 커밋 SHA 로 고정되지 않음 → {ref}")
        # 들여쓰기/탭 검사
        if "\t" in text:
            errors.append(f"{name}: 탭 문자 금지(YAML)")

    if errors:
        print("FAIL — 워크플로 검증 실패")
        for e in errors:
            print(" -", e)
        return 1
    print("OK — 워크플로 2개 검증 통과 · 액션 전부 커밋 SHA 고정 · 라이브 자동 배포 토큰 0")
    return 0


if __name__ == "__main__":
    sys.exit(main())
