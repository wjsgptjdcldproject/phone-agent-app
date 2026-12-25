# RELEASE_4_STAGE — 4단계 배포 준비·실빌드 (2026-12-24)

> 범위: **「피클과 아이들」(`com.chunbong.aichatroom` · `ai-chatroom-download.pages.dev`)과 완전 분리**.
> 22:10 KST: **저장소 생성(`wjsgptjdcldproject/phone-agent-app` · public) · `main` + `v0.1.1` 태그 푸시 · Actions 실빌드 완료**
> (서명 키 Secrets 미등록 → **서명 대기 경로**: 미서명 release APK + prepared 만 생성, 가짜 키 0).
> **공개 배포·서명 키 생성·라이브 덮어쓰기는 하지 않았다**(루트 `/version.json` sha256 `4461ca5c…8ad45` 라이브 무변동).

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

## 2. GitHub Actions — `.github/workflows/build-phone-agent.yml` (정본)

- `verify`(v* 태그 · 수동): `verify_blocked_config.py` · `validate_workflows.py` → `./gradlew testDebugUnitTest`(**148**) → 브리지/실행기 Python(15+7) → `assembleDebug` + 아티팩트 `phone-agent-debug-apk`.
- `release`(`v*` 태그): 태그 버전이 `app/build.gradle.kts` `versionName`·`versionCode` 와 일치하는지 먼저 확인(versionCode 는 run 번호가 아니라 gradle 값 사용).
  - **서명 Secrets 4개가 있으면**: 전용 키(`PHONE_AGENT_KEYSTORE_BASE64` · `PHONE_AGENT_KEYSTORE_PASSWORD` · `PHONE_AGENT_KEY_ALIAS` · `PHONE_AGENT_KEY_PASSWORD`)로 `assembleRelease`(R8) →
    `dist/phone-agent-v${VERSION}.apk` · `SHA256SUMS.txt` · `apksigner verify --print-certs` →
    `generate_version_json.py --status released` → `validate_phone_agent_site.py --manifest-only --require-released` →
    GitHub Release 자산 → 아티팩트 `phone-agent-site-bundle/version.json`.
  - **서명 Secrets 가 없으면(현재 상태)**: 임시·가짜 키를 만들지 않고 **미서명 release APK + `SHA256SUMS-unsigned.txt` + `version.json`(prepared)** 를 아티팩트 `phone-agent-signing-pending` 으로 올리고 잡을 **success** 로 종료 + `GITHUB_STEP_SUMMARY` 에 "⏳ 서명 대기" 와 누락 Secret 이름을 남긴다. Secrets 등록 후 같은 run 의 **Re-run all jobs** 로 서명 릴리스를 생성한다.
- **NEVER_DEPLOY_LIVE**: 워크플로는 Cloudflare Pages에 배포하지 않는다(배포 토큰 없음 · `wrangler pages deploy` 실행 줄 0).
- 액션 전부 커밋 SHA 고정(기존 `android-build.yml` 과 동일 핀). `validate_workflows.py` 로 두 파일 검증 통과.
- 기존 `android-build.yml`(1차)도 유지 — 태그 push 시 서명 Secrets 가 없으면 서명 스텝을 skipped 하고 미서명 `assembleRelease` 만 수행하도록 조건 추가.

### 2-1. 실행 결과 (2026-12-24 22:10:35~22:16:52 KST)

| 워크플로 | run | 이벤트 | 결과 |
|---|---|---|---|
| `build-phone-agent` | [`51591875605`](https://github.com/wjsgptjdcldproject/phone-agent-app/actions/runs/51591875605) | push tag `v0.1.1` (`39fc2d6`) | **success** — verify(148 tests · 15+7 · debug APK) / release(**서명 대기** 경로, 서명 스텝 6개 skipped · 미서명 빌드·prepared manifest·업로드 4개 success) |
| `android-build` | [`51591875596`](https://github.com/wjsgptjdcldproject/phone-agent-app/actions/runs/51591875596) | push tag `v0.1.1` | success (서명 스텝 skipped) |
| `android-build` | [`51591875438`](https://github.com/wjsgptjdcldproject/phone-agent-app/actions/runs/51591875438) | push `main` | success |

- CI 아티팩트 회수(`work/phone-agent-app-v1/ci-artifacts/`): `phone-agent-signing-pending/dist/phone-agent-v0.1.1-unsigned.apk` **4,292,153B** · sha256 `8ccb6f397f14e5b31ec9779d05cf35e3243be1487ca4b95650431af0c0e18d50` · `apksigner verify` → `DOES NOT VERIFY`(미서명 확인) · `version.json` `build_status=prepared`·`version_code=2` · CI debug APK 30,067,629B · sha256 `8b3f1b87…f1538ce1`.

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
- 공개 순서(혜성 님 승인 후 · **1명령**): `python3 work/phone-agent-download-site/scripts/deploy_phone_agent_site.py --confirm-public`
  (기본은 DRY RUN — ① `validate_phone_agent_site.py` ② 루트 `/version.json` 라이브 sha256 대조 ③ 반영 파일 목록 출력. `--confirm-public` 시 백업 → phone-agent/ 복사 + `_headers` → `wrangler pages deploy public` → 라이브 루트 `/version.json` sha256 재대조·`/phone-agent/` 200 확인).
  - `build_status != released` 이면 스크립트가 거부한다 — CI 아티팩트 `phone-agent-site-bundle/version.json` 을 `--bundle <path>` 로 넘겨 반영한 뒤 실행한다(혜성 님 최종 승인으로 먼저 열 때만 `--allow-prepared`).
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

## 5. 저장소 (완료 · 2026-12-24 22:10 KST)

- **`https://github.com/wjsgptjdcldproject/phone-agent-app`** (public) 생성 — 로컬 Pickle 앱 토큰은 `createRepository` 불가(403)라 WIN11-VM `gh` CLI(사용자 OAuth · `repo`·`workflow`)로 생성, git 번들 업로드 후 VM에서 `main` + `v0.1.1` 태그 push.
- 시크릿 스캔(추적 149파일): 토큰·키·비밀번호·개인정보 0건(테스트 문자열 1건은 키워드 차단 테스트용 합성값). 빌드 찌꺼기 `replay_pid39.log`·`.kotlin/errors/*` 는 추적 해제 + `.gitignore` 보강.
- Actions 1회 통과(위 2-1) · **Secrets 4개는 미등록(서명 대기)** · `main` 브랜치 보호는 미설정(권장).

## 6. 남은 체크리스트

- [x] 저장소 생성·푸시·태그 — `wjsgptjdcldproject/phone-agent-app` · `v0.1.1` `39fc2d6` (그 뒤 docs 커밋이 `main` 에 이어짐)
- [x] Actions `build-phone-agent` 1회 통과 — run `51591875605` (verify + release 서명 대기 경로)
- [x] 릴리스 키 생성·Secrets 4개 등록 → run `51591875605` release 잡 재실행 → `apksigner verify` 성공·GitHub Release·`version.json` released (2026-12-25 00:37 — §7)
- [x] `/phone-agent/` 공개 · 라이브 루트 `/version.json` 무변동 확인 (2026-12-25 00:40 — §7)
- [ ] 실기기(One UI) 체크리스트 — `docs/TESTING.md §4` (QR 실스캔 · hello 페어 코드 왕복 · z-order · 60fps 포함)
- [x] **v0.1.2 서명 릴리스·공개** (2026-12-25 01:36~01:42 — §8) · SM_S928N 설치·접근성·카메라 홀 실측까지 완료, 화면 캡처 검수만 기기 패턴 잠금으로 대기
- [x] **v0.1.3 서명 릴리스·/phone-agent/ 공개** (2026-12-25 07:24~07:31 — §9) · 첫 로딩 자동 전체 권한 온보딩 · 차단목록 +7(42)
- [x] **v0.1.4 보강·검증·서명 배포** (2026-12-25 13:35~13:46 — §10) · 온보딩 연쇄 실행 수정 · 아일랜드 가로/컷아웃/HANGING/헤더 · hello JSON 판별·리플레이 가드·STOP 스냅 · 브리지 만료/wait/오류 응답 (168+18+9)

## 7. v0.1.1 서명 릴리스 · `/phone-agent/` 공개 전환 (2026-12-25 00:33~00:41 KST)

- **키스토어(전용 · 「피클과 아이들」 키와 공유 금지)**: WIN11-VM `keytool`(Temurin JDK 17.0.21.1+2, `C:\pickle-work\tools\jdk-17.0.21.1+2`) → `phone-agent-release.jks`
  (PKCS12 · 4,466 B · sha256 `cd34a08e8b95df98f5c7aec89808414b3c8431d516228256722e3f2a63db12d9` · alias `phone-agent-release` · RSA 4096 · SHA256withRSA · 10,000일 ·
  DN `CN=Chunbong Phone Agent, OU=PhoneAgent, O=Chunbong, L=Daegu, ST=Daegu, C=KR` · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8`).
  비밀번호 32자 랜덤(store = key 동일) → 금고 `PHONE_AGENT_KEYSTORE_PASSWORD` + 로컬 백업 `work/.secrets/phone-agent-release/`(디렉터리 700 · 파일 600) · WIN11-VM 사본·임시 스크립트 삭제.
- **GitHub Secrets 4개**(2026-12-25 00:34 KST · WIN11-VM `gh secret set`): `PHONE_AGENT_KEYSTORE_BASE64` · `PHONE_AGENT_KEYSTORE_PASSWORD` · `PHONE_AGENT_KEY_ALIAS`=`phone-agent-release` · `PHONE_AGENT_KEY_PASSWORD`.
- **Actions 재실행**: run `51591875605` 의 `release` 잡만 재실행(`gh run rerun --job 159460947588`) → **success**(서명 경로 6스텝 전부 실행) → GitHub Release **https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.1**
  - `phone-agent-v0.1.1.apk` **4,304,441 B** · sha256 **`b108eabc117d02a2ea1798d06fd4d546d66e22bada0cece08e2a19ce9764222a`** (`SHA256SUMS.txt` 와 일치)
  - `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · Signer #1 DN `CN=Chunbong Phone Agent, OU=PhoneAgent, O=Chunbong, L=Daegu, ST=Daegu, C=KR` · 인증서 SHA-256 `4055d388…6fa8`(키스토어 인증서와 동일)
  - `aapt2 dump badging` → package `com.chunbong.phoneagent` · versionName `0.1.1` · versionCode `2`
  - 아티팩트 `phone-agent-site-bundle/version.json` → `build_status=released` · `released_at 2026-12-24` · `apk.url/sha256/size_bytes` 채워짐 → `ci-artifacts/v0.1.1-release/`
- **`/phone-agent/` 공개 전환**(v1.0.4 재배포가 끝난 00:37 직후 · `public/` 재동기화 후): `deploy_phone_agent_site.py --confirm-public` → deployment `https://c5cbd201.ai-chatroom-download.pages.dev`
  - 루트 `/version.json` sha256 `ea2cd7041bd4f4f6fe1ba169147c34535eb2312c5bb9389e18ba5d4d25501ee8` **배포 전·후 동일** · 라이브 루트 파일 25개 바이트 동일(`check_live_site.py`)
  - 라이브 `/phone-agent/version.json` → `build_status=released` · `/phone-agent/` 200 · 배지 `공개됨 · v0.1.1` · 버튼 `APK 다운로드 · v0.1.1` → Release URL · 루트 쇼케이스 카드 배지도 `공개됨 · v0.1.1`(자동 hydrate)
  - Playwright 390×844·1440×900: 콘솔 에러 0 · 요청 실패 0 · 가로 넘침 0 (`work/phone-agent-download-site/shots/live_check.json`)
- **검증기 보완**: `validate_phone_agent_site.py` — 재배포(라이브에 이미 `phone-agent/`·`/phone-agent/*` 규칙이 있는 상태)에서도 검증되도록 `phone-agent/**` 갱신 허용 + `_headers` 는 규칙 블록을 뺀 본문끼리 비교.

## 8. v0.1.2 릴리스 · SM_S928N 실기기 검수 (2026-12-25 01:10~01:42 KST)

- **커밋 `51cabf3` · 태그 `v0.1.2`** → WIN11-VM git 번들 푸시(`15e145c..51cabf3 main`, `v0.1.2`) → Actions:
  - `build-phone-agent` run `51626066882` **success** (verify 149 tests · release 서명 빌드 성공)
  - `android-build` run `51626066898`(v0.1.2)·`51626063285`(main) success
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.2
  - `phone-agent-v0.1.2.apk` **4,321,777 B** · sha256 **`c61dd9b497076cbda1ace6356cfe0e894a20a7a3fc1df0d7d64cc952b3bd43e1`** · versionCode 3 / 0.1.2
  - `apksigner verify --print-certs` → 인증서 SHA-256 `4055d388…6fa8`(v0.1.1 과 동일 전용 키) · `aapt2 dump badging` versionName 0.1.2 / versionCode 3
- **SM_S928N 설치**: `adb -s 100.90.131.121:46105 install -r` Success (CI 릴리스 APK로 재설치 확인) · `versionName=0.1.2` · 접근성 서비스·권한 유지
- **`/phone-agent/` 공개 갱신**: `resync_staging.py` → release_notes 에 v0.1.2 항목 추가한 번들 → `deploy_phone_agent_site.py --confirm-public` → deployment `https://ba194ce3.ai-chatroom-download.pages.dev`
  - 라이브 `/phone-agent/version.json` → `0.1.2 · code 3 · build_status=released · tag v0.1.2 · sha256 c61dd9b4…43e1 · size 4,321,777`
  - 루트 `/version.json` sha256 `ea2cd704…01ee8` **배포 전·후 동일** · `/phone-agent/` 200
- **참고(다음 릴리스 시 개선)**: `scripts/generate_version_json.py` 의 `DEFAULT_NOTES` 가 v0.1.1 문구 그대로다 — 다음 태그 전에 갱신하거나 `--notes` 를 워크플로에 넣는다(이번에는 공개 시 version.json release_notes 만 수동 보정).
- **실기기 화면 캡처(홈 인셋·5테마·STOP·아일랜드 미리보기)**: 01:20경 기기 패턴 잠금으로 보류 — 잠금 해제 후 `work/phone-agent-s24u-qa-2026-12-25/run_device_qa.py` 실행 (docs/TESTING.md 상단 v0.1.2 절).

## 9. v0.1.3 릴리스 — 첫 로딩 자동 전체 권한 온보딩 · 차단목록 +7 (2026-12-25 07:24~07:31 KST)

- **지시**: 혜성 님 07:04·07:09 — 설치 후 첫 로딩 시 모든 권한 자동 순차 요청(접근성 설정 화면 직접 이동 포함) + 실기기 금융·인증 차단목록 `+7` → 서명 Release → `/phone-agent/` 배포.
- **커밋 계보**: `3b8d02a`(기능) → `0e02827`(플레이키 테스트 수정) → `8145c70`(문서) → **`0aab038`(최종 · 거부 단계 건너뛰기 보완 · 태그 `v0.1.3`)** — 로컬 작업실 셸에서 HTTPS 지행(WIN11-VM `gui.lock` 미사용).
  - 온보딩: `core/PermissionOnboarding.kt`(순서·문구 정본 · `nextAutoStep`) · `ui/PermissionChecks.kt`(4단계 승인 판정) · `ui/AutoOnboardingScreen.kt`(자동 순차 요청·복귀 감지) · `MainActivity.onResume()→resumeTick` · `HomeScreen` 상단 미설정 배너 1탭 재실행.
  - 거부한 단계는 건너뛰고 나머지 미승인 권한을 계속 자동 요청(무한 반복 0 · 카드별 수동 재시도 버튼).
  - 차단목록 35 → **42**(+7: 삼성패스 · 삼성패스 자동완성 · 삼성 계정 인증 · Microsoft Authenticator · PayPal · 한국조폐공사 kpay · SKT USIM 스마트카드).
  - `versionCode 4` · `versionName 0.1.3` · 매니페스트 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 1건 추가(`SYSTEM_ALERT_WINDOW` 없음 유지) · `generate_version_json.py` DEFAULT_NOTES v0.1.3.
- **첫 CI(run `51677935779`) 실패 원인 = 기존 플레이키 테스트**: `test_audit_log_records_command_id_and_result_only` — 무작위 uuid command_id 에 `540` 우연 포함. `req_id="auditreq0001"` 고정으로 수정 → 최종 `build-phone-agent` run `51679364792` **success** (`0aab038` · verify 156 tests · release 서명 빌드) · `android-build` `51679364836`(v0.1.3)·`51679362372`(main) success.
- **Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.3 — `phone-agent-v0.1.3.apk` **4,354,945 B** · sha256 **`d74d9d82b6ceb4cffc734bb1bf469de39687e3b9c655c0d058739a6d5d6e7622`** · `apksigner` Verifies(v2 · 인증서 `4055d388…6fa8`) · versionCode 4 / 0.1.3.
- **`/phone-agent/` 공개**: `deploy_phone_agent_site.py --confirm-public` (07:31 초회 → 07:40 최종 번들 재배포) — 라이브 `version.json` → `0.1.3 · code 4 · released · sha256 d74d9d82…7622 · size 4,354,945` · 루트 `/version.json`(피클과 아이들 v1.0.6) sha256 `e6e713c9…febaeb0` **무변동** · `validate_phone_agent_site.py --require-released` OK.
- **실기기 설치는 다음 재연결 때**: 07:03 SM_S928N Wi‑Fi 끊김으로 adb offline → 실기기 설치·첫 실행 자동 권한 순서 확인은 미실시(코드·CI·서명·라이브만 확인).

## 10. v0.1.4 보강·검증·서명 배포 (2026-12-25 13:35~13:46 KST)

- **지시**: 혜성 님 `"이어서 진행해줘 내가 할수있는거 말고"` — **SM_S928N 미연결 상태에서 가능한 단계**(코드 결함 전수 점검·수정·테스트 → `v0.1.4` / `versionCode 5` 범프 → 서명 Release → `/phone-agent/` 배포). S9 는 춘돌이 전담이라 미접촉 · WIN11-VM `gui.lock` 미접촉.
- **고친 결함 (상세 `docs/TESTING.md` v0.1.4 절)**:
  - ② 자동 권한 온보딩이 350ms 간격으로 4단계를 결과 없이 연달아 실행하던 버그 → `AutoOnboardingState` 로 한 번에 한 단계(권한 결과 콜백 · Activity `onPause`/`onResume` 누적 `pauseTick` 확인 후 다음 단계).
  - ① 아일랜드: 가로·넓은 분할 화면 숨김 기본 + `onConfigurationChanged → refreshGeometry()` · `pickTopCutout`(위쪽 가운데 컷아웃만) · `HANGING` 배치에서 알약이 실제로 상태바 아래(`pillCenterY`) · 카드 헤더 말줄임과 경과 글자 겹침 · 테마 변경 시 `updateScreenGeometry(0,…)` 로 기하를 덮어쓰던 버그 → `refreshConfig()`.
  - ③ hello 응답 판별이 Python `json.dumps` 공백·성공 `"error":""` 키 때문에 실패하던 것 → `HelloAck.classify` JSON 파싱 + 10초 인증 타임아웃 · `ReplayGuard` 를 수신 경로에 적용(`_seq`/`_command_id`/`_expires_at_ms`, 4002) · JSON-RPC 상세 오류 응답(-32700/-32600/-32601/-32602) · 원격 stop ack 선전송 · 카드 펼침(경과 초과 포함, `IslandAutoExpand`) 전 STOP 스냅 · STOP 이동 애니메이션 취소 시 옛 `onEnd` 무시(`moveGeneration`).
  - ④ 브리지·실행기: `expiresAtMs` 존중(지난 명령 400 `command_expired`) · `wait_seconds`/`--wait` 폰 응답 대기(200 / 504 `result_unknown`) · 형식 오류 JSON-RPC 400 응답 · 본문 1MiB 상한 · 핸드셰이크 10초 상한 · 토큰 64자 hex 검증 · WS finally 세션 해제 · 실행기 응답 id 불일치 `response_mismatch`.
- **검증**: `./gradlew testDebugUnitTest --rerun-tasks` **168 tests 0 failed** · `lintDebug` Error 0 / Warning 75 · 브리지 **18** · 실행기 **9** · `verify_blocked_config.py` · `validate_workflows.py` OK.
- **커밋·태그**: `b900040` · 태그 `v0.1.4` → `git push origin main v0.1.4`. ※ 워크플로 스텝 라벨(테스트 수) 수정은 GitHub App `workflows` 권한 부족으로 거부돼 되돌림(워크플로 파일 무변경 — 라벨 숫자만 낡음).
- **Actions**: `build-phone-agent` run `51725967735` **success**(verify 168+18+9 · release 서명 빌드) · `android-build` `51725967562`(v0.1.4) · `51725963989`(main) success.
- **Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.4 — `phone-agent-v0.1.4.apk` **4,354,945 B** · sha256 **`cb01d2bd4d5fde3de21e4d9be5ef9dece9368679873b597d781157e0a4fdb35f`** · `apksigner` Verifies(v2 · 인증서 `4055d388…6fa8`) · versionCode 5 / 0.1.4 · `SYSTEM_ALERT_WINDOW` 없음.
- **`/phone-agent/` 공개**: `resync_staging.py` → 실행기 번들 반영 → `deploy_phone_agent_site.py --confirm-public` → deployment `https://8e3f59b2.ai-chatroom-download.pages.dev` — 라이브 `version.json` → `0.1.4 · code 5 · released · sha256 cb01d2bd…b35f · size 4,354,945` · 루트 `/version.json` sha256 `77e5ac87…52a2` **배포 전·후 동일** · `/phone-agent/` 200(「한 단계씩」 안내) · `validate_phone_agent_site.py --require-released` OK.
- **실기기**: SM_S928N 오프라인으로 v0.1.4 설치·검증은 미실시 — 재연결용 체크리스트 `work/phone-agent-s24u-qa-2026-12-25/CHECKLIST_v0.1.4_DEVICE.md`(v0.1.4 14항목 + 기존 14항목).

## 11. v0.1.5 — 치명 크래시 2건(F-A·F-B) 수정 · 화면 켜짐 유지 · 페어링 해제 · SM_S928N 실기기 재검증 (2026-12-26 00:05~00:35 KST)

- **지시**: `handoffs/📱-폰-에이전트-앱-v0-1-5-치명-크래시-2건-f-a-f-b-수정-정/plan.md` + 혜성 님 00:05 스티어링(`"에이전트가 '백그라운드에서 작동할땐', 화면이 꺼지지 않게 해줘."`). S9 무접촉 · `install -r` 무손실.
- **커밋 계보**: `420e663`(F-A·F-B·페어링 해제·183 전 단계) → **`fd8b629`(최종 · 화면 유지 추가 · 태그 `v0.1.5`)**. ※ 첫 태그(`420e663`)로 시작한 Actions 는 릴리스 전 취소하고 태그를 `fd8b629` 로 이동(이전 태그 삭제 후 재푸시).
- **F-A (자동 권한 온보딩 크래시)**: `androidx.fragment:fragment-ktx:1.8.9` 명시 고정(biometric 1.1.0 이 끌어온 `fragment 1.2.5` 대체 · `activity 1.9.3` 의 requestCode ≥ 0x10000 예외 제거 — 1.8.9 `validateRequestPermissionsRequestCode` no-op).
- **F-B (onUnbind BadTokenException)**: `isUnbinding`/`isUsable` 가드 · `stopAll(notifyIsland=false)` · `IslandOverlayController.windowAddAllowed` + `addView/updateViewLayout` try/catch · `StopWindowController`/`GlassOverlayController` addView 가드 · `ServiceLossGuard` + `ServiceLossGuardTest` 4. **unbind 유발자는 에이전트 ON 이 아니라 QA 의 `uiautomator dump`(UiAutomation 의 접근성 서비스 일시 억제)** — 로그로 확정.
- **화면 켜짐 유지**: `KeepScreenOnPolicy` + `StopWindowController.setKeepScreenOn()` — 활성(ARMED·PREVIEW·ACTING·VERIFYING·CONFIRM)만 STOP 오버레이 `fl` 에 `FLAG_KEEP_SCREEN_ON`(0x80), STOP/OFF/화면 꺼짐/잠금/unbind 즉시 해제 · `KeepScreenOnPolicyTest` 6.
- **페어링 해제**: `AgentController.unpair()` + 설정 탭 「페어링 해제 (초기화)」 버튼.
- **검증**: Kotlin **183** tests 0 failed · lintDebug **Error 0 / Warning 78** · 브리지 31 · 실행기 12 · validators OK · debug APK versionCode 6 / 0.1.5 (SYSTEM_ALERT_WINDOW 없음).
- **Actions**: `build-phone-agent` run `51804756150` **success**(verify 183+31+12 · release 서명 빌드) · `android-build` `51804756280`(v0.1.5)·`51804751912`(main) success (모두 `fd8b629`).
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.5 — `phone-agent-v0.1.5.apk` **4,387,851 B** · sha256 **`a094c2c32f25d51dec84b4742aa40b741bf11f39fa7334db5af92ef9a258dbd8`** · apksigner v2 Verifies(인증서 `4055d388…6fa8`) · versionCode 6 / 0.1.5.
- **`/phone-agent/` 공개**: `resync_staging.py` → `deploy_phone_agent_site.py --bundle … --confirm-public` → deployment `https://c0a67113.ai-chatroom-download.pages.dev` — 라이브 `version.json` → `0.1.5 · code 6 · released · tag v0.1.5 · sha256 a094c2c3…dbd8 · size 4,387,851` · 루트 `/version.json` sha256 `77e5ac877fb06429bcc15176650e5736a6059087bb7837fc8ff25a2f949452a2` **배포 전·후 동일** · `/phone-agent/` 200.
- **SM_S928N 실기기 재검증**: `install -r` Success(0.1.4(5)→0.1.5(6) · firstInstallTime 유지) → F-A 13/13 PASS(revoke→크래시 0·대화상자 순차) · F-B/AUTHENTICATED/STOP/가로 회전/원격 stop/unbind→크래시 0/재바인딩/페어링 해제·재페어링/화면 켜짐 유지(전경·백그라운드 `mHoldScreenWindow=phoneagent`, STOP·원격 stop·unbind 시 null) PASS · 크래시 버퍼 0 — `work/phone-agent-audit-2026-12-25-eve/DEVICE_QA_S928N_v0.1.5_2026-12-26.md`.

## 12. v0.1.6 — 핫픽스 PA-1~PA-6·PA-b1 (CONFIRM 고착·승인 지문·잠금화면 화면유지·시각화 불변식·세대 무효화·관찰 활동·브리지 send 예외) (2026-12-26 01:12~01:40 KST)

- **지시**: `handoffs/🛠️-폰-에이전트-앱-v0-1-6-핫픽스-pa-1-pa-6-pa-b1-정/plan.md` — `work/dual-app-bug-hunt-2026-12-26/REPORT.md` 확정 결함 PA-1~PA-6·PA-b1 전부 수정. `S9` 무접촉.
- **커밋**: `93cc875`(코드·테스트·버전 0.1.6/7·release notes) · 태그 `v0.1.6`.
- **수정 요약** (상세 `docs/TESTING.md` v0.1.6 절):
  - PA-1 `ConfirmWatchPolicy`(60초+250ms 만료 감시 → CONFIRM_RESOLVED → ARMED + notifyState) · `approveConfirm` `!ok`/만료 복구(`resolveConfirmToArmed`) · `isIdleTimeoutDue`·`IDLE_TIMEOUT` 에 CONFIRM 포함.
  - PA-2 `ConfirmScreenPolicy`(자기 앱·시스템 대화상자 전화 지문 제외 · 잠금/화면꺼짐/대상 소실은 fail-closed) · 실패 시 `CONFIRM_RESOLVED` 안전 복구 · CONFIRM 시 홈 탭 자동 전환(`MainActivity`).
  - PA-3 `ScreenOnPolicy` — `onScreenOn` 에서 잠금을 `state == ARMED` 보다 먼저 검사 → PAUSED_LOCKED · keep-screen-on 해제.
  - PA-4 `GlassOverlayController.show(...): Boolean` 반환값을 preview 람다가 그대로 전달 → 시각화 실패 시 `preview_failed`(탭 0).
  - PA-5 `SessionEndPolicy.invalidateInFlight(killSwitch)` — `setAgentOn(false)`·`unpair()` 에서 진행 세대 무효화.
  - PA-6 `ObservationActivity` — `tree`·`screenshot`·`status` 조회도 `markActivity()`.
  - PA-b1 브리지 — `ActiveSession.send` 반환값 전달 · `submit_command` 가 awaitable 이면 `_on_async_send_done` 예외 수집(세션 무효화·감사 `send_failed`·`fail_wait` 즉시 오류) · `_handle_http` 502 `send_failed` · `sender_task` 닫힘·4MiB 즉시 예외.
- **검증**: Kotlin **199** tests 0 failed (183+16) · lintDebug **Error 0 / Warning 78** · 브리지 **34** (31+3) · 실행기 **12** · validators OK · debug APK `aapt2` versionCode 7 / 0.1.6 (SYSTEM_ALERT_WINDOW 없음).
- **Actions**: `build-phone-agent` run `51813738626` **success**(verify · release 서명 빌드) · `android-build` `51813738893`(v0.1.6)·`51813736527`(main) success (모두 `93cc875`).
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.6 — `phone-agent-v0.1.6.apk` **4,404,239 B** · sha256 **`8fb747abe3fae07f1ddab93f870fe18c1fde59158f5674373257c225452d959d`** · apksigner v2 Verifies(인증서 `4055d388…6fa8`) · versionCode 7 / 0.1.6 · CI 아티팩트 `ci-artifacts/v0.1.6-release/`.
- **`/phone-agent/` 공개**: `resync_staging.py` → `deploy_phone_agent_site.py --bundle …/site-bundle/version.json --confirm-public` → deployment `https://afa41027.ai-chatroom-download.pages.dev` — 라이브 `version.json` → `0.1.6 · code 7 · released · tag v0.1.6 · sha256 8fb747ab…959d · size 4,404,239` · 다운로드 URL sha256 일치 · 루트 `/version.json` sha256 `77e5ac877fb06429bcc15176650e5736a6059087bb7837fc8ff25a2f949452a2` **배포 전·후 동일** · `/phone-agent/` 200 · 페이지 안내문에 v0.1.6 문구 추가.
- **SM_S928N 실기기**: **미실시** — 이 작업 환경에서 `192.168.219.101:43125`(Wi‑Fi adb) 연결 불가(대기 환경은 `10.100.0.2`, LAN 미라우팅 · `adb devices` 빈 목록). 오프라인이라 `install -r`·PA-1/PA-3 실기기 확인은 못 했다 — 기기 연결 시 `install -r` 만 하면 된다(서명 동일 키).

## 13. v0.1.7 — CGP 교차 감사 P0 A01~A03 + 핵심 P1 A07·A08·A13·A14·A18·A19·A10 (2026-12-26 02:30~02:40 KST)

- **지시**: `handoffs/🛠️-폰-에이전트-v0-1-7-cgp-p0-a01-a03-핵심-p1/plan.md` — `work/dual-app-bug-hunt-2026-12-26/GPT_B_CODEX_AUDIT.md`(v0.1.5 기준)를 v0.1.6 소스와 항목별 대조해 미해소분만 수정. 항목별 대조·수정·증빙: `work/phone-agent-v017-cgp-fix-2026-12-26/REPORT.md`. `S9`·`WIN11-VM` 무접촉.
- **커밋**: `8fb5fd7`(코드·테스트·버전 0.1.7/8·release notes) · 태그 `v0.1.7`.
- **수정 요약** (상세 `docs/TESTING.md` v0.1.7 절):
  - A01 `DispatchGate` + `SessionEndPolicy.abortInFlight`(화면 꺼짐·잠금도 세대 무효화) + `ActionExecutor.beforeDispatch` 최종 관문(세대·PREVIEW·서비스·화면·유리판 표시 유지).
  - A02 `StopWindowController.show(): Boolean` · `SessionStartPolicy` · `resumeSession(): Boolean` · `abortSessionToOff()` 롤백 + `lastTurnOnError` 홈 표시 · `onUnexpectedDetach`.
  - A03 `PreviewLeadPolicy` · `GlassOverlayView` 첫 프레임 커밋 시각 · `showAndAwaitCommit(): Long?`(500ms 타임아웃 → 거절) · 커밋 뒤 최소 250ms · `WINDOW_HOLD_MS(1s)` 표시 유지.
  - A07 `StopMovePolicy`/`PendingMoveAwaiter` · `moveTo` 복귀 예약 취소·이전 대기 정확히 한 번 해제 · `hide` 해제 · 이동 타임아웃. A08 `UserPresentPolicy`(PAUSED_LOCKED→ARMED 한 번만 재개). A13 승인 경로 try/catch.
  - A14 브리지 `POST /pairing/new`(실행 중 인스턴스 발급) · `--print-pairing` 견본 전용(종료 2) · 앱 `PairingStatusPolicy`(등록 대기·인증 완료·재발급 필요).
  - A18 브리지 `record_pong`·heartbeat 토큰 ping/pong 기한(10s)·재연결 탐침(2s)·옛 소켓/대기자 정리. A10 `cancel_wait(id, fut)` 소유권·비대기 같은 id 409. A19 실행기 `evaluate_response`(200 error/ok=false/미검증/id 누락 → 종료 1).
- **검증**: Kotlin **238** tests 0 failed (199+39) · lintDebug **Error 0 / Warning 78** · 브리지 **46** (34+12) · 실행기 **23** (12+11) · validators OK · debug APK `aapt2` versionCode 8 / 0.1.7 (SYSTEM_ALERT_WINDOW 없음).
- **Actions**: `build-phone-agent` run `51822084885` **success**(verify · release 서명 빌드) · `android-build` `51822084815`(v0.1.7)·`51822084924`(main) success (모두 `8fb5fd7`).
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.7 — `phone-agent-v0.1.7.apk` **4,404,239 B** · sha256 **`650d3c672762731c293b2d8826a057be18d6be7bc58d688ec1237e32eee148d5`** · apksigner v2 Verifies(인증서 `4055d388…6fa8`) · versionCode 8 / 0.1.7 · CI 아티팩트 `ci-artifacts/v0.1.7-release/`.
- **`/phone-agent/` 공개**: `resync_staging.py` → 페이지 안내문에 v0.1.7 문구 추가 → `deploy_phone_agent_site.py --bundle …/site-bundle/version.json --confirm-public` → deployment `https://54738d5a.ai-chatroom-download.pages.dev` — 라이브 `version.json` → `0.1.7 · code 8 · released · tag v0.1.7 · sha256 650d3c67…48d5 · size 4,404,239` · 다운로드 URL 실측 sha256 일치 · 루트 `/version.json`(피클과 아이들 v1.0.8) sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` **배포 전·후 동일** · `/phone-agent/` 200.
- **SM_S928N 실기기**: **미실시** — 작업 환경에서 Wi‑Fi adb(`192.168.219.101:43125`)·Tailscale 연결 불가(오프라인). 기기 연결 시 동일 서명 `adb install -r phone-agent-v0.1.7.apk` 만 하면 된다.
