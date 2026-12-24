# RELEASE_4_STAGE — 4단계 배포 준비 (2026-12-24)

> 범위: **「피클과 아이들」(`com.chunbong.aichatroom` · `ai-chatroom-download.pages.dev`)과 완전 분리**.
> 이번 단계에서는 **공개 배포·저장소 생성·태그 푸시·서명 키 생성·라이브 덮어쓰기를 하지 않았다.**

## 1. `/phone-agent/version.json` 분리 규격 (확정)

- 경로: **`https://ai-chatroom-download.pages.dev/phone-agent/version.json`** (앱 업데이트 확인은 이 경로만 읽는다)
- 루트 `/version.json` 은 「피클과 아이들」 전용 — **무변동**(스테이징 검증에서 sha256 `4461ca5c…8ad45` 라이브와 동일 확인).
- 스키마 (`scripts/generate_version_json.py` 가 생성 · `scripts/validate_phone_agent_site.py` 가 검증):

```json
{
  "schema_version": 1,
  "app_name": "폰-에이전트-앱",
  "package": "com.chunbong.phoneagent",
  "latest_version": "0.1.1",
  "version_code": 2,
  "min_supported_version": "0.1.0",
  "min_version_code": 1,
  "force_update": false,
  "released_at": null,
  "build_status": "prepared",
  "tag": "v0.1.1",
  "repository": "wjsgptjdcldproject/phone-agent-app",
  "apk": { "filename": null, "url": null, "sha256": null, "size_bytes": null },
  "release_notes": ["…"],
  "scope": "phone-agent"
}
```

- `build_status`: `prepared`(공개 전 · APK 자리표시 허용) / `released`(필수: url=`https://github.com/<repo>/releases/download/<tag>/phone-agent-v<ver>.apk` · sha256 hex64 · size_bytes>0 · released_at).
- 공개 전 스테이징 파일: `work/phone-agent-download-site/public/phone-agent/version.json` (`status=prepared`, v0.1.1).

## 2. GitHub Actions — `.github/workflows/build-phone-agent.yml` (초안)

- `verify`(push·PR·수동): `verify_blocked_config.py` · `validate_workflows.py` → `./gradlew testDebugUnitTest`(147) → 브리지/실행기 Python(15+7) → `assembleDebug` + 아티팩트.
- `release`(`v*` 태그): 전용 키(Secrets `PHONE_AGENT_KEYSTORE_BASE64` · `PHONE_AGENT_KEYSTORE_PASSWORD` · `PHONE_AGENT_KEY_ALIAS` · `PHONE_AGENT_KEY_PASSWORD`)로 `assembleRelease`(R8) →
  `dist/phone-agent-v${VERSION}.apk` · `SHA256SUMS.txt` · `apksigner verify --print-certs` →
  `generate_version_json.py --status released` → `validate_phone_agent_site.py --manifest-only --require-released` →
  GitHub Release 자산 → 아티팩트 `phone-agent-site-bundle/version.json`.
- **NEVER_DEPLOY_LIVE**: 워크플로는 Cloudflare Pages에 배포하지 않는다(배포 토큰 없음 · `wrangler pages deploy` 실행 줄 0).
- 액션 전부 커밋 SHA 고정(기존 `android-build.yml` 과 동일 핀). `validate_workflows.py` 로 두 파일 검증 통과.
- 기존 `android-build.yml`(1차)은 유지 — PR/태그 공통 빌드·릴리스 자산 초안. `build-phone-agent.yml` 은 2차 보완분의 검증·version.json 생성까지 포함한 **4단계 릴리스 정본 초안**이다.

## 3. 다운로드 사이트 `/phone-agent/` — 스테이징과 공개 절차

- 스테이징: `work/phone-agent-download-site/` (라이브 `work/ai-chatroom-download-site/public` 전체 복사 + 아래 4파일만 추가/modify)
  - `public/phone-agent/index.html` — 설치 전 안내(삼성 Play Protect 2단계 · Auto Blocker · `adb install` 대체) + 다운로드 카드 + 안전 설계 + 준비 5단계
  - `public/phone-agent/styles.css` · `app.js` — Aurora Glass 5 Look · `/phone-agent/version.json` 만 fetch(외부 스크립트 0 · 인라인 0 → 기존 CSP 그대로)
  - `public/phone-agent/version.json` — prepared 스키마
  - `public/_headers` — **`/phone-agent/*` 규칙 1건만 추가**(기존 줄 diff 0)
- 검증(실행 완료): `validate_phone_agent_site.py --site-dir ../phone-agent-download-site --live-public ../ai-chatroom-download-site/public`
  → 라이브 파일 24개 **바이트 동일** · 추가 4개 전부 `phone-agent/` · `_headers` 규칙 1건 · 루트 `version.json` sha256 동일.
- 로컬 프리뷰 캡처: `work/phone-agent-download-site/shots/` (`python3 scripts/shoot_preview.py` — 127.0.0.1 임시 서버 + Playwright · 콘솔 에러 0 · 가로 넘침 0)
  — `desktop_aurora_1440x900.png` · `mobile_aurora_390x844.png` · `desktop_daylight_1440x900.png` · `mobile_daylight_390x844.png`.
- 공개 순서(혜성 님 승인 후 수동): ① 태그 `v0.1.1` 푸시 → CI release ② `phone-agent-site-bundle/version.json` 을 스테이징에 반영 ③ `--require-released` 검증
  ④ `wrangler pages deploy` 로 `public/` **전체** 업로드 ⑤ 전후 루트 `/version.json` sha256 대조(다르면 롤백) ⑥ `/phone-agent/` · `/phone-agent/version.json` 200 확인.
- 대안: 별도 Pages 프로젝트 `phone-agent-download`(루트 `/version.json`) — 충돌 위험이 보이면 이쪽으로.

## 4. 릴리스 서명 키 (사용자만 — 하드코딩·대리 생성 금지)

```powershell
# 메인 PC에서 1회 (비밀번호는 vault·사용자 보관, 저장소·로그에 남기지 않는다)
keytool -genkeypair -v -keystore phone-agent-release.jks -alias phone-agent -keyalg RSA -keysize 4096 -validity 10000
# GitHub Secrets 4개로만 주입:
#   PHONE_AGENT_KEYSTORE_BASE64 (base64 -w0 phone-agent-release.jks) · PHONE_AGENT_KEYSTORE_PASSWORD · PHONE_AGENT_KEY_ALIAS · PHONE_AGENT_KEY_PASSWORD
```

- 「피클과 아이들」 `ai-chatroom-app` 의 키·비밀을 재사용하지 않는다(패키지·업데이트 계열 완전 분리).
- 서명 검증: `apksigner verify --print-certs`, `aapt2 dump badging`(package `com.chunbong.phoneagent` · versionCode 일치).

## 5. 저장소 (사용자 작업 대기)

- 새 저장소 **`wjsgptjdcldproject/phone-agent-app`** 생성 · `work/phone-agent-app-v1/` 첫 푸시 · `v0.1.1` 태그(사용자 GitHub 로그인 필요 — 로컬 git 커밋까지만 해 둠).
- 동시에 확인: Actions 1회 통과 · Secrets 4개 등록 · (권장) `main` 브랜치 보호.

## 6. 남은 체크리스트

- [ ] 저장소 생성·푸시·태그 (사용자/춘봉 — 로그인 필요)
- [ ] 릴리스 키 생성·Secrets 등록 (사용자) · `apksigner verify` 성공 확인
- [ ] Actions `build-phone-agent` 1회 통과
- [ ] `/phone-agent/` 공개(승인 후 수동) · 라이브 루트 `/version.json` 무변동 확인
- [ ] 실기기(One UI) 체크리스트 — `docs/TESTING.md §4` (QR 실스캔 · hello 페어 코드 왕복 · z-order · 60fps 포함)
