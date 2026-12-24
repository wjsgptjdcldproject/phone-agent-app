#!/usr/bin/env python3
"""Compose 토큰 렌더 프리뷰 캡처 — 에뮬레이터가 없는 작업실에서 Aurora Glass 토큰을 HTML 로 렌더해 확인한다.

주의: 실제 Compose 렌더가 아니라 **디자인 토큰 미리보기**(`shots/app_ui_preview.html`)다.
사용: LD_LIBRARY_PATH=... python3 scripts/shoot_ui_preview.py
출력: shots/app_home_aurora_390x844.png · app_home_daylight_390x844.png · app_theme_aurora_390x844.png
"""
from __future__ import annotations

from pathlib import Path

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent.parent
HTML = (ROOT / "shots" / "app_ui_preview.html").resolve()
SHOTS = ROOT / "shots"


def main() -> int:
    results = []
    with sync_playwright() as p:
        browser = p.chromium.launch()
        ctx = browser.new_context(viewport={"width": 390, "height": 844}, device_scale_factor=1)
        for name, query in (
            ("app_home_aurora_390x844.png", "?look=aurora"),
            ("app_home_daylight_390x844.png", "?look=daylight"),
            ("app_theme_aurora_390x844.png", "?look=aurora&screen=theme"),
        ):
            page = ctx.new_page()
            errors = []
            page.on("pageerror", lambda e: errors.append(str(e)))
            page.goto(HTML.as_uri() + query)
            page.wait_for_timeout(200)
            page.screenshot(path=str(SHOTS / name))
            results.append({"shot": name, "errors": errors})
            page.close()
        browser.close()
    for r in results:
        print(r["shot"], "errors=", len(r["errors"]))
    return 1 if any(r["errors"] for r in results) else 0


if __name__ == "__main__":
    raise SystemExit(main())
