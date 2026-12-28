# 폰-에이전트-앱 (Phone Agent) — v0.2.7 (ambiguous_window 완화 · 트리 읽기 고속화 · 터치 시각효과 복구 · 미니멀 캡슐 아일랜드)

패키지 `com.chunbong.phoneagent` · Kotlin · minSdk 30 · compileSdk/targetSdk 35 · **노루팅** (접근성 단독, Shizuku 제외)
설계 정본: `work/phone-agent-app-plan-2026-12-24/PHONE_AGENT_MASTER_PLAN.md` **v1.2 §1~§13** · `DYNAMIC_ISLAND_DEEP_DIVE.md` · `config/blocked_packages_kr.json`
디자인 정본: **`DESIGN_SPEC_AURORA_GLASS.md`** (`work/glass-stats-dashboard/.../looks.ts` 5 Look 그대로 — 2026-12-24 혜성 님 지시)
기존 「피클과 아이들」 저장소·서버(`com.chunbong.aichatroom`, `ai-chatroom-download.pages.dev`)는 건드리지 않았다(라이브 `/version.json` 무변동 검증).

## v0.2.7 (2026-12-29) — 사용자 지적 4대 문제 수정 (versionCode 21)

보고서: `work/phone-agent-v027-2026-12-29/REPORT.md` · 배포면: `https://ai-chatroom-download.pages.dev/phone-agent/`.

- **① `ambiguous_window` 과잉 차단 수정 (`V027WindowPolicy`)** — 같은 앱의 서브 창(다이얼로그·바텀시트·팝업)은 모호성이 아니다.
  모든 앱 창이 같은 패키지면 **활성 창(rootInActiveWindow.windowId → focused → 첫 창)** 으로 결합을 갱신·허용하고,
  서로 다른 패키지(분할 화면)가 섞였을 때만 기존 X21 규칙(결합 창과 정확히 1개 일치)으로 차단한다.
  실기기 근거: `window binding ambiguous — windows=1 bound=(5255, 0)` (인스타 계정 전환 바텀시트 — 같은 패키지 창 id 변경).
- **② 화면 구조 읽기 고속화** — `NodeTreeReader.snapshotOf`: `actionList`(ACTION_IME_ENTER) 조회를 편집 가능 노드만으로 제한(예전 노드 500개 전부 — 가장 비싼 Binder),
  `hintText`·`inputType`·`maxTextLength` 도 필요한 노드만, `packageName` 노드당 1회로. `windowSnapshot`·`rootWindowId` 40ms 캐시 + `refreshWindows` 1회 순회로 통합(오버레이 창 w.root 조회 생략),
  `refreshWindows` 가 읽은 활성 루트 재사용. `SemanticTreePolicy.truncate` 정규식 사전컴파일 · `DataMaskPolicy.mask` 숫자·'@' 빠른 선별.
  실측: JVM `summaryJson(200 nodes)` 2.27ms → 1.03ms(2.2×) · 노드당 Binder 호출 대폭 감소.
- **③ 터치 시각효과 복구 (`ShaderRenderPolicy`)** — 원인: SM_S928N(Android 17 · AdrenoVK)에서 AGSL `RuntimeShader` 는 생성은 통과하나
  GPU 파이프라인 생성 실패(`AdrenoVK-0: Shader compilation failed for shaderType: 0` · `Pipeline create failed`) → 셰이더 창이 **투명**.
  유리판은 `pearlActive=true` 로 자기 글래스 포인터·리플을 꺼 둔 상태라 아무것도 안 보였다. v0.2.7 은 AGSL 기본 꺼짐 — 같은 셰이더에서 구운 스프라이트(Canvas) 렌더러를 기본으로(터치 코어·전환 스윕 둘 다).
- **④ 미니멀 캡슐 아일랜드 (`IslandCapsuleStyle`)** — 발광 2겹 제거(단색 다크 캡슐 + 헤어라인 림) · 아바타 이미지/컬러 링 → **상태 점**(동작=악센트·완료=초록·실패=빨강·정지=앰버·대기=흰 점) · 분리 버블/메타볼 목 제거(결과 글리프 ✓/!/✕ 는 캡슐 앞자리 배지) · 문구 13.5sp 미디엄.
- **`phone.py` 간편 명령 추가** — `session --start/--status/--end` · `open` · `key` · `swipe` (한 줄 세션 시작) · CLI 0.2.7.
- 테스트: Kotlin **632** (기존 620 + 신규 12 — `V027WindowPolicyTest` 10 · `TreeSummaryPerfV027Test` 2) · 브리지 87 · 실행기 32 · CLI 30 · lintDebug Error 0.

## v0.2.6 (2026-12-28) — 6점 세라믹 런처 아이콘 · 시스템 리시버 등록 플래그 수정 (versionCode 20)

보고서: `work/app-icons-ceramic-2026-12-28/REPORT.md` · 배포면: `https://ai-chatroom-download.pages.dev/phone-agent/`.

- **런처 아이콘 6점 세라믹 교체** — `mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}` 레거시(`ic_launcher.png`)·원형(`ic_launcher_round.png`)·adaptive(`ic_launcher_foreground.png`·`ic_launcher_background.png`) + `mipmap-anydpi-v26/ic_launcher.xml`·`ic_launcher_round.xml`. 확정본 `downloads/phone-agent-icon-ceramic-6dots.png`(살짝 기울어진 세라믹 폰 + AI 6색 점) 기반. 기존 벡터 `drawable/ic_launcher_phone_agent.xml` 제거 · 매니페스트 `@mipmap/ic_launcher` · `@mipmap/ic_launcher_round`.
- **시스템 브로드캐스트 리시버 등록 수정** — `registerSystemReceivers()` 가 `Context.RECEIVER_NOT_EXPORTED` 플래그로 등록(Android 14+ 필수)하고 실패 시 `Log.e` 로 기록한다(예전 `runCatching` 침묵 제거). Android 17 실기기에서 등록 리시버 0건 → `ACTION_SCREEN_ON/OFF`·`ACTION_USER_PRESENT` 미수신으로 잠금 해제 뒤에도 `PAUSED_LOCKED` 에 머물던 결함을 고친다.
- 테스트 `V026SystemReceiverTest` 3 추가(Kotlin 620) · **versionCode 20 / 0.2.6**.

## v0.2.5 (2026-12-28) — 고속·정밀 업데이트 · 고정 직통 CLI `phone.py` (versionCode 19)

보고서: `work/phone-agent-v025-2026-12-28/REPORT.md` · 프로토콜 요약: `docs/PROTOCOL.md` §7-9 · 배포면: `https://ai-chatroom-download.pages.dev/phone-agent/`.

- **`batch` 연속 실행** — `steps[]`(최대 20)를 1회 요청으로 폰 안에서 순차 실행(`dispatchCommand` 경로 그대로 — 가드·후검증 유지) · 실패 지점(`failed_step`·`failed_error`) · 직후 트리 델타(`delta` — `treeDelta` · 마스킹 · 상한 40) · 별칭 `type_into`→`type_text` · `ime_enter`→`key{key:"enter"}` · `wait`→`wait_for_text|wait_idle`.
- **`wait_for_text` · `wait_idle`** — 폰 내부 이벤트 기반 대기(`awaitUiEvent` · 250ms 조각) · 외부 폴링 왕복 0 · 시간 초과 `4004 wait_timeout`.
- **정밀 node 타깃팅** — `tap_node` `role`·`resourceId`·`contentDesc` 필터 · `role=editable` 우선 · `type_text` `resourceId`·`contentDesc` 지정 + **입력 직전 트리 재확인**(`confirmTree`·`sameInputTarget`).
- **고속 저용량 캡처** — `screenshot` `maxWidth`(예 540) · `quality`(예 60) 별칭(기본 720px·70 불변 · 기존 `max_w`·`q` 호환).
- **4005/recents 가드 개선** — 런처(홈) 표면의 관찰(`tree`·`screenshot`)·내비게이션 키(`back`·`home`·`recents`) 허용 · SystemUI 표면은 내비게이션 키 탈출만 허용 · 금융·결제·인증(차단·하드 차단) 패키지 차단은 절대 유지.
- **고정 직통 CLI `phone.py`** — `status` · `tree` · `shot [--w 540 --q 60]` · `tap` · `type` · `batch` · `wait` · 브리지 오류 코드(4005 · 4012 등) 표시 (`cli/phone.py` = `work/phone-agent-cli/phone.py`).

## v0.2.4 PR-3 (2026-12-27) — 대상·입력 (격리 브랜치 `feat/v024-pr3-target-input` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](docs/V024_CONTRACTS.md) §8 · 보고서: `work/phone-agent-v024-pr3-2026-12-27/REPORT.md`.

- **`tap_node` `prefer=actionable`** — 실측 B-3 `"노트북"`에서 EditText(i=1) 대신 Button(i=5) 선택 · exact · exclude · fresh · expected_rev(`stale_snapshot`) · 가격 TextView 라벨 예외(연결 CheckBox · 라벨 중심 터치) · 구형 요청은 기존 경로.
- **`type_text` 대상 지정** — `index` · `clear` · `submit` · `field_role`(search_query·min_price·max_price) · `fresh` · `expected_rev` · 입력 직전 재탐색(키보드 상승 재배치 대응) · 포커스 유일성 · 화면 안정화 · 값·다른 칸 보존 후검증 · 응답 `typed_into`·`value_verified`·`other_fields_unchanged`.
- **`key enter`** — 검색 전용 IME 제출(ACTION_IME_ENTER · IME_ACTION_SEARCH→DONE→GO 우선순위) · X14 `composite_field_blocked` · X16 `sheet_context_unverified`.
- **BOOTSTRAP (X25 전반)** — 승인 `open_app(expected)` 1회 · `bootstrap_violation` · 비내용 `tree` 최소 응답 · 3회 재관찰 `foreground_unknown` · ACTIVE 전이 · 브리지 `/session/start` `expected_package` passthrough.
- **capabilities 활성**: 나머지 필수 5키(`targeted_type_text` · `fresh_target_resolution` · `actionable_node_ranking` · `compound_field_guard` · `sheet_context_verification`) = true — 필수 9키 전부 true(선택 2키는 false 유지).

## v0.2.4 PR-2 (2026-12-27) — 전경·취소 보강 (격리 브랜치 `feat/v024-pr2-foreground-cancel` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](docs/V024_CONTRACTS.md) §7 · 보고서: `work/phone-agent-v024-pr2-2026-12-27/REPORT.md`.

- **전경 이탈 즉시 ABORT (`foreground_abort`)** — `onWindowChanged` 에서 `expected_package` 이탈 감지 → `session_epoch` 즉시 취소 · `termination_reason="foreground_escaped"` · 4012 `data.epoch_invalidated=true` · 복귀 유예 0(IME 창 예외 · 구형 세션 제한 없음) · `tree`/`screenshot` 직렬화 전 재검사(이탈 시 노드·픽셀 0).
- **관찰 메타 (X17 · X21)** — `tree`/`screenshot` 응답에 `window_id` · `display_id` · `windows[]` · `doc_generation` 추가 · 동일 앱 복수 창 `ambiguous_window` · 웹뷰 문서 세대 다른 쓰기 `webview_document_unverified` 차단(`multi_window_binding` · `webview_doc_binding`).
- **잠금 상태 시작 차단 (X25 후반)** · **X30 롱폴 반환 직전 재확인(`progress_lock_recheck`)** — 브리지 `/events` · 컨트롤러 응답 직전 잠금·소유권·세션 재확인, 철회 시 내용 버퍼 폐기·종료 코드만(`content_bytes:0`).
- **capabilities 활성**: `foreground_abort` · `multi_window_binding` · `webview_doc_binding` · `progress_lock_recheck` = true(나머지 5필수 키는 PR-3).

## v0.2.4 PR-1 (2026-12-27) — 계약 고정 (격리 브랜치 `feat/v024-pr1-contracts` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](docs/V024_CONTRACTS.md) · 보고서: `work/phone-agent-v024-pr1-2026-12-27/REPORT.md`.

- **오류 +1**: `Protocol.Errors.FOREGROUND_ESCAPED = 4012` · `Protocol.foregroundEscaped(...)` (`code 4012 · message "foreground_escaped" · data{reason, expected[], actual, at_step}`).
- **기능 협상 `capabilities` 11키(필수 9 + 선택 2)** — `V024Contract` · `session_start`/`session_status` 응답에 추가. PR-1 기본값은 11키 전부 `false`(새 기능 기본 비활성 → 신규 호스트 `capability_missing` 안전 거절).
- **`session_start` 확장 계약** — `expected_package` + `on_foreground_escape="abort"`(위반 `-32602 invalid_params` · legacy 허용) · `session_epoch` · `termination_reason`.
- **취소·원장·호출 주체 계약** — X29/X30 · 원장·HTTP 결과 · 감사 키 17 · **T14 임차 기한**·**T06 응답 귀속** 확정 문구.
- **검증**: **537 Kotlin**(기존 515 불변 + `ControllerV024RegressionTest` 22) PASS · lintDebug Error 0 / Warning 43 · 73 브리지 · 32 실행기(변경 0). 버전 `versionCode 18 / 0.2.3` 불변 · 배포/태그/푸시 0.

## v0.2.3 (2026-12-27) — 「C · 펄 글래스 오로라」 AGSL 구현 · 232dp 터치 코어 · 좌→우 앱 전환 스윕 (versionCode 18)

혜성 님 확정 시안 **`C · 펄 글래스 오로라`** 만 적용했다(A 실크 오로라 · B 비비드 오로라 사용 안 함 · `"ㅇ아니 3"` 11:29 카드 선택). 시각 정본: `work/phone-agent-v022-aurora-concepts-2026-12-27/` (`NOTES.md` · `src/aurora.js`) · 보고서: `work/phone-agent-v023-release-2026-12-27/REPORT.md`.

- **터치 코어 — 진주빛 광원 렌즈 `Ø172px ≈ 57dp`** · `1.5px` 콘익(conic) 오로라 림 + 페일 무지개(pearl `#FFF9F4` · pink `#FFA6CE` · aqua `#68E4DA` · lav `#B79EFF` · gold `#FFD084` · mint `#98ECC0`) · **리플 2겹 · 420ms** · 탭 순간 플래시 + 글린트.
  - **AGSL `RuntimeShader`(API 33+)** 1 프로그램 · 3패스(`uPass 0` 블룸+플래시 PLUS → `1` 진주 광원 오브 SRC_OVER → `2` 림+글린트+리플 PLUS). `AuroraPearlShaders.TOUCH` · `PearlAgslRenderer`.
  - **232dp bounding 창** — 터치점 중심 정사각 `TYPE_ACCESSIBILITY_OVERLAY` 창 하나만 띄워 그 안에서만 그린다(GPU 비용 최소 · `AuroraPearlTouchOverlay`). 유리판(`GlassOverlayView`)은 빛 테두리·이동 커서·배너만 맡고 v0.2.1 글래스 포인터·글로우 링은 끈다(`pearlActive` — 코어 창을 못 붙이면 v0.2.1 포인터로 자동 폴백).
  - **API < 33(또는 셰이더 컴파일 실패)**: 같은 셰이더에서 구운 **스프라이트 폴백**(`drawable-nodpi/pearl_bloom·orb·rim·ripple.png`) + Canvas 원호.
  - **타임라인 불변** — 유니폼은 전부 v0.2.1 `TouchTracePolicy` 결과(고속 리드 80ms · 등장 90ms · 총 950ms · 페이드 650→950ms · 탭 플래시 240ms)이고, 유리판 첫 프레임 커밋 시각을 그대로 넘겨받아 같은 시계로 움직인다. 리플 속도만 C 정본 **420ms**.
- **좌→우 앱 전환 스윕 `720ms`** — `open_app` 이 실제로 앱을 띄우는 ACTING 순간 `ScreenSweepOverlay` 가 뜬다. 경계 오른쪽 = **옛 화면 스크린샷 1장**(`recheck` 의 `Screenshotter.probeSecureSnapshot()` — `open_app` 직전 1장 · 판정 정책은 기존 `probeSecureSignal` 과 동일 · 스로틀 창이면 건너뛰고 밴드 온리) · 왼쪽 = 투명(뒤에서 실제 새 화면이 드러남) · `front(p) = 20 + 1100·p^0.92` · 경계 곡선 `58·(0.5−y/H) + 13·sin(2.2π·y/H + 0.4)` · 옛 화면 `+58px` 패럴랙스 · 새 화면 `−76→0` 슬라이드 이징(정책 함수 — 오버레이는 다른 앱 창을 옮길 수 없어 경계 리드로 근사) · 투명 굴절 유리광 밴드(−280→+160) + 흰 물결 4줄 + 오로라 스트릭 5줄 + 진주 글린트 12점. **보안 화면·스로틀 창은 밴드만**(`uHasOld=0`). API<33 은 밴드 스프라이트(`pearl_sweep_band.png`) + Canvas Path 클립 폴백.
- **취소 지점**: 새 명령(STARTED) · STOP · 세션 종료 · 화면 꺼짐 · 잠금 · 오류에서 스윕 즉시 제거(비트맵 recycle · 유휴 창 0).
- **검증**: **515 Kotlin**(v0.2.2 497 + 18 — `AuroraPearlPolicyTest` 8 · `ControllerV023RegressionTest` 10) · 73 브리지 · 32 실행기 PASS · lintDebug Error 0 / Warning 43 · validators OK. AGSL 두 셰이더는 오프라인 Skia(SkSL) 컴파일러로 시안 정본과 픽셀 대조(`work/phone-agent-v023-pearl-shader-2026-12-27/render_check.py`).
- **릴리스**: 커밋 `f41fd06` · 태그 `v0.2.3` · `build-phone-agent` run `52050036976` success(verify + release) · `android-build` `52050037028` success → GitHub Release `phone-agent-v0.2.3.apk` **5,240,171 B** · sha256 **`08482f96cf7624497e5650e45b7088abf27167232b34d1392ae91dda1a8b2e71`** · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 **`0.2.3 · code 18 · released`** (deployment `006bb057.ai-chatroom-download.pages.dev` · 번들 sha256 `ab19e656…e13f` · index.html `68c3c529…0232` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동).
- **실기기(SM_S928N)**: 이번 마감은 **비접촉**(혜성 님 폰 직접 사용 중 지시 · adb 설치·스모크 0건) — `/phone-agent/` 업로드 완료 · **설치 대기**. AGSL 셰이더 시각 검증은 오프라인 Skia 렌더 대조(`work/phone-agent-v023-pearl-shader-2026-12-27/`)로 대체.

## v0.2.2 (2026-12-27) — SM_S928N v0.2.1 실기기 QA 결함 N-1~N-6 전량 수정 (versionCode 17)

`SM_S928N v0.2.1` 실기기 스모크 보고서(`work/sm-s928n-v021-qa-2026-12-27/REPORT.md` §4 · `FULL_TELEMETRY_AUDIT.md`)의 결함·관찰 N-1~N-6 을 반영했다. 상세: `docs/TESTING.md` v0.2.2 절 · `docs/PROTOCOL.md` §7-5 · 보고서: `work/phone-agent-v022-release-2026-12-27/REPORT.md`.

- **N-1 (P0) 연속 `screenshot` 333ms 스로틀의 `capture_secure` 오판 제거** — `Screenshotter.captureOnce` 가 `onFailure(errorCode)` 를 구분·재시도·로그 없이 null 로 돌려 4005 `capture_secure` 로 보내던 경로를 `ScreenshotProbePolicy` 하나로 통일: 요청 전 380ms 안전 간격까지 대기(`waitForSafeGapMs`) · `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 이면 **1회 재시도**(`shouldRetryCapture`) · 그래도 3 이면 보안 화면이 아니라 재시도 가능한 **`4008 capture_throttled`**(`StopReason.CAPTURE_THROTTLED`)로 구분 · `CaptureOutcome(errorCode, attempts)`·logcat 에 errorCode 기록.
- **N-2 `open_app` 첫 호출 `verified:false`(`foreground_mismatch`) 방지** — `PostVerifyPolicy.observeTimeoutMs(kind, timing)`: `open_app`(전경 패키지 기준)은 고속 모드라도 최소 **900ms**(`FOREGROUND_CONFIRM_MIN_TIMEOUT_MS` · 고속 350ms 창은 콜드 스타트 ~500ms 에 짧았다)까지 관측 · `waitsForUiEvent` 로 이벤트가 오면 즉시 재판정 · 기한 직전 `refreshWindows()` 강제 재확인.
- **N-3 앱 전환 직후 첫 `tree` 에 app_map 힌트 즉시 적용** — 브리지가 `tree` 요청에 전체 힌트 카탈로그 **`app_map_hints`**(최대 8개 앱)를 함께 보내면 폰이 `HybridReadPolicy.parseHintCatalog` 로 패키지별 캐시(`AppMapCache`)를 채워, `ui_pkg` 가 스테일이어도 실제 전경 패키지의 힌트를 첫 `tree` 에서 고른다(전경 패키지 대조 F4 는 그대로).
- **N-4 no-op 탭의 경고 카드 완화** — 사후 검증이 `postverify:no_change`(이미 선택된 탭 재탭 등)이면 「확인하지 못했어요」 카드·빨간 ✕ 대신 조용한 한 줄 **「변화 없음 · 그대로예요」**(`ActionPhrases.noChange`) + 중립(!) 아이콘, `IslandAutoExpand` 는 자동 펼침 안 함. `ActionEvent.evidence` 로 결과 증거를 이벤트에 전달.
- **N-5 `if_none_match` unchanged 응답의 rev 불필요 +1 제거** — `AgentAccessibilityService.peekSemanticTree()`(fresh 읽기 · rev 유지)로 무변경을 확인해 같은 rev 로 계속 스킵된다. 실제 캡처로 이어지면 `afterTree` 읽기가 rev 를 올린다(기존 `readSemanticTree` 시그니처·`tree` rev 증가는 그대로).
- **N-6 AOSP 333ms 경계 여유 확대** — `SAFE_GAP_MS` 350 → **380ms**(`SAFE_MARGIN_MS` 47ms · 실측 skip gap 267~345ms 경계 해소).
- **가벼운 트리 연산** — `SemanticTreePolicy.toSemantic`: `sortedBy` 정렬·중간 map·O(n²) `in limited` 검사 제거, 한 번의 순회로 보이는 노드/화면 밖 노드를 나눠 담아 기존 stable 정렬과 같은 순서를 유지(“보이는 노드 우선 · 원래 순서 · 캡 200” 계약 불변).
- **리퀴드 오로라 디자인은 이번 버전에서 건드리지 않았다** — 혜성 님 확정 `C · 펄 글래스 오로라` 는 다음 `v0.2.3` 에 AGSL 로 적용한다(시안: `work/phone-agent-v022-aurora-concepts-2026-12-27/`).
- **검증**: **497 Kotlin**(v0.2.1 482 + 15) · **73 브리지**(72 + 1) · **32 실행기** PASS · lintDebug Error 0 / Warning 43 · validators OK.
- **릴리스**: 커밋 `33d34ee` · 태그 `v0.2.2` · `build-phone-agent` run `52044826511` success(verify + release) · `android-build` `52044826465`(v0.2.2) success → GitHub Release `phone-agent-v0.2.2.apk` 4,519,751 B · sha256 `33fce3ee7af328739de6c8838e8e3289a2166d48f7b4ee20272be43cfbe5918a` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.2.2 · code 17 · released` (deployment `6181548a.ai-chatroom-download.pages.dev` · 번들 sha256 `f0d5afb3…cf6f` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · `check_live_site` ok=25 mismatch=0).
- **실기기(SM_S928N)**: `adb install -r` Success · `versionCode 17 / 0.2.2` · base.apk sha256 `33fce3ee…918a` 일치 · 호스트 PC 브리지 v0.2.2(`4a4c6267…d4b5`) 교체·재기동(18765) · **N-1 백투백 screenshot 12회×2 = 24/24 ok·error 0**(logcat `capture wait` 22회·`capture throttled` 0) · N-2~N-5 실기기 PASS · crash/ANR 0 · PSS 120,715 KB · 스레드 32 — 상세: `work/phone-agent-v022-release-2026-12-27/REPORT.md` · S9 비접촉.

## v0.2.1 (2026-12-26) — 심화 QA F1~F5 수정 · 터치 흔적 UX (versionCode 16)

`SM_S928N v0.2.0` 심화 실기기 점검 보고서(`work/sm-s928n-v020-deep-qa-2026-12-26/REPORT.md` §6 우선순위 표)와 혜성 님 확정 UX(`"네가 어딜 터치하는지 커서나 애니메이션이 나왔으면 좋겠다니까. 지금 아일랜드 깔끔하게 잘 꾸몄잖아. 그처럼 말이야."` · `"그것도 제작에 넣어 줘."`)를 반영했다. 상세: `docs/TESTING.md` v0.2.1 절 · `docs/PROTOCOL.md` §7-4 · 보고서: `work/phone-agent-v021-release-2026-12-26/REPORT.md`.

- **F1 (P0) 유리판 스테일 자동 제거 차단** — `GlassOverlayController` 에 표시 세대 `showSeq`: `show()` 마다 +1, 지연 자동 제거는 **자기 세대가 아직 현재이고 창이 붙어 있을 때만**(`mainHandler.postDelayed` · `removeCallbacks`). `GlassOverlayView.stop()` 은 `frameToken++` 로 예약된 프레임 콜백의 재무장을 막는다 → 실패 뒤 다음 동작이 줄줄이 `unknown` 으로 죽던 연쇄 소멸.
- **F2 (P0) `capture_secure` 오탐 제거** — `ScreenshotProbePolicy`: 직전 `takeScreenshot` 요청에서 **350ms**(AOSP 333ms 간격 제한) 안이면 프로브를 건너뛰고, `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT(3)` 는 보안 신호가 아니라 허용. `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW(6)` 등 그 밖의 실패만 `capture_secure`.
- **F3 (P0) DispatchGate 진단** — `StopReason.PREVIEW_LOST("preview_lost")` · `StopReason.SERVICE_CHANGED("service_changed")` 로 두 분기를 나누고, `ActionExecutor`(`denied stage=recheck|beforeDispatch`)·`AgentController`(`gate denied reason=…`) 가 logcat 에 남긴다. 아일랜드 문구도 새 사유를 가진다.
- **F4 (P1) app_map 전경 패키지 대조** — `tree` 응답에 `package`(실제 전경) 추가 · `HybridReadPolicy.hintMatchesForeground`/`resolveHint` · `bestMatch(hint, texts, foregroundPackage)` — 전경과 다른 앱의 힌트는 무시(fail-closed). 브리지는 `tree` 응답의 `package` 로 `ui_pkg` 를 보정(스트림 없이도 스테일 해소).
- **F5 (P1) `if_none_match` rev 비교** — `handleScreenshot` 이 `readSemanticTree(fresh = true)` **전에** `revBefore`·`hashBefore` 를 캡처해 비교하고, rev 일치 시에는 직전 스크린샷의 의미 트리 다이제스트까지 같아야 `unchanged:true`(응답 `matched:"rev"|"frame_hash"`).
- **✨ 터치 흔적 UX (혜성 님 확정)** — `TouchTracePolicy`: 전체 가시 **950ms(0.85~1.1초)** · 90ms 빠른 등장(easeOutBack) · 탭 순간 글래스 점 플래시(240ms) · **2중 글로우 리플 링**(`theme.rippleRings` 1~3 · `theme.rippleSpeedMs` 존중 360~520ms · 페이드아웃 전 종료) · 끝 300ms smoothstep 페이드아웃 · 60ms 뒤 창 제거. **실행 타임라인 불변**(고속 모드 리드 80ms · 재확인 40ms 그대로 — 실행과 시각 잔상 완전 분리). `CursorRenderer.drawTouchPointer`(방사형 액센트 글로우 + 글래스 코어 + 크리스프 링 + 플래시) · `drawGlowRing`(넓은 발광 언더레이 + 또렷한 링). 다음 터치가 오면 새 `showSeq` 로 이전 잔상을 갈아 끼운다.
- **검증**: **482 Kotlin**(v0.2.0 463 + 19) · **72 브리지**(71 + 1) · **32 실행기** PASS · lintDebug Error 0 / Warning 79 · validators OK · 로컬 `assembleRelease` 도 동일 크기·동일 인증서(검증용, sha256 `305c8002…da82`).
- **릴리스**: 커밋 `0ffc3ce` · 태그 `v0.2.1` · `build-phone-agent` run `51961711375` success(verify + release, attempt 1) · `android-build` run `51961711248` success → GitHub Release `phone-agent-v0.2.1.apk` 4,519,751 B · sha256 `b8a16bd7f0c02052c18e9a8e03ef97b2b648d428292f7c3a123ff85aff1935c6` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.2.1 · code 16 · released` (deployment `9a4def2c.ai-chatroom-download.pages.dev` · 번들 sha256 `11d587c6…baa4` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 mismatch 0).
- **실기기(SM_S928N · S9)**: **비접촉** — adb 설치·조작 0건. 실기기 설치·검증 체크리스트는 보고서(`work/phone-agent-v021-release-2026-12-26/REPORT.md`)에 첨부.

## v0.2.0 (2026-12-26) — 4종 하이브리드 화면 읽기 · 스마트 가드 v2 · 고속 모드 · 커서/리플 수정 · 실기기 QA B-1~B-5 (versionCode 15)

혜성 님 전면 승인(2026-12-26 19:41 KST: `"전부 고치고 업데이트 하고 적용까지 너가 해. 점검까지 하고 당근 & 카톡 UI 적용해봐"`)과 `SM_S928N v0.1.13` 실기기·당근 22화면 QA(`work/sm-s928n-v0113-qa-2026-12-26/REPORT.md` · B-1~B-5 · 4005 실측)를 반영했다. 설계 정본: `work/phone-agent-v02-benchmark-2026-12-26/V02_ARCHITECTURE.md`. 상세: `docs/TESTING.md` v0.2.0 절 · `docs/PROTOCOL.md` §7-3 · 보고서: `work/phone-agent-v020-release-2026-12-26/REPORT.md`.

- **4종 하이브리드 화면 읽기**
  - ① **app-map 캐시 힌트**(`core/HybridReadPolicy.kt` · `AppMapCache`) — `tree` 응답의 `app_map:{package, screen, matched, missing, complete}` 로 "지금 어느 화면인지" 즉시 대조(힌트 스키마 배열 + `phone-agent-app-map/v1` 객체 스키마 모두). 브리지 `GET/POST /app-map` · `tree` 요청에 자동 힌트 첨부.
  - ② **AccessibilityEvent 스트림**(`core/EventStreamPolicy.kt` · `EventCoalescer` · `UiDiffPolicy`) — `stream_start`/`stream_stop`/`stream_state` · 이벤트 핸들러 즉시 반환(트리 읽기·`refreshWindows()` 0) · 코얼레싱(120ms 간격·초당 8회·quiet 80ms) → 워커 스레드 의미 스냅샷 diff → **`ui_diff` JSON-RPC notification** → 브리지 `GET /events?since=rev&timeout_ms=` 롱폴.
  - ③ **초경량 의미 트리**(`engine/SemanticTreePolicy.kt`) — `tree` 응답에 **`t`(텍스트 마스킹) · `d`(설명) · `f`(플래그 비트) · `id`** 포함 · 래퍼 축소 · 중복 제거 · 보이는 노드 우선 · 캡 200 · 데이터 모양 `[redacted:kind]` · 비밀번호 필드 텍스트 제외 · **API 33+ prefetch**(`getChild(i, FLAG_PREFETCH_DESCENDANTS_DEPTH_FIRST or FLAG_PREFETCH_UNINTERRUPTIBLE)`).
  - ④ **예외 시에만 screenshot 1장** — 트리에 읽을 텍스트가 없으면 `needs_screenshot:true` · `read_mode` · `screenshot` `if_none_match`(rev|frame_hash) 해시 스킵 · `max_w`·`q`·`crop` · 워커 스레드 인코딩 · **프로브 경량화(18MB 비트맵 복사 제거)**.
- **속도 · 고속 모드(`core/FastModePolicy.kt`)** — 폰 설정 토글(`AppSettings.fastMode`, 설정 탭) 또는 세션 토글(`session_start.fast_mode`): 리드 250→80ms · 재확인 270→40ms · **고정 650ms 후검증 대기 제거**(이벤트 기반 settle: `awaitUiEvent` + quiet 60ms) · 같은 스냅샷 재사용(≤120ms) · 명령당 트리 재읽기 5~6회→1회 · 응답 `rev`·`events`·`settled_ms`·`mode`·`timings`. 일반 모드는 v0.1.13 타임라인 그대로.
- **스마트 가드 v2 (`security/SmartGuardPolicy.kt` · `AllowlistGuard.kt` · `ScreenGuard.kt`)** — L0(항상 허용: key·swipe·tree·screenshot·비금융 허용 open_app) / L1(산문 민감 단어·데이터 모양은 차단이 아니라 라벨 `kw`·마스킹 · `screenshot` 못 덮으면 **텍스트 모드 강등** · `redaction_unavailable` 폐기) / L2(CONFIRM — 짧은 위험 버튼 라벨 `송금·결제하기·삭제·보내기…` · 위험 리소스 id · 민감 입력 필드(OTP·카드·계좌·비밀번호) · 확인 대화상자 버튼). 비밀번호 필드는 **필드 단위**(화면에 있어도 back/home/open_app 허용 · 그 필드만 거부). 진단 `error.data` 에 `guard_tier`·`guard_rule` · 미분류 키워드는 fail-closed 유지.
- **커서 · 리플(B-4·B-5)** — 좌표 없는 동작(`open_app`·`key`·`type_text`·`screenshot`·`tree`)은 `GlassOverlay` **완전 생략**(`PreviewOverlayPolicy.needsGlassOverlay`) → (0,0) 번쩍임·화면 전체 테두리 제거 · 실제 tap/swipe 좌표는 **350ms 페이드아웃 잔상**(`GHOST_FADE_MS`) 후 자동 정리 · `hide()` 즉시는 STOP·취소·화면 꺼짐·오류만.
- **실기기 QA B-1~B-3** — B-1 `dispatchCommand` `session_start` 분기(정상 `sessionJson` · 「오류 · 모르는 명령」 제거) · B-2 `open_app` 진행 문구 대상 앱 라벨(`당근 여는 중`) · B-3 세션 명령 한 줄이 옛 `ActionPhrases` 에 덮이지 않게(`isShowingSessionCommand`) · 배너 문구 통일.
- **브리지/실행기** — `SUPPORTED_METHODS` + `stream_start`·`stream_stop`·`stream_state` · `BridgeCore.note_ui_diff`·`ui_events_since`·`wait_ui_event`·`store_app_map`·`app_map_hint_for` · `GET /events`(롱폴)·`GET /ui/state`·`GET/POST /app-map` · `/session/start` `fast_mode` · `/status` `ui_rev`·`ui_pkg`·`ui_events` · `tree` 자동 app-map 힌트.
- **검증**: **463 Kotlin**(v0.1.13 408 + 55) · **71 브리지**(61 + 10) · **32 실행기**(30 + 2) PASS · lintDebug Error 0 / Warning 79 · validators OK.
- **릴리스**: 커밋 `e03d63a` · 태그 `v0.2.0` · `build-phone-agent` run `51942338975` success(verify+release, attempt 1) → GitHub Release `phone-agent-v0.2.0.apk` 4,519,115 B · sha256 `9d6d937a…9c25` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.2.0 · code 15 · released` (deployment `37144cf4.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 mismatch 0).
- **실기기(SM_S928N · S9)**: 다른 작업이 SM_S928N 사용 중이라 이번 작업은 **비접촉** — adb 설치·조작 0건. 설치·당근/카톡 UI 적용·QA 는 메인에서 v0.2.0 APK 로 이어간다.

## v0.1.13 (2026-12-26) — 작업 세션 상시 아일랜드 + 매 동작 한 줄 표시 + 실전 P0 3건 (versionCode 14)

혜성 님 지시(`"접속한 그 순간부터 아일랜드가 계속 떠 있게 · 하나하나 다 아일랜드에 뜨게 · 아일랜드가 내려가면 작업 안 하는구나를 알 수 있게"`)와 실전 P0 제보(`16:56~17:08 KST` — 끊김로 `connected:false` · `keyword_guard` 데드엔드·open_app 차단 · screenshot 0크기 노드 폐기 · `open_app` 무한 재실행·홈에서 허용 안 됨)을 반영했다. 상세: `docs/TESTING.md` v0.1.13 절 · `docs/PROTOCOL.md` §7-2 · 보고서: `work/phone-agent-v0113-release-2026-12-26/REPORT.md`.

- **작업 세션 상시 아일랜드(`core/ActivitySessionPolicy.kt` · `ActivitySession`)** — `session_start`(라벨 예: `당근 UI 탐색`) 또는 세션 밖 첫 실제 명령이 오면 아일랜드가 바로 올라와 **계속 떠 있다**(대기 중에도 `춘봉 작업 중 · 12초` · 1초 경과 초). 유휴 **60초**(`SESSION_IDLE_TIMEOUT_MS` · `idle_timeout_ms` 로 10~300초) · `session_end` · `STOP` · **WSS 단절** · 화면 꺼짐 · 잠금 · OFF 에서 내려간다(좀비 아일랜드 0). `FLAG_KEEP_SCREEN_ON` 은 **활성 세션 중에만** 켜고 세션 종료·단절 시 즉시 해제 · 대기 중 프레임 0fps.
- **하나하나 실시간 동작 한 줄(`core/CommandLabelPolicy.kt`)** — `open_app`→`앱 열기 · 당근` · `tree`→`화면 구조 읽는 중` · `screenshot`→`화면 캡처 중` · `tap_node`→`누르기 · {대상}`(16자 · 민감 키워드/개인정보는 `[가림]`) · `tap`→`화면 터치 중` · `swipe`→`스크롤 중` · `key back/home`→`뒤로 가기`/`홈으로 가기` · `type_text`→`검색창에 입력 중` · 오류→3초 `오류 · 사유` 뒤 대기 복귀 · `open_app` 이미 열림→`이미 열림 · 당근`.
- **P0-1 keyword_guard 안전 탈출(`security/SafeNavigationPolicy.kt`)** — 키워드가 걸린 화면(prose·actionable 모두)에서도 `key back`·`key home` · 허용 목록 안 일반 앱(비차단·비하드차단)으로의 `open_app` 은 허용. 금융·결제·인증·허용 밖·비밀번호 필드·CONFIRM·잠금·화면 꺼짐은 종전처럼 먼저 거부 · `recents`·탭·스와이프·입력은 계속 `4005 keyword_guard`.
- **P0-2 screenshot 마스킹(`core/RedactionPolicy.kt` `classify`/`plan`)** — 뷰포트 안에 보이는 flagged 노드만 검게 덮고 0크기·화면 밖 노드는 건너뜀(`skipped_invisible`). 보이는데 가릴 수 없거나 손상된 경우만 `redaction_unavailable`(fail-closed).
- **P0-3 open_app 멱등 · 런처** — 대상이 이미 전경이면 `startActivity` 없이 `already_open:true` · 기기 기본 홈(런처 · `CATEGORY_HOME`)을 `launcherPackages` 로 해석해 `open_app` 출발점으로만 허용.
- **재연결 강건성 · 정직한 진단** — OkHttp pingInterval 30→15초 · CONNECTING 3초 초과 시 half-open 교체(콜백 폭주 750ms 디바운스) · 화면 켜짐 시 미인증 즉시 재연결 · PAUSED_LOCKED 복구 · 끊김 사유 기록(`pong_timeout`·`replaced`·`timeout`·`socketexception`·`client_closed`·`send_failed`·`server_stop` → `연결 끊김 · 응답 시간 초과` 등) · 브리지 `/status` 에 `last_seen_at`·`disconnect_reason`·`last_disconnect_at` 추가 · `POST /session/start`·`/session/end`·`GET /session/status` + RPC `session_start`·`session_end`·`session_status`.
- 검증: **408 Kotlin + 61 브리지 + 30 실행기** 테스트 PASS(신규 +31/+8/+2) · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `ac36ed6` · 태그 `v0.1.13` · `build-phone-agent` run `51921738331` success(verify+release, attempt 1) → GitHub Release `phone-agent-v0.1.13.apk` 4,469,919 B · sha256 `bdb8ef87…fb6d` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.13 · code 14 · released` (deployment `92c3dfb2.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 mismatch 0).
- **실기기(SM_S928N · S9)**: 지시(`당근 UI 탐색` 작업 중)로 **비접촉** — adb 설치·조작 0건. 설치·실기기 QA 는 탐색 종료 후 별행.

## v0.1.12 (2026-12-26) — 저전력 상시 대기(Idle Standby ↔ Active) + keyword_guard 과차단 개선 (versionCode 13)

혜성 님 지시(`2026-12-26 14:34 KST` · "내가 명령하면 네가 언제든 접속을 했으면 좋겠어, 내 폰에.")와 당근 채팅 목록 실측(`4005 keyword_guard` 과차단 · `work/sm-s928n-v0110-qa-2026-12-26/REPORT.md`)을 반영했다. 상세: `docs/TESTING.md` v0.1.12 절 · 보고서: `work/phone-agent-v0112-release-2026-12-26/REPORT.md`.

- **저전력 상시 대기(`core/StandbyPolicy.kt`)** — 명령이 없는 ARMED 대기에서는 `FLAG_KEEP_SCREEN_ON` 해제 · 지속 폴링 0 — WSS 연결/30초 heartbeat 만 유지한다. 실제 명령(`tree`·`screenshot`·`tap`·`tap_node`·`open_app` 등)이 들어온 순간부터 **20초(`ACTIVE_WINDOW_MS`)** 만 Active(화면 유지 · 오버레이 활성) → 완료 후 무조작이면 다시 저전력 대기. `status`·`hello`·`stop` 은 깨우지 않는다.
- **화면 꺼짐 대기 유지** — ARMED 대기 중 화면이 저절로 꺼지면 세션(STOP 핸들 창 · FGS · WSS)을 그대로 두고 화면 유지 플래그만 내린다. 명령은 `4006 screen_off` 로 거부 · 화면이 다시 켜질 때 잠금화면이면 `PAUSED_LOCKED` 로 세션을 정리한다(잠금·생체인증 우회 0). 동작·승인 중 화면 꺼짐은 기존대로 중단(`ARMED_SCREEN_OFF` · 연결 종료).
- **`onAvailable` 즉시 재연결(`core/ReconnectTriggerPolicy.kt`)** — `ConnectivityManager.NetworkCallback.onAvailable` 이 오면 직전 망 키와 무관하게(망 소실 뒤 포함) `reconnectNow()` — 지수 백오프 `attempt=0` 초기화 후 새 소켓.
- **재부팅 자동 복귀(`core/BootRestorePolicy.kt` · `service/BootReceiver.kt`)** — `BOOT_COMPLETED` 에서 사용자가 ON 스위치로 켜 둔 의도(`AppSettings.resumeAfterBoot`)가 있고 페어링 자격 · 상태 OFF 일 때만 `PHONE_TURN_ON` 경로로 저전력 대기 복귀. OFF·STOP·자동 OFF 로 끈 경우 복귀 0 · 잠금화면이면 `PAUSED_LOCKED` 로 두고 잠금 해제 전에는 세션을 열지 않는다 · 접근성 서비스가 늦게 붙으면 연결 시점에 복귀. 새 권한은 `RECEIVE_BOOT_COMPLETED` 하나.
- **자동 OFF 「항상」** — `autoOffMinutes = 0` 이면 자동 OFF 없음(저전력 상시 대기). 기본값은 15분 유지. 홈에 「대기 모드(저전력 대기 / 활성)」 표시 · `status` 에 `standby`·`keep_screen_on`·`active_window_ms`·`active_window_remaining_ms` 추가.
- **`keyword_guard` 과차단 개선(`security/KeywordGuard.kt` · `AllowlistGuard.kt` · `core/RedactionPolicy.kt`)** — 키워드 일치를 노드 문맥으로 나눈다.
  - **PROSE**(허용된 일반 앱의 편집 불가·비액션 산문 안에서만 일치 — 채팅 목록 미리보기 등) → **읽기 전용 `tree`·`screenshot` 만 허용 + 마스킹** (`tree`: 일치 노드에 `"redacted":"[redacted]"` 표식 · `screenshot`: 일치 노드 영역을 비트맵에서 검게 덮음 · 덮지 못하면 내보내지 않음). `tap`·`long_press`·`swipe`·`type_text`·`key`·`open_app` 은 계속 `4005 keyword_guard` 차단.
  - **ACTIONABLE**(편집 필드 · 힌트 · 클릭 가능한 짧은 액션 라벨「송금」「결제하기」· 카테고리 미분류) → 읽기 포함 전부 `4005 keyword_guard`(fail-closed).
  - 민감 앱 패키지(차단 42 · 하드 차단 8)는 패키지 단계에서 먼저 거부(`BLOCKED_APP`/`HARD_BLOCKED`) · 허용 목록 밖은 `NOT_ALLOWLISTED` · `isPassword` 필드는 `PASSWORD_FIELD` 유지.
  - 차단 응답 `error.data` 에 원문 없이 진단 메타데이터: `reason`·`action`·`keyword_category`(payment · transfer · card · account · certificate · auth · password · identity · other · mixed)·`keyword_scope`(prose · actionable)·`matched_condition`.
- 검증: **377 Kotlin + 53 브리지 + 28 실행기** 테스트 PASS (신규 35 — `StandbyPolicyTest`·`BootRestorePolicyTest`·`RedactionPolicyTest`·`KeywordGuardV012Test`·`TreeSummaryRedactionTest`·`ProtocolKeywordDataTest`) · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `3bd012e` · 태그 `v0.1.12` · `build-phone-agent` run `51908594408` success(attempt 2) → GitHub Release `phone-agent-v0.1.12.apk` 4,453,535 B · sha256 `e5379b08…4344` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.12 · code 13 · released` (deployment `ec8a0b50.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동).
- **실기기(SM_S928N)**: `adb install -r` Success · `versionCode=13 · versionName=0.1.12` 확인 · crash 0 · 접근성 바인딩·`BootReceiver` 등록 확인 · 잠금 화면(`isKeyguardShowing=true`)으로 ON 전환·대기·keyword_guard 기능 QA 는 미실시(잠금 우회 안 함).

## v0.1.11 (2026-12-26) — STOP 우측 상단 엣지 숨김형 핸들 (versionCode 12)

혜성 님 지시(`2026-12-26 14:18 KST` · "스탑버튼은 우칙 상단 엣지에 숨겨뒀다가 꺼내게 해줘")로 우하단 STOP 플로팅 버튼을 **우측 상단 엣지 숨김형 핸들(접힘 ↔ 펼침)**로 바꿨다. 상세: `docs/TESTING.md` v0.1.11 절 · 보고서: `work/phone-agent-v0111-release-2026-12-26/REPORT.md`.

- **접힘(DOCKED · 기본)** — 화면 오른쪽 엣지 · 상태바·아일랜드(TOP_RIGHT) 아래에 얇은 빨간 핸들(18dp × 56dp · 둥근 끝 · 「‹」). `StopRevealPolicy.dockedRect` · S24U(1440×3120 · density 3.75 · 상태바 120px) → x 1372.5..1440 · y 355.2..565.2px(아일랜드 최대 아래 끝 310.2px + 12dp 아래).
- **펼침(EXPANDED)** — 핸들 1회 탭 또는 왼쪽 스와이프(≥ 24dp) → 빨간 STOP 원(56dp · 「STOP」)이 왼쪽으로 슬라이드(창 폭 18dp → 82dp = STOP 56 + 간격 8 + 핸들 띠 18 · 오른쪽 엣지 고정 · 180ms). STOP 원 탭 → 즉시 전체 중단 · 접기 띠 탭 · 바깥 터치(`FLAG_WATCH_OUTSIDE_TOUCH` → `ACTION_OUTSIDE`) · 4초 무조작 → 자동 접힘(`StopRevealStateMachine`).
- **안전 불변식** — `FLAG_NOT_FOCUSABLE` 유지(앱 입력 포커스 0) · `TYPE_ACCESSIBILITY_OVERLAY` · 부착 실패 시 `show()=false` → ON 롤백(A02 fail-closed) · 예기치 않은 detach 시 세션 정리 유지.
- **하단 탭바 복원** — STOP 이 우측 상단으로 가서 하단과 겹치지 않으므로 v0.1.10 의 STOP 예약 72dp(총 84dp)를 0dp 로 되돌림 → `StopOverlapPolicy.tabBarBottomPaddingDp(state)=12dp` 전 상태 공통.
- **옛 3위치 스냅 런타임 제거** — `AgentController` 의 `planStopForTarget`/`planStopForCardExpansion`/`suspendUntilMoved`/`scheduleReturnToDefault` 호출 삭제 · `AgentAccessibilityService.stopEdgeGeometry()` 로 기하 전달. `StopSnap.kt`·`StopSnapIsland.kt` 순수 로직과 테스트는 v0.1.10 이전 기록·수치 검증용으로 보존.
- 검증: **342 Kotlin + 53 브리지 + 28 실행기** 테스트 PASS(신규 `StopRevealPolicyTest` 16 · 갱신 `StopOverlapPolicyTest` 6) · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `b143b58` · 태그 `v0.1.11` · `build-phone-agent` run `51903925494` success → GitHub Release `phone-agent-v0.1.11.apk` 4,437,043 B · sha256 `3b479c7d…4a06` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.11 · code 12 · released` (deployment `b8f7025e.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 HTTP 실측 mismatch 0).
- **실기기(SM_S928N)**: `adb install -r` Success · `versionCode=12 · versionName=0.1.11` 확인 · 접근성 켜짐·페어링 인증 완료 유지. 설치 직후 폰이 잠금 화면으로 넘어가(에이전트 OFF → STOP 핸들 미표시) **접힘/펼침 스크린샷 검증은 잠금 화면으로 미확인**(잠금 우회 안 함). 확인된 홈 화면: `work/phone-agent-v0111-release-2026-12-26/shots/s5_home.png`.

## v0.1.10 (2026-12-26) — 적대적 시뮬레이션 감사 P1 3건 핫픽스 (versionCode 11)

`work/phone-agent-v019-audit-2026-12-26/REPORT.md` 의 P1 3건을 수정하고 회귀 테스트 11개를 추가했다. 상세: `docs/TESTING.md` v0.1.10 절 · 보고서: `work/phone-agent-v0110-release-2026-12-26/REPORT.md`.

- **V19-F1 [P1 · 보안 회귀]** — `ScreenGuard.requiresConfirmForTap(kind, tapTargetText, screenText)` 신규: 탭 대상 라벨과 화면 텍스트를 **둘 다** 검사(OR · 각 200자). v0.1.9 의 `(tapTargetText ?: nodeTextForKeywordCheck)` 는 「삭제하시겠습니까? [취소][확인]」의 [확인]·[예] 탭에서 CONFIRM 을 빠뜨렸다. `AgentController` TAP·LONG_PRESS 분기가 이 함수를 호출.
- **V19-F2 [P1 · UI]** — `core/StopOverlapPolicy.kt`(신규): STOP 창이 떠 있는 상태(ARMED·PREVIEW·ACTING·VERIFYING·CONFIRM)에서 탭바 아래 여유 84dp(STOP 여백 16 + 한 변 56 + 간격 12) → 탭바가 STOP 위로 올라간다. `MainActivity` 탭바 Row 의 `padding(bottom = StopOverlapPolicy.tabBarBottomPaddingDp(state).dp)`. 탭 폭·글자 유지.
- **V19-F3 [P2 · A24]** — `AgentAccessibilityService.onUnbind`·`onDestroy` 에서 `instance = null` 을 `reportDisconnected(...)` **앞으로** 이동 → 해제 직후 `publishUi` 가 `a11yConnected = false` 스냅샷을 발행해 홈이 「꺼짐 · 시스템에 의해 해제됐어요」를 표시.
- 검증: **325 Kotlin + 53 브리지 + 28 실행기** 테스트 PASS · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `c134ee7` · 태그 `v0.1.10` · `build-phone-agent` run `51890742462` success → GitHub Release `phone-agent-v0.1.10.apk` 4,437,043 B · sha256 `12a0c6b2…a5d7` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.10 · code 11 · released` (deployment `3ec9418d.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 HTTP 실측 바이트 동일). SM_S928N 비접촉 지시로 실기기 QA 미실시.

## v0.1.9 (2026-12-26) — 구조결함 5건 + P2 A28·A37 + E2E 핫픽스 통합 (versionCode 10)

`work/phone-agent-v019-patch-2026-12-26/v0.1.9-candidate.patch`(구조결함 5건·P2 2건)와 `work/phone-agent-e2e-2026-12-26/logs/hotfix_git_diff.patch`(E2E 실전 핫픽스)를 하나로 합쳐 릴리스했다. 상세: `docs/TESTING.md` v0.1.9 절 · 보고서: `work/phone-agent-v019-release-2026-12-26/REPORT.md`.

- **④ 외부망 재연결** — `core/ReconnectTriggerPolicy.kt`(신규 순수 정책). `NetworkCallback` 4콜백(`onAvailable`·`onLost`·`onCapabilitiesChanged`·`onLinkPropertiesChanged`)을 Main 으로 옮겨 판정 — VPN 아래 물리망 교체(Wi‑Fi↔LTE)·경로(DNS/interface) 변경·동작/승인 중 상태·validated 복귀까지 `reconnectNow()`. `ReverseWssClient.doReconnectNow` 는 `CONNECTING` 중 중복 요청을 무시.
- **A24 UI 스냅샷 + 해제 사유** — `core/UiSnapshotPolicy.kt`(신규). `AgentController.uiState: StateFlow<UiSnapshot>`(agent·link·a11yConnected·pairing·lastDisconnect)를 `notifyState`·init·페어링·연결 상태에서 발행, `onAccessibilityDisconnected(reason)` 로 `onUnbind`·억제 사유를 기록하고 홈에 `disconnectNotice` 로 표시. `MainActivity`/`HomeScreen` 이 `collectAsState()` 로 받는다.
- **A27 KEEP_SCREEN_ON** — `core/KeepScreenOnPolicy.kt` 의 `KeepScreenOnTracker`(desired/applied) · `StopWindow`. `updateViewLayout` 실패 시 flags 롤백 + 같은 값 재시도 가능.
- **A25 자동 권한 온보딩** — `core/PermissionOnboarding.kt` 의 `generation`·`isScheduled`·`busy` — 지연 콜백 경합 차단, 카드 버튼 잠금.
- **⑥ 생존성** — `core/StartupReconcilePolicy.kt`(신규) 로 기동 직후 유령 `agentOn` 정리 · `onTaskRemoved` 명시 로그 · `isBackgroundRestricted()` 점검과 One UI 「디바이스 케어 → 배터리 → 백그라운드 사용 제한」 안내.
- **A28** 아일랜드 미리보기 취소(`stopAll`·화면 꺼짐·`teardownSession`·`onAccessibilityDisconnected`·`unpair`) · **A37** `core/PairingExpiryPolicy.kt`(신규) 로 페어링 만료 경계 통일(`now >= exp`).
- **E2E 핫픽스** — `Guardrails.TREE_MAX_DEPTH 12→30`·`TREE_MAX_NODES 300→500`(KakaoTalk 등 Compose UI 가 12단계에서 잘림) · `TargetIdentityPolicy.labelAt()`/`labelOf()` + `GuardContext.tapTargetText` — CONFIRM 판정을 화면 전체 텍스트 첫 200자 대신 「탭 지점 대상 노드」 라벨 기준으로.
- 검증: **314 Kotlin + 53 브리지 + 28 실행기** 테스트 PASS · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `0a11089` · 태그 `v0.1.9` · `build-phone-agent` run `51886073119` success → GitHub Release `phone-agent-v0.1.9.apk` 4,437,043 B · sha256 `92755ecd…1ef8` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.9 · code 10 · released` (deployment `580ce565.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25파일 HTTP 실측 바이트 동일). SM_S928N 비접촉 지시로 실기기 QA 미실시.

## v0.1.8 (2026-12-26) — 교차 감사 잔여 P1 7건 완결 (versionCode 9)

`work/dual-app-bug-hunt-2026-12-26/GPT_B_CODEX_AUDIT.md`(90건 교차 감사 · v0.1.5 기준)에서 **v0.1.7 뒤 남아 있던 P1 7건**(A05·A06·A09·A12·A15·A16·A17)을 전부 수정했다. 상세: `docs/TESTING.md` v0.1.8 절 · 항목별 대조표: `work/phone-agent-v018-cgp-p1-2026-12-26/REPORT.md`.

- **A05 [P1] 사후 검증이 상태명만 보던 문제** — 새 순수 정책 `engine/PostVerifyPolicy.kt`. 동작 유형별 관측 조건: `open_app` → 대상 패키지가 전경인가 · `type_text` → 포커스된 편집 노드 텍스트가 입력값과 같은가 · `key(home)` → 홈 패키지가 전경인가 · `tap·long_press·swipe·key(back·recents)` → 동작 전후 활성 화면 지문(전경·창 목록·트리 다이제스트)이 달라졌는가. `ActionExecutor.postVerify` 가 `PostVerifyOutcome(verified, evidence)` 를 돌려주고 **관측하지 못하면 `ok=true, verified=false`** 로 분리한다(최대 800ms 관측).
- **A06 [P1] 재검사 대상 동일성 미비교** — 새 순수 정책 `engine/TargetIdentity.kt`. 준비 시점에 전경 패키지·창 id·회전·화면 크기·대상 노드(패키지·클래스·리소스 id·경계·텍스트 해시)·`type_text` 는 포커스 노드를 보관하고, 캡처 대기 뒤 재검사 때 **다시 해석**해 다르면 `TARGET_CHANGED` 로 취소한다. 활성 루트 미확정은 전경 null(불일치) 로 처리(`AgentAccessibilityService.refreshWindows` 가 옛 전경 패키지를 남기지 않는다).
- **A09 [P1] 재연결 전후 결과·콜백 섞임** — `core/LinkEpoch.kt`(연결 세대) + `ReverseWssClient` **단일 actor 화**·소켓마다 새 세대 발급. 수신 프레임에 세대를 실어 `handleFrame(epoch, text)` 로 넘기고 응답은 `send(text, expectedEpoch)` — **요청이 온 세대의 소켓**으로만 보낸다(세대가 바뀌었으면 버림 = 결과 불명). 상태 콜백도 오래된 세대는 무시.
- **A12 [P1] 승인 요청·최종 결과가 같은 RPC ID** — `core/ConfirmOperationPolicy.kt`. 원래 요청 id 로는 `pending_confirm` 결과(`operation_id`·`method`·`expires_at_ms`)를 **한 번만** 돌려주고, 최종 결과는 **`operation_id` 를 id 로 쓰는 별도 응답**(`state=executed|rejected|cancelled|expired|stopped|failed`)으로 보낸다. 브리지는 작업을 기록하고 로컬 API `GET /operation?id=<opId>` 로 조회하게 하며(90초 TTL → expired), 실행기는 `--operation <opId>` 로 최종 상태를 확인한다(0 성공 · 3 확인 중 · 1 실패). 취소·거부·만료·STOP·실패도 최종 상태로 기록.
- **A15 [P1] 페어링 부분 저장** — 설정 레코드(`AppSettings`)에 페어링 필드(토큰·1회용 코드·만료·인증 플래그)를 함께 담고, `SettingsStore.save` 가 **암호화 + 단일 키 `commit()` 성공일 때만** 캐시를 교체한다(`SecretVault` 경계로 단위 테스트). `pairFromQr` 는 완전한 후보 레코드를 먼저 검증(`PairingCommitPolicy.isComplete`)하고 실패는 `PairingValidation.SAVE_FAILED` 로 돌려 UI 가 재시도한다(이전 페어링 보존). v0.1.7 이하 분리 저장 값은 첫 기동에 자동 이전.
- **A16 [P1] FGS 기동 실패 숨김** — `core/ForegroundStartPolicy.kt`. `AgentForegroundService.start(): Boolean`(접수 실패를 버리지 않음)·`startForeground()` 승격 실패도 `onForegroundServiceFailed()` + `stopSelf()`. `resumeSession` 은 접수 성공 + **승격 성공 이벤트**(`onForegroundServiceStarted`) 뒤에만 WSS 를 열고, 3초 안에 오지 않으면 ON 롤백 + 오류 문구.
- **A17 [P1] 스크린샷·제스처 콜백 누락 시 무기한 busy** — `core/CallbackTimeoutPolicy.kt`. `Screenshotter`(신호 확인·1회성 캡처)는 2초 기한, `AccessibilityBackend.dispatch` 는 제스처 길이 + 1.5초 기한 → 초과 시 `gesture_timeout`(결과 불명). 늦은 콜백은 자원만 해제.
- 검증: **291 Kotlin + 53 브리지 + 28 실행기** 테스트 PASS · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `d3cc4ad` · 태그 `v0.1.8` · `build-phone-agent` run `51827140315` success → GitHub Release `phone-agent-v0.1.8.apk` 4,420,659 B · sha256 `3c6b3eb5…9299` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.8 · code 9 · released` (deployment `e36ddfd2.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 · 루트 25과일 바이트 동일). SM_S928N 오프라인으로 실기기 QA 미실시.

## v0.1.7 (2026-12-26) — 교차 감사 P0 A01~A03 + 핵심 P1 (versionCode 8)

`work/dual-app-bug-hunt-2026-12-26/GPT_B_CODEX_AUDIT.md`(90건 교차 감사 · v0.1.5 기준)를 **최신 `main`(v0.1.6) 소스와 항목별로 대조**해 미해소분만 수정했다. 상세·테스트 수: `docs/TESTING.md` v0.1.7 절 · 항목별 대조표: `work/phone-agent-v017-cgp-fix-2026-12-26/REPORT.md`.

- **A01 [P0] 종료 뒤 대기 중 입력 실행** — `core/DispatchGate.kt` + `core/SessionEndPolicy.abortInFlight`: 화면 꺼짐·잠금도 진행 세대를 무효화하고(`cancelRunning` — STOP 아님), `ActionExecutor.run` 이 마지막 suspend(재확인) 뒤 메인 스레드에서 `beforeDispatch` 로 **세대·상태(PREVIEW)·서비스 동일성·화면 켜짐·잠금 아님·유리판 표시 유지**를 한 번에 재확인한 뒤에만 `perform()`. `GlassOverlayController.isShowing` = 마지막 조건.
- **A02 [P0] STOP 창 부착 실패가 ON 을 막지 않음** — `StopWindowController.show(): Boolean`(실제 부착 결과) · `core/SessionStartPolicy.kt` · `AgentController.resumeSession(): Boolean`. 부착 실패면 `abortSessionToOff()` 로 ON 롤백 + `lastTurnOnError` 문구 홈 표시. STOP 창이 예기치 않게 떨어져도(`StopButtonView.onUnexpectedDetach`) 세션 정리.
- **A03 [P0] 미리보기 표시 실패·첫 프레임 지연을 성공 처리** — `core/PreviewLeadPolicy.kt` · `GlassOverlayView` 첫 프레임 커밋(Choreographer) 시각을 `startedAt` 으로 · `GlassOverlayController.showAndAwaitCommit(): Long?`(부착+커밋 대기, 500ms 타임아웃 → 창 정리 후 null). `ActionExecutor` 리드타임·재확인 시각을 **커밋 시각 기준**으로 계산(커밋 뒤 최소 250ms 보장 · 지연/무효 커밋은 `preview_failed` 탭 0). 유리판은 페이드아웃 뒤 `WINDOW_HOLD_MS(1s)` 동안 창을 유지해 「표시 유지」 확인을 보장.
- **A07 [P1] STOP 복귀 예약이 다음 이동 대기를 끊어 PREVIEW 고착** — `core/StopMovePolicy.kt`(`PendingMoveAwaiter` · `StopMovePolicy.waitTimeoutMs`) · `StopWindowController.moveTo(cancelReturnToDefault → 이전 대기 정확히 한 번 false → onEnd(Boolean))` · `hide()` 도 대기 해제 · `suspendUntilMoved` 타임아웃.
- **A08 [P1] 잠금 해제 때 중복 재연결** — `core/UserPresentPolicy.kt`: `PAUSED_LOCKED → ARMED` 한 번에만 `resumeSession()`(PA-3 의 잠금 우선 판정은 그대로).
- **A13 [P1] 승인 뒤 실행 경로 예외 복구** — `approveConfirm` 의 launch 도 `try/catch`(CancellationException 재전파 · 내부 오류 복구 + INTERNAL_ERROR 응답).
- **A14 [P1] README 순서 페어 코드 미전달** — 브리지 `POST /pairing/new`(루프백+로컬 토큰)로 실행 중 인스턴스가 코드·URI·지문·만료를 발급 · `--print-pairing` 은 견본 전용(종료 2) · 앱은 `core/PairingStatusPolicy.kt` 로 **등록 대기 · 인증 완료 · 재발급 필요 · 미완료** 분리(예전에는 로컬 저장만으로 「완료」).
- **A18 [P1] 브리지가 이전 연결 미확인 교체** — `MinimalWebSocket.on_pong` · `BridgeCore.record_pong`(pong 수신 시각으로만 `last_seen`) · `_heartbeat_loop` 토큰 ping + `PONG_TIMEOUT_SECONDS` pong 기한 · `_probe_session_alive`(교체 전 2초 탐침 ping → pong 이 와야 `old_session_alive`) · 교체 시 옛 소켓 `4001 replaced` + 옛 대기자 `RPC_ERR_RESULT_UNKNOWN`(504) + 옛 루프 응답 차단.
- **A10 [P1] 동일 ID 비대기 요청이 기존 대기자를 제거** — `cancel_wait(id, fut)` 소유권 확인 · 비대기 요청도 대기 중 id 면 409 `duplicate_id` · `has_pending`.
- **A19 [P1] 실행기 종료 코드** — `evaluate_response()`: 202 접수 / 200 은 id·오류·`result.ok`(+검증 필요 동작은 `verified`) 확인 → 아니면 종료 1. `post_envelope()` 분리.
- 검증: **238 Kotlin + 46 브리지 + 23 실행기** 테스트 PASS · lintDebug Error 0 / Warning 78 · validators OK.
- **릴리스**: 커밋 `8fb5fd7` · 태그 `v0.1.7` · `build-phone-agent` run `51822084885` success → GitHub Release `phone-agent-v0.1.7.apk` 4,404,239 B · sha256 `650d3c67…48d5` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.7 · code 8 · released` (deployment `54738d5a.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동). SM_S928N 은 오프라인으로 실기기 QA 미실시.

## v0.1.6 (2026-12-26) — 핫픽스 PA-1~PA-6·PA-b1 (versionCode 7)

`work/dual-app-bug-hunt-2026-12-26/REPORT.md` 에서 확정된 결함 7건을 전부 수정했다(상세·테스트: `docs/TESTING.md` v0.1.6 절).

- **PA-1 CONFIRM 고착**: `core/ConfirmWatchPolicy.kt` — CONFIRM 진입 후 60초+250ms 만료 감시 코루틴으로 `CONFIRM_RESOLVED` → ARMED + `notifyState()`(화면 유지 플래그 동기화). `approveConfirm` 의 `!ok`·만료 콜백도 같은 복구(`resolveConfirmToArmed`). `isIdleTimeoutDue`·`IDLE_TIMEOUT` 에 CONFIRM 포함(감시 유실 시 최소 유휴 시간 뒤 OFF).
- **PA-2 승인 지문**: `core/ConfirmScreenPolicy.kt` — 자기 앱(승인 UI)·시스템 대화상자(BiometricPrompt)를 지문에서 제외하고 대상 화면(비무시 앱 창 집합 + 전경)만 비교. 잠금 전이·화면 꺼짐·다른 앱 전환·대상 소실은 계속 불일치. 실패 시 `CONFIRM_RESOLVED` 안전 복구 · CONFIRM 시 홈 탭 자동 전환(`MainActivity`).
- **PA-3 잠금화면 화면 유지**: `core/ScreenOnPolicy.kt` — `onScreenOn` 에서 잠금 여부를 `state == ARMED` 보다 먼저 검사(LOCKED → PAUSED_LOCKED · keep-screen-on 즉시 해제).
- **PA-4 시각화 불변식**: `GlassOverlayController.show(...): Boolean` 반환값을 preview 람다가 그대로 전달 — 유리판이 뜨지 못하면 `preview_failed` 로 중단(탭 0).
- **PA-5 세대 무효화**: `core/SessionEndPolicy.kt` — `setAgentOn(false)`·`unpair()` 가 `killSwitch.stop()`(STOP 과 같은 규칙)으로 진행 중 세대를 무효화.
- **PA-6 관찰 활동**: `core/ObservationActivity.kt` — `tree`·`screenshot`·`status` 조회도 `markActivity()`(관찰 중 자동 OFF 방지).
- **PA-b1 브리지 send 예외**: `ws.send_text` fire-and-forget 제거 — 닫힘·프레임 상한은 즉시 예외(502 `send_failed`), `drain` 실패는 `_on_async_send_done` 이 수집(세션 무효화 · 감사 `send_failed` · 대기자 즉시 502).
- 검증: **199 Kotlin + 34 브리지 + 12 실행기** 테스트 PASS · lintDebug Error 0 / Warning 78 · validators OK · **SM_S928N 은 오프라인(연결 불가)으로 실기기 QA 미실시**.
- **릴리스**: 커밋 `93cc875` · 태그 `v0.1.6` · `build-phone-agent` run `51813738626` success → GitHub Release `phone-agent-v0.1.6.apk` 4,404,239 B · sha256 `8fb747ab…959d` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.6 · code 7 · released` (deployment `afa41027.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `77e5ac87…52a2` 무변동).

## v0.1.5 (2026-12-26) — 치명 크래시 2건(F-A·F-B) 수정 · 화면 켜짐 유지 · 페어링 해제 (versionCode 6)

- **F-A 자동 권한 온보딩 크래시 수정**: `MainActivity : FragmentActivity` 가 `biometric 1.1.0` 이 끌어온 `fragment 1.2.5` 의 requestCode 검증(`Can only use lower 16 bits for requestCode`)에 걸려 첫 실행 즉시 죽던 문제 → **`androidx.fragment:fragment-ktx:1.8.9` 명시 고정**(activity 1.9.3 호환 · `validateRequestPermissionsRequestCode` no-op).
- **F-B onUnbind 크래시 수정**: 접근성 서비스가 시스템에 의해 unbind 되는 순간 `stopAll → island STOP addView → BadTokenException` 으로 죽던 문제 → `AgentAccessibilityService.isUnbinding/isUsable` · `stopAll(notifyIsland=false)` · `IslandOverlayController.windowAddAllowed`/`addView`·`updateViewLayout` try/catch · `StopWindow`/`GlassOverlay` addView 가드(`overlay/ServiceLossGuard.kt`). **unbind 유발은 에이전트 ON 자체가 아니라 QA `uiautomator dump`(UiAutomation 의 접근성 서비스 일시 억제)** — 로그로 확정.
- **화면 켜짐 유지(혜성 님 00:05 지시)**: `core/KeepScreenOnPolicy.kt` — 활성 작동 중(ON=ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM)에만 STOP 오버레이 창 `LayoutParams.flags` 에 `FLAG_KEEP_SCREEN_ON`(0x80) 을 켜고(다른 앱 전경·백그라운드에서도 유지) STOP · OFF · 화면 꺼짐/잠금 · 서비스 해제 시 즉시 해제. 별도 권한 없음 · `updateViewLayout` 은 `isAttachedToWindow` + try/catch.
- **페어링 해제(초기화)**: `AgentController.unpair()` + 설정 탭 「페어링 해제 (초기화)」 버튼 — 지문·토큰·페어코드만 삭제(허용 앱·테마·설정 유지).
- 검증: **183 Kotlin + 31 브리지 + 12 실행기** 테스트 PASS · lintDebug Error 0 · **SM_S928N 실기기 재검증 PASS**(`install -r` 무손실 · F-A 13/13 · F-B·화면 유지·unbind·재페어링 · 크래시 0 — `work/phone-agent-audit-2026-12-25-eve/DEVICE_QA_S928N_v0.1.5_2026-12-26.md`).
- **릴리스**: 커밋 `fd8b629` · 태그 `v0.1.5` · `build-phone-agent` run `51804756150` success → GitHub Release `phone-agent-v0.1.5.apk` 4,387,851 B · sha256 `a094c2c3…dbd8` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.5 · code 6 · released` (deployment `c0a67113.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `77e5ac87…52a2` 무변동).

## v0.1.4 (2026-12-25) — 실기기 없이 가능한 보강·검증·서명 배포 (versionCode 5)

- **자동 권한 온보딩 연쇄 실행 수정**: 네 단계가 350ms 간격으로 결과를 안 기다리고 연달아 열리던 버그 → `AutoOnboardingState` 로 한 번에 한 단계만(권한 결과 콜백 · `onPause`/`onResume` 로 실제 다녀온 것 확인 후 다음 단계). 거부 단계는 건너뛰고 이미 승인된 단계는 건너뛴다.
- **아일랜드**: 가로 모드·넓은 분할 화면은 숨김 기본 + 회전 시 `onConfigurationChanged → refreshGeometry()` · 위쪽 가운데 컷아웃만 카메라 홀로(`pickTopCutout`) · HANGING(홀 아래) 배치에서 알약이 실제로 상태바 아래로 내려감(`pillCenterY`) · 카드 헤더 말줄임이 경과 글자와 겹치지 않게 · 테마 변경 시 기하 덮어쓰기 버그 수정(`refreshConfig`).
- **연결·STOP**: hello 응답을 JSON 파싱으로 판별(`HelloAck`) + 10초 인증 타임아웃 · 브리지 `_seq/_command_id/_expires_at_ms` 리플레이 가드를 수신 경로에 적용 · JSON-RPC 상세 오류 응답 · 원격 stop ack 선전송 · 카드 펼침(경과 초과 포함) 전 STOP 스냅 · STOP 이동 애니메이션 취소 시 옛 콜백 무시.
- **브리지·실행기**: `expiresAtMs` 존중 · `wait_seconds`/`--wait` 폰 응답 대기(504 result_unknown) · 형식 오류 JSON-RPC 응답 · 토큰 형식 검증 · 핸드셰이크 타임아웃.
- 검증: **168 Kotlin + 18 브리지 + 9 실행기 테스트 PASS** · lintDebug Error 0. 상세: `docs/TESTING.md` 상단 v0.1.4 절.
- **릴리스**: 커밋 `b900040` · 태그 `v0.1.4` · `build-phone-agent` run `51725967735` success → GitHub Release `phone-agent-v0.1.4.apk` 4,354,945 B · sha256 `cb01d2bd…b35f` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) → `/phone-agent/` 라이브 `0.1.4 · code 5 · released` (루트 `/version.json` sha256 `77e5ac87…52a2` 무변동). 실기기 설치는 SM_S928N 재연결 후 `work/phone-agent-s24u-qa-2026-12-25/CHECKLIST_v0.1.4_DEVICE.md`.

## v0.1.4 후속 — 정밀 검수·보강 (2026-12-25 저녁 · main 커밋 · 미배포 — v0.1.5 빌드 없음)

실기기 없이 할 수 있는 전수 검수에서 찾은 결함·테스트 공백을 보강했다. 치명 결함이 아니어서 새 태그·Release·`/phone-agent/` 재배포는 하지 않았다(라이브는 v0.1.4 그대로). 상세: `docs/TESTING.md` 최상단 절 · 감사 보고서 `work/phone-agent-audit-2026-12-25-eve/AUDIT_REPORT.md`.

- **설정 미적용 2건 수정**: 「자동 OFF」(5/15/30/60분)가 상수 15분만 쓰던 것 → `isIdleTimeoutDue(idleMs = settings.autoOffMs)` · 「감사 로그 기록」을 꺼도 계속 기록하던 것 → `ActionExecutor(auditEnabled = { settings.auditLogEnabled })`.
- **예외 시 상태 고착 방지**: 요청 처리 중 예외 → `KillSwitch.cancelRunning()` + `recoverAfterInternalError()`(BLOCKED → ARMED, STOP 은 세우지 않음) · 자동 온보딩 권한 결과 콜백에서 `stepTick += 1`(pause 없는 즉시 거부에도 다음 단계로).
- **브리지**: hello 유효 id 요구(없으면 close 4001) · 닫힌 소켓 502 `send_failed` · `wait_seconds` 같은 id 409 `duplicate_id` · WS 부분 프레임 `WebSocketClosed` 통일 · Windows `_chmod_600` → `icacls` ACL 좁힘.
- **실행기**: Windows 토큰 파일은 POSIX 모드 대신 `icacls` DACL(현재 사용자·SYSTEM·Administrators 만) 검사 — DESKTOP-PN4EJCQ 실측 4/4.
- 검증: **173 Kotlin + 31 브리지 + 12 실행기** 테스트 PASS · lintDebug Error 0.
- 실기기 재연결 1명령: `python3 work/phone-agent-audit-2026-12-25-eve/run_s928n_reconnect_qa.py` (SM_S928N 오프라인으로 미실시).

## v0.1.2 (2026-12-25 새벽) — SM_S928N 실기기 설치·권한·아일랜드 위치 보정

- **아일랜드 위치 기준 = 「휴대폰 기준 가장 최상단, 중앙에서 우측」**(혜성 님 00:35 지시): `IslandPlacement.TOP_RIGHT` 신설·기본값.
  - SM_S928N 실측: 컷아웃 Rect(686,0-754,128) · 상태바 131px · density 3.75 → 왼쪽 기준선 `anchorLeft = 776.5px`(홀 오른쪽 모서리 754 + holeGap 6dp) · 세로 `cy = 69.4px`(알약 위 끝 13px) · 최대 폭 `618.5px`(165dp, 오른쪽 마진 12dp까지).
  - 알약은 왼쪽 끝 고정 후 **오른쪽으로만** 성장 · 가운데 홀 없음 → 일반 알약 폭 공식 · 결과 버블은 알약 오른쪽 끝 아래로 분리 · 카드는 같은 기준선에서 오른쪽 마진까지.
  - 디자인 탭 「표시 위치」 3택: `최상단 중앙→우측`(기본) · `홀 중심` · `홀 아래(행잉)`.
- **카메라 홀 지름 측정식 수정**: v0.1.1 포팅은 화면 전체 `min(1440,3120)×0.78=1123px` → 원본(`IslandPlacement.cameraHoleDiameter`)대로 **컷아웃 사각형** `min(68,128)×0.78 = 53.04px`.
- **Android 15+ edge-to-edge 인셋 수정**(실기기에서 발견): 상단 `statusBarsPadding()`(제목이 상태바에 잘림) · 하단 탭 바 `navigationBarsPadding()`(탭이 내비게이션 바에 가림).
- **아일랜드 미리보기 실동작**: 디자인 탭 「미리보기 재생」 → `AgentController.previewIsland()` — 페어링 없이 실제 `TYPE_ACCESSIBILITY_OVERLAY` 알림을 한 번 재생(표시 전용, 터치·상태기계·감사 로그 무관).
- 검증: 단위 테스트 **149 tests, 0 failed** · 서명 릴리스 `app-release.apk` 4,321,777B · sha256 `b910a51ee1b295e70f6476a766716a9de497e5af8f35111c868d15f801890814`(versionCode 3 / 0.1.2, 인증서 SHA-256 `4055d388…`) · SM_S928N `adb install -r` 성공(`versionName=0.1.2`). 상세: `docs/TESTING.md` 상단 v0.1.2 절.

## 3단계 2차 보완 + Aurora Glass (2026-12-24 밤)

- **QR 카메라 스캔(CameraX + ZXing)**: `ui/QrDecoder.kt` · `ui/QrScannerScreen.kt` (권한 거부 시 QR 문자열 붙여넣기·수동 코드 대체)
- **hello 1회용 페어 코드**: `net/HelloPayload.kt` · 1회성 코드 Keystore 암호화 저장(TTL 120초) → 첫 hello `code` → 인증 후 삭제
- **리버스 WSS 자동 재연결/Doze**: 중복 소켓 정리 · `reconnectNow()` · 네트워크 복귀 `NetworkCallback` 즉시 재연결 · 재페어링 시 클라이언트 재생성
- **`tap_node` index**: `engine/NodeTarget.kt` — `tree` 응답의 `i` 번호 우선, 텍스트·좌표 하위 호환
- **STOP 3위치 스냅**: 터치/리플 반경 density 버그 수정(`24dp`/`44dp`) · 카드 펼침 전 규칙 2 연결
- **공식 AI 아바타 7종**: `AgentMember.avatarResId` R.drawable 직접 참조 + `res/raw/keep.xml` → R8 리소스 축소에서도 보존
- **차단 목록 로드 검증**: `status` 필드 + 설정·권한 탭 표시 + `scripts/verify_blocked_config.py`
- **삼성 Play Protect 2단 온보딩 UI**: 권한 탭 2단계 카드 + 다운로드 페이지 동일 안내
- **Aurora Glass UI**: `ui/GlassTheme.kt` · `AuroraBackground` · `GlassCard` · `LookChipRow`(5개 원형 컬러 칩) · 하단 플로팅 탭 바(60.dp) · 아일랜드/커서/STOP 오버레이 토큰 연동
- **UI 보완(후속 · 21:35 지시)**: 홈 상태 카드 라벨 `페어링` 한 줄 고정(`maxLines=1` · `softWrap=false` · 최소 폭 56dp) · 테마 설정 탭 원형 칩 5개가 공용 토큰을 돌려쓰지 않고 **각 테마 자신의 `base` + `lights(1~3)` + `accent`** 그라데이션으로 구분 · 프리뷰 캡처 재생성(`shots/`) · `AuroraLooksTest` 칩 스와치 테스트 추가
- **4단계 배포 준비**: `.github/workflows/build-phone-agent.yml` · `scripts/generate_version_json.py` · `scripts/validate_phone_agent_site.py` · `scripts/validate_workflows.py` · `docs/RELEASE_4_STAGE.md` · 스테이징 사이트 `work/phone-agent-download-site/`

> 한 줄: 「AI 단톡방(춘봉)이 명령하면 내 안드로이드 폰을 실제로 조작하되, 누르기 0.25초 전에 어디를 누를지 화면에 보여 주고(접근성 오버레이 + 실시간 아일랜드), STOP 한 번으로 즉시 멈추는」 전용 앱.

## 구성

```
phone-agent-app-v1/
├── app/                                   Android 앱 (단일 app 모듈)
│   ├── build.gradle.kts · proguard-rules.pro
│   └── src/
│       ├── main/AndroidManifest.xml       최소 권한 · SYSTEM_ALERT_WINDOW 없음 · Shizuku/셸/루트 0
│       ├── main/assets/config/blocked_packages_kr.json   (초안 35 + 시스템 하드 차단 8, 단일 정본)
│       ├── main/res/                      accessibility_service_config.xml · 네트워크 보안 · 공식 아바타 7종 drawable
│       ├── main/java/com/chunbong/phoneagent/
│       │   ├── core/        Protocol · AgentStateMachine · ActionEvent · AuditLog · Guardrails · SettingsStore
│       │   ├── net/         PcBridgeSpec · PairingPayload · TlsPin · AuthGate/ReplayGuard · ReverseWssClient
│       │   ├── security/    AllowlistGuard · BlockedConfig · KeywordGuard · ScreenGuard · RateLimiter · KillSwitch · ApprovalGate · KeystoreVault
│       │   ├── engine/      ActionBackend · AccessibilityBackend · ActionExecutor · NodeTreeReader · Screenshotter · DisplayScale
│       │   ├── overlay/     StopSnapPlanner(3위치) · GlassOverlay(유리판) · StopWindow · CursorRenderer · ThemeModel/Repository
│       │   │   └── island/  Spring · Motion · Easing · Springs · LiquidBridge · Metaball · IslandMetrics/Geometry ·
│       │   │                IslandShapes · IslandLayer · IslandContentHandoff · IslandCard · IslandCardBridge ·
│       │   │                IslandPillPainter · IslandStackPainter · IslandCompactContent · IslandBubbleContent ·
│       │   │                IslandScene · IslandDirector · IslandView · IslandOverlayController · IslandModels ·
│       │   │                ActionPhrases · IslandAvatarRing · StopSnapIsland · BridgePath
│       │   ├── service/     AgentAccessibilityService · AgentForegroundService · AgentTileService · Notifications · AgentController
│       │   └── ui/          MainActivity · HomeScreen · PermissionsWizardScreen(5단계) · DesignTabScreen · SettingsTabScreen · PhoneAgentTheme
│       └── test/            JVM 단위 테스트 120개 (JUnit 4)
├── bridge/                 phone-agent-bridge (Python) — Tailnet 전용 리버스 WSS · QR 페어링 · 127.0.0.1 로컬 API · tests
├── exec/                   phone-agent-exec (Python) — 로컬 토큰 단독 보유 실행기 초안 · tests
├── docs/                   PROTOCOL · SECURITY · PERMISSIONS_ONBOARDING · DESIGN_TOKENS · PERF_BUDGET · TESTING
├── THIRD_PARTY_NOTICES.md  dynamicisland(MIT) 전문 + 이식 범위 표
├── .github/workflows/android-build.yml
└── gradlew · gradle/wrapper · gradle/libs.versions.toml
```

## 이번 1차 구현에서 한 것

- **안전 불변식**: `AllowlistGuard` default-deny(허용 목록 우선 · 차단 목록/시스템 하드 차단 > 허용 목록 · `tree`/`screenshot` 포함 동일 검사) · `KillSwitch` 단일 STOP 경로(폰 스위치로만 재무장) · `AgentStateMachine` 9상태 · `ApprovalGate`(일회성·60초·화면 지문·생체) · `ScreenGuard` fail-closed.
- **통신**: `ReverseWssClient` 아웃바운드 WSS(지문 고정 + DNS SAN, TOFU 없음, 백오프 1→2→4→8→16→30초, 30초 ping, 4MiB 상한) · `AuthGate`(토큰 실패만 5회/60초→5분) · `ReplayGuard`(seq·ID·만료) · `PairingPayload`(TTL 120초·지문 형식) · `PcBridgeSpec`(MagicDNS·터널 헤더 거부·127.0.0.1 로컬 토큰).
- **실시간 아일랜드(v1.2 §13)**: 원본 수치 그대로 — 스프링 16 프리셋/씬 13 · 액체 다리(LiquidBridge)·메타볼 · squash&stretch · 레이어 크로스페이드(IN 260/OUT 110) · 결과 버블(`BUBBLE_SPLIT 0.46/0.56`) · 자동 카드 1장(`CARD_DROP/WIDEN/GROW`) · `TYPE_ACCESSIBILITY_OVERLAY` 단일 창 · `FLAG_NOT_TOUCHABLE` · 동작 중에만 창(정지 시 0프레임) · `ActionPhrases` 문구 정본(화면 내용 0) · 공식 AI 아바타 7종 컬러 링 · STOP 3위치 무충돌(`StopSnapIsland`).
- **시각화**: 유리판(리플·아바타 커서·배너·빛 테두리, 1회 재생 후 창 제거) · STOP 버튼 창(고정 3위치·스냅 ≤120ms·1.5초 후 우하단 복귀·z 위).
- **앱 UI**: 「피클과 아이들」 톤(화이트 세라믹 + 6색 궤도 링) · 홈(큰 ON/OFF·STOP·CONFIRM 생체 인증) · 권한 5단계 마법사 · 디자인 탭(프리셋·커서·리플·빛 테두리·아일랜드 묶음·미리보기) · 설정 탭(항상 켜짐 5 · 토글 · 라이선스).
- **브리지/실행기 초안**: Tailnet 인터페이스 주소에만 바인딩 · 자체 서명 인증서(DNS SAN 하나) · 1회용 페어 코드 · 토큰 해시만 저장 · 단일 인증 연결 · 터널 헤더 요청 거부 · 명령 큐 없음 · 호출 주체 제한(대화 세션만).

## 검증 결과 (2026-12-24 · Linux 작업실)

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **148 tests, 0 failed** (1차 120 + 2차 27 + UI 보완 1) |
| `./gradlew assembleDebug` | BUILD SUCCESSFUL · `dist/phone-agent-v0.1.1-debug.apk` (31,177,335B · versionCode 2/0.1.1 · sha256 `1400bb72…`) |
| `./gradlew assembleRelease` (R8 + resource shrink · 로컬 lintVital 제외) | BUILD SUCCESSFUL · `dist/phone-agent-v0.1.1-release-unsigned.apk` (4,292,153B · sha256 `c6501643…`) · 아바타 7종 잔존 |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · Error 0 · Warning 74 |
| `aapt2 dump permissions` | SYSTEM_ALERT_WINDOW 없음 · 7개 최소 권한만 |
| `python3 -m unittest discover -s bridge/tests` | 15 tests OK |
| `python3 -m unittest discover -s exec/tests` | 7 tests OK |
| `scripts/verify_blocked_config.py` · `validate_workflows.py` · `validate_phone_agent_site.py` | 전부 OK |

상세: `docs/TESTING.md` · 배포 준비: `docs/RELEASE_4_STAGE.md` · 프리뷰 캡처: `shots/` · `work/phone-agent-download-site/shots/`. **실기기(One UI) 검증 항목은 전부 `[미확인]`으로 분리**했다(`docs/TESTING.md §4`).

## GitHub · Actions (2026-12-24 22:10 KST 푸시)

- 저장소: https://github.com/wjsgptjdcldproject/phone-agent-app (**public**) · 태그 `v0.1.1` = `39fc2d6` · 그 뒤 docs 커밋이 `main` 에 이어짐
- Actions `build-phone-agent` run **51591875605** (v0.1.1 태그 push) — `verify` success(단위 테스트 148 · 브리지 15 · 실행기 7 · 차단 목록 · 워크플로 · debug APK 업로드) · `release` success(**서명 대기 경로** — Secrets 4개 미등록으로 서명 스텝은 skipped, 미서명 release APK + `version.json`(prepared) 아티팩트 `phone-agent-signing-pending` 생성 · 임시/가짜 키 0)
- Actions `android-build` run 51591875596(tag v0.1.1) · 51591875438(main push) 모두 success(서명 스텝 skipped)
- CI 아티팩트(로컬 회수 `ci-artifacts/`): 미서명 `phone-agent-v0.1.1-unsigned.apk` 4,292,153B · sha256 `8ccb6f39…e18d50`(apksigner `DOES NOT VERIFY` = 미서명 확인) · `version.json` build_status=`prepared` · CI debug APK 30,067,629B · sha256 `8b3f1b87…f1538ce1`

## 남은 것 (실기기·공개 단계)

- 실기기 검증(One UI z-order·DisplayCutout·60fps·QR 실스캔·hello 페어 코드 왕복·Doze 재연결) — 5·7단계
- **릴리스 서명 키(사용자)**: 전용 키 생성·보관 → GitHub Secrets 4개(`PHONE_AGENT_KEYSTORE_BASE64` · `PHONE_AGENT_KEYSTORE_PASSWORD` · `PHONE_AGENT_KEY_ALIAS` · `PHONE_AGENT_KEY_PASSWORD`) 등록 → run 51591875605 **Re-run all jobs** → 서명 Release APK · GitHub Release · `version.json`(released)
- `/phone-agent/` 공개 — **혜성 님 승인 후 1명령**(스테이징 `work/phone-agent-download-site/`, 라이브 덮어쓰기 금지): `python3 work/phone-agent-download-site/scripts/deploy_phone_agent_site.py --confirm-public`

## 라이선스

dynamicisland(MIT, © 2026 sampple-korea, @ 4fbf47f)의 스프링·형상·액체 다리·치수·타이밍을 이식했습니다. 전문과 파일별 이식 표: `THIRD_PARTY_NOTICES.md`.
