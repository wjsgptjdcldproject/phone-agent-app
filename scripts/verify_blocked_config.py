#!/usr/bin/env python3
"""차단 목록(`blocked_packages_kr.json`) 로드 검증 — 자산 정본과 테스트 사본 대조 + 스키마·중복 검사.

사용:
  python3 scripts/verify_blocked_config.py [--repo-dir .]
종료 코드 0 = 통과. 실패 시 무엇이 다른지 출력하고 1.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

ASSET = "app/src/main/assets/config/blocked_packages_kr.json"
TEST_COPY = "app/src/test/resources/blocked_packages_kr.json"
EXPECTED_PACKAGES = 35
EXPECTED_HARD_BLOCK = 8
EXPECTED_KEYWORDS = 14
REQUIRED_HARD = {
    "com.chunbong.phoneagent",
    "com.android.systemui",
    "com.android.settings",
    "com.samsung.android.settings",
    "com.android.packageinstaller",
    "com.google.android.packageinstaller",
    "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
}


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo-dir", default=str(Path(__file__).resolve().parent.parent))
    args = ap.parse_args()
    root = Path(args.repo_dir)

    asset = root / ASSET
    test_copy = root / TEST_COPY
    errors: list[str] = []

    for p in (asset, test_copy):
        if not p.exists():
            errors.append(f"missing file: {p}")
    if errors:
        print("\n".join(errors))
        return 1

    if sha256(asset) != sha256(test_copy):
        errors.append("asset JSON 과 테스트 사본(test/resources)이 다릅니다 — 같은 내용으로 맞추세요")

    try:
        cfg = json.loads(asset.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        print(f"JSON 파싱 실패(fail-closed 대상): {exc}")
        return 1

    pkgs = cfg.get("packages") or []
    hard = cfg.get("system_hard_block") or []
    kw = (cfg.get("keyword_guard") or {}).get("keywords") or []

    if cfg.get("id") != "blocked_packages_kr":
        errors.append(f"id != blocked_packages_kr: {cfg.get('id')!r}")
    if cfg.get("status") != "draft_unverified":
        errors.append(f"status 예상 draft_unverified, 실제 {cfg.get('status')!r}")
    if len(pkgs) != EXPECTED_PACKAGES:
        errors.append(f"차단 패키지 수 {len(pkgs)} != {EXPECTED_PACKAGES}")
    if len(hard) != EXPECTED_HARD_BLOCK:
        errors.append(f"시스템 하드 차단 수 {len(hard)} != {EXPECTED_HARD_BLOCK}")
    if len(kw) != EXPECTED_KEYWORDS:
        errors.append(f"키워드 수 {len(kw)} != {EXPECTED_KEYWORDS}")

    names = [p.get("package", "") for p in pkgs] + [p.get("package", "") for p in hard]
    if any((not n) or ("." not in n) for n in names):
        errors.append("패키지명 형식 오류(빈 값 또는 점 없음)")
    if len(names) != len(set(names)):
        errors.append("패키지명 중복 존재")
    if any((p.get("package") in {h.get("package") for h in hard}) for p in pkgs):
        errors.append("차단 목록과 시스템 하드 차단이 겹칩니다")
    if not REQUIRED_HARD.issubset({h.get("package") for h in hard}):
        errors.append(f"시스템 하드 차단 필수 8개 누락: {sorted(REQUIRED_HARD - {h.get('package') for h in hard})}")
    if not all(k and k.strip() for k in kw):
        errors.append("빈 키워드 존재")
    if not all(p.get("verified") is False for p in pkgs):
        errors.append("초안 단계에서는 모든 packages.verified == false 여야 합니다(실기기 대조 전)")
    counts = cfg.get("counts") or {}
    if counts and (counts.get("packages") != len(pkgs) or counts.get("system_hard_block") != len(hard)):
        errors.append(f"counts 메타 불일치: {counts}")

    if errors:
        print("FAIL — blocked_packages_kr.json 검증 실패")
        for e in errors:
            print(" -", e)
        return 1

    print(
        "OK — blocked_packages_kr.json 검증 통과 · "
        f"차단 {len(pkgs)} · 하드 {len(hard)} · 키워드 {len(kw)} · "
        f"sha256 {sha256(asset)[:16]}… (asset == test 사본)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
