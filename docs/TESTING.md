# TESTING — 3단계 검증 현황과 절차

## v0.2.5 — 고속·정밀 (2026-12-28 · 브랜치 `feat/v025-fast-precision` · 실기기 비접촉)

보고서: `work/phone-agent-v025-2026-12-28/REPORT.md` · 프로토콜 요약: `docs/PROTOCOL.md` §7-9.

### 코드 변경
- `core/V025FastPolicy.kt` (신규) — `parseBatch`·`normalizeStep`(type_into · ime_enter · wait 별칭) · `shotOptions`(`maxWidth`·`quality` 별칭) · `findTextMatch` · `treeDelta` · `nodeSummaryJson` · v0.2.5 오류 코드(`wait_timeout`·`batch_timeout`·`nested_batch`·`invalid_step`·`batch_empty`·`too_many_steps`·`confirm_required`).
- `core/V025NodePolicy.kt` (신규) — `roleOf`·`matchesRole`·`matchesResourceId`·`matchesContentDesc`·`candidateFilter` · `resolveEditableTarget` · `sameInputTarget` · `filterJson`.
- `security/V025NavGuardPolicy.kt` (신규) — 런처 관찰·내비게이션 예외 · SystemUI 내비게이션 탈출 예외 · `exceptionKind`.
- `core/Protocol.kt` — `METHODS` +3(`batch`·`wait_for_text`·`wait_idle` · 17→20). `core/V024TargetPolicy.kt` — `resolveTapNode(role · candidateFilter)` · 확장 요청 판별 키(role·resourceId·contentDesc). `core/V024GuardPolicy.kt` — `UI_COMMAND_METHODS`·`WRITE_METHODS` += batch·wait_for_text·wait_idle. `core/V024BootstrapPolicy.kt` — `UI_ACT_METHODS` += batch. `core/ObservationActivity.kt` — wait_for_text·wait_idle. `core/CommandLabelPolicy.kt` — 새 라벨 3종.
- `security/AllowlistGuard.kt` — `GuardContext.navigationKey` · `checkOriginWindow(launcherObserve · systemUiNav)`. `security/SafeNavigationPolicy.kt` — `isNavigationKind`.
- `service/AgentController.kt` — `dispatchCommand` +3 분기 · `handleBatch` · `handleWaitForText` · `handleWaitIdle` · `handleTapNode`(role·resourceId·contentDesc) · `handleTargetedTypeText`(resourceId·contentDesc 지정 · 입력 직전 재확인 `confirmTree`·`sameInputTarget`) · `handleScreenshot`(`shotOptions` · 응답 `max_width`·`quality`) · `collectContext`/`executePrepared`/recheck `navigationKey`.
- `bridge/phone_agent_bridge.py` · `exec/phone_agent_exec.py` — `SUPPORTED_METHODS` += 3.
- `cli/phone.py` (신규 · `work/phone-agent-cli/phone.py` 동일) — 고정 직통 CLI(`status` · `tree` · `shot` · `tap` · `type` · `batch` · `wait`) · 브리지 오류 코드 표시.
- `app/build.gradle.kts` — `versionCode 19` · `versionName 0.2.5`.

### 테스트 (신규 `V025FastPolicyTest` · `V025NavGuardPolicyTest` · `ControllerV025RegressionTest` · 기존 587 유지)
| 검증 | 결과 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **617 tests, 0 failed, 0 errors, 0 skipped** (84 XML = 기존 587/81 + 신규 30/3 — `V025FastPolicyTest` 13 · `V025NavGuardPolicyTest` 7 · `ControllerV025RegressionTest` 10) |
| `./gradlew :app:lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 (기준선 43 그대로 · 신규 지적 0) |
| `python3 -m unittest discover -s bridge/tests` | **87 tests OK** (기존 85 + v0.2.5 2: 3종 허용·활동 세션 · batch·wait·screenshot 파라미터 passthrough) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** (기존 32 유지 + `SUPPORTED_METHODS` 3종 추가) |
| `python3 -m unittest discover -s cli/tests` | **20 tests OK** — `phone.py` 가짜 브리지 테스트(status·tree·shot·tap·type·wait·batch·오류 코드 4005·4012 표시·503·토큰 없음) |
| 실기기 · 배포 | `SM_S928N` 비접촉 — adb install 0 · 실기기 스모크 0 (설치는 완료 보고 후 승인 시) |

## v0.2.4 PR-3 — 대상·입력 (2026-12-27 · 격리 브랜치 `feat/v024-pr3-target-input` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) §8 · 보고서: `work/phone-agent-v024-pr3-2026-12-27/REPORT.md`.

### 코드 변경
- `core/V024TargetPolicy.kt` (신규) — `resolveTapNode`(prefer=actionable · exact · exclude · 점수식 · 가격 라벨 예외 · stale_snapshot) · `focusedEditables` · `priceSheetFields` · `resolveFieldRole` · `fieldValues` · `requireSafeEditable` · `searchFieldRoleVerdict`(X14 `composite_field_blocked`) · `verifyPriceSheetContext`(X16 `sheet_context_unverified`) · `chooseImeSubmitAction`(IME_ACTION_SEARCH→DONE→GO) · `V024TargetState`(가격 필터 진입 증거).
- `core/V024BootstrapPolicy.kt` (신규) — `BootstrapGate`(승인 open_app 1회 · `bootstrap_violation` · 3회 재관찰 `foreground_unknown` · ACTIVE 전이).
- `core/V024Contract.kt` — `IMPLEMENTED_CAPABILITIES` += `targeted_type_text` · `fresh_target_resolution` · `actionable_node_ranking` · `compound_field_guard` · `sheet_context_verification`(필수 9키 전부 true · 선택 2키 false 유지). `core/ActivitySessionPolicy.kt` — `SessionEndReason.FOREGROUND_UNKNOWN`. `core/ActionEvent.kt` — `ActionKind.KEY_ENTER`. `core/V024GuardPolicy.kt` — `ForegroundGuard.restartBindings()`.
- `engine/NodeTreeReader.kt` — `NodeSnapshot.hasImeEnterAction`(ACTION_IME_ENTER 제공 여부). `engine/ActionBackend.kt` · `AccessibilityBackend.kt` — `performImeEnter()`(ACTION_IME_ENTER 1회 · 미지원 `ime_action_unsupported`). `engine/ActionExecutor.kt` · `PostVerifyPolicy.kt` · `overlay/island/ActionPhrases.kt` · `core/CommandLabelPolicy.kt` — KEY_ENTER 배선.
- `service/AgentController.kt` — `handleTapNode`(확장/구형 분기 · 응답 확장 · '가격' 라벨 탭 → 진입 증거) · `handleTargetedTypeText`(역할 재해석 · X14/X16 · 포커스 탭 · 화면 안정화 · 유일성 · 후검증 · 응답 확장) · `handleKeyEnter`/`performImeSubmit` · `bootstrapCommandGuardResponse` · `abortBootstrapForegroundUnknown` · `bootstrapTreeResponse` · BOOTSTRAP 분기(handleRequest · foregroundAbortResponse · foregroundCommandGuardResponse · handleTree · handleScreenshot · onWindowChanged · beginCommandSession/clearActivitySession · open_app).
- `bridge/phone_agent_bridge.py` — `/session/start` `expected_package`·`on_foreground_escape` passthrough(위반 400 -32602) · 세션 사본 노출·해제.
- 테스트 픽스처: `app/src/test/resources/v024/dg_tree_{price,search,after_type,used,filtered}.json` (실측 B-1~B-5 원문 복사).

### 테스트 (신규 `ControllerV024Pr3RegressionTest` · 기존 515 + PR-1 22 + PR-2 24 유지)
| 검증 | 결과 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **587 tests, 0 failed, 0 errors, 0 skipped** (81 XML = 기존 515/78 + PR-1 22/1 + PR-2 24/1 + PR-3 `ControllerV024Pr3RegressionTest` 26/1) |
| `./gradlew :app:lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 (기준선 43 그대로 · 신규 파일 지적 0) |
| `python3 -m unittest discover -s bridge/tests` | **85 tests OK** (기존 82 + PR-3 3: `/session/start` expected_package passthrough · 계약 위반 거부 · `/command` 확장 파라미터 통과) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** (변경 0) |
| 실기기 · 배포 | **0건** — `SM_S928N` 비접촉 · `adb install` 0 · 브리지 재기동 0 · Release/태그/푸시/`/phone-agent/` 배포 0 |

## v0.2.4 PR-2 — 전경·취소 보강 (2026-12-27 · 격리 브랜치 `feat/v024-pr2-foreground-cancel` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) §7 · 보고서: `work/phone-agent-v024-pr2-2026-12-27/REPORT.md`.

### 코드 변경
- `core/V024GuardPolicy.kt` (신규) — `evaluateForeground`(expected·IME 예외·BOOTSTRAP) · `WindowMeta`/`windowsJson`/`appWindows`/`bindWindow`/`windowBindingVerdict`(X21) · `DocNode`/`isWebview`/`docGeneration`/`webviewWriteVerdict`(X17) · `sessionStartBlockCode`(X25 후반) · `ForegroundGuard`(세션 epoch 별 이탈 차단 · 창 결합 · 문서 세대 승인).
- `core/Protocol.kt` — `foregroundEscaped(..., epochInvalidated)` → `data.epoch_invalidated`. `core/ActivitySessionPolicy.kt` — `SessionEndReason.FOREGROUND_ESCAPED("foreground_escaped")`.
- `core/V024Contract.kt` — `IMPLEMENTED_CAPABILITIES` = `foreground_abort` · `multi_window_binding` · `webview_doc_binding` · `progress_lock_recheck`(실제 구현·검증 키만).
- `service/AgentAccessibilityService.kt` — `windowSnapshot()`(접근성 창 목록: window_id·display_id·package·type·focused) · `rootWindowPackage()`.
- `service/AgentController.kt` — `onWindowChanged` 이탈 즉시 ABORT · `handleTree`/`handleScreenshot` 직렬화 전 재검사(이탈 시 노드·픽셀 0 · 비트맵 recycle) · `handleRequest` 명령 준비 직전 검사(이탈 차단 → 전경 → 창 → 웹뷰 문서 세대) · `session_start` 잠금 시작 차단 · 관찰 메타(`window_id`·`display_id`·`windows[]`·`doc_generation`) · `handleFrame` 응답 반환 직전 X30 재확인(`terminateReplyIfRevoked`).
- `bridge/phone_agent_bridge.py` — `poll_termination_code` · `bind_progress_owner` · `ui_poll_termination` · `discard_ui_buffer` · `/events` 롱폴 반환 직전 재확인(`terminated`·`termination`·`content_bytes:0`).

### 테스트 (신규 `ControllerV024Pr2RegressionTest` · 기존 515 + PR-1 22 유지)
| 검증 | 결과 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **561 tests, 0 failed, 0 errors, 0 skipped** (80 XML = 기존 515/78 + PR-1 22/1 + PR-2 `ControllerV024Pr2RegressionTest` 24/1) |
| `./gradlew :app:lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 (기준선 43 그대로 · 신규 파일 지적 0) |
| `python3 -m unittest discover -s bridge/tests` | **82 tests OK** (기존 73 + PR-2 9: `poll_termination_code` 우선순위 · `ui_poll_termination` 상태 · 내용 버퍼 폐기 · `/events` 롱폴 locked·owner_revoked·session_changed·정상·구형 타임아웃) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** (변경 0) |
| 실기기 · 배포 | **0건** — `SM_S928N` 비접촉 · `adb install` 0 · 브리지 재기동 0 · Release/태그/푸시/`/phone-agent/` 배포 0 |

## v0.2.4 PR-1 — 계약 고정 (2026-12-27 · 격리 브랜치 `feat/v024-pr1-contracts` · **미배포 · 실기기 비접촉**)

계약 정본: [`docs/V024_CONTRACTS.md`](V024_CONTRACTS.md) (기준선 `work/phone-agent-v024-prep-2026-12-27/CONTRACTS.md` · 감사 `V024_AUDIT_EDGE30.md` §6.1) · 보고서: `work/phone-agent-v024-pr1-2026-12-27/REPORT.md`.

### 코드 변경
- `core/Protocol.kt` — `Errors.FOREGROUND_ESCAPED = 4012`(4001~4011 다음 첫 빈 번호 · 저장소 전체 4012 미사용 확인) · `foregroundEscaped(id, expected, actual, atStep)` → `code 4012 · message "foreground_escaped" · data{reason, expected[], actual, at_step}`.
- `core/V024Contract.kt` (신규) — `REQUIRED_CAPABILITIES` 9키 · `OPTIONAL_CAPABILITIES` 2키 · `ALL_CAPABILITIES` 11키 · `IMPLEMENTED_CAPABILITIES = emptySet()`(PR-1 기본 비활성) · `sessionCapabilities()` · `missingRequiredCapabilities()` · `parseSessionStart()`(expected_package + on_foreground_escape="abort" · legacy) · `SEMANTIC_ERRORS`(53) · `AUDIT_ALLOWED_KEYS`(17) · 원장 상태·`ledgerOutcomeForHttp()` · `TERMINATION_CODES` · `FOREGROUND_RETURN_GRACE_COMMANDS = 0` · T14/T06 확정 문구 + `leaseDeadline()`·`mayStartAfterLeaseWait()`·`mayReacquire()`·`attributeResponse()` · `mayFinalizeDone()`·`pollTerminationCode()`(X29·X30).
- `core/ActivitySessionPolicy.kt` — `ActivitySession.epoch`(세션 시작마다 +1 · 단조) · `expectedPackage` · `onForegroundEscape` · `Snapshot` 필드 추가(기본값 있음 · 하위 호환).
- `service/AgentController` — `session_start` 파라미터 검증 위반 → `-32602 invalid_params`(세션 미시작) · `beginCommandSession` 이 `parseSessionStart` 결과를 `activitySession.start` 로 전달 · `sessionJson()` 에 `session_epoch` · `capabilities`(11키) · `termination_reason` · `session_expected_package` · `on_foreground_escape` 추가(기존 키·응답 형식 유지).
- `docs/V024_CONTRACTS.md` (신규) · `docs/PROTOCOL.md`(§4 session_start·session_status 행 · §5 4012 · §7-6).

### 테스트 (신규 +22 → 537 Kotlin · 기존 515 불변 · 별도 클래스로 분리 집계)
- 신규 `ControllerV024RegressionTest` 22 — 4012 확정·충돌 0 · `foregroundEscaped()` 형태 · 의미 오류 어휘 53 · capabilities 9+2 · PR-1 전부 false → capability_missing · 선택 키 무시 · 구현 키만 true · `parseSessionStart` 정상/legacy/위반 3종 · `session_epoch` 증가 · 예상 패키지 저장·legacy 해제 · X29/X30 · 호출 주체 소유자 일치 · 원장·HTTP 결과 · 감사 키 17 · T14 기한·클램프·대기 재검사·격리 · T06 응답 귀속 · T14/T06 문구 코드↔문서 일치 · 메서드 17개 불변 · 컨트롤러 배선(소스 대조).

### 집계 (격리 브랜치 · 미배포)
| 검증 | 결과 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **537 tests, 0 failed, 0 errors, 0 skipped** (79 XML = 기존 515/78 + 신규 22/1) |
| `./gradlew :app:lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 (기준선 43 그대로 · 신규 파일 지적 0) |
| 실기기 · 배포 | **0건** — `SM_S928N` 비접촉 · `adb install` 0 · 브리지 재기동 0 · Release/태그/푸시/`/phone-agent/` 배포 0 |

## v0.2.3 — 「C · 펄 글래스 오로라」 AGSL 구현 · 232dp 터치 코어 · 좌→우 앱 전환 스윕 (2026-12-27 · 서명 배포)

보고서: `work/phone-agent-v023-release-2026-12-27/REPORT.md` · 시안 정본: `work/phone-agent-v022-aurora-concepts-2026-12-27/` · 오프라인 셰이더 대조: `work/phone-agent-v023-pearl-shader-2026-12-27/render_check.py`.

### 정책·배선
- `core/AuroraPearlPolicy` — C 팔레트 6색 · `CORE_RADIUS_PX 86`(Ø172px≈57dp) · `RIM_THICKNESS_PX 1.5` · `RIPPLE_RINGS 2` · `RIPPLE_SPEED_MS 420` · `WINDOW_DP 232` · `windowSizePx(density)` · `windowOrigin(tapX,tapY,screenW,screenH,windowPx)` · `pxScale(density)=density/3` · `frame(elapsedMs, plan, ringCount, density)`(전부 `TouchTracePolicy` 위임) · `ringCountFor(style, rings)` · 스윕 수식 `sweepFrontPx`(20+1100·p^0.92) · `sweepEnterEase`(easeOutCubic) · `sweepNewOffsetPx`(−76→0) · `sweepOldOffsetPx`(0→+58) · `sweepBoundaryOffsetPx`(58·(0.5−y)+13·sin(2.2πy+0.4)) · `sweepBoundaryX` · `sweepSparkleYConcept`/`XConcept`.
- `overlay/AuroraPearlShaders` — AGSL 정본 2벌(`TOUCH` 3패스 · `SWEEP` 1패스 + `uniform shader uOld`) · 유니폼 목록 `TOUCH_UNIFORMS`(14) / `SWEEP_UNIFORMS`(4) · `SWEEP_OLD_CHILD`.
- `overlay/AuroraPearlTouchOverlay` — `AuroraPearlTouchView`(Choreographer · `TouchTracePolicy.isActive` 토큰 루프) · `PearlAgslRenderer`(@RequiresApi 33 · RuntimeShader · BlendMode.PLUS/SRC_OVER · Paint 3개 공유 · uPass 0/1/2) · `PearlSpriteRenderer`(API<33 · `pearl_bloom·orb·rim·ripple.png` + Canvas 원호·글린트·플래시) · `AuroraPearlTouchOverlay`(232dp 창 · `windowOrigin` 클램프 · `TYPE_ACCESSIBILITY_OVERLAY|FLAG_NOT_TOUCHABLE|FLAG_LAYOUT_IN_SCREEN|FLAG_HARDWARE_ACCELERATED` · addView 실패 시 폴백).
- `overlay/ScreenSweepOverlay` — `ScreenSweepView`(720ms 클록 · `sweepActive`/`sweepProgress`) · `SweepAgslRenderer`(RuntimeShader · `BitmapShader` → `setInputShader(uOld)` · `uSx=width/1080` · `uHasOld`) · `SweepCanvasRenderer`(API<33 · `pearl_sweep_band.png` + 경계 곡선 Path 클립 + 옛 화면 비트맵 + 테두리 선 + 글린트) · `ScreenSweepOverlay`(전면 창 · show/cancel/releaseAll · 비트맵 recycle).
- `overlay/GlassOverlay` — `GlassOverlayController.pearlCore = AuroraPearlTouchOverlay(service)` · `showAndAwaitCommit` 에서 **커밋 시각 그대로** `pearlCore.show(tapX, tapY, leadMs, commitAt, theme)` · 실패 시 `pearlActive=false` 폴백 · `removeWindow`→`pearlCore.hide()` · `releaseAll`→`pearlCore.release()` · `GlassOverlayView.pearlActive` 면 ③④(글래스 포인터·글로우 링) 생략.
- `engine/Screenshotter.probeSecureSnapshot(maxWidthPx)` — `ProbeOutcome(ok, bitmap)` · 판정은 `probeSecureSignal` 과 같은 정책(`shouldSkipForThrottle`·`captureAttempt`·`probeVerdict`) · 재시도·안전 대기 없음(동작 리드타임 안) · 성공 시 축소본 1장.
- `service/AgentController` — `sweep = ScreenSweepOverlay(service)` · `open_app` recheck 에서 `probeSecureSnapshot()` → `pendingSweepBitmap` · `onActionEvent`: `STARTED`→`sweep?.cancel("new_command")` · `ACTING && OPEN_APP`→`sweep?.show(old)` · 취소 지점 `stopped`·`session_end`·`screen_off`·`locked`·`error` · `discardPendingSweep()`.

### 테스트 (신규 +18 → 515 Kotlin · 73 브리지 · 32 실행기)
- 신규 `AuroraPearlPolicyTest` 8 — C 팔레트 정본 · Ø172px≈57dp/1.5px/232dp · 창 원점 중앙 정렬·화면 클램프 · 리플 2겹 420ms · `frame()` 이 `TouchTracePolicy` 와 1:1(0·40·80·120·320·649·650·800·949·950ms) · 스윕 수식(front·ease·offsets) · ±13px 경계 리본 · 글린트 12점 결정론.
- 신규 `ControllerV023RegressionTest` 10 — AGSL 유니폼 ↔ 렌더러 setter 1:1(터치·스윕) · 터치 셰이더 C 파라미터/A·B 색 배제 · 스윕 셰이더 C 파라미터 · 232dp 창·API33 가드·스프라이트 자산 존재 · GlassOverlay 펄 코어 같은 시계·폴백 · 컨트롤러 스윕 배선·취소 지점 · `probeSecureSnapshot` 정책 · 스윕 720ms·recycle · 타임라인·v0.2.2 불변·버전 18/0.2.3.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **515 tests, 0 failed, 0 errors, 0 skipped** (78 XML · v0.2.2 497 + 18) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 |
| `python3 -m unittest discover -s bridge/tests` | **73 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개) |
| 커밋 / 태그 | **`f41fd06`** · **`v0.2.3`** · `versionCode 18` / `versionName 0.2.3` |
| Actions | `build-phone-agent` **`52050036976`** success(verify + release) · `android-build` `52050037028`(v0.2.3) success |
| GitHub Release | `phone-agent-v0.2.3.apk` **5,240,171 B** · sha256 **`08482f96cf7624497e5650e45b7088abf27167232b34d1392ae91dda1a8b2e71`** · apksigner 인증서 `4055d388…6fa8` · versionCode 18 / 0.2.3 · `SYSTEM_ALERT_WINDOW` 없음 |
| `/phone-agent/` 배포 | deployment **`https://006bb057.ai-chatroom-download.pages.dev`** · 라이브 `0.2.3 · code 18 · released` (번들 sha `ab19e656…e13f` · index.html `68c3c529…0232`) · 루트 `/version.json` `2982e222…03c2` 무변동 |
| 실기기(SM_S928N) | **비접촉** — 혜성 님 폰 직접 사용 중 지시 · adb 설치·스모크 0건 · `/phone-agent/` 업로드 완료 · **설치 대기** |

## v0.2.2 — SM_S928N v0.2.1 실기기 QA 결함 N-1~N-6 수정 (2026-12-27 · 서명 배포)

보고서: `work/phone-agent-v022-release-2026-12-27/REPORT.md` · 근거: `work/sm-s928n-v021-qa-2026-12-27/REPORT.md` §4 · `FULL_TELEMETRY_AUDIT.md`.

### 정책·배선
- `core/ScreenshotProbePolicy` — **SAFE_GAP_MS 350→380**(N-6 · SAFE_MARGIN_MS=47) · `waitForSafeGapMs(now, last)` · `isThrottleError` · `shouldRetryCapture(errorCode, attempt)` · `MAX_CAPTURE_ATTEMPTS=2`.
- `engine/Screenshotter` — `CaptureOutcome(bitmap, errorCode, attempts)` · `captureWithRetry`(안전 간격 대기 → 캡처 → errorCode 3 이면 1회 재시도 · 로그) · `captureOnce` 는 호환 래퍼 · `lastCaptureErrorCode`·`lastCaptureAttempts`.
- `core/StopReason.CAPTURE_THROTTLED`("capture_throttled") → `Protocol.errorFor` **4008 RATE_LIMITED** (보안 화면 4005 아님) · `ActionPhrases.notAllowed` 「잠시 후에 다시 시도해 주세요」.
- `engine/PostVerifyPolicy` — `FOREGROUND_CONFIRM_MIN_TIMEOUT_MS=900` · `observeTimeoutMs(kind, timing)` · `waitsForUiEvent(kind)`(전경 패키지 포함) · `isNoChange(evidence)`.
- `engine/ActionExecutor` — 종료 이벤트에 `evidence` 전달 · `core/ActionEvent.evidence`.
- `overlay/island/ActionPhrases.noChange()` · `IslandAutoExpand.isQuietNoChange`/`decide`(no-op 카드 금지) · `IslandOverlayController` no-op 결과 중립(!) · 흰 링.
- `service/AgentAccessibilityService.peekSemanticTree()`(fresh · rev 유지) · `readSemanticTreeInternal(…, bumpRev)`.
- `service/AgentController` — `handleScreenshot`(peek · `captureWithRetry` · CAPTURE_THROTTLED 구분) · `handleTree`(`parseHintCatalog(app_map_hints)`) · `observePostVerify`(정책 기한 · 이벤트 대기 · 기한 직전 `refreshWindows()` 강제 재확인).
- `core/HybridReadPolicy.parseHintCatalog(arr, max=16)` · 브리지 `app_map_catalog()` → `tree` params `app_map_hints`(APP_MAP_CATALOG_MAX=8).
- `engine/SemanticTreePolicy.toSemantic` — 정렬·중간 map·O(n²) `in limited` 제거(한 번의 순회로 보이는/화면 밖 분리).

### 테스트 (신규 +15 → 497 Kotlin · +1 → 73 브리지 · 32 실행기)
- 신규: `ControllerV022RegressionTest` 7(N-1~N-6 · 트리 연산 배선 소스 가드).
- 갱신: `ScreenshotProbePolicyTest`(+2 → 6; 380ms 경계 · `waitForSafeGapMs` · `shouldRetryCapture` · `isThrottleError`) · `PostVerifyPolicyTest`(+2) · `ActionPhrasesTest`(+1 no-change 문구) · `IslandLayoutTest`(+1 no-change 자동 펼침 금지) · `HybridReadPolicyTest`(+1 카탈로그 캐시 → 전경 패키지 선택) · `SemanticTreePolicyTest`(+1 단일 순회 stable 순서·캡) · `ActionExecutorTest`(evidence 단언 추가) · 브리지(+1 `app_map_hints` 카탈로그).

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **497 tests, 0 failed, 0 errors, 0 skipped** (76 XML · v0.2.1 482 + 15) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 43 |
| `python3 -m unittest discover -s bridge/tests` | **73 tests OK** (72 + 1) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 · 수정 0) |
| 커밋 / 태그 | **`33d34ee`** · **`v0.2.2`** · `versionCode 17` / `versionName 0.2.2` |
| Actions | `build-phone-agent` **`52044826511`** success(verify + release) · `android-build` `52044826465`(v0.2.2) success · `52044824421`(main 33d34ee) success |
| GitHub Release | `phone-agent-v0.2.2.apk` **4,519,751 B** · sha256 **`33fce3ee7af328739de6c8838e8e3289a2166d48f7b4ee20272be43cfbe5918a`** · apksigner 인증서 `4055d388…6fa8` |
| `/phone-agent/` 배포 | deployment **`https://6181548a.ai-chatroom-download.pages.dev`** · 라이브 `0.2.2 · code 17 · released` (번들 sha `f0d5afb3…cf6f` = CI 번들 · index.html `0b754d83…`) · 루트 `/version.json` `2982e222…03c2` 무변동 |
| 실기기(SM_S928N) | **`adb install -r` Success** · versionCode 17/0.2.2 · base.apk sha256 `33fce3ee…918a` 일치 · 호스트 브리지 v0.2.2(`4a4c6267…d4b5`) 교체·재기동 · **N-1 백투백 screenshot 24/24 ok·error 0**(`capture wait` 22회) · N-2 673ms verified · N-3 첫 tree app_map_tree · N-4 「변화 없음 · 그대로예요」 · N-5 rev 9 유지 · crash/ANR 0 — 상세 `work/phone-agent-v022-release-2026-12-27/REPORT.md` |

> **리퀴드 오로라 디자인 미포함** — 혜성 님 확정 `C · 펄 글래스 오로라` 는 `v0.2.3` 에서 AGSL 로.

## v0.2.1 — 심화 QA F1~F5 · 터치 흔적 UX(글래스/글로우 포인터 + 2중 리플) (2026-12-26 · 서명 배포)

보고서: `work/phone-agent-v021-release-2026-12-26/REPORT.md` · 근거: `work/sm-s928n-v020-deep-qa-2026-12-26/REPORT.md` §6 우선순위 표(실기기 심화 QA 2026-12-26).

### 신규 순수 정책(단위 테스트 대상)
- `core/TouchTracePolicy.kt` — `TOTAL_VISIBLE_MS=950`(0.85~1.1초 · `MIN_VISIBLE_MS=850` · `MAX_VISIBLE_MS=1100`) · `APPEAR_MS=90` · `FADE_OUT_MS=300` · `FLASH_MS=240` · `plan(leadMs, preferredRippleMs)` · `rings(plan, count)`(기본 2중 · 링별 시작/길이/반지름/불투명도) · `appearScale`(easeOutBack 0.55→1.0) · `ringProgress/ringActive` · `fadeProgress/globalAlpha`(smoothstep) · `tapFlash` · `isActive` · `executionLeadUnchanged`(탭 시점 = leadMs 불변).
- `core/ScreenshotProbePolicy.kt` — `ERROR_INTERVAL_TIME_SHORT=3` · `ERROR_SECURE_WINDOW=6` · `SERVER_MIN_INTERVAL_MS=333` · `SAFE_GAP_MS=350` · `shouldSkipForThrottle` · `isSecurityFailure`(3 만 false) · `probeVerdict` · `describe`.
- `core/HybridReadPolicy.kt` 추가 — `hintMatchesForeground` · `resolveHint` · `bestMatch(hint, texts, foregroundPackage)`(패키지 불일치 → null).
- `core/FrameHashPolicy.kt` 추가 — `matchesRev`(rev) · `matchesHash`(hex · 0 해시는 불일치).
- `core/DispatchGate.kt` — `!serviceSame -> SERVICE_CHANGED("service_changed")` · `!previewVisible -> PREVIEW_LOST("preview_lost")`.
- `core/PreviewOverlayPolicy.kt` — `GHOST_FADE_MS = TouchTracePolicy.FADE_OUT_MS`(300) · `TOUCH_TRACE_TOTAL_MS = 950` · `GHOST_HOLD_MS = 60`.

### 배선(컨트롤러 · 오버레이 · 스크린샷터 · 브리지)
- `GlassOverlay` — `GlassOverlayView`: 프레임 콜백 토큰(`frameToken` · `frameScheduled`)으로 `stop()`/`start()` 뒤 재무장 차단 · `onFinished: ((Int) -> Unit)`(표시 세대) · 타임라인 `TouchTracePolicy`(등장 → 커서 이동/탭 순간 소멸 → 글래스/글로우 포인터 + 플래시 → 2중 글로우 리플 → 페이드아웃) · `GlassOverlayController`: `showSeq` · `mainHandler.postDelayed/removeCallbacks` · `onTraceFinished(seq)` 세대 검사 · `removeWindow(reason)` 로그.
- `CursorRenderer` — `drawTouchPointer`(방사형 액센트 글로우 헤일로 + 글래스 코어/하이라이트 + 링 + 탭 플래시) · `drawGlowRing`(발광 언더레이 + 크리스프 링) · `lighten`.
- `Screenshotter` — `lastShotRequestAtMs` · `lastProbeSkippedForThrottle` · `lastProbeErrorCode` · 프로브 스로틀 스킵 · errorCode 구분.
- `ActionExecutor` — `denied stage=recheck|beforeDispatch … reason=…` logcat.
- `AgentController` — `handleTree`(전경 패키지 대조 · 응답 `package`) · `handleScreenshot`(revBefore/hashBefore 선캡처 · `lastScreenshotDigest` · `matched`) · `beforeDispatch` `gate denied reason=…` 로그.
- `ActionPhrases` — `PREVIEW_LOST` 「터치 표시가 사라져 취소했어요」 · `SERVICE_CHANGED` 「접근성 연결이 바뀌어 취소했어요」.
- 브리지 — `observe_phone_reply` 가 `tree` 응답의 `result.package` 로 `ui_pkg` 보정.

### 테스트 (신규 +19 → 482 Kotlin · +1 → 72 브리지 · 32 실행기)
- 신규: `TouchTracePolicyTest` 6 · `ScreenshotProbePolicyTest` 4 · `ControllerV021RegressionTest` 6(F1~F5 · UX 배선 소스 가드).
- 갱신: `DispatchGateTest`(+1 — `SERVICE_CHANGED` · `PREVIEW_LOST` 구분) · `PreviewOverlayPolicyTest`(300ms · 950ms) · `HybridReadPolicyTest`(+1 — 전경 패키지 대조) · `FrameHashPolicyTest`(+1 — rev/hash 분리) · `BridgeCore` 테스트(+1 — tree 응답 → ui_pkg 보정).

### 실기기
이번 릴리스는 `SM_S928N`·`S9` **비접촉** — 설치·실기기 검증 체크리스트는 보고서(`work/phone-agent-v021-release-2026-12-26/REPORT.md`)에 첨부.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **482 tests, 0 failed, 0 errors, 0 skipped** (75 XML · v0.2.0 463 + 19) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 79 |
| `python3 -m unittest discover -s bridge/tests` | **72 tests OK** (v0.2.0 71 + 1) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 · 수정 0) |
| 비밀값 스캔(커밋 `0ffc3ce` 30파일 1177+/113−) | `ghp_`·`github_pat_`·`BEGIN … PRIVATE KEY`·keystore 비밀번호 파일 **0건** · hs_err/APK/jks 커밋 0 |
| `aapt` badging(CI 자산) | `package com.chunbong.phoneagent` · `versionCode 16` · `versionName 0.2.1` · `SYSTEM_ALERT_WINDOW` 없음 · 권한 추가 0 |
| Actions | `build-phone-agent` run `51961711375` **success**(verify + release, attempt 1) · `android-build` `51961711248`(v0.2.1) success · `51961701661`(main `0ffc3ce`) success |
| GitHub Release | `phone-agent-v0.2.1.apk` **4,519,751 B** · sha256 **`b8a16bd7f0c02052c18e9a8e03ef97b2b648d428292f7c3a123ff85aff1935c6`** (SHA256SUMS.txt · GitHub 자산 digest · gh release download sha256 전부 일치) · CI site-bundle artifact `17916658892` |
| 서명 검증 | `apksigner verify --print-certs` → 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.2.0 과 동일 전용 키 · CI 자산·로컬 빌드 둘 다) |
| 로컬 릴리스 빌드(검증용) | `assembleRelease` 성공 · 4,519,751 B · 같은 인증서 · sha256 `305c80023f3e9078c92306b437a9ad66ee0e5ca2a9e4f780ce5bbc7d6bc8da82` (**정본은 CI 자산 `b8a16bd7…35c6`**) |
| `/phone-agent/` 배포 | deployment **`https://9a4def2c.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.2.1 · code 16 · released · tag v0.2.1 · sha256 b8a16bd7…35c6 · size 4,519,751` (파일 sha256 `11d587c6…baa4` = 번들) · `index.html` sha256 `e37ee646…90aa` (v0.2.1 안내 문단 추가) |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일(1.0.8) · `check_live_site.py` ok=25 mismatch=0 missing=1(`_headers` 기존과 동일) |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-233830` · `version.json.bak-20261226-233830` · `artifacts/index.html.before_v021` · `artifacts/version.json.before_v021` |
| 실기기(SM_S928N · S9) | **비접촉** — adb 설치·조작 0건. 설치·검증 체크리스트는 보고서(`work/phone-agent-v021-release-2026-12-26/REPORT.md`) |
| 터치 흔적 UX 미리보기 | `work/phone-agent-v021-release-2026-12-26/evidence/ux_touch_trace_strip.png` (정책 수치 그대로의 8프레임 시각화 — 실기기 렌더 아님) |

> **릴리스 메모(로컬 Gradle OOM)**: 로컬 `assembleRelease` 1차가 R8 `minifyRelease` 중 네이티브 메모리 부족(`hs_err_pid41.log` — 4GB RAM·스왑 0)으로 중단됐고, `-Xmx720m -XX:MaxMetaspaceSize=260m -XX:ReservedCodeCacheSize=96m -Dorg.gradle.workers.max=1` 재시도에서 성공했다. **정본 자산은 CI 빌드**다.

## v0.2.0 — 4종 하이브리드 화면 읽기 · 스마트 가드 v2 · 고속 모드 · 커서/리플 · QA B-1~B-5 (2026-12-26 · 서명 배포)

보고서: `work/phone-agent-v020-release-2026-12-26/REPORT.md` · 설계: `work/phone-agent-v02-benchmark-2026-12-26/V02_ARCHITECTURE.md` · 실기기 QA: `work/sm-s928n-v0113-qa-2026-12-26/REPORT.md`.

### 신규 순수 정책(단위 테스트 대상)
- `core/FastModePolicy.kt` — `ActionTiming`(NORMAL=Guardrails 그대로 · FAST: 리드 80 · 재확인 40 · 후검증 0 · 관측 350/40 · quiet 60 · 재사용 120) · `resolve(settings, session)` · `timingOf`.
- `core/PreviewOverlayPolicy.kt` — 좌표 기반 동작만 유리판(`usesCoordinateOverlay`) · `GHOST_FADE_MS=350` · `keepsGhostAfterAction` · `hidesImmediately`.
- `core/DataMaskPolicy.kt` — `[redacted:card|rrn|phone|account|number|email]` (순서: 카드→주민→휴대폰→계좌→긴 숫자→이메일).
- `core/FrameHashPolicy.kt` — 64×64 격자 FNV 64bit 해시 · `matchesIfNoneMatch(rev|hex)`.
- `core/EventStreamPolicy.kt` — `StreamConfig`(기본 120ms/80ms/8 · 클램프) · `EventCoalescer`(leading + trailing quiet · 초당 8회) · `UiDiffPolicy.diff/eventJson/notificationFrame/summaryOf`(텍스트 60자 마스킹).
- `core/HybridReadPolicy.kt` — `needsScreenshot(text, meaningful)` · `chooseMode` · `parseHint`(배열 + app-map v1 객체) · `bestMatch` · `AppMapCache`.
- `engine/SemanticTreePolicy.kt` — 의미 노드 필터 · 중복 제거 · 보이는 노드 우선 정렬 · 캡 200 · 플래그 비트 · `nodeJson/summaryJson`(t·d·f·id·kw·redacted·password 제외) · `signalOf` · `toDiffNodes`.
- `security/SmartGuardPolicy.kt` — `GuardTier` · `FieldSignal` · `isRiskLabel` · `isRiskId` · `isSensitiveField` · `dialogConfirm` · `isDialogConfirmTap`.

### 배선(컨트롤러 · 서비스 · 오버레이)
- `AgentAccessibilityService` — `onAccessibilityEvent` 즉시 반환(트리·refreshWindows 0) · `uiEventSeq`/`lastUiEventAtMs` · 창 캐시(`refreshWindowsCached`) · 스냅샷 저장소(`readSemanticTree(fresh, maxAgeMs)` · `snapshotRev` · `invalidateSnapshot`) · 스트림(`startStream/stopStream/streamState` · 코얼레서 · `phone-agent-events` 워커 → `onUiDiff`) · `awaitUiEvent` · `readModeHint`.
- `AgentController` — `dispatchCommand` `session_start`(B-1) · `stream_*` · `handleTree` · `handleScreenshot` · `buildPrepared`(B-2 대상 앱 라벨 · 좌표 없는 동작 `RectX.EMPTY` · 트리 재사용) · `executePrepared`(NeedsConfirm → CONFIRM) · `runExternalAction`(고속 타임라인 · 좌표 없는 동작 유리판 생략 B-4 · 350ms 잔상 B-5 · `elapsed_ms` 실측 · `rev`·`events`·`settled_ms`·`timings`) · `observePostVerify`(이벤트 기반 settle) · `collectContext`(tapTarget·focusedField 신호) · `statusJson/sessionJson/streamJson` · `publishUi`(fastMode·streamActive).
- `GlassOverlay` — `FADE_OUT_MS = PreviewOverlayPolicy.GHOST_FADE_MS`(350ms) · `GHOST_HOLD_MS`(60ms) 후 자동 제거.
- `IslandOverlayController`/`IslandDirector` — `isShowingSessionCommand()` 일 때 옛 ActionPhrases 진행 문구로 덮지 않는다(B-3).
- `Screenshotter` — `probeSecureSignal` 비트맵 복사 0 · `captureOnce(maxWidthPx, crop)` 워커 스레드 · `lastFrameHash`.
- `ActionExecutor` — `timing: ActionTiming = FastModePolicy.NORMAL` · 고속 모드 고정 후검증 대기 생략.
- UI — 설정 탭 「고속 모드」 토글 · 홈 「고속 모드」·「화면 변화 감시」 행.
- 브리지 — `SUPPORTED_METHODS` +3 · `parse_ui_diff` · `app_map_hint_from_map` · `note_ui_diff` · `ui_events_since` · `wait_ui_event` · `store_app_map` · `app_map_for/app_map_hint_for` · `GET /events` · `GET /ui/state` · `GET/POST /app-map` · `/session/start` `fast_mode` · `/status` `ui_rev/ui_pkg/ui_events` · `tree` 자동 힌트 · WSS `ui_diff` notification 처리.
- 실행기 — `SUPPORTED_METHODS` + `stream_start`·`stream_stop`·`stream_state`.

### 테스트 (신규 +55 → 463 Kotlin · +10 → 71 브리지 · +2 → 32 실행기)
- `FastModePolicyTest` 4 · `PreviewOverlayPolicyTest` 3 · `DataMaskPolicyTest` 4 · `FrameHashPolicyTest` 3 · `EventStreamPolicyTest` 5 · `HybridReadPolicyTest` 5 · `SemanticTreePolicyTest` 6 · `SmartGuardV020Test` 14 · `ControllerV020RegressionTest` 7 · `SessionFastModeTest` 4 — 합 55.
- 갱신(의도된 계약 변경): `ProtocolTest`(17 메서드) · `TreeSummaryRedactionTest`(v0.2 텍스트 포함·캡 200) · `AllowlistGuardTest` · `KeywordGuardV012Test` · `KeywordGuardV013Test` · `ConfirmDecisionRegressionTest`(취소는 CONFIRM 아님) — 스마트 가드 v2 L0/L1/L2.
- Python: `BridgeV020EventsPureTest` 5 · `BridgeV020HttpEventsTest` 4 · `BridgeV020WsNotificationTest` 1 → 71 · `StreamMethodTest` 2 → 32.

### 실기기
이번 릴리스는 `SM_S928N`·`S9` **비접촉**(다른 작업이 SM_S928N 사용 중 — 설치·실기기 QA 는 메인에서 v0.2.0 APK 로 이어간다).

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **463 tests, 0 failed, 0 errors, 0 skipped** (72 XML · v0.1.13 408 + 55) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 79 |
| `python3 -m unittest discover -s bridge/tests` | **71 tests OK** (v0.1.13 61 + 10) |
| `python3 -m unittest discover -s exec/tests` | **32 tests OK** (v0.1.13 30 + 2) |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 · 수정 0) |
| 비밀값 스캔(스테이징 diff 54파일 4250+/368−) | `BEGIN … PRIVATE KEY`·`ghp_`·`github_pat_`·keystore 비밀번호 파일 **0건** · hs_err/APK/jks 커밋 0 |
| `aapt` badging | `package com.chunbong.phoneagent` · `versionCode 15` · `versionName 0.2.0` · `SYSTEM_ALERT_WINDOW` 없음 · 권한 추가 0(`RECEIVE_BOOT_COMPLETED` 이하 v0.1.13 동일 10종 + 자체 DYNAMIC_RECEIVER 권한) |
| Actions | `build-phone-agent` run `51942338975` **success**(verify + release, attempt 1) · `android-build` `51942338988`(v0.2.0) success · `51942337286`(main `e03d63a`) success |
| GitHub Release | `phone-agent-v0.2.0.apk` **4,519,115 B** · sha256 **`9d6d937ae12946963bdea140c957e32871cd20c5cea49054188c156005319c25`** (SHA256SUMS.txt · GitHub 자산 digest · CI site-bundle artifact `17910106231` · gh release download sha256 전부 일치) |
| 서명 검증 | `apksigner verify --print-certs` → 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.13 과 동일 전용 키 · CI 자산·로컬 빌드 둘 다) |
| 로컬 릴리스 빌드(검증용) | `assembleRelease` 로컬도 동일 크기 4,519,115 B · 서명 동일 인증서 · sha256 `2711cb57…3591` (CI 와 바이트 차이는 서명 타임스탬프 차이 — **배포 정본은 CI 자산 `9d6d937a…`**) |
| `/phone-agent/` 배포 | deployment **`https://37144cf4.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.2.0 · code 15 · released · tag v0.2.0 · sha256 9d6d937a…9c25 · size 4,519,115` (파일 sha256 `fb735dd8…c4f1` = 번들) · `index.html` sha256 `7424732c…b0b3` (v0.2.0 안내 문단 추가) |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일(1.0.8) · `check_live_site.py` ok=25 mismatch=0 missing=1(`_headers` 는 기존과 동일) |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-204513` · `version.json.bak-20261226-204513` |
| 실기기(SM_S928N · S9) | **비접촉** — adb 설치·조작 0건. 설치·당근/카톡 UI 적용·QA 는 메인에서 v0.2.0 APK 로 이어간다 |

> **릴리스 메모 1(워크플로 경합)**: 태그 푸시 시 `android-build`·`build-phone-agent` 둘 다 Release 자산을 올린다. 이번에는 최종 자산 digest `9d6d937a…` = site-bundle sha256 으로 **1회에 일치**했다(재실행 0).
> **릴리스 메모 2(로컬 Gradle OOM)**: 이 작업실(4GB RAM)에서 Gradle 데몬이 `packageRelease` 중 OOM 크래시(`hs_err_pid40.log`)를 두 번 냈다. `--no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xmx860m …" -Dkotlin.daemon.jvmargs="-Xmx512m …" -Pkotlin.compiler.execution.strategy=in-process` 로 성공. **정본 자산은 CI 빌드**다.

## v0.1.13 — 작업 세션 상시 아일랜드 · 실시간 동작 압줄 · 실전 P0 3건 (2026-12-26 · 서명 배포)

혜성 님 지시(아일랜드 상시 표시 · 하나하나 동작 표시 · `16:56~17:08 KST` 실전 P0 제보 3건)를 반영했다. 보고서: `work/phone-agent-v0113-release-2026-12-26/REPORT.md`.

### 바뀐 동작 — 작업 세션 상시 아일랜드
- **`core/ActivitySessionPolicy.kt`(신규)** — `SESSION_IDLE_TIMEOUT_MS = 60_000`(10~300초 범위 · `clampIdleTimeout`) · `isSessionCommand(method)`(hello·status·stop·session_status·session_end 제외) · `sanitizeLabel`(24자) · `waitingText(label, sec)`(`춘봉 작업 중 · 12초` / `당근 UI 탐색 · 12초`) · `startText` · `errorText` · `disconnectReasonText`/`disconnectedText`(`연결 끊김 · 응답 시간 초과`). `ActivitySession` 상태 홀더(active·label·startedAt·lastActivityAt·idleUntil·commandCount·snapshot).
- **`AgentController`** — 게이트 통과한 실제 명령에서 `beginCommandSession`(자동 시작 + 한 줄 라벨), 응답 뒤 `completeCommandSession`(유휴 연장 + 대기/오류), `onSessionIdleExpired`(60초 → `endSession(IDLE_TIMEOUT)`), `session_start`/`session_end`/`session_status` 처리, `endSession`(아일랜드 하강 · keep-screen-on 해제). `activeUntilMs = activitySession.idleUntilMs` — `FLAG_KEEP_SCREEN_ON` 은 활성 세션 중에만(`applyKeepScreenOn` 그대로). 1초 `sessionTickJob` 이 대기 문구 경과 초 갱신(아일랜드 프레임 루프 정지 0fps 유지).
- **아일랜드 지속 표시(`IslandDirector` · `IslandOverlayController`)** — `showPersistent` · `showSessionCommand` · `refreshWaiting`(슬라이드 없는 교체) · `showSessionError`(3초) · `showSessionEnded`(끊김 한 줄 3초 뒤 스스로 하강) · `hideSession` · `clearPersistentFlag`(STOP 표시 뒤 하강) · 결과 유지 종료 시 `returnToPersistent`(카드 접힘 포함).
- **종료 조건** — `session_end` · 유휴 60초 · `STOP` · **WSS 연결 단절**(인증된 연결 → 비인증 전이 `onConnectionLost`) · 화면 꺼짐 · 잠금 · OFF · 내부 오류. `FLAG_KEEP_SCREEN_ON` 도 같이 해제.

### 바뀐 동작 — 하나하나 실시간 한 줄(`core/CommandLabelPolicy.kt` 신규)
- `open_app` → `앱 열기 · 당근`(앱 이름 우선 · 없으면 패키지 축약 `towneers`) · `tree` → `화면 구조 읽는 중` · `screenshot` → `화면 캡처 중` · `tap` → `화면 터치 중` · `swipe` → `스크롤 중` · `key back/home/recents` → `뒤로 가기`/`홈으로 가기`/`최근 앱 보기` · `type_text` → `검색창에 입력 중` · `tap_node`/`long_press` → `누르기 · {대상}`(16자 절단 · 민감 키워드/6자리 이상 숫자·하이픈 숫자·이메일·URL → `[가림]`) · 오류 → `오류 · 민감 화면` 등(영문 키 → 한국어 사유) · `open_app` 이미 열림 → `이미 열림 · 당근`.

### 바뀐 동작 — 실전 P0 3건
- **P0-1 keyword_guard 안전 탈출(`security/SafeNavigationPolicy.kt` 신규)** — `key back`·`key home`·**허용 목록 안 일반 앱(비차단·비하드차단) `open_app`** 은 키워드 일치(prose·actionable 모두)에서도 허용. 차단/하드 차단 금융·결제·인증 패키지·허용 밖·비밀번호 필드·CONFIRM·잠금·화면 꺼짐은 종전처럼 먼저 거부. `recents`·탭·스와이프·입력은 화이트리스트 밖.
- **P0-2 screenshot 마스킹 정직화(`core/RedactionPolicy.kt` `classify`/`plan`)** — 보이는 flagged 노드만 검게 덮는다 · 0크기·화면 밖(교차 면적 0)은 건너뜀(`skipped_invisible`) · 보이는데 가릴 수 없거나 손상(음수 크기·NaN·기하 없음)만 fail-closed. `toGuardJson(..., skippedInvisible)`.
- **P0-3 open_app 멱등 + 런처 출발점** — 이미 전경이면 `already_open:true` 즉시 성공(`startActivity` 생략 · 아일랜드 `이미 열림 · 당근`) · 기기 기본 홈(런처) 패키지를 `CATEGORY_HOME` 으로 해석해 `launcherPackages` 에 합침(`guard()`), 런처에서는 `open_app` 만 허용.
- **재연결 강건성 · 정직한 진단** — `ReverseWssClient` pingInterval 15초(상수 `PING_INTERVAL_SECONDS`) · `doReconnectNow` 750ms 디바운스 + CONNECTING 3초 초과 시 half-open 교체 · `lastDisconnectReason`/`lastDisconnectAtMs`/`lastConnectedAtMs` · 상태 전이 로깅. `AgentController.onScreenOn` 미인증 재연결 · PAUSED_LOCKED 잠금 아닌 경우 복구 · `onWssState` 단절 전이 → `onConnectionLost`. `status` 에 `session_*` · `last_command` · `last_error` · `last_disconnect_reason` · `wss_last_disconnect_reason` 추가. `UiSnapshot` 에 `sessionActive`·`sessionLabel`·`lastDisconnectReason` · 홈 「작업 세션」·「마지막 연결 끊김」 행.
- **브리지 · 실행기** — `SUPPORTED_METHODS` + `session_start`·`session_end`·`session_status` · `BridgeCore.activity_session` 사본(`_note_activity`·`session_snapshot`) · `note_phone_seen`·`note_disconnect`(client_closed·pong_timeout·replaced·send_failed·server_stop)·`connection_snapshot` · HTTP `POST /session/start`·`POST /session/end`·`GET /session/status` · `GET /status` 에 `connected_at`·`last_seen_at`·`last_disconnect_at`·`disconnect_reason`·`session_active`·`session_label` · 실행기 메서드 목록 +3(셸 금지 유지).

### 테스트 (신규 +31 → 408 · 브리지 +8 → 61 · 실행기 +2 → 30)
- **`ActivitySessionPolicyTest` 7** — 기본 60초·클램프 · 세션 명령 매트릭스 · 라벨 정제·대기/시작/오류 문구 · 끊김 사유 구분 · 첫 명령 자동 시작·연장·만료·종료 · 명시 `session_start` 라벨·유휴 변경 · 스냅샷.
- **`CommandLabelPolicyTest` 5** — 고정·키 라벨 · open_app/이미 열림 라벨 · 16자 절단 · 민감 키워드/개인정보 `[가림]` · 오류 매핑.
- **`KeywordGuardV013Test` 7** — prose·actionable 에서 back/home 허용 · 화이트리스트 밖은 차단 · Pickle 채팅 중 일반 앱 open_app 허용 · 차단·허용 밖 대상 거부 · 금융·하드차단 화면 거부 · 비밀번호 필드·CONFIRM·잠금·화면 꺼짐·허용 밖 우선 · 런처 출발점.
- **`IslandSessionTest` 7** — 세션 지속·결과 후 대기 복귀(0fps) · 오류 3초 후 대기 · `hideSession` 하강 · 자동 카드 접힘 후 대기 · STOP 플래그 해제 뒤 하강 · 끊김 한 줄 자체 하강 · 새 동작이 결과 예약을 취소.
- **`RedactionPolicyTest` +3** — 0크기·화면 밖 INVISIBLE · visible 만 마스킹·건너뜀 · 손상/기하 없음 fail-closed.
- **`KeepScreenOnPolicyTest` +1** — 세션 활성 중 유지·종료/만료 즉시 해제.
- **`UiSnapshotPolicyTest` +1** — 세션 한 줄·끊김 사유 한 줄.
- **건신 2파일** — `ProtocolTest`(메서드 14 · 세션 3종) · `KeywordGuardV012Test`(open_app 허용으로 변경 — V013Test 에서 회귀 검증).
- **Python** — `BridgeV013SessionAndDiagnosisTest` 5 · `BridgeV013HttpSessionTest` 3 · `SessionMethodTest` 2.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **408 tests, 0 failed, 0 errors, 0 skipped** (62 XML · v0.1.12 377 + 31) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **61 tests OK** (v0.1.12 53 + 8) |
| `python3 -m unittest discover -s exec/tests` | **30 tests OK** (v0.1.12 28 + 2) |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개) |
| 비밀값 스캔(전체 diff 34파일 2802+/124−) | `BEGIN … PRIVATE KEY`·`ghp_`·`github_pat_`·`sk-…`·`AIza…`·`xox…`·`storePassword`·`keyPassword`·`AKIA…` **0건** · 워크플로 수정 0 |
| `aapt2 dump badging` | `package com.chunbong.phoneagent` · `versionCode 14` · `versionName 0.1.13` · `RECEIVE_BOOT_COMPLETED` 포함 · `SYSTEM_ALERT_WINDOW` 없음 (권한 추가 0) |
| Actions | `build-phone-agent` run `51921738331` **success**(verify `160530340682` + release `160530883564`, attempt 1) · `android-build` `51921738335`(v0.1.13) success · `51921736294`(main `ac36ed6`) success |
| GitHub Release | `phone-agent-v0.1.13.apk` **4,469,919 B** · sha256 **`bdb8ef87c268acf88d62c6abacb1f4e789a1c89ad37c248b08a29d34b709fb6d`** (SHA256SUMS.txt · GitHub 자산 digest · CI site-bundle artifact `17901773777` · 로컬 다운로드 sha256 전부 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://92c3dfb2.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.13 · code 14 · released · tag v0.1.13 · sha256 bdb8ef87…fb6d · size 4,469,919` (파일 sha256 `94b4864f…c805` = 번들) · `/phone-agent/` index.html 11,842 B(v0.1.13 안내 포함) |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · `check_live_site.py` ok=25 mismatch=0 missing=1(`_headers` 는 Pages 설정이라 HTTP 조회 불가 = 기존과 동일) |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-173311` · `version.json.bak-20261226-173311` (배포 직전 라이브 `phone-agent/` 2파일도 백업) |
| 실기기(SM_S928N · S9) | **비접촉** — 지시(`당근 UI 탐색` 작업 중)로 adb 설치·조작 0건. 기능 검증은 단위 테스트(408)로 대체 · 설치·실기기 QA 는 탐색 종료 후 별행 |

> **릴리스 메모(워크플로 경합)**: 태그 푸시 시 `android-build` 와 `build-phone-agent` 둘 다 같은 GitHub Release 자산을 올리는 구조는 그대로다. 이번에는 `android-build`(v0.1.13)가 먼저 끝나 08:31 전후 업로드하고 `build-phone-agent` release 잡(`160530883564`)이 **08:31:48Z** 에 다시 쓰느라, 최종 자산 digest = site-bundle = 로컬 `bdb8ef87…` 로 **1회에 일치**했다(재실행 0).

## v0.1.12 — 저전력 상시 대기 + keyword_guard 과차단 개선 (2026-12-26 · 서명 배포)

혜성 님 지시("내가 명령하면 네가 언제든 접속을 했으면 좋겠어, 내 폰에.")와 당근 채팅 목록 실측(`4005 keyword_guard` 과차단)을 반영했다. 보고서: `work/phone-agent-v0112-release-2026-12-26/REPORT.md`.

### 바뀐 동작 — 저전력 상시 대기
- **`StandbyPolicy`**: `ACTIVE_WINDOW_MS = 20_000`(요구 범위 15~30초) · `shouldWake(method)` — `hello`·`status`·`stop` 은 깨우지 않는다 · `keepsSessionOnScreenOff(state)` — ARMED 만 세션 유지.
- **KeepScreenOnPolicy**: 실행 중(PREVIEW~CONFIRM) 과 ARMED 의 active window 안에서만 `FLAG_KEEP_SCREEN_ON`. ARMED 저전력 대기(active window 밖)는 해제.
- **AgentController**: 명령 수신(`handleRequest`)·응답 완료(`handleFrame`)·승인(`approveConfirm`)·실행 시작(`runExternalAction`)에서 `touchActiveWindow()` → 20초 타이머(`standbyJob`) → 만료 시 `onActiveWindowExpired()` 가 화면 유지 해제 + UiSnapshot `standby=true`. `clearActiveWindow()` 는 세션 정리·STOP·화면 꺼짐 시.
- **화면 꺼짐(ARMED 대기)**: `onScreenOff()` 이 `keepsSessionOnScreenOff(ARMED)` 이면 세션(STOP 핸들 창·FGS·WSS)을 유지 — 명령은 `isInteractive()` 검사로 `4006 screen_off` · 화면이 켜질 때 잠금화면이면 `suspendSessionForLock()` → `PAUSED_LOCKED`(잠금 우회 0). 동작·승인 중 화면 꺼짐은 기존대로 `ARMED_SCREEN_OFF` · 연결 종료.
- **onAvailable 즉시 재연결**: `ReconnectTriggerPolicy.decide(AVAILABLE, …)` → 세션이 살아 있으면 직전 키와 무관하게 `RECONNECT_NOW` (`ReverseWssClient.doReconnectNow` 가 `attempt=0` 으로 백오프 초기화).
- **재부팅 자동 복귀**: `BootReceiver`(BOOT_COMPLETED) → `AgentController.onBootCompleted()` → `BootRestorePolicy.shouldRestore(resumeAfterBoot, paired, state==OFF)` → `restoreStandbySession()` (PHONE_TURN_ON → 실제 잠금·화면 상태 반영 → ARMED 일 때만 `resumeSession`, 잠금이면 `PAUSED_LOCKED`·화면 꺼짐이면 `ARMED_SCREEN_OFF` 로 대기). 서비스가 아직 없으면 `pendingBootRestore` → `onAccessibilityConnected` 의 `autoRestoreIfWanted()` 로 이어 간다. `AppSettings.resumeAfterBoot` 는 ON 성공 시 true · OFF·STOP·자동 OFF·시작 실패 시 false.
- **자동 OFF 「항상」**: `AppSettings.AUTO_OFF_CHOICES = [5,15,30,60,0]` · `autoOffMs=0` · `AgentStateMachine.isIdleTimeoutDue(idleMs<=0)=false` · `HomeScreen.stateLabel(state, standby)` 「저전력 대기」 · `SettingsTabScreen` 「항상」 버튼.
- **status 추가 필드**: `standby`(idle|active) · `keep_screen_on` · `active_window_ms` · `active_window_remaining_ms`.

### 바뀐 동작 — keyword_guard
- **`KeywordCategory`** 9종(payment·transfer·card·account·certificate·auth·password·identity·other) — 정본 14키워드 전부 분류 · 「간편비밀번호」는 AUTH 우선 · 미분류는 OTHER(fail-closed).
- **`KeywordGuard.scan(nodes)`** → `KeywordScope.NONE|PROSE|ACTIONABLE` · `maskedNodeIndices` · `primaryCondition` · `categoryKey`(단일 또는 mixed). 조건: `keyword_in_prose`(산문) vs `keyword_in_editable_field` · `keyword_in_password_field` · `keyword_in_hint` · `keyword_in_action_label`(클릭 가능 + 키워드 길이+4자 이하) · `keyword_category_unclassified`(ACTIONABLE).
- **`AllowlistGuard`**: 키워드 검사를 패키지 검사 **뒤로** 이동 → 민감 앱은 `BLOCKED_APP`/`HARD_BLOCKED` 로 먼저 차단. PROSE + `tree`/`screenshot` 만 허용 · 그 밖의 동작(탭·롱프레스·스와이프·입력·키·open_app)은 `Denied(KEYWORD_GUARD, detail=GuardDetail(카테고리·스코프·조건·action))`.
- **`tree` 마스킹**: `TreeSnapshot.toSummaryJson(redacted)` → 일치 노드에 `"redacted":"[redacted]"`(텍스트는 여전히 싣지 않음) · 결과에 `keyword_guard` 메타(`toGuardJson`). **`screenshot` 마스킹**: 캡처 뒤 최신 트리로 재검사 → `RedactionPolicy.toBitmapBoxes` 로 일치 노드 영역을 검게 덮음(덮은 사각형 0 이면 캡처 내보내기 0 · `redaction_unavailable`).
- **오류 응답**: `RpcError.data` 추가(JSON-RPC 2.0 `error.data`) · `Protocol.errorForKeyword` — `{reason, action, keyword_category, keyword_scope, matched_condition}` · 원문 키워드·텍스트 없음.

### 테스트 (신규 +35 → 377)
- **`StandbyPolicyTest` 6** — active window 20초(15~30 범위) · 명령 시 open/만료 경계/remaining · standby=ARMED 밖 · shouldWake 매트릭스 · screen-off 세션 유지 상태 · 자동 OFF 0=항상 + resumeAfterBoot 기본값.
- **`BootRestorePolicyTest` 4** — resumeAfterBoot/paired/OFF 조건 · 잠금·화면 꺼짐은 세션 안 엶 · 서비스 지연 보류 · 상태기계 PHONE_TURN_ON→LOCKED/SCREEN_OFF→해제 후 ARMED 복귀.
- **`RedactionPolicyTest` 3** — 스크린샷 축소 비율·여유 매핑 · 경계 클램프·무효 입력 · 다수 사각형.
- **`KeywordGuardV012Test` 12** — 14키워드 분류 · 채팅 미리보기 PROSE+마스킹 인덱스 · 클릭 행 장문 PROSE · 짧은 액션 라벨 ACTIONABLE · 편집 필드·힌트·비밀번호 필드 · 미분류 OTHER · 혼합 ACTIONABLE · 정상 화면 NONE · PROSE 는 읽기만 허용/쓰기 차단 · ACTIONABLE 은 읽기도 차단 · 차단 앱·하드 차단이 먼저 차단 · PASSWORD_FIELD·NOT_ALLOWLISTED 우선 · 상세에 원문 없음.
- **`TreeSummaryRedactionTest` 4** — `redacted` 표식·텍스트 미포함·기본 표식 없음·keywordNodes 인덱스/문맥·120 초과 노드.
- **`ProtocolKeywordDataTest` 3** — error.data 필드·직렬화 왕복 · 일반 오류는 data 없음 · 빌더.
- **갱신 3파일** — `KeepScreenOnPolicyTest`(ARMED active window) · `ReconnectTriggerPolicyTest`(AVAILABLE 항상 재연결) · `AllowlistGuardTest`(탭+산문 → KEYWORD_GUARD + detail).

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **377 tests, 0 failed, 0 errors, 0 skipped** (58 XML · v0.1.11 342 + 35) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **53 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **28 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · sha256 `8a14860491b95975…` · 워크플로 2개) |
| 비밀값 스캔(전체 diff 33파일 1733+/122−) | `BEGIN … PRIVATE KEY`·`ghp_`·`github_pat_`·`sk-…`·`AIza…`·`xox…`·`storePassword`·`keyPassword`·`AKIA…` **0건** · 워크플로 수정 0 |
| `aapt2 dump badging` | `package com.chunbong.phoneagent` · `versionCode 13` · `versionName 0.1.12` · `RECEIVE_BOOT_COMPLETED` 포함 · `SYSTEM_ALERT_WINDOW` 없음 |
| Actions | `build-phone-agent` run `51908594408` **success**(verify + release, attempt 2 = release job 재실행) · `android-build` `51908594390`(v0.1.12) · `51908592682`(main 3bd012e) success |
| GitHub Release | `phone-agent-v0.1.12.apk` **4,453,535 B** · sha256 **`e5379b08ead7959ca1977ea9ba34868399b6504240248448f1488fd66f744344`** (SHA256SUMS.txt · GitHub 자산 digest · CI site-bundle artifact 17896841738 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://ec8a0b50.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.12 · code 13 · released · tag v0.1.12 · sha256 e5379b08…4344 · size 4,453,535` · `/phone-agent/` index.html 10,794 B(v0.1.12 안내 포함) · 스테이징 바이트 동일 |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · `check_live_site.py` ok=25 mismatch=0 (`_headers` 는 Pages 설정이라 HTTP 조회 불가 = 기존과 동일) |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-153134` · `version.json.bak-20261226-153134` |
| 실기기(SM_S928N · 100.90.131.121:39309 · 호스트 PC 경유) | **`adb install -r` Success** · `dumpsys package` versionCode=13 versionName=0.1.12 · lastUpdateTime 2026-12-26 15:32:20 · crash 버퍼 phoneagent 0건 · 프로세스(pid 6224)·`AgentAccessibilityService` 바인딩·`BootReceiver` 등록·`RECEIVE_BOOT_COMPLETED granted=true` 확인 · 호스트 PC `certutil` sha256 `e5379b08…4344` 일치 · **`isKeyguardShowing=true` 잠금 화면 → ON 전환·저전력 대기·keyword_guard 마스킹 실기기 기능 QA 미실시**(잠금 우회 안 함) |

> **릴리스 메모(워크플로 경합)**: 태그 푸시 시 `build-phone-agent`(정본)와 `android-build`(1차)가 **둘 다 같은 GitHub Release 자산을 업로드**한다. attempt 1 에서는 `android-build` 가 더 늦게 끝나(06:26:34 vs 06:26:17) 정본 APK(`5f90d2ee…`)를 `ac838459…` 로 덮어 `version.json` 과 불일치했다 → `build-phone-agent` 의 release 잡만 재실행(`--job 160488928401`)해 정본 APK `e5379b08…` 로 자산·artifact·version.json 을 다시 일치시켰다(attempt 2). 다음 태그부터는 경합이 재발하지 않도록 `android-build` 의 태그 릴리스 업로드 제거/조건 변경을 별도 제안.

## v0.1.11 — STOP 우측 상단 엣지 숨김형 핸들 (2026-12-26 · 서명 배포)

혜성 님 지시("스탑버튼은 우칙 상단 엣지에 숨겨뒀다가 꺼내게 해줘")로 STOP 을 우하단 플로팅 버튼에서 **우측 상단 엣지 숨김형 핸들(접힘 ↔ 펼침)**로 바꿨다. 보고서: `work/phone-agent-v0111-release-2026-12-26/REPORT.md`.

### 바뀐 동작
- **접힘(DOCKED)**: `StopRevealPolicy` — 핸들 18×56dp · 오른쪽 엣지 고정(right=screenW) · 높이 56dp.
  y = `0.53 × 상태바 인셋 + (65.75 + 12)dp` (아일랜드 TOP_RIGHT 결과 버블·115% 알약 최대 아래 끝 + 12dp).
  S24U(1440×3120 · d 3.75 · 상태바 120px): top 355.16px → 핸들 y 355.2..565.2px · 아일랜드 최대 아래 끝 310.16px 대비 45px(12dp) 여유.
- **펼침(EXPANDED)**: 창 폭 18dp → 82dp(STOP 56 + 간격 8 + 핸들 띠 18) · 높이 56dp · 오른쪽 엣지 고정 왼쪽으로 180ms 슬라이드. STOP 원(56dp) 탭 → `stopFromButton()` → 단일 STOP 경로(`onStop`).
- **상태 머신** `StopRevealStateMachine`: `HANDLE_TAP`/`HANDLE_SWIPE_LEFT` → EXPANDED · `STOP_TAP`/`COLLAPSE_TAP`/`OUTSIDE_TOUCH` → DOCKED · 4초(`AUTO_COLLAPSE_MS=4000`) 무조작 → DOCKED(`onTick`). `FLAG_WATCH_OUTSIDE_TOUCH` 로 창 밖 첫 터치를 `ACTION_OUTSIDE` 로 받아 접는다(앱 터치는 먹지 않음).
- **불변식**: `FLAG_NOT_FOCUSABLE` 유지 · `TYPE_ACCESSIBILITY_OVERLAY` · `show()` 가 실제 부착 결과를 돌려줘 부착 실패 시 ON 롤백(A02 fail-closed) · `onUnexpectedDetach` 세션 정리 유지.
- **하단 탭바 복원**: `StopOverlapPolicy.tabBarBottomPaddingDp(state)` 모든 상태 12dp · `tabBarStopReserveDp(state)` 0dp (v0.1.10 의 84dp 예약 제거).
- **옛 3위치 스냅 런타임 제거**: `AgentController` 스냅 호출 삭제 · `AgentAccessibilityService.stopEdgeGeometry()` 신규. `StopSnap.kt`/`StopSnapIsland.kt` 순수 로직·테스트는 기록용으로 보존(런타임 미사용).

### 테스트 (신규 +17 → 342)
- **`StopRevealPolicyTest` 16** — 기본 DOCKED · 탭/좌측 스와이프 EXPANDED · STOP/접기/바깥 터치 DOCKED · 4초 자동 접힘 경계(3,999ms 유지 / 4,000ms 접힘) · 터치 활동 시계 재시작 · DOCKED 무자동접힘 · reset · 핸들 치수(16~20dp × 52~60dp) · S24U 기하(355.16px · 아일랜드 아래 12dp) · 상태바 비례·작은 화면 클램프 · 애니메이션 폭↔진행도 왕복 · 펼침 히트테스트(STOP 원 vs 접기 띠) · 스와이프/탭 임계값 · 소스 가드 4(FLAG_NOT_FOCUSABLE·WATCH_OUTSIDE_TOUCH·배선·접근성 서비스 기하).
- **`StopOverlapPolicyTest` 6(갱신)** — 전 상태 12dp/예약 0dp · S24U 핸들·캡슐 좌표와 탭바(y 2670..2895) 겹침 0 · `IslandMetrics` TOP_RIGHT 100%/115% 아래 12dp · 5해상도×4내비×4상태바 조합 겹침 0 · v0.1.10 84dp 회귀 고정 · `MainActivity` 소스 사용 확인.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **342 tests, 0 failed, 0 errors, 0 skipped** (52 XML · v0.1.10 325 + 17) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **53 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **28 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개) |
| 비밀값 스캔(전체 diff 11파일 869+/304−) | `BEGIN PRIVATE KEY`·`ghp_`·`github_pat_`·`sk-…`·`AIza…`·`xox…`·`storePassword`·`keyPassword`·`AKIA…` **0건** · 워크플로 수정 0 |
| `aapt dump badging` | `package com.chunbong.phoneagent` · `versionCode 12` · `versionName 0.1.11` |
| Actions | `build-phone-agent` run `51903925494` **success**(verify + release) · `android-build` `51903925474`(v0.1.11) · `51903923704`(main b143b58) success |
| GitHub Release | `phone-agent-v0.1.11.apk` **4,437,043 B** · sha256 **`3b479c7d62198b6c9c61dd28fa954fdb4ace6050ed31fc52717df23b2d7c4a06`** (SHA256SUMS.txt · GitHub 자산 digest · CI 번들 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://b8f7025e.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.11 · code 12 · released · tag v0.1.11 · sha256 3b479c7d…4a06 · size 4,437,043` · index.html 9,883 B(v0.1.11 안내) · 스테이징 바이트 동일 |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · 루트 25파일 HTTP 실측 mismatch **0** |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-144330` · `version.json.bak-20261226-144330` · `phone-agent-index.html.bak-20261226-123121` |
| 실기기(SM_S928N · 100.90.131.121:39309 · 호스트 PC 경유) | **`adb install -r` Success** · `dumpsys package` versionCode=12 versionName=0.1.11 · lastUpdateTime 2026-12-26 14:46:44 · 접근성 서비스 켜짐·페어링 인증 완료 유지(홈 스크린샷 `shots/s5_home.png`) · 설치 직후 잠금 화면(자물쇠)으로 넘어가 **STOP 접힘/펼침 스크린샷·logcat 장기 관찰 미확인**(잠금 우회 안 함) |

## v0.1.10 — 적대적 시뮬레이션 감사 P1 3건 핫픽스 (2026-12-26 · 서명 배포)

`work/phone-agent-v019-audit-2026-12-26/REPORT.md` 의 P1 3건(V19-F1·V19-F2·V19-F3)을 수정하고 회귀 테스트 11개를 추가했다. 보고서: `work/phone-agent-v0110-release-2026-12-26/REPORT.md`.

### V19-F1 [P1 · 보안 회귀] 확인 대화상자의 [확인]·[예] 탭이 CONFIRM 없이 실행
- **v0.1.9 회귀**: `AgentController.executePrepared` 가 `(tapTargetText ?: nodeTextForKeywordCheck)?.take(200)` 로 판정해, 탭 지점 노드에 라벨이 있으면 화면 텍스트를 아예 보지 않았다. 「삭제하시겠습니까? [취소][확인]」의 [확인] 탭 → 라벨 「확인」 → `ScreenGuard.requiresConfirm` false → CONFIRM 없이 실행(`KeywordGuard` 에는 삭제·전송·보내기·주문·구독·허용·권한이 없다).
- **수정**: `ScreenGuard.requiresConfirmForTap(kind, tapTargetText, screenText)` 신규(순수 로직) — 탭 대상 라벨과 화면 텍스트 **둘 다** 검사(OR · 각 200자). `AgentController` 의 TAP·LONG_PRESS 분기가 이 함수를 호출한다. 거짓 양성 증가(같은 대화상자의 [취소] 도 CONFIRM)는 안전 쪽으로 감수.
- **테스트**: `ConfirmDecisionRegressionTest` 3 — `regression_confirmButtonInDeleteOrSendDialog_requiresConfirm`(삭제 대화상자 [확인] · 전송 대화상자 [예] · [삭제] 직접 탭 true · [취소] true(OR 대가) · 민감어 없는 화면 false · TYPE_TEXT false) · `regression_eitherTapLabelOrScreenTextSensitiveTriggersConfirm` · `sourceControllerChecksTapLabelAndScreenTextTogether`(소스 회귀 가드).

### V19-F2 [P1 · UI] 우하단 STOP 플로팅 버튼이 하단 「테마/설정」 탭을 62.7% 가림
- **v0.1.9 실측(diag_03 · 1440×3120 · density 3.75)**: STOP 210×210 @(1170,2670) · 탭바 y 2670..2895 · 4번째 셀 x 1053.8..1365(중심 1209 ∈ STOP) → 탭하려다 STOP(세션 종료) 발동.
- **수정**: `core/StopOverlapPolicy.kt`(신규 순수 정책) — STOP 창이 떠 있는 상태(ARMED·PREVIEW·ACTING·VERIFYING·CONFIRM)에서는 탭바 아래 여백 84dp(= STOP 여백 16 + 한 변 56 + 간격 12), 그 밖(OFF·STOPPED·화면 꺼짐·잠금)은 12dp. `MainActivity` 탭바 Row 의 `padding(bottom = StopOverlapPolicy.tabBarBottomPaddingDp(state).dp)`. 탭 폭·글자는 그대로(우측 여백 축소안은 「아일랜드/커서」 글자가 잘려 배제). STOP 기본 위치(우하단)는 다른 앱의 조작 대상과 겹침 판정에 쓰이므로 바꾸지 않았다.
- **테스트**: `StopOverlapPolicyTest` 5 — 상태별 여백 · 실측 S24U 기하에서 탭바(y 2400..2625)와 STOP(2670..2880) 겹침 0 · v0.1.9 기하(탭바 2670..2895)가 겹쳤음을 고정 · 5개 해상도×4 인셋 조합 겹침 0 · `MainActivity` 소스 사용 확인.

### V19-F3 [P2 · A24] OFF 상태에서 접근성 서비스를 해제하면 홈이 「접근성 켜짐 · 다시 연결됐어요」로 거짓 표시
- **v0.1.9**: `AgentAccessibilityService.onUnbind` 이 `reportDisconnected("onUnbind")` 를 `instance = null` 보다 먼저 불렀다 → 컨트롤러 `publishUi` 가 `isConnected()`(instance != null)를 true 로 읽음 → 「다시 연결됐어요」·「에이전트 켜기」 가능.
- **수정**: `onUnbind`·`onDestroy` 에서 `if (instance === this) instance = null` 을 `reportDisconnected(...)` **앞으로** 이동. 해제 끝(`service = null` 뒤)의 `notifyState()`→`publishUi()` 가 `a11yConnected=false` 스냅샷을 발행한다.
- **테스트**: `UnbindDisconnectRegressionTest` 3 — 해제 직후 스냅샷 `a11yConnected=false` · 「시스템에 의해 해제됐어요」 · `canTurnOn=false` · `onUnbind`/`onDestroy` 소스 순서 · 컨트롤러가 `service = null` 뒤에 발행하는지.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **325 tests, 0 failed, 0 errors, 0 skipped** (51 XML · v0.1.9 314 + 회귀 11) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **53 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **28 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK (차단 42 · 하드 8 · 키워드 14 · 워크플로 2개) |
| 비밀값 스캔(전체 diff 10파일 417줄) | `BEGIN PRIVATE KEY`·`ghp_`·`github_pat_`·`sk-…`·`AIza…`·`xox…`·`storePassword`·`keyPassword`·`AKIA…` **0건** |
| `aapt dump badging` | `package com.chunbong.phoneagent` · `versionCode 11` · `versionName 0.1.10` |
| Actions | `build-phone-agent` run `51890742462` **success**(verify + release) · `android-build` `51890742381`(v0.1.10) · `51890740842`(main c134ee7) success |
| GitHub Release | `phone-agent-v0.1.10.apk` **4,437,043 B** · sha256 **`12a0c6b2dbf3a270f3e69a49e0579b4f71eac73a54f75300fff283b52031a5d7`** (SHA256SUMS.txt · GitHub 자산 digest 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://3ec9418d.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.10 · code 11 · released · tag v0.1.10 · sha256 12a0c6b2…a5d7 · size 4,437,043` · 페이지 `v0.1.10에서는` 안내 확인 |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · 루트 25파일 HTTP 실측 mismatch **0** |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-123635` · `version.json.bak-20261226-123635` · `phone-agent-index.html.bak-20261226-123121` · `phone-agent-version.json.bak-20261226-123121` |
| 실기기 | **미실시** — 수락된 안전선(SM_S928N 비접촉)에 따라 `install -r` · 온보딩 · logcat QA 없음 |

## v0.1.9 — 구조결함 5건 + P2 A28·A37 + E2E 핫픽스 통합 (2026-12-26 · 서명 배포)

`work/phone-agent-v019-patch-2026-12-26/v0.1.9-candidate.patch`(21파일 +882/−49, 버전 0.1.9 / code 10)와 `work/phone-agent-e2e-2026-12-26/logs/hotfix_git_diff.patch`(6파일 +57/−7)를 `e61f262` 위에 함께 적용해(공통 파일 `AgentController.kt` 이음새 0 — 충돌 없이 적용, 양쪽 변경 공존 확인) 하나의 릴리스로 통합했다. 보고서: `work/phone-agent-v019-release-2026-12-26/REPORT.md` · 후보 패치 보고: `work/phone-agent-v019-patch-2026-12-26/REPORT.md` · E2E 보고: `work/phone-agent-e2e-2026-12-26/REPORT.md`.

### v0.1.9 후보 패치 — 구조결함 5건 + P2 2건
- **④ 외부망 재연결** — `core/ReconnectTriggerPolicy.kt`(신규): `NetworkChangeEvent`(AVAILABLE·CAPABILITIES_CHANGED·LINK_PROPERTIES_CHANGED·LOST)·`NetworkKey`(hasVpn·validated·transports·interfaceName·dnsKey)·`ReconnectAction`·`isSessionActive(state)`·`decide(...)`. `AgentController.registerNetworkCallback` 4콜백 → `postNetworkEvent`(Main scope) → `decide` → `wss?.reconnectNow()`. `ReverseWssClient.doReconnectNow` 는 `CONNECTING` 중 중복 무시. **테스트**: `ReconnectTriggerPolicyTest` 9.
- **A24 UI 스냅샷 + 해제 사유** — `core/UiSnapshotPolicy.kt`(신규): `UiSnapshot(agent, link, a11yConnected, pairing, lastDisconnect)`·`canTurnOn`·`linkLabel`·`a11yLabel`·`disconnectNotice`. `AgentController.uiState: StateFlow<UiSnapshot>`·`publishUi()`·`lastDisconnectCause` · `AgentAccessibilityService.reportDisconnected(reason)` · `MainActivity`/`HomeScreen` `collectAsState()`. **테스트**: `UiSnapshotPolicyTest` 3.
- **A27 KEEP_SCREEN_ON** — `core/KeepScreenOnPolicy.kt` `KeepScreenOnTracker`(desired/applied·needsApply·onApplied·onWindowRemoved) · `StopWindow` `applyKeepScreenOn()`(실패 시 lp.flags 롤백·applied 미커밋). **테스트**: `KeepScreenOnTrackerTest` 4.
- **A25 자동 권한 온보딩** — `core/PermissionOnboarding.kt` `AutoOnboardingState.generation`·`isScheduled(gen, step)`·`busy` · `AutoOnboardingScreen` 지연 전 `gen` 캡처·버튼 `enabled = !busy`. **테스트**: `AutoOnboardingGenerationTest` 4.
- **⑥ 생존성** — `core/StartupReconcilePolicy.kt`(신규) `shouldClear`·`reconciled` — init 에서 유령 `agentOn` 정리 · `AgentForegroundService.onTaskRemoved` 명시 로그 · `PermissionChecks` `isBackgroundRestricted()` → `PermissionSnapshot.backgroundRestricted` · 온보딩 문구 One UI 백그라운드 사용 제한 안내. **테스트**: 단위 테스트 포함.
- **A28** `cancelIslandPreview()` — `stopAll`·`onScreenOff`·`teardownSession`·`onAccessibilityDisconnected`·`unpair`. **A37** `core/PairingExpiryPolicy.kt`(신규) `isExpired`·`isValid` — QR 검사와 `loadPendingPairCode`·`hasValidPendingPairCode` 경계 통일(`now >= exp`). **테스트**: `PairingExpiryPolicyTest` 1 · `ReconnectTriggerPolicyTest` 9 포함 22개 신규(313 = v0.1.8 291 + 22).

### v0.1.9 E2E 핫픽스 — 실전 E2E 에서 적출
- `Guardrails.TREE_MAX_DEPTH 12→30` · `TREE_MAX_NODES 300→500` — KakaoTalk(Compose UI)은 12단계에서 23노드 만에 잘려 텍스트 노드 0 → `tap_node text` 불가. `ProtocolTest` 기대값 갱신.
- `TargetIdentityPolicy.labelAt(nodes, x, y)` · `labelOf(node)` 신규 + `GuardContext.tapTargetText` + `AgentController.collectContext(..., tapX, tapY)` — CONFIRM(민감 동작) 판정을 화면 전체 텍스트 첫 200자 대신 「탭 지점 대상 노드」의 라벨(text·contentDescription·hint) 기준으로(없으면 기존 화면 텍스트 폴백). **테스트**: `labelAtPicksSmallestLabeledNodeContainingPoint` 1(314 = 313 + 1).

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` (병합 후 `work/phone-agent-app-v1` 실측) | **314 tests, 0 failed, 0 errors, 0 skipped** (48 XML · v0.1.8 291 + 후보 신규 22 + 핫픽스 1) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **53 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **28 tests OK** |
| 비밀값 스캔(전체 diff 27파일 1,572줄) | `BEGIN PRIVATE KEY`·`ghp_`·`github_pat_`·`sk-…`·`AIza…`·`xox…`·`storePassword`·`keyPassword`·`AKIA…` **0건** |
| `aapt dump badging` | `package com.chunbong.phoneagent` · `versionCode 10` · `versionName 0.1.9` |
| Actions | `build-phone-agent` run `51886073119` **success**(verify + release) · `android-build` `51886073167`(v0.1.9) · `51886068484`(main 0a11089) · `51886779885`(main cf40800) success |
| GitHub Release | `phone-agent-v0.1.9.apk` **4,437,043 B** · sha256 **`92755ecd8daf2badc9c098e2de09f38cf2c1aca3f62238ec7faed84518e71ef8`** (SHA256SUMS.txt · GitHub 자산 digest 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8` (v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://580ce565.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.9 · code 10 · released · tag v0.1.9 · sha256 92755ecd…1ef8 · size 4,437,043` · 페이지 v0.1.9 안내 확인 (`v0.1.9에서는` 문구) |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · 루트 25파일 HTTP 실측 mismatch **0** |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-115433` · `version.json.bak-20261226-115433` · `phone-agent-version.json.bak-20261226-115416` · `phone-agent-index.html.bak-20261226-115416` |
| 실기기 | **미실시** — 수락된 안전선(SM_S928N 비접촉)에 따라 `install -r` · 온보딩 · logcat QA 없음 |

## v0.1.8 — 교차 감사 잔여 P1 7건 완결 (2026-12-26 · 서명 배포)

`work/dual-app-bug-hunt-2026-12-26/GPT_B_CODEX_AUDIT.md` 에서 v0.1.7 뒤 남아 있던 **폰-에이전트 P1 7건**(A05·A06·A09·A12·A15·A16·A17)을 전부 수정. `versionCode 9` · `versionName 0.1.8`. 항목별 대조표: `work/phone-agent-v018-cgp-p1-2026-12-26/REPORT.md`.

### A05 [P1] 사후 검증이 상태명만 보고 성공을 선언
- **미해소(감사 기준)**: `postVerify = { state == AgentState.VERIFYING }` — 실행기가 스스로 VERIFYING 으로 바꾼 뒤 그 상태인지 검사해 사실상 `result.ok` 만 보고 성공을 선언했다.
- **수정**: 새 순수 정책 `engine/PostVerifyPolicy.kt` — 동작 유형별 관측 기준(`FOREGROUND_PACKAGE`·`FOCUSED_TEXT`·`HOME_PACKAGE`·`UI_CHANGED`·`NONE`) · `digestOf(nodes)`(트리 지문, 텍스트는 해시에만) · `evaluate(input): PostVerifyOutcome(verified, evidence)`. `ActionExecutor.postVerify` 를 `PostVerifyOutcome` 으로 바꿈(관측 못 하면 `ok=true, verified=false` · `evidence = 동작증거+postverify:*`). `AgentController.observePostVerify` 가 최대 800ms(100ms 간격) 관측: `open_app`→대상 패키지 전경 · `type_text`→포커스된 편집 노드 텍스트 일치 · `key(home)`→홈 패키지(`resolveActivity`, 없으면 화면 변화로 대체) · `tap·long_press·swipe·back·recents`→동작 전후 화면 지문 변화. `AgentAccessibilityService.uiDigest()`·`focusedEditableSnapshot()` · `NodeSnapshot` 에 `viewId·windowId·isChecked·isSelected·isFocused` 추가 · 매니фе스트 `<queries>` 에 HOME 인텐트 추가.
- **테스트**: `PostVerifyPolicyTest` 10 · `ActionExecutorTest` — `postVerifyOutcomeFalseKeepsOkTrueButVerifiedFalse` · `postVerifyIsCalledAfterPerformAndExceptionCountsAsUnverified` · `failedPerformIsNeverVerifiedEvenIfPostVerifySaysTrue`.

### A06 [P1] 재검사 시 이전 대상과 현재 대상의 동일성을 확인하지 않음
- **미해소**: 재확인은 일반 가드만 다시 보고 준비 때 겨냥한 창·노드·경계·회전을 비교하지 않았다. 활성 루트가 비면 `foregroundPackage` 가 이전 값으로 남았다.
- **수정**: 새 순수 정책 `engine/TargetIdentity.kt` — `TargetIdentity(kind, foregroundPackage, windowId, rotation, screenW/H, node, endNode, focusedNode, sourceIndex, sourceText)` · `capture(...)` · `matches(prepared, current)`(전경 null·창·회전·화면 크기·노드 식별(패키지·클래스·리소스 id·경계·텍스트 해시)·스와이프 끝점·`type_text` 포커스 노드). `PreparedAction.identity` 를 `buildPrepared` 에서 캡처(`tap_node` 는 고른 노드 + 다시 해석할 index/text). `runExternalAction.recheck` 가 `targetStillSame(svc, prepared)` 로 다시 해석해 다르면 **`StopReason.TARGET_CHANGED`**(`4004 target_changed`) 로 취소. `AgentAccessibilityService.refreshWindows` 는 활성 루트가 없으면 전경을 null 로 둔다.
- **테스트**: `TargetIdentityPolicyTest` 15(좌표 탭·노드 변경·텍스트·리소스 id·회전·창·전경 불명·`tap_node` 재해석·`type_text` 포커스 이동·스와이프 양끝·key/open_app).

### A09 [P1] 재연결 전후 동작 결과와 상태 콜백이 섞임
- **미해소**: 응답을 지금 열려 있는 소켓(`wss?.send`)으로 보내고, 수신 때 본 소켓 신원을 Main 작업으로 넘기지 않았다. 소켓·타이머 변경이 여러 스레드에서 경합했다.
- **수정**: `core/LinkEpoch.kt` — `ConnectionEpochPolicy(isCurrent·shouldApplyState·maySend)` · `LinkEpochTracker`(openNew·markAuthed·markClosed·isAuthed·maySend). `net/ReverseWssClient.kt` 를 **단일 actor**(전용 단일 스레드)로 재구성: 모든 공개 메서드·소켓 콜백을 actor 로 직렬화, 소켓을 열 때마다 새 세대 발급, `onFrame(epoch, text)`·`onState(state, epoch)`·`send(text, expectedEpoch)`(그 세대의 소켓으로만 — 세대 불일치면 false). `AgentController.handleFrame(epoch, text)` 가 진입·실행 직전에 세대 확인, `reply(epoch, resp)` 로 응답. 승인 작업도 요청 세대를 보관해 최종 응답을 그 세대 소켓으로만 보낸다. `onWssState` 는 오래된 세대 상태를 무시.
- **테스트**: `LinkEpochPolicyTest` 3 · `LinkEpochTrackerTest` 3(재연결 시 옛 세대 인증·전송 무효 · 늦은 옛 콜백 무시 · 세대 단조 증가).

### A12 [P1] 승인 요청과 최종 결과가 같은 RPC ID 를 두 번 사용
- **미해소**: `confirm_needed` 오류로 대기자가 제거된 뒤 승인 결과는 같은 id 로 보내져 버려졌고, 취소·만료는 기록되지 않았다.
- **수정**: `core/ConfirmOperationPolicy.kt` — `pendingResult(operationId, commandId, method, expiresAtMs)` (`pending=true` · `state=pending_confirm` · `operation_id`) · `finalResult(operationId, commandId, state, ok, verified, evidence, error)` · `FinalState(executed·rejected·cancelled·expired·stopped·failed)` · `newOperationId(hex)`(`op-…`). `AgentController`: `pendingConfirmOperation` 를 CONFIRM 진입 때 만들고, 민감 동작 응답은 `Protocol.ok(id, pendingResult)` **한 번**. 승인 성공 뒤 `deliverApprovedOutcome` 이 `operation_id` 를 id 로 최종 응답 전송(실행 실패·STOP 은 state 매핑) · 거부·취소·만료(60초 감시)·STOP·화면 꺼짐·OFF·teardown·내부 오류도 `finishPendingOperation(state)` 로 최종 상태 기록. 브리지: `pending_operation_of`·`record_phone_reply`·`observe_phone_reply`·`operation_status`(90초 TTL→expired)·`GET /operation?id=…`. 실행기: `pending_confirm` 응답은 `confirm_needed` 로 종료 1 + `operation_id` 출력, `--operation <id>` 조회(`evaluate_operation` — 0 성공 · 3 확인 중 · 1 실패).
- **테스트**: `ConfirmOperationPolicyTest` 6 · 브리지 `BridgeA12ConfirmOperationTest` 7 · 실행기 `ConfirmOperationExecTest` 5.

### A15 [P1] 페어링 저장 실패가 UI 예외 또는 부분 저장으로 남음
- **미해소**: 토큰·코드·설정을 따로 암호화·저장했고, 설정 암호화 실패는 캐시 갱신 뒤 묵살됐다.
- **수정**: `core/PairingCommitPolicy.kt`(candidate·isComplete·cleared) · `AppSettings` 에 `pairTokenEnc·pendingPairCodeEnc·pendingPairCodeExp·pairVerified` 추가(기존 설정 JSON 은 기본값으로 호환) · `core/SettingsStore.kt` 는 `SecretVault`·read·write 경계로 원자 저장(`save` — 암호화+단일 키 `commit()` 성공일 때만 캐시·리스너 갱신, 실패 시 아무것도 바꾸지 않음) · `security/KeystoreVault` 가 `SecretVault` 구현. `pairFromQr`: 암호문 생성→왕복 확인→`isComplete`→`save`, 실패는 `PairingValidation.SAVE_FAILED`(UI 재시도 문구 · 이전 페어링 보존). v0.1.7 이하 `phone_agent_pairing` prefs 는 첫 기동에 `migrateLegacyPairing()` 으로 옮기고 성공 때만 옛 키 삭제. `unpair` 는 `PairingCommitPolicy.cleared` 로 단일 저장.
- **테스트**: `SettingsStoreTest` 10(원자 저장·암호화 실패·쓰기 실패·update 실패·리스너·페어링 후보 단일 레코드·불완전 거부·해제·손상 레코드 기본값).

### A16 [P1] FGS 기동 실패를 숨긴 채 연결을 계속함
- **미해소**: `AgentForegroundService.start` 가 `startForegroundService()` 예외를 버렸고 `startForeground()` 승격은 확인하지 않았다.
- **수정**: `core/ForegroundStartPolicy.kt`(`shouldRollback`·`shouldConnectAfterPromotion`·`shouldRollbackOnTimeout`·`START_TIMEOUT_MS=3000`·`FGS_FAILED_MESSAGE`). `AgentForegroundService.start(): Boolean` · `onStartCommand` 가 `startForeground` 를 `runCatching` 으로 감싸 성공 시 `controller.onForegroundServiceStarted()`, 실패 시 `onForegroundServiceFailed()` + `stopSelf()`. `AgentController.resumeSession` 이 접수 실패 시 즉시 false(오류 문구), 접수 성공 시 `armForegroundStartWatch` → 승격 이벤트가 와야 `connectWss()`, 3초 초과는 `abortSessionToOff()`.
- **테스트**: `ForegroundStartPolicyTest` 4.

### A17 [P1] 스크린샷·제스처 콜백 누락 시 무기한 동작 중
- **미해소**: `takeScreenshot`·`dispatchGesture` 콜백을 기한 없이 기다려 busy 고착.
- **수정**: `core/CallbackTimeoutPolicy.kt`(`SCREENSHOT_TIMEOUT_MS=2000`·`gestureTimeoutMs = 길이 + 1500`). `Screenshotter.probeSecureSignal/captureOnce` 를 `withTimeoutOrNull` 로 감싸 기한 초과 시 false/null · `AccessibilityBackend.dispatch(strokes, gestureDurationMs)` 는 기한 초과 시 `gesture_timeout`(결과 불명) · 예외도 `dispatch_failed` 로 정리 · 늦은 콜백은 `cont.isActive` 로 무시.
- **테스트**: `CallbackTimeoutPolicyTest` 3.

### 집계 · 릴리스
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **291 tests, 0 failed, 0 skipped** (v0.1.7 238 + 53) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **53 tests OK** (46 + 7) |
| `python3 -m unittest discover -s exec/tests` | **28 tests OK** (23 + 5) |
| debug APK `aapt2` | `versionCode 9` · `versionName 0.1.8` · `SYSTEM_ALERT_WINDOW` 없음(이전과 동일 권한) |
| Actions | `build-phone-agent` run `51827140315` **success**(verify + release) · `android-build` `51827140322`(v0.1.8)·`51827134413`(main) success |
| GitHub Release | `phone-agent-v0.1.8.apk` **4,420,659 B** · sha256 **`3c6b3eb57ebca1bec3db08f9ef50ce9c98d21eb4b6227639b5237d9720ca9299`** (SHA256SUMS.txt 일치 · GitHub 다운로드 실측 일치) |
| 서명 검증 | `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme **v2** · 인증서 SHA-256 `4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8`(v0.1.1 과 동일 전용 키) |
| `/phone-agent/` 배포 | deployment **`https://e36ddfd2.ai-chatroom-download.pages.dev`** · 라이브 `version.json` `0.1.8 · code 9 · released · tag v0.1.8 · sha256 3c6b3eb5…9299 · size 4,420,659` · 페이지에 v0.1.8 안내 문구 확인 |
| 루트 `/version.json`(피클과 아이들) | sha256 `2982e2220a55e10e1bb01aa07549cb786a88421bb66865c71d7f129c27f103c2` 배포 전·후 동일 · 루트 25과일 바이트 동일(mismatch 0 · missing 1 = `_headers`) |
| 백업 | `work/phone-agent-download-site/backups/_headers.bak-20261226-031806` · `version.json.bak-20261226-031806` |

## v0.1.7 — 교차 감사 P0 A01~A03 + 핵심 P1 A07·A08·A13·A14·A18·A19·A10 (2026-12-26 · 서명 배포)

`work/dual-app-bug-hunt-2026-12-26/GPT_B_CODEX_AUDIT.md`(90건 교차 감사 · **v0.1.5 기준**)를 v0.1.6(`fa2403b`) 소스와 **항목별 대조**해 미해소분만 수정. `versionCode 8` · `versionName 0.1.7`. 항목별 대조표는 `work/phone-agent-v017-cgp-fix-2026-12-26/REPORT.md`.

### A01 [P0] OFF·페어링 해제·화면 꺼짐·잠금 뒤 대기하던 입력이 실행되지 않는다
- **미해소 부분**: v0.1.6 PA-5 가 OFF·unpair 때 세대를 무효화했지만, (a) 화면 꺼짐·잠금은 세대를 무효화하지 않았고 (b) 재검사(`recheck` — 스크린샷 확인 캡처, suspend)가 돌아온 뒤에는 `killSwitch.isCurrent` 만 봤다 → 재검사 도중 꺼짐·잠금·상태 전이가 나면 그대로 `perform()`. `teardownSession` 경로도 세션 종료 후 잔여 대기를 정리하지 않는다.
- **수정**: `core/DispatchGate.kt`(순수) `decide(generationCurrent, state, serviceSame, screenInteractive, keyguardLocked, previewVisible): StopReason?` — 하나라도 어긋나면 거부 사유. `core/SessionEndPolicy.abortInFlight(killSwitch) = cancelRunning()`(세대만 올림 · stopped 는 안 세움 → 화면이 돌아오면 다시 받는다). `AgentController.onScreenOff()` · `onScreenOn()` 의 LOCK 분기에서 `abortInFlight`. `ActionExecutor.run(preview, recheck, postVerify, beforeDispatch)` — 재확인 뒤 **최종 관문**: `beforeDispatch()` → 살아 있으면 다시 `isCurrent` → 통과했을 때만 `perform()`.
- **테스트**: `DispatchGateTest` 8 · `SessionEndPolicyTest.screenOffOrLockAbortsInFlightWithoutStoppingSession` · `ActionExecutorTest.generationInvalidatedDuringRecheckAbortsBeforeDispatch` · `beforeDispatchGateDenialExecutesNothing` · `beforeDispatchGateRunsAfterRecheckAndBeforeActing`.

### A02 [P0] STOP 창 부착 실패가 ON 을 막지 않음
- **미해소**: `StopWindowController.show()` 가 Unit 반환(addView 실패·planner null·서비스 해제 중 조용히 반환), `resumeSession()` 이 결과와 무관하게 `connectWss()`.
- **수정**: `show(): Boolean`(attached). `core/SessionStartPolicy.kt`(순수) `mayKeepSessionOn(stopWindowAttached, serviceUsable)` · `STOP_WINDOW_FAILED_MESSAGE`. `AgentController.resumeSession(): Boolean` — STOP 창이 **실제로 붙었을 때만** FGS·WSS 개시. 실패면 `abortSessionToOff()`(세대 무효화 · PHONE_TURN_OFF · teardown · agentOn=false) + `lastTurnOnError` → `HomeScreen` 이 그 문구 표시. `StopButtonView.onUnexpectedDetach`(스스로 제거 중이 아닐 때) → `onStopWindowLost()` → `stopAll(notifyIsland=false)`.
- **테스트**: `SessionStartPolicyTest` 3.

### A03 [P0] 미리보기 표시 실패·첫 프레임 지연을 성공으로 처리
- **미해소**: `show()` 는 addView 직후 true(부착 실패는 PA-4 로 false 처리됨) · `GlassOverlayView.startedAt = start() 시각` · `ActionExecutor.leadStart = preview() 반환 시각` → **첫 프레임이 늦게 그려지면 선행 노출이 250ms 보다 짧아졌다**. 커밋 시각·타임아웃 없음.
- **수정**: `core/PreviewLeadPolicy.kt`(순수) — `COMMIT_TIMEOUT_MS=500` · `isAcceptableCommit(commitAt, requestedAt)` · `recheckAt/dispatchAt(commit)` · `leadSatisfied(commit, now)` · `WINDOW_HOLD_MS=1000`. `GlassOverlayView`: 첫 Choreographer 프레임 콜백에서 `startedAt = SystemClock.uptimeMillis()`(커밋 시각) · `onCommitted` · `awaitFirstFrameCommit()`. `GlassOverlayController.showAndAwaitCommit(): Long?` — 부착 + 커밋 대기(`withTimeoutOrNull`), 실패·타임아웃이면 창 정리 후 null. 페이드아웃 완료 뒤 `WINDOW_HOLD_MS` 동안 창 유지(재확인 뒤 「표시 유지」 확인용) · `runExternalAction` 종료 시 `glass?.hide()`. `ActionExecutor`: `preview: suspend () -> Long?`(커밋 시각) — `leadStart = commitAt`, `RECONFIRM_AT_MS(270)`·`LEAD_TIME_MS(250)`·`POST_VERIFY_AT_MS(650)` 모두 커밋 기준, 무효 커밋은 `preview_failed`(탭 0). 시계·대기 주입(`now`, `sleeper`)으로 시간 조건 결정적 검증.
- **테스트**: `PreviewLeadPolicyTest` 5 · `ActionExecutorTest` — `lateFirstFrameCommitBeyondTimeoutNeverExecutesGesture` · `commitBeforeRequestOrZeroIsRejected` · `leadTimeIsMeasuredFromCommitNotFromRequest` · `recheckIsScheduledFromCommitTime`.

### A07 [P1] 이전 동작의 STOP 복귀 예약이 다음 이동 대기를 끊음(PREVIEW 고착)
- **미해소**: `returnRunnable`(1.5s 뒤 기본 위치 복귀)을 `moveTo` 가 취소하지 않고, `moveGeneration` 이 올라간 옛 이동의 `onAnimationEnd` 가 안 불려 `suspendUntilMoved` 가 영원히 대기 → busy 고착. `hide()`·교체·타임아웃도 없음.
- **수정**: `core/StopMovePolicy.kt` — `PendingMoveAwaiter`(대기 콜백을 정확히 한 번만 깨움 · 새 대기·supersede 는 이전 대기를 false 로) · `waitTimeoutMs(animateMs)=animateMs+400`. `StopWindowController.moveTo`: `cancelReturnToDefault()` → `moveAwaiter.supersede()` → `onEnd(Boolean)`. `hide()` 도 `supersede()`. `AgentController.suspendUntilMoved(): Boolean`(`withTimeoutOrNull`) → 미도착이면 preview null(탭 0).
- **테스트**: `StopMovePolicyTest` 6.

### A08 [P1] 잠금 해제 전후 재개 — 잔여 부분
- v0.1.6 PA-3 로 `onScreenOn` 순서는 해소. **남은 문제**: `onUserPresent()` 가 상태가 ARMED 이기만 하면 매번 `resumeSession()` → 잠금 없이 SCREEN_ON 에서 이미 재개된 세션을 해제 브로드캐스트 때 다시 연결.
- **수정**: `core/UserPresentPolicy.kt` `shouldResume(before, after) = before==PAUSED_LOCKED && after==ARMED`. `onUserPresent()` 가 `before` 를 캐쳐 후 한 번만 재개(재개 실패 시 A02 롤백).
- **테스트**: `UserPresentPolicyTest` 4.

### A13 [P1] 승인 후 실행 경로만 예외 복구 없음
- `approveConfirm` 의 `scope.launch { runExternalAction(action) }` 를 `try/catch`(CancellationException 재전파 · 그 외 `recoverAfterInternalError()` + `INTERNAL_ERROR` 응답)로 감쌌다 — 일반 경로(`handleFrame` 의 runCatching)와 같은 수준.

### A14 [P1] README 순서로 발급한 페어 코드가 서버에 전달되지 않음
- 브리지 `POST /pairing/new`(루프백 + 로컬 토큰): 실행 중인 `BridgeCore.new_pair_code()` 로 `uri·code·fingerprint·expires_at·ttl_seconds` 반환. `--print-pairing` 은 `[SAMPLE ONLY]` 를 stderr 로 내고 종료 2. `bridge/README.md` 순서 수정(서버 먼저 → 시작 출력 또는 `/pairing/new`).
- 앱: `core/PairingStatusPolicy.kt` — `UNPAIRED·AWAITING_VERIFY·VERIFIED·CODE_EXPIRED` · 라벨. `AgentController.pairingStatus()`(AUTHENTICATED 시 `pair_verified_v1=true` · 재페어링 시 false · unpair 시 삭제). `HomeScreen`·`SettingsTabScreen`·`PermissionsWizardScreen` 표시 교체.
- **테스트**: 브리지 `BridgeA14PairingEndpointTest` 3 · `PairingStatusPolicyTest` 5.

### A18 [P1] 브리지가 이전 연결을 실제로 확인하지 않고 교체
- **수정**: `MinimalWebSocket.on_pong` (pong 0xA 수집 — 이전엔 `continue` 로 버림) · `BridgeCore.record_pong`(현재·생존 세션의 pong 만 · `last_seen`/`last_pong_at`/`pending_pings` discards · 탐침 future 해소) · `_heartbeat_loop` — 토큰 ping → `PONG_TIMEOUT_SECONDS(10s)` 안에 그 토큰 pong 없으면 세션 무효화 + `4001 pong_timeout` · `_probe_session_alive` — 새 hello 가 같은 기기면 옛 소켓에 `probe-…` ping → `RECONNECT_PROBE_TIMEOUT_SECONDS(2s)` pong 이 와야 `old_session_alive` · 교체 시 `_retire_old_session`(옛 소켓 `4001 replaced` · 옛 대기자 `fail_pending_for_session` → `RPC_ERR_RESULT_UNKNOWN` → HTTP 504) · 옛 수신 루프는 `core.session is not session` 이면 응답 전달 없이 종료.
- **테스트**: `BridgeA18HeartbeatTest` 3 · `BridgeA18ReconnectProbeTest` 3 (pong 응답 → `old_session_alive` 거부 · 무응답 → 교체+옛 소켓 close · 교체 시 대기자 504 result_unknown).

### A10 [P1] 동일 ID의 비대기 요청이 기존 대기자를 제거
- `has_pending(id)` · `cancel_wait(id, fut=None)` — fut 를 주면 그 Future 가 아직 주인일 때만 제거. `_handle_http`: `wait_seconds=0` 이고 같은 id 대기자가 있으면 **409 duplicate_id**(전송하지 않는다) · 실패·타임아웃 정리는 자기 Future 만 · `fail_wait`/`deliver_phone_reply` 는 소유자 맵도 정리.
- **테스트**: `BridgeWaiterOwnershipTest` · `BridgeA10HttpTest` 2.

### A19 [P1] 실행기 종료 코드가 동작 실패도 성공으로 표시
- `evaluate_response(status, parsed, expected_id, require_verified)`(순수) + `post_envelope` 분리. 202=접수 · 200=id 일치·오류 없음·`result.ok is True`(+`VERIFY_REQUIRED_METHODS` 는 `verified is True`) → 종료 0, 아니면 1. 출력에 `ok`·`detail` 추가.
- **테스트**: `EvaluateResponseTest` 5 · `MainExitCodeTest` 6.

### v0.1.7 감사 항목별 대조(요약 — 상세는 REPORT.md)
| 항목 | v0.1.6 상태 | v0.1.7 |
|---|---|---|
| A01·A02·A03 (P0) | 미해소 | **수정** |
| A04 | PA-1·PA-2 로 해소 | 이미 해소(변경 없음) |
| A05 | 미해소 | 미수정(관찰 조건 정의 필요 — 남은 P1) |
| A06 | 미해소 | 미수정(대상 동일성 지문 — 남은 P1) |
| A07 | 미해소 | **수정** |
| A08 | PA-3 로 일부 해소 | **잔여(중복 재연결) 수정** |
| A09 | 미해소 | 미수정(연결 세대 actor — 남은 P1) |
| A10 | 미해소 | **수정** |
| A11 | PA-b1 로 대부분 해소(202 접수 구분은 별건) | 변경 없음 |
| A12 | 미해소 | 미수정(프로토콜 이중 ID — 남은 P1) |
| A13 | 미해소 | **수정** |
| A14 | 미해소 | **수정** |
| A15·A16·A17 | 미해소 | 미수정(남은 P1) |
| A18 | 미해소 | **수정** |
| A19 | 미해소 | **수정** |
| A20~A38 (P2) | — | 이번 범위 아님 |

### v0.1.7 검증 결과
| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **238 tests, 0 failed, 0 skipped** (v0.1.6 199 + 39: ActionExecutor +7 · DispatchGate 8 · PreviewLeadPolicy 5 · SessionEndPolicy +1 · SessionStartPolicy 3 · StopMovePolicy 6 · UserPresentPolicy 4 · PairingStatusPolicy 5) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **46 tests OK** (34 + 12) |
| `python3 -m unittest discover -s exec/tests` | **23 tests OK** (12 + 11) |
| `verify_blocked_config.py` · `validate_workflows.py` | OK — 차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 |
| debug APK `aapt2` | versionCode 8 / 0.1.7 · 권한 v0.1.5 와 동일(SYSTEM_ALERT_WINDOW 없음) |
| CI `build-phone-agent` `51822084885` (v0.1.7) | success — verify(238 Kotlin · 46 브리지 · 23 실행기 · debug APK) + release(서명 R8 빌드) |
| GitHub Release | `phone-agent-v0.1.7.apk` 4,404,239 B · sha256 `650d3c672762731c293b2d8826a057be18d6be7bc58d688ec1237e32eee148d5` · apksigner v2 Verifies(인증서 `4055d388…6fa8`) · versionCode 8 / 0.1.7 |
| `/phone-agent/` 라이브 | `0.1.7 · code 8 · released` · deployment `54738d5a.ai-chatroom-download.pages.dev` · 루트 `/version.json` sha256 `2982e222…03c2` 무변동 |
| 실기기 SM_S928N | **미실시** — 오프라인(연결 불가). 재연결 시 `install -r`(동일 키) → ON → tap 1회 → OFF 직후 대기 입력 0건 확인 |

## v0.1.6 — 핫픽스 PA-1~PA-6·PA-b1 (CONFIRM 고착·승인 지문·잠금화면 화면유지·시각화 불변식·세대 무효화·관찰 활동·브리지 send 예외) (2026-12-26 · 서명 배포)

`work/dual-app-bug-hunt-2026-12-26/REPORT.md` 에서 확정된 `폰-에이전트-앱` 결함 7건을 전부 수정한 릴리스. `versionCode 7` · `versionName 0.1.6`. **SM_S928N 은 이 작업 환경에서 오프라인(`192.168.219.101:43125` 연결 불가)이라 실기기 `install -r`·QA 는 하지 못했고 빌드·CI·배포까지 검증했다.**

### PA-1 [P1] CONFIRM 무기한 고착 + FLAG_KEEP_SCREEN_ON 계속 켜짐
- `core/ConfirmWatchPolicy.kt`(순수): `watchDelayMs() = CONFIRM_TTL_MS(60초) + GRACE_MS(250ms)` · `shouldResolveOnTimeout(state, approvalStillPending)` = `state == CONFIRM && !approvalStillPending`.
- `AgentController`: CONFIRM 진입(`executePrepared`) 직후 `armConfirmWatch()` — 깨어난 시점에 아직 CONFIRM 이고 승인 항목이 만료·소진됐으면 `resolveConfirmToArmed()`(`CONFIRM_RESOLVED` → ARMED + `notifyState()` → `applyKeepScreenOn()`). `approveConfirm` 의 `!ok` 분기·`challenge == null` 분기·`cancelConfirm` 모두 같은 `resolveConfirmToArmed()` 로 통일(고착 없음). 감시 취소: 취소·승인·STOP·OFF(teardownSession)·화면 꺼짐·내부 오류 복구.
- `AgentStateMachine`: `isIdleTimeoutDue` 에 **CONFIRM 포함** · `IDLE_TIMEOUT` 이벤트도 CONFIRM → OFF(감시가 유실돼도 최소 유휴 시간 뒤 OFF).
- 테스트 `ConfirmWatchPolicyTest` 5 — `CONFIRM → 60초 → CONFIRM_RESOLVED → ARMED`(+ 이후 명령 수락) · 승인 실패(`approveOnDevice(false)`) → ARMED · CONFIRM 중 화면 꺼짐 → ARMED_SCREEN_OFF(`shouldHold=false`) · CONFIRM 포함 유휴 타임아웃 → OFF.
- ※ 설계 메모: TTL 만료 후 복귀하는 ARMED 는 v0.1.5 결정(“에이전트 ON·활성 작동 중 화면 켜짐 유지”)대로 계속 화면을 유지한다(실기기 실측 `mHoldScreenWindow=phoneagent` 와 같은 상태). 고착 해소 후에는 정상 ARMED 상태이며, OFF·STOP·잠금·화면 꺼짐에서는 즉시 해제된다.

### PA-2 [P1] CONFIRM 승인 지문이 생체인증·자기 앱 전환 순간 바뀌어 승인 실패
- `core/ConfirmScreenPolicy.kt`(순수): 지문에서 **자기 앱(`context.packageName`) · 시스템 대화상자** 패키지(`android` · `com.android.systemui` · `com.samsung.android.biometrics.app`)를 제외하고 `fg|정렬·중복제거 앱 창 패키지`만 남긴다(휘발성 `windowId` 제외). 승인 시점 조건 = 잠금 아님(`keyguardLocked`) · 화면 켜짐(`screenInteractive`) · 지문 동일 · 대상 패키지가 여전히 대상 화면에 존재.
- `AgentController.currentScreenFingerprint()` → `ConfirmScreenPolicy.fingerprint(...)` · `approveConfirm()` → `matchesAtApproval(...)` 실패 시 절대 일치할 수 없는 센티널을 넘겨 게이트가 거부·폐기하게 하고 **`CONFIRM_RESOLVED` 로 안전 복구**.
- `MainActivity`: CONFIRM 상태가 되면 어느 탭에 있었든 홈 탭(HomeScreen 의 BiometricPrompt)으로 전환.
- 테스트 `ConfirmScreenPolicyTest` 4 — 카카오톡 앞에 자기 앱+BiometricPrompt(시스템 대화상자)가 떠도 승인 일치 · 다른 앱 전환/잠금/화면 꺼짐/대상 소실/빈 지문 → 거부 · 시스템 대화상자 대상은 지문 일치로 판단.

### PA-3 [P2] 잠금화면에서 화면 켜짐 시 ARMED 로 남아 FLAG_KEEP_SCREEN_ON 유지
- `core/ScreenOnPolicy.kt`(순수): `afterScreenOn(state, keyguardLocked)` — **잠금을 `state == ARMED` 보다 먼저** 판정(`LOCK` · `RESUME` · `NONE`). `AgentController.onScreenOn()` 이 이 정책대로 LOCKED 를 먼저 보내 PAUSED_LOCKED 로 내리고 `notifyState()` 로 keep-screen-on 을 즉시 해제한다.
- 테스트 `ScreenOnPolicyTest` 3 — ARMED+잠금 → LOCK · ARMED+해제 → RESUME · 화면 꺼짐→켜짐(잠금) → PAUSED_LOCKED + `shouldHold=false`.

### PA-4 [P2] preview 람다가 항상 true — “시각화 못 하면 탭 안 함” 불변식 미강제
- `GlassOverlayController.show(...): Boolean` — `addWindow()` 실패 시 false. `AgentController` preview 람다가 `glass?.show(...) ?: false` 를 그대로 반환 → `ActionExecutor` 가 `preview_failed` 로 중단.
- 테스트 `ActionExecutorTest.previewFailureNeverExecutesGesture` — preview=false 면 제스처 0 · `preview_failed` · 세대는 유지(STOP 아님).

### PA-5 [P2] `setAgentOn(false)`·`unpair()` 가 진행 중 killSwitch 세대를 무효화하지 않음
- `core/SessionEndPolicy.kt`(순수): `invalidateInFlight(killSwitch) = killSwitch.stop()` — STOP(`stopAll`)과 같은 무효화 규칙. `setAgentOn(false)` · `unpair()` 진입부에서 호출.
- 테스트 `SessionEndPolicyTest` — 진행 세대 무효화 · `beginAction()` null · 폰 ON `rearm` 후 새 세대 발급.

### PA-6 [P2] tree/screenshot/status 조회 시 markActivity 없음(관찰 중 자동 OFF)
- `core/ObservationActivity.kt`(순수): `METHODS = {tree, screenshot, status}`. `AgentController.handleRequest` — `status` 분기와 상태 게이트 통과 직후(tree/screenshot) `stateMachine.markActivity()`.
- 테스트 `ObservationActivityTest` 2 — 메서드 집합 · 14분에 tree 조회 후 15분 시점에도 자동 OFF 아님(마지막 관찰+15분에 OFF).

### PA-b1 [P2] 브리지 `ws.send_text` fire-and-forget 예외 미수집
- `ActiveSession.send` 가 sender 반환값을 그대로 돌려주고, `BridgeCore.submit_command` 가 awaitable(`asyncio.Future`)이면 `_on_async_send_done` 콜백을 붙여 **예외 수집** → 세션 `alive=False` · 감사 `send_failed` · 대기자(`wait_seconds`)에게 즉시 `send_failed` 오류 응답(`fail_wait`) → HTTP **502 send_failed**.
- `_handle_ws` `sender_task`: 닫힘·프레임 상한(4MiB)은 호출 시점에 즉시 `ConnectionError`(→ 502 `send_failed`), `drain` 실패는 반환한 태스크의 콜백이 수집.
- 테스트 브리지 +3 — `test_http_wait_async_send_failure_returns_502_send_failed` · `BridgeAsyncSendFailureTest.test_async_send_exception_is_collected_without_waiter` · `test_sender_rejects_oversized_frame_synchronously`.

### v0.1.6 검증 결과

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **199 tests, 0 failed, 0 skipped** (v0.1.5 183 + 16: ConfirmWatch 5 · ConfirmScreen 4 · ScreenOn 3 · Observation 2 · SessionEnd 1 · ActionExecutor preview 실패 1) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **34 tests OK** (31 + 3) |
| `python3 -m unittest discover -s exec/tests` | **12 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK — 차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 |
| debug APK `aapt2` | versionCode 7 / 0.1.6 · 권한 v0.1.5 와 동일(SYSTEM_ALERT_WINDOW 없음) |
| **실기기 SM_S928N** | **미실시** — 작업 환경에서 `192.168.219.101:43125` 연결 불가(오프라인). 배포까지만 완료 |

## v0.1.5 — 치명 크래시 2건(F-A·F-B) 수정 · 화면 켜짐 유지 · 페어링 해제 (2026-12-26 · 서명 배포 · SM_S928N 실기기 재검증)

`SM_S928N` 실기기 QA(`DEVICE_QA_S928N_2026-12-25_NIGHT.md`)에서 확정된 치명 크래시 2건을 뿌리 뽑고, 혜성 님 00:05 지시(「에이전트가 백그라운드에서 작동할 땐 화면이 꺼지지 않게」)를 반영한 릴리스. `versionCode 6` · `versionName 0.1.5`.

### F-A — 자동 권한 온보딩 첫 실행 크래시 (`IllegalArgumentException: Can only use lower 16 bits for requestCode`)
- 원인: `MainActivity : FragmentActivity` 인데 `androidx.fragment` 직접 의존성이 없어 `biometric 1.1.0` 이 끌어온 **fragment 1.2.5** 사용. `activity 1.9.3` 의 `ActivityResultRegistry` requestCode ≥ 0x10000 → `FragmentActivity.validateRequestPermissionsRequestCode → checkForValidRequestCode` throw.
- 수정: `gradle/libs.versions.toml` → `fragment = "1.8.9"` · `androidx-fragment-ktx` · `app/build.gradle.kts` `implementation(libs.androidx.fragment.ktx)`. 1.8.9 AAR 바이트코드 확인: `FragmentActivity.validateRequestPermissionsRequestCode(int)` 가 **no-op(return)** → 원천 제거 · `debugRuntimeClasspath` 에서 `fragment 1.8.9` 로 승격 확인(biometric 의 `1.2.5 -> 1.8.9`).
- 실기기: `pm revoke POST_NOTIFICATIONS+CAMERA` → 첫 실행 **크래시 0** + 알림 대화상자 1개만 → 「허용」 → 그때 카메라 대화상자 → 「앱 사용 중에만 허용」 → 홈 자동 진입. 거부 시나리오·온보딩 카드 「필요」·뒤로=나중에 배너·배너 1탭 재실행도 PASS (`qa_v015/logs/fa_result.json` 13/13).

### F-B — onUnbind 크래시 (`BadTokenException: token … is not valid`)
- 원인: 접근성 서비스가 시스템에 의해 unbind 되는 순간 `onUnbind → onAccessibilityDisconnected → stopAll() → island.onActionEvent(STOPPED) → addView(TYPE_ACCESSIBILITY_OVERLAY)` → 토큰 무효로 `BadTokenException` → `ActivityThread.handleUnbindService` 가 `RuntimeException("Unable to unbind …")` 로 앱 사망.
- **unbind 유발자는 에이전트 ON 이 아니라 `uiautomator dump`(UiAutomation 이 다른 접근성 서비스를 일시 억제)** — dump 마다 `onUnbind→onDestroy→onServiceConnected` 반복을 logcat 으로 확인 · dump 없이 고정 좌표로 ON 하면 unbind 0. v0.1.4 실기기 크래시(23:45·23:46·23:47)도 「버튼을 찾으려 dump → 탭」 순간과 일치.
- 수정(방어적, 유발 원인 무관):
  - `AgentAccessibilityService`: `isUnbinding` · `isUsable()` · `disconnectReported` · `onServiceConnected/onUnbind/onDestroy` 로그 · `reportDisconnected` 를 `runCatching` 으로 감싸 onUnbind 밖으로 예외 금지.
  - `AgentController.onAccessibilityDisconnected()`: `island.markServiceLost()` → `stopAll(notifyIsland=false)` → `glass/island.releaseAll()` · `stopWindow.release()` → 참조 정리 · `notifyState()`. `stopAll(notifyIsland: Boolean = true)` — `notifyIsland=false`(서비스 해제 경로)에서는 STOP 알약 창을 새로 addView 하지 않고 `hideImmediately()` 만.
  - `IslandOverlayController`: `windowAddAllowed` 가드 · `addWindow()` try/catch(BadTokenException 등 → 앱 생존·아일랜드만 닫기) · `updateHeight` `updateViewLayout` runCatching · `onActionEvent/ensureGeometry` 가드 · `releaseAll/markServiceLost`.
  - `StopWindowController`: `show()` addView try/catch + `isUsable()` 가드 · `refreshGeometry/moveTo` updateViewLayout runCatching · `release()`.
  - `GlassOverlayController`: `addWindow()` Boolean + try/catch · `isUsable()` 가드.
  - `overlay/ServiceLossGuard.kt`(순수 로직) + `ServiceLossGuardTest` +4.
- 실기기: ON→AUTHENTICATED · STOP 버튼 · 가로 회전(Chrome+user_rotation 1 → mRotation=1, STOP `[2850,1170][3060,1380]`) · 원격 stop(200 stopped ack) · **ON 중 접근성 서비스 해제(unbind) → 크래시 0 · pid 동일 · 오버레이/hold-screen 해제 · 로그 기록** · 재등록 → Bound services 복구 (`qa_v015/logs/fb2_result.json`).

### 화면 켜짐 유지 — 「에이전트가 백그라운드에서 작동할 땐 화면이 꺼지지 않게」
- `core/KeepScreenOnPolicy.kt`(순수 로직): 활성 작동(ARMED · PREVIEW · ACTING · VERIFYING · CONFIRM)만 hold · OFF/STOPPED/ARMED_SCREEN_OFF/PAUSED_LOCKED/`serviceUsable=false` → 해제 · `withFlag` · `shouldChange`.
- `StopWindowController.setKeepScreenOn()`: STOP 오버레이 창(`TYPE_ACCESSIBILITY_OVERLAY`) `LayoutParams.flags` 에 `FLAG_KEEP_SCREEN_ON`(0x80) 토글 — `isAttachedToWindow` + try/catch, 첫 레이아웃 전엔 `post` 재시도. 창 `removeViewImmediate` 시 자동 해제. 별도 권한 없음.
- `AgentController.notifyState()` → `applyKeepScreenOn()` — 모든 상태 전이에서 동기화.
- 실기기: ON(전경) `fl=0x1000188` + `mHoldScreenWindow=Window{…phoneagent}` · **홈(백그라운드)에서도 유지** · STOP/원격 stop/unbind/OFF → `mHoldScreenWindow=null`·`fl` 0x80 제거 · `KeepScreenOnPolicyTest` +6.

### 페어링 해제(초기화)·버전
- `AgentController.unpair()` — 지문 고정·페어 토큰·1회용 페어 코드 삭제, 호스트/포트 기본값 원복, ON 이면 OFF. 허용 앱·테마·설정은 유지.
- `SettingsTabScreen` 「페어링 해제 (초기화)」 버튼(`onPairedChanged` 콜백) · `MainActivity` 연결. 실기기: 해제 → 「페어링: 미완료」 → 브리지 resetpair(새 1회용 코드) → 제어/보안 탭 QR 문자열 붙여넣기 → **재페어링 → ON → connected=true**.

### v0.1.5 검증 결과

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **183 tests, 0 failed, 0 skipped** (v0.1.4 후속 173 + ServiceLossGuard 4 + KeepScreenOnPolicy 6) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 78 |
| `python3 -m unittest discover -s bridge/tests` | **31 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **12 tests OK** |
| `verify_blocked_config.py` · `validate_workflows.py` | OK — 차단 42 · 하드 8 · 키워드 14 · 워크플로 2개 |
| debug APK `aapt2` | versionCode 6 / 0.1.5 · 권한 v0.1.4 와 동일(SYSTEM_ALERT_WINDOW 없음) |
| **실기기 SM_S928N** | `install -r` Success · firstInstallTime 유지 · F-A 13/13 PASS · F-B·화면유지·unbind·재페어링 PASS · 크래시 0 — `work/phone-agent-audit-2026-12-25-eve/DEVICE_QA_S928N_v0.1.5_2026-12-26.md` |

> 실기기 QA 주의: `uiautomator dump`(UiAutomation)는 다른 접근성 서비스를 일시 억제한다 → **에이전트 ON 구간에서는 dump 를 쓰지 말고** 고정 좌표·`dumpsys window`·브리지 `/status` 로 판정한다(qa_v015_FB2.py).

## v0.1.4 후속 — 정밀 검수·보강 (2026-12-25 저녁 · main 커밋 · **미배포** — v0.1.5 빌드 없음)

`main` 의 v0.1.4(`b900040`/`877905c`) 위에 실기기 없이 할 수 있는 전수 검수에서 찾은 결함·테스트 공백을 보강했다. 치명 결함이 아니어서 **새 태그·Release·`/phone-agent/` 재배포는 하지 않았다** — 라이브 `/phone-agent/` 는 v0.1.4 그대로이며 아래 변경은 다음 릴리스에 포함된다. 감사 보고서: `work/phone-agent-audit-2026-12-25-eve/AUDIT_REPORT.md`.

### 보강 내역
- **설정 「자동 OFF」(5/15/30/60분) 미적용 결함**: `AgentStateMachine.isIdleTimeoutDue` 가 상수 15분(`Guardrails.AUTO_OFF_IDLE_MS`)만 쓰고 `AppSettings.autoOffMinutes` 를 무시했다 → `idleMs` 파라미터 추가, `AgentController` 가 `settingsStore.get().autoOffMs` 를 넘긴다. 테스트 `AgentStateMachineTest.idleTimeoutUsesConfiguredWindowFromSettings`.
- **설정 「감사 로그 기록」 토글 미적용 결함**: `ActionExecutor` 가 토글과 무관하게 항상 감사 파일에 기록했다 → `auditEnabled: () -> Boolean` 주입(컨트롤러가 `settings.auditLogEnabled` 연결), false 면 쓰지 않는다. 테스트 `ActionExecutorTest`(신규 3: auditDisabledByToggleWritesNoFile · auditEnabledWritesWhitelistedEntry · stoppedGenerationNeverExecutesGesture).
- **요청 처리 중 예외 시 상태 고착**: `handleFrame` 이 `handleRequest` 예외를 잡아 INTERNAL_ERROR 만 돌려주고 상태기계를 되돌리지 않아 PREVIEW/ACTING/VERIFYING/CONFIRM 에 갇히면 이후 명령이 전부 busy 로 거부됐다 → `KillSwitch.cancelRunning()`(STOP 은 아님 — 세대만 올림) + `recoverAfterInternalError()`(승인 폐기 · BLOCKED 로 ARMED 복귀 · 유리판/아일랜드 정리). 테스트 `SecurityModelsTest.cancelRunningInvalidatesInFlightGenerationWithoutStopping`.
- **자동 온보딩 — pause 없이 끝나는 권한 결과 콜백**: 2회 거부('다시 묻지 않음') 등으로 대화상자 없이 곧바로 거부 콜백이 오면 `onPause/onResume` 이 없어 다음 단계로 넘어가지 않던 구멍 → 권한 결과 콜백에서도 `stepTick += 1`.
- **정리**: 미사용 `authSentAt` · `wssConnectedOnce` · `pendingConfirmEnvelope`/`dispatchConfirmed`/`pendingConfirmChallengeId` 제거, `onActionEvent` 의 중복 null 검사 제거.
- **브리지**: hello 프레임에 유효한 `id`(비지 않은 문자열 ≤128) 요구 — 없으면 close 4001 `bad_hello`(이전엔 응답 id 가 `"hello"`/null 이 되어 폰 `HelloAck` 이 인증을 못 알아봄) · 닫힌 소켓에 보내면 502 `send_failed` 로 세션 종료 · 같은 `id` 로 이미 `wait_seconds` 대기 중이면 409 `duplicate_id`(`begin_wait` 덮어쓰기 방지) · WS 프레임의 길이·마스크·페이로드 읽기 실패를 모두 `WebSocketClosed` 로 통일 · Windows 에서 `_chmod_600` 이 `icacls /inheritance:r /grant:r "<user>:F"` 로 ACL 을 좁힌다.
- **실행기(Windows 토큰 권한)**: Windows 의 `os.chmod` 는 읽기전용 속성만 바꿔 실측상 `st_mode` 가 0o666 그대로 → 기존 POSIX 모드 검사(0600)로는 **Windows 에서 항상 거부**됐다. `os.name == "nt"` 면 `icacls` DACL(현재 사용자·SYSTEM·Administrators 만)을 검사하고 아니면 거부(fail-closed). 실측: DESKTOP-PN4EJCQ(`wjsgp`) Python 3.14.7 — `%LOCALAPPDATA%` 기본 상속 ACL 통과 · `C:\pickle-work`(Users/Authenticated Users 포함) 거부 · `_chmod_600` 후 `DESKTOP-PN4EJCQ\wjsgp:(F)` 한 줄 → 통과. 기록 `work/phone-agent-audit-2026-12-25-eve/logs/win_acl_probe_out.txt`.

### v0.1.4 후속 검증 결과 (2026-12-25 저녁)

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **173 tests, 0 failed, 0 skipped** (v0.1.4 168 + 5) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 42 |
| `python3 -m unittest discover -s bridge/tests` | **31 tests OK** (18 + 13: Hardening 4 · 실제 HTTP API 6 · WS 흐름 3) |
| `python3 -m unittest discover -s exec/tests` | **12 tests OK** (9 + 3 Windows ACL) |
| `python3 scripts/verify_blocked_config.py` | OK — 차단 42 · 하드 8 · 키워드 14 |
| `python3 scripts/validate_workflows.py --dir .github/workflows` | OK — 워크플로 2개 · 액션 커밋 SHA 고정 |
| Windows 실측(exec ACL + bridge icacls) | `logs/win_acl_probe_out.txt` 4/4 기대대로 |

> 실기기 검증은 여전히 SM_S928N 오프라인으로 미실시 — 재연결 시 `work/phone-agent-audit-2026-12-25-eve/run_s928n_reconnect_qa.py`(1명령).

## v0.1.4 — 보강·검증·서명 배포 (2026-12-25 · 실기기 없이 가능한 단계)

### v0.1.4 코드 변경 (결함 수정 + 테스트)·versionCode 5 · versionName 0.1.4

**② 첫 실행 자동 권한 온보딩 (`core/PermissionOnboarding.kt` · `ui/AutoOnboardingScreen.kt` · `ui/MainActivity.kt`)**
- **연쇄 실행 버그 수정**: v0.1.3 은 `LaunchedEffect(snapshot, attempted)` 가 `attempted` 변경마다 재시작해 350ms 간격으로 4단계를 결과를 기다리지 않고 연달아 실행했다 → 순수 상태 `AutoOnboardingState`(attempted · pending · pauseTickAtLaunch) + Activity `onPause` 누적 `pauseTick` 으로 **한 번에 한 단계만** 예약한다. 권한 대화상자 결과 콜백(`settle`)이나 실제 화면 다녀오기(`pauseTick` 증가 후 `onResume`)만 대기 해제 → 다음 단계. 첫 `onResume`(아무 화면도 안 띄움)은 대기 유지.
- 이미 승인된 단계는 `nextAutoStep` 이 건너뛰고 거부·미완료 단계는 attempted 로 남아 다시 자동 요청하지 않는다. 시작 화면을 열지 못한 단계는 건너뛰고 다음 단계로 이어 간다(`scanTick` 트리거).
- **테스트 +5**: `PermissionOnboardingTest.autoOnboardingLaunchesOnlyOneStepAtATime` · `autoOnboardingSkipsAlreadyGrantedSteps` · `autoOnboardingSkipsDeniedStepAndContinuesInOrder` · `autoOnboardingStopsWhenEverythingIsGranted` · `manualRetryGrabsPendingAndSettles`

**① 아일랜드 TOP_RIGHT · 컷아웃 · 긴 텍스트 · 가로/분할 (`IslandMetrics` · `IslandShapes` · `IslandStackPainter` · `IslandOverlayController` · `IslandAutoExpand` · `AgentAccessibilityService`)**
- **가로 모드·넓은 분할 화면: 아일랜드 숨김 기본**(마스터 플랜 [미확인 22]). `IslandGeometry.isLandscape` · `AgentAccessibilityService.onConfigurationChanged → refreshGeometry()` (이전에는 회전 뒤 STOP 위치·아일랜드 기준선이 예전 화면 그대로였다). `IslandOverlayController` 가 가로에서 창을 바로 빼고 이벤트를 무시, STOP 은 회전한 기하로 `refreshGeometry()`.
- **컷아웃 선택**: `IslandGeometry.pickTopCutout` — 여러 컷아웃 사각형(가로 모드 가장자리 컷아웃 등) 중 위쪽 가운데(±10dp) 것 하나만 카메라 홀로 쓴다(이전 `firstOrNull()`).
- **홀 아래(HANGING) 배치**: `IslandMetrics.pillCenterY()` — 이전엔 Director 만 내려가고 정작 알약(`IslandShapes.pill`)은 `cy`(상태바)에 그려졌다. 이제 알약·카드 `stackTop`·창 높이가 모두 상태바 아래 기준.
- **카드 헤더 말줄임 겹침**: `IslandStackPainter.headerTextMaxWidth` — 우상단 경과(`1.2초`) 몫을 빼지 않아 TOP_RIGHT 좁은 카드(165dp)에서 헤더가 경과 글자와 겹쳤다.
- **테마 변경 → 기하 파괴**: `AgentController.updateTheme` 이 `updateScreenGeometry(0,0,0,-1)` 로 「no-op」을 시도해 아일랜드 뷰가 있으면 `screenW=0` 으로 덮어썼다 → `IslandOverlayController.refreshConfig()` (기하 유지, 색·치수만 재적용).
- **테스트 +4**: `IslandLayoutTest.landscapeIsDetectedAndSideCutoutIsNotUsedAsCameraHole` · `hangingPlacementDropsPillAndCardBelowStatusBar` · `topRightLongTextIsClippedAndCardHeaderLeavesRoomForElapsed` · `autoExpandDecisionAppliesToElapsedNormalResultForStopSnap`

**③ 리버스 WSS · STOP (`net/HelloAck.kt` · `net/ReverseWssClient.kt` · `net/BridgeReplayFields.kt` · `overlay/StopWindow.kt` · `service/AgentController.kt`)**
- **hello 응답 판별 수정(Bridge 연동 결함)**: 이전 `text.contains("\"id\":\"hello-1\"")` · `contains("\"error\"")` — 브리지(Python `json.dumps`)는 `"id": "hello-1"` 공백을 넣고 성공 `result` 에도 `"error":""` 키가 있어 성공을 알아보지 못하거나(영원히 CONNECTING) 실패로 오인했다 → `HelloAck.classify` JSON 파싱. 인증 응답이 10초 없으면 소켓을 끊고 재연결(`AUTH_TIMEOUT_SECONDS` · `authSentAt` 만 있고 안 쓰이던 값). 인증 전 다른 프레임은 버리고, 교체된 옛 소켓의 프레임·콜백은 무시.
- **리플레이 가드 실제 적용**: `ReplayGuard` 가 수신 경로에서 안 쓰였다 → `BridgeReplayFieldsParser` 로 `_seq` · `_command_id` · `_expires_at_ms` 를 요구·검사(만료·중복·역순·누락 → 4002 `replay_rejected`). 새 세션 `AUTHENTICATED` 시 가드 초기화.
- **JSON-RPC 오류 응답**: `Protocol.parseRequestDetailed`(-32700/-32600/-32601/-32602 · id 포함) — 모르는 메서드·깨진 프레임을 조용히 버리지 않고 오류로 답한다.
- **STOP 우선순위**: 원격 `stop` 은 ack 를 먼저 소켓에 넣고 즉시 `stopAll()`.
- **STOP 3위치 스냅**: `StopWindowController.moveTo` — 이동 애니메이션을 취소·대체할 때 옛 `onAnimationEnd` 가 옛 `onEnd` 를 불러 리드타임이 너무 일찍 시작되던 것을 세대(`moveGeneration`)로 무시. 카드 자동 펼침(경과 초과로 펼쳐지는 정상 완료 카드 포함, `IslandAutoExpand`) 전에도 STOP 스냅(§13-5 규칙 2)이 돌게 함(이전엔 강제 펌침만).
- **테스트 +3**: `NetSecurityTest.helloAckParsesCompactAndPythonSpacedResponses` · `bridgeReplayFieldsRequireSeqCommandIdAndExpiry` · `ProtocolTest.detailedRequestParseReturnsJsonRpcErrorCodesAndId`

**④ 브리지·실행기 프로토콜·오류 응답·타임아웃 (`bridge/phone_agent_bridge.py` · `exec/phone_agent_exec.py`)**
- 실행기 `expiresAtMs` 존중(지난 명령 400 `command_expired` -32002, 브리지 TTL 은 최대 30초·더 이른 쪽 사용)
- `wait_seconds` 로 폰 응답 대기 — 200 응답 그대로 / 타임아웃 504 `result_unknown`(-32003) · `BridgeCore.deliver_phone_reply` · 실행기 `--wait 초`
- `/command` 본문 검증: 비객체·잘못된 id·params 비객체·잘못된 만료/wait → JSON-RPC 오류 400 · 본문 1MiB 상한 · 핸드셰이크·헤더 읽기 10초 상한 · `_respond` async+drain
- 페어링 토큰 64자 hex 검증(`bad_token_format` · 페어 코드 미소모) · WS 예외 종료 시 finally 세션 해제 · 실행기 응답 `id` 불일치 → `response_mismatch`
- **테스트 +5**: bridge 18 (`test_submit_command_enforces_exec_expiry_and_validates_params` · `test_complete_pairing_rejects_malformed_token_without_burning_code` · `test_phone_reply_resolves_waiter_and_timeout_leaves_result_unknown`) · exec 9 (`test_wait_seconds_is_added_only_when_requested` · `test_response_id_mismatch_is_treated_as_unknown`)

### v0.1.4 로컬 검증 결과 (2026-12-25)

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest --rerun-tasks` | **168 tests, 0 failed, 0 skipped** (기존 156 + 12) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 75 |
| `python3 -m unittest discover -s bridge/tests` | **18 tests OK** |
| `python3 -m unittest discover -s exec/tests` | **9 tests OK** |
| `python3 scripts/verify_blocked_config.py` | OK — 차단 42 · 하드 8 · 키워드 14 · asset == 테스트 사본 |
| `python3 scripts/validate_workflows.py --dir .github/workflows` | OK — 워크플로 2개 · 액션 커밋 SHA 고정 |

> 릴리스·실기기 검증은 아래 「v0.1.4 릴리스 결과」 절에 이어서 기록.

### v0.1.4 릴리스 결과 (2026-12-25 13:35~13:46 KST)

- **커밋 계보**: `b900040` (기능+문서) · 태그 `v0.1.4` — 로컬 작업실 셸에서 HTTPS 직행. ※ 처음에 워크플로 스텝 이름(테스트 수)을 고치는 변경을 함께 커밋했지만 GitHub App 에 `workflows` 권한이 없어 push 가 거부됐다 → 워크플로 파일은 되돌리고(`build-phone-agent.yml` 무변경 — 스텝 라벨의 「148」「15 + 7」은 낡은 숫자로 남음) 다시 태그·push 했다.
- **Actions**: `build-phone-agent` run `51725967735` **success** — verify(168 tests · Python 18+9 · blocked 42 · debug APK) / release(서명 경로 전 스텝 success) · `android-build` run `51725967562`(v0.1.4) · `51725963989`(main) success.
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.4
  - `phone-agent-v0.1.4.apk` **4,354,945 B** · sha256 **`cb01d2bd4d5fde3de21e4d9be5ef9dece9368679873b597d781157e0a4fdb35f`** (`SHA256SUMS.txt` 일치) · versionCode `5` / versionName `0.1.4`
  - `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme v2 · Signer #1 cert SHA-256 **`4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8`**(v0.1.1~v0.1.3 과 동일 전용 키)
  - `aapt2 dump permissions` → v0.1.3 과 동일(INTERNET · ACCESS_NETWORK_STATE · FOREGROUND_SERVICE · FOREGROUND_SERVICE_SPECIAL_USE · POST_NOTIFICATIONS · CAMERA · USE_BIOMETRIC · USE_FINGERPRINT · REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) · **SYSTEM_ALERT_WINDOW 없음**
  - CI 아티팩트 `phone-agent-site-bundle/version.json` → `build_status=released` · `latest_version=0.1.4` · `version_code=5` · `apk.sha256=cb01d2bd…b35f` · `size_bytes=4354945` → `work/phone-agent-app-v1/ci-artifacts/v0.1.4-release/`
- **`/phone-agent/` 공개 갱신**: `resync_staging.py` → 번들 반영 → `deploy_phone_agent_site.py --confirm-public` → deployment `https://8e3f59b2.ai-chatroom-download.pages.dev`
  - 라이브 `https://ai-chatroom-download.pages.dev/phone-agent/version.json` → `0.1.4` · code `5` · `released` · `tag v0.1.4` · sha256 `cb01d2bd…b35f` · size 4,354,945 · GitHub Release APK 다운로드 sha256 일치 · `/phone-agent/` 200(v0.1.4 「한 단계씩」 안내 반영)
  - 루트 `/version.json`(피클과 아이들) sha256 `77e5ac877fb06429bcc15176650e5736a6059087bb7837fc8ff25a2f949452a2` **배포 전·후 동일** · `validate_phone_agent_site.py --require-released` OK(라이브 30파일 바이트 동일 · `_headers` 규칙 1건)
- **실기기 검증(남음)**: SM_S928N 오프라인(07:03 Wi‑Fi 끊김, S9 는 춘돌이 전담이라 미접촉) → v0.1.4 설치는 미실시. 재연결 시 `work/phone-agent-s24u-qa-2026-12-25/CHECKLIST_v0.1.4_DEVICE.md` 14항목 + `run_device_qa.py`.

## v0.1.3 — 첫 로딩 자동 전체 권한 온보딩 · 차단목록 +7 (2026-12-25)

### v0.1.3 코드 변경

- **첫 로딩 자동 전체 권한 온보딩**(`ui/AutoOnboardingScreen.kt` · `core/PermissionOnboarding.kt` · `ui/PermissionChecks.kt` · `MainActivity.kt`): 미승인 권한을 순서대로 자동 요청·안내 — ① 알림(`POST_NOTIFICATIONS`) → ② 카메라(`CAMERA`) → ③ 배터리 최적화 예외(`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) → ④ 접근성 서비스(`ACTION_ACCESSIBILITY_SETTINGS` 직접 이동 · 복귀 시 자동 감지). 단계마다 한 번만 자동 실행하고 거부한 단계는 건너뛰어 나머지 미승인 권한을 계속 순서대로 요청(`nextAutoStep`) · `MainActivity.onResume()` → `resumeTick` 으로 복귀 시 상태 재확인 · 4개 모두 승인 시 홈 자동 진입 · 「나중에」 스킵 시 홈 최상단 배너(`권한 설정 N개 남았어요`)로 1탭 재실행 · 앱 재실행 시 미승인 잔여면 자동 재개 · 미승인 카드마다 수동 재시도 버튼.
- **매니페스트**: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`(일반 권한) 1건 추가 · **`SYSTEM_ALERT_WINDOW` 없음 유지**(오버레이는 `TYPE_ACCESSIBILITY_OVERLAY`).
- **차단목록 +7**(`app/src/main/assets/config/blocked_packages_kr.json` · 테스트 사본 동일): `com.samsung.android.samsungpass` · `com.samsung.android.samsungpassautofill` · `com.samsung.android.authfw` · `com.azure.authenticator` · `com.paypal.android.p2pmobile` · `com.komsco.kpay` · `com.sktelecom.smartcard.SmartcardService` → 차단 **42** · 하드 8 · 키워드 14.
- **버전**: `versionCode 4` · `versionName 0.1.3` · `generate_version_json.py` DEFAULT_NOTES v0.1.3 갱신.

### v0.1.3 로컬 검증 결과 (2026-12-25)

| 검증 | 결과 |
|---|---|
| `./gradlew testDebugUnitTest` | **156 tests, 0 failed** (기존 149 + `PermissionOnboardingTest` 6 + `AllowlistGuardTest.v013BlockedListAddsSevenDeviceFinancialAuthApps` 1) |
| `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 75 |
| `./gradlew assembleDebug` | BUILD SUCCESSFUL · `aapt2 dump badging` → `com.chunbong.phoneagent` versionCode `4` / versionName `0.1.3` |
| `aapt2 dump permissions` | INTERNET · ACCESS_NETWORK_STATE · FOREGROUND_SERVICE · FOREGROUND_SERVICE_SPECIAL_USE · POST_NOTIFICATIONS · CAMERA · USE_BIOMETRIC · **REQUEST_IGNORE_BATTERY_OPTIMIZATIONS** (+FINGERPRINT) — **SYSTEM_ALERT_WINDOW 없음** |
| `python3 scripts/verify_blocked_config.py` | OK — 차단 42 · 하드 8 · 키워드 14 · asset == test 사본 |
| `python3 scripts/validate_workflows.py` | OK — 워크플로 2개 · 액션 커밋 SHA 고정 |
| 브리지/실행기 Python | `python3 -m unittest discover -s bridge/tests` 15 OK · `-s exec/tests` 7 OK |

> 릴리스·실기기 검증은 아래 「v0.1.3 릴리스 결과」 절에 이어서 기록.

### v0.1.3 릴리스 결과 (2026-12-25 07:24~07:41 KST)

- **커밋 계보**: `3b8d02a` (기능) → `0e02827` (브리지 테스트 안정화) → `8145c70` (결과 문서) → **`0aab038` (최종 · 거부 단계 건너뛰기 보완 · 태그 `v0.1.3`)** — 로컬 작업실 셸에서 HTTPS 지행(WIN11-VM `gui.lock` 미사용).
- **첫 CI 시도(run `51677935779`) verify 실패 — 내 변경과 무관한 플레이키 테스트**: `bridge/tests/test_bridge.py::test_audit_log_records_command_id_and_result_only` 가 무작위 `uuid4().hex` command_id 안에 우연히 `540` 이 들어간 경우를 잡은 것(`b95402978a234bce86189c608fbfa7b8`). → `req_id="auditreq0001"` 고정 + 키 집합·상세값 정확 검증으로 수정(`0e02827`), 태그 `v0.1.3` 재지정 푸시.
- **최종 Actions 결과** (run `51679364792`, `0aab038`):
  - `build-phone-agent` run `51679364792` **success** — verify(156 tests · Python 15+7 · blocked 42 · debug APK) / release(서명 경로 전 스텝 success)
  - `android-build` run `51679364836`(v0.1.3) · `51679362372`(main) success
- **GitHub Release** https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.3
  - `phone-agent-v0.1.3.apk` **4,354,945 B** · sha256 **`d74d9d82b6ceb4cffc734bb1bf469de39687e3b9c655c0d058739a6d5d6e7622`** (`SHA256SUMS.txt` 일치) · versionCode `4` / versionName `0.1.3`
  - `apksigner verify --verbose --print-certs` → **Verifies** · APK Signature Scheme v2 · Signer #1 cert SHA-256 **`4055d388db7b656ad2989b41d3f492771ae1c8c93f07d522845bd7e0e65e6fa8`**(v0.1.1/v0.1.2 와 동일 전용 키)
  - `aapt2 dump permissions` → REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 포함 · **SYSTEM_ALERT_WINDOW 없음**
  - CI 아티팩트 `phone-agent-site-bundle/version.json` → `build_status=released` · `latest_version=0.1.3` · `version_code=4` · `apk.sha256=d74d9d82…7622` · `size_bytes=4354945` · `release_notes` v0.1.3 → `work/phone-agent-app-v1/ci-artifacts/v0.1.3-release/`
- **`/phone-agent/` 공개 갱신**: `resync_staging.py` → 번들 `version.json` 반영 → `deploy_phone_agent_site.py --confirm-public` (2026-12-25 07:31 초회 · 07:40 최종 번들 재배포)
  - 라이브 `https://ai-chatroom-download.pages.dev/phone-agent/version.json` → `0.1.3` · code `4` · `build_status=released` · `tag v0.1.3` · sha256 `d74d9d82…7622` · size 4,354,945 · Release APK 다운로드 sha256 일치 · `/phone-agent/` 200(새 자동 권한 안내·배터리 예외 권한 문구 반영)
  - 루트 `/version.json`(피클과 아이들 **v1.0.6**) sha256 `e6e713c9e91b98062c96b4da5c2f1457e1017a0221d4e7b8800f49303febaeb0` **배포 전·후 동일** · `validate_phone_agent_site.py --require-released` OK(라이브 30파일 바이트 동일 · `_headers` 규칙 1건)
- **실기기 검증(선택)**: 미실시 — 07:03 SM_S928N Wi‑Fi 끊김(사용자 확인)으로 adb offline 상태. 기기 재연결 시 `adb install -r phone-agent-v0.1.3.apk` 후 첫 실행 자동 권한 순서·홈 배너를 `run_device_qa.py` 로 확인.

## v0.1.2 — SM_S928N 실기기 설치·권한·아일랜드 위치 보정 (2026-12-25 새벽)

실기기: **SM_S928N (Galaxy S24 Ultra · Android 17 / API 37 / One UI 9.0 · 1440×3120 · density 3.75 · 600dpi)** · `adb -s 100.90.131.121:46105`(PC 메인 경유).
작업 기록·캡처: `work/phone-agent-s24u-qa-2026-12-25/` (shots · logs · REPORT.md).

### 실기기에서 확인한 값(측정)

| 항목 | 값 |
|---|---|
| `wm size` / `wm density` | 1440×3120 · 600 dpi → `density=3.75` (sw384dp h832dp) |
| `displayCutout` top boundingRect | **Rect(686, 0 – 754, 128)** → 68×128px · 중심 x=720(= 화면 중앙) · 컷아웃 insets top=128px |
| 상태바 높이 | 131px (34.9dp) → `0.53×131 = 69.4px` |
| **홀 지름(수정 후)** | 원본식 = **컷아웃 사각형** min(w,h)×0.78 = 68×0.78 = **53.04px** (14.1dp). v0.1.1 포팅은 화면 전체 min(1440,3120)×0.78=1123px(300dp)를 넣는 버그였음 → 수정 |
| **아일랜드 기준선(TOP_RIGHT)** | `anchorLeft = 720 + 34 + 6dp(22.5) = 776.5px` · 세로 `cy = 69.4px`(알약 위 끝 13px) · 최대 폭 = `1440 − 12dp(45) − 776.5 = 618.5px`(165dp) |
| 기존 배치와 차이 | v0.1.1 은 컷아웃 중심 대칭(홀을 가운데 둔 알약) · 카드 전체폭(1350px) → v0.1.2 기본은 **최상단·중앙→우측 단방향 성장** |

### v0.1.2 코드 변경

- **위치 기준 「휴대폰 기준 가장 최상단, 중앙에서 우측」**(혜성 님 2026-12-25 00:35 지시) → `IslandPlacement.TOP_RIGHT` 신설·기본값(`IslandConfig`·`IslandDesign.default`).
  - `IslandMetrics.anchorLeft / pillLeft / centredLeft / cardWidth / compactWindowHeight` · `IslandShapes.pill/card/bubble` · `IslandCompactContent`(TOP_RIGHT 는 가운데 홀이 없으므로 일반 알약 폭 공식 · `holeClearance=0`).
  - 결과 버블은 오른쪽 여유가 없어 **알약 오른쪽 끝 아래**로 분리. 카드는 같은 기준선에서 오른쪽 마진까지(618.5px).
  - 디자인 탭 「표시 위치」 3택(`최상단 중앙→우측`·`홀 중심`·`홀 아래(행잉)`) · `ThemeModel.IslandDesign.placement` 기본 `TOP_RIGHT`.
- **홀 지름 측정식 수정**: `IslandGeometry.holeDiameter(screenW, cutoutLeft, cutoutTop, cutoutRight, cutoutBottom, density)` — 컷아웃 사각형 min(w,h)×0.78 (원본 `IslandPlacement.cameraHoleDiameter` 와 동일). `AgentAccessibilityService.refreshGeometry()` 호출부 수정.
- **HANGING 폴백 y**: `cy + holeD/2` → `statusBarBottom(= cy/0.53) + 2dp + pillH/2` (홀 지름이 실제 크기로 고쳐지며 폴백이 홀을 덮지 않게).
- **Android 15+ edge-to-edge 인셋 수정**(실기기 v0.1.1 캡처에서 발견: 제목이 상태바에 잘리고 하단 탭 바가 내비게이션 바에 가림) — `MainActivity` 상단 Row `statusBarsPadding()` · 하단 탭 바 `navigationBarsPadding()`.
- **아일랜드 미리보기 실동작**: 디자인 탭 「미리보기 재생」 → `AgentController.previewIsland()` — 페어링 없이 실제 `TYPE_ACCESSIBILITY_OVERLAY` 알약을 한 번 재생(`커서 옮기는 중…` → `카카오톡 누르는 중…` → `완료! · 2.1초` + 자동 카드). 상태기계·브리지·감사 로그·터치와 무관한 표시 전용.

### v0.1.2 검증 결과 (2026-12-25 01:10~01:40 KST)

| 검증 | 결과 |
|---|---|
| `adb devices -l` | `100.90.131.121:46105 device product:e3qksx model:SM_S928N device:e3q transport_id:3` |
| v0.1.1 서명 APK 설치 | `adb install -r -g` **Success** (4,304,441B · sha256 `b108eabc…64222a`) · 실행·홈 캡처 `shots/qa_home_v011.png` |
| ADB 권한 승인 | 접근성 `AgentAccessibilityService` 활성(기존 `honeyplayplus` 서비스 유지) → 앱 홈 「접근성 서비스: 켜짐」 · `CAMERA`·`POST_NOTIFICATIONS` granted · `deviceidle whitelist +com.chunbong.phoneagent` · appops `RUN_IN_BACKGROUND`/`RUN_ANY_IN_BACKGROUND` allow |
| 단위 테스트 | **149 tests, 0 failed** (신규 `topRightPlacementAnchorsAtCameraHoleRightEdgeAndGrowsRight` 포함 · 4GB 샌드박스에서는 `--max-workers=1 -Dkotlin.compiler.execution.strategy=in-process -Xmx1200m` 로 실행) |
| 릴리스 서명 빌드 | `assembleRelease`(R8·shrinkResources) BUILD SUCCESSFUL → `app-release.apk` **4,321,777B** · sha256 `b910a51ee1b295e70f6476a766716a9de497e5af8f35111c868d15f801890814` · versionCode 3 / 0.1.2 · `apksigner verify` 인증서 SHA-256 `4055d388…` (v0.1.1 릴리스와 동일 키) |
| v0.1.2 설치 | `adb install -r` **Success** · `dumpsys package` → `versionName=0.1.2` · 접근성 서비스 유지 확인 (CI 릴리스 APK sha256 `c61dd9b4…43e1` 로 재설치 확인) |
| CI 서명 릴리스(v0.1.2) | `build-phone-agent` run `51626066882` **success** · Release [v0.1.2](https://github.com/wjsgptjdcldproject/phone-agent-app/releases/tag/v0.1.2) `phone-agent-v0.1.2.apk` **4,321,777B** · sha256 `c61dd9b497076cbda1ace6356cfe0e894a20a7a3fc1df0d7d64cc952b3bd43e1` · `apksigner verify` 인증서 `4055d388…` · `android-build` run `51626066898`(v0.1.2)·`51626063285`(main) success · `/phone-agent/` 라이브 0.1.2 공개(루트 `/version.json` 해시 무변동) |
| v0.1.2 화면 캡처(홈 인셋·5테마·STOP·아일랜드 미리보기) | **`[미확인 — 기기 패턴 잠금]`** — 01:20경 화면 꺼짐 후 패턴 잠금(`deviceLocked=1`, "잠금해제 패턴을 그리세요"). 해제 후 `work/phone-agent-s24u-qa-2026-12-25/run_device_qa.sh` 실행 |

## 0. 3단계 2차 보완 + Aurora Glass + 4단계 배포 준비 (2026-12-24 밤)

| 검증 | 명령 | 결과 |
|---|---|---|
| 단위 테스트 | `./gradlew testDebugUnitTest` | **148 tests, 0 failed** (1차 120 + 2차 27 + UI 보완 1: `AuroraLooksTest.lookChipSwatchesUseEachThemesOwnBaseLightsAndAccent`) |
| 디버그 APK | `./gradlew assembleDebug` | BUILD SUCCESSFUL · `dist/phone-agent-v0.1.1-debug.apk` (**31,177,335B** · 31.2MB) · versionCode 2 / 0.1.1 |
| 릴리스(난독화 R8·리소스 축소) | `./gradlew assembleRelease` (로컬은 lintVital 제외) | BUILD SUCCESSFUL · `dist/phone-agent-v0.1.1-release-unsigned.apk` (**4,292,153B** · 4.3MB) · `aapt2 dump resources` 에서 공식 아바타 7종 잔존 확인 |
| lint | `./gradlew lintDebug` | BUILD SUCCESSFUL · **Error 0** · Warning 74 (1차 82 → 감소: Deprecated/Lint 경고 정리) |
| APK 권한 | `aapt2 dump permissions app-debug.apk` | INTERNET · ACCESS_NETWORK_STATE · FOREGROUND_SERVICE · FOREGROUND_SERVICE_SPECIAL_USE · POST_NOTIFICATIONS · CAMERA · USE_BIOMETRIC(+FINGERPRINT) — **SYSTEM_ALERT_WINDOW 없음** |
| 브리지/실행기 | `python3 -m unittest discover -s bridge/tests` · `-s exec/tests` | **15 OK · 7 OK** |
| 차단 목록 | `python3 scripts/verify_blocked_config.py` | OK · 35/8/14 · asset == 테스트 사본 · sha256 `24d95c0f…` |
| 워크플로 초안 | `python3 scripts/validate_workflows.py` | OK · 2개 · 액션 전부 커밋 SHA 고정 · 라이브 자동 배포 0 |
| 사이트 분리 | `python3 scripts/validate_phone_agent_site.py` | OK · 라이브 24파일 바이트 동일 · 추가 4파일 전부 `phone-agent/` · `_headers` 1규칙 · 루트 version.json sha256 동일 |
| 프리뷰 캡처 | `work/phone-agent-download-site/scripts/shoot_preview.py` | 4장(desktop/mobile × aurora/daylight) · 콘솔 에러 0 · 가로 넘침 0 |
| 토큰 렌더 프리뷰 | `scripts/shoot_ui_preview.py` | `shots/app_home_aurora_390x844.png` · `app_home_daylight_390x844.png` · `app_theme_aurora_390x844.png` (에뮬레이터 없음 — 실제 Compose 렌더 아님) |

### 2차 보완 내역(코드)
- **QR 카메라 스캔**: `ui/QrDecoder.kt`(ZXing core · 0/90/180/270 회전 왕복 테스트) + `ui/QrScannerScreen.kt`(CameraX Preview + ImageAnalysis · 권한 거부 시 수동/붙여넣기 대체).
- **hello 1회용 페어 코드**: `net/HelloPayload.kt` · `ReverseWssClient.pairCodeProvider` · `AgentController.savePendingPairCode/loadPendingPairCode`(Keystore 암호화 · TTL 120초 · AUTHENTICATED 후 삭제).
- **리버스 WSS 자동 재연결/Doze**: `connect()` 중복 소켓 정리 · `reconnectNow()` · 옛 소켓 콜백 무시(소켓 동일성 검사) · `ConnectivityManager.NetworkCallback`(네트워크 복귀 시 즉시 재연결) · 설정 변경(재페어링) 시 클라이언트 재생성.
- **tap_node 번호(index)**: `engine/NodeTarget.kt` — index 우선 → text/contentDescription 정확→부분 → 좌표(하위 호환).
- **STOP 3위치 스냅**: `touchRadiusPx` 연산자 우선순위 버그(`density ?: 0f * 24f`) 수정 → `Guardrails.STOP_TOUCH_RADIUS_DP(24dp)`·`STOP_RIPPLE_RADIUS_DP(44dp)` × density · 카드 펼침 전 규칙 2(`planStopForCardExpansion`) 를 `AgentController.onActionEvent` 에 연결(우상단 STOP → 우하단→좌하단 이동, 둘 다 막히면 카드만 접음).
- **공식 AI 아바타 7종**: `AgentMember.avatarResId`(R.drawable 직접 참조) + `res/raw/keep.xml` → R8 리소스 축소에서도 7종 보존(릴리스 APK 실확인). 커서 링은 멤버별 컬러 링 + 발광 헤일로.
- **차단 목록 로드 검증**: `status` 응답에 `blocked_loaded/blocked_count/hard_blocked_count/keyword_count` · 설정 탭·권한 탭에 로드 상태 표시 · `scripts/verify_blocked_config.py` · 테스트 1건 추가.
- **삼성 Play Protect 2단 온보딩 UI**: 권한 탭 맨 위 2단계 카드(`자세히 → 그래도 설치 → 설치` / `보안 위험 자동 차단 잠시 OFF → 설치 → 다시 ON` + `adb install` 대체) · 보안 설정 열기 버튼 · 다운로드 페이지 동일 안내.
- **Aurora Glass 디자인**(혜성 님 20:57·21:01 지시): `ui/GlassTheme.kt` 5 Look 토큰 · `AuroraBackground` · `GlassCard` · `LookChipRow` · 하단 플로팅 탭 바(60.dp · 4탭 `홈·제어/보안·아일랜드/커서·테마/설정`) · 아일랜드/커서/STOP 오버레이 토큰 연동(`IslandColors.applyLook` · `StopWindow colorProvider`) · WCAG 대비 테스트.
- **UI 보완 2건(후속 21:35 지시)**: ① 홈 상태 카드 라벨 `페어링` 한 줄 고정 — `StatusRow` 라벨 `maxLines=1` · `softWrap=false` · `widthIn(min=56.dp)`(프리뷰 `.srow span:first-child` `white-space:nowrap`) ② 테마 칩 5개가 각 테마 자신의 `base` + `lights(1~3)` + `accent` 그라데이션(Compose `LookChipRow` · 프리뷰 HTML 동일) — `shots/app_home_aurora_390x844.png` · `app_theme_aurora_390x844.png` 재생성.
- **GitHub Actions 실빌드**(2026-12-24 22:14 KST): run `51591875605` — verify success(148 tests · Python 15+7 · debug APK) · release success(**서명 대기** — Secrets 4개 미등록, 서명 스텝 skipped, 미서명 release APK + `version.json` prepared 아티팩트 `phone-agent-signing-pending`). `android-build` run `51591875596`(v0.1.1) · `51591875438`(main) success.

## 1. 이번 1차 구현에서 실제 실행한 검증 (2026-12-24)

도구: Linux 작업실 · Temurin JDK 17.0.21.1 · Gradle 8.11.1 · Android SDK platform 35 / build-tools 35.0.0 · Kotlin 2.0.21 · AGP 8.7.3.

| 검증 | 명령 | 결과 |
|---|---|---|
| Kotlin 컴파일 | `./gradlew compileDebugKotlin` | BUILD SUCCESSFUL |
| 단위 테스트 | `./gradlew testDebugUnitTest` | **120 tests, 0 failed** |
| 디버그 APK | `./gradlew assembleDebug` | BUILD SUCCESSFUL · `app/build/outputs/apk/debug/app-debug.apk` (약 29.9MB) |
| APK 권한 대조 | `aapt2 dump permissions app-debug.apk` | INTERNET · ACCESS_NETWORK_STATE · FOREGROUND_SERVICE · FOREGROUND_SERVICE_SPECIAL_USE · POST_NOTIFICATIONS · CAMERA · USE_BIOMETRIC (+FINGERPRINT) — **SYSTEM_ALERT_WINDOW 없음** |
| 브리지 코어 | `python3 -m unittest discover -s bridge/tests` | **15 tests OK** |
| 전용 실행기 | `python3 -m unittest discover -s exec/tests` | **7 tests OK** |

### 단위 테스트 구성 (JUnit 4, JVM)

| 테스트 | 대상 | 검증 내용 |
|---|---|---|
| `SpringTest` | `Spring` · `Motion` · `Easing` · `IslandSprings` | 닫힌 해 대조(부감쇠 해석해), 오버슈트/임계/과감쇠, dt 상한 64ms, 정지 판정, pace 클램프·paced(ms), 모션 16 프리셋 수치 |
| `LiquidBridgeTest` | `LiquidBridge` | 겹침 시작 연결, `BROKE` → 스텁 → 420ms 소멸, `MERGED` 히스테리시스(merge < gap < break 유지), 간격↑ 허리↓, 상수 정본 |
| `MetaballTest` | `Metaball` | 두 원 목(허리>0), spread 0/원 내부/반지름 0 → 0, `neckAlpha`(4dp→0, 10dp→1), `neckSpread` |
| `ActionPhrasesTest` | `ActionPhrases` | 10개 동작 전부 문구 비지 않음 · 정본 예시(커서 옮기는 중…, 카카오톡 누르는 중…, 검색창에 입력 중…, 완료! · 2.1초, 잠깐 멈춤…) · `{앱}` 누락 처리 · 0.1초 반올림 · 라벨 정리 · 템플릿 검증(`{앱}`만) · 금지 문자열·입력 내용 미노출 · 이벤트 매핑 |
| `StopSnapIslandTest` | `StopSnapIsland` · `StopSnapPlanner` | 고정 3위치 좌표 · 3위치 × 아일랜드 점유 영역 매트릭스(유지/우하단→좌하단/→우상단/3곳 다 → 동작 취소) · 카드 펼침 시 우상단 STOP → 우하단 → 좌하단 → `PillOnly` |
| `AllowlistGuardTest` | `AllowlistGuard` · `BlockedConfigLoader` · `KeywordGuard` | 실제 JSON 35+8+키워드 14 · 설정 실패 fail-closed · default-deny(허용 0) · 차단/하드 차단 > 허용 목록 · 분할 화면 창 검사 · open_app 대상 판정 · 자기 앱·런처 예외 · 노드 패키지 · 상태 가드 · 키워드 · tree/screenshot 동일 검사 |
| `SecurityModelsTest` | `RateLimiter` · `KillSwitch` · `ApprovalGate` · `ScreenGuard` | 30회/분 · STOP 후 새 동작 0·폰 스위치 재무장 · 일회성·60초·화면 지문·생체 결과 · fail-closed 판정 |
| `AgentStateMachineTest` | `AgentStateMachine` | 전체 전이(ARMED→PREVIEW→ACTING→VERIFYING→ARMED, STOPPED 고정, 화면 꺼짐·잠금·직전 ARMED 계열만 복귀, CONFIRM, 15분 idle) |
| `ProtocolTest` | `Protocol` · `AuditLog` · `Guardrails` | 요청/응답/봉투 · 메서드 11개(shell 없음) · 오류 코드 매핑 전 항목 · 4MiB · 상수 정본 · 감사 로그 화이트리스트·7일 로테이션 |
| `NetSecurityTest` | `PcBridgeSpec` · `PairingPayload` · `TlsPin` · `AuthGate` · `ReplayGuard` | MagicDNS 호스트만 · 터널 헤더·비루프백·토큰 거부 · QR 왕복·TTL 120초·형식 거부 · 지문 정규화·SHA-256 · 5회/60초→5분(토큰 실패만) · 순번/중복/만료 거부 |
| `ThemeModelTest` | `ThemeModel` · `ThemePresets` · `ThemeCodec` · `AgentMember` · `StopSnapPlanner` | 프리셋 4·6색·아바타 7종/8명 링 색 · 클램프 범위 · 코덱 왕복 · STOP 기하 |
| `DisplayScaleTest` | `DisplayScale` · `Guardrails` | 원격이 리드타임을 줄일 수 없음(항상 250) · 스크린샷 720px 상한 · 좌표 클램프 |
| `IslandLayoutTest` | `IslandMetrics` · `IslandGeometry` · `IslandCompactContent` · `IslandShapes` · `IslandLayer` · `IslandContentHandoff` · `IslandCardBridge` · `IslandDirector` | 홀 측정식 · 치수 정본 · applySize · 대칭 폭 공식 · squash&stretch·버블·expansion · 레이어 크로스페이드 타이밍 · 카드 브리지 배치 · 자동 펼침 조건 · 등장→결과→숨김 수명(창 add/remove 1회) · 카드 1장 자동 펼침→접힘 · `hideImmediately()` |

### Python 테스트

- `bridge/tests/test_bridge.py` (15): 로컬 토큰 256bit·0600, 로컬 API 터널 헤더/비루프백/토큰 거부, **미연결 시 명령 큐 없음(503)**, `shell` 거부, 페어 코드 1회용·TTL 120초, 토큰 해시만 저장, 단일 인증 연결·같은 기기 재연결(생존 확인 후 교체), 실패 잠금(토큰 실패만), 전송 예외 시 자동 재전송 0, 감사 로그 화이트리스트, Tailnet 바인딩만, 자체 서명 인증서 DNS SAN 하나, RFC6455 accept key.
- `exec/tests/test_exec.py` (7): 호출 주체(대화 세션만·단톡방 웹 서버/터널 부모 거부), 토큰 파일 0600 강제, 봉투(commandId·seq·만료·shell 거부), 터널 헤더 없음·환경 프록시 무시, 결과 불명 재전송 0, 금지 메서드 네트워크 미도달.

## 2. 다시 돌리는 법

```bash
export JAVA_HOME=<JDK 17>; export ANDROID_HOME=<Android SDK 35>
./gradlew testDebugUnitTest assembleDebug
python3 -m unittest discover -s bridge/tests -v
python3 -m unittest discover -s exec/tests -v
```

메모리 제한 환경(4GB)에서는 `gradle.properties` 의 `org.gradle.jvmargs=-Xmx1536m`, `kotlin.daemon.jvmargs=-Xmx1024m`, `org.gradle.workers.max=2` 로 돌린다.
(CI 는 7GB 러너에서 그대로 동작한다.)

## 3. GitHub Actions (4단계 투입 전 체크)

`.github/workflows/android-build.yml` — JDK 17 Temurin · Android SDK 35 · Gradle 캐시 →
`testDebugUnitTest` → PR/push: `assembleDebug` + 아티팩트 / `v*` 태그: 서명된 `assembleRelease` + SHA-256 + Release 자산(`phone-agent-vX.Y.Z.apk`, `SHA256SUMS.txt`).
액션은 커밋 SHA 로 고정했다. 릴리스 서명은 GitHub Secrets(`PHONE_AGENT_KEYSTORE`, `PHONE_AGENT_KEYSTORE_PASSWORD`, `PHONE_AGENT_KEY_ALIAS`, `PHONE_AGENT_KEY_PASSWORD`)로 주입한다 — **「피클과 아이들」의 디버그 서명 키·비밀을 재사용하지 않는다.**

### 4단계 전 남은 체크리스트

- [ ] 저장소 `wjsgptjdcldproject/phone-agent-app` 생성(춘봉/사용자) · 첫 커밋 푸시 · Actions 1회 통과 확인
- [ ] 새 릴리스 서명 키 생성·보관(사용자) · Secrets 4개 등록 · 서명 검증(`apksigner verify`)
- [ ] 릴리스 빌드 `assembleRelease` 는 R8(minify) 규칙 확인 필요(현재 rules 초안만 있음 — debug 만 실빌드 확인)
- [ ] 다운로드 페이지 `public/phone-agent/index.html` + `public/phone-agent/version.json` + 루트 `_headers` `/phone-agent/*` 1규칙(기존 파일 diff 0)
- [ ] `public/` 전체 배포 + 루트 `/version.json` 전후 SHA-256 대조(공개는 혜성 님 승인 후)

## 4. `[미확인]` 실기기 검증 항목 (3단계 완료 기준 중 남은 것)

| # | 항목 | 확인 단계 |
|---|---|---|
| 1 | 접근성 오버레이(`TYPE_ACCESSIBILITY_OVERLAY`)의 One UI 상태바 대비 z-order — 아이콘·시계가 위에 그려지는지 → 겹치면 「행잉 아일랜드」 폴백 | 5 |
| 2 | 접근성 서비스 컨텍스트의 `WindowMetrics`·`displayCutout`·`statusBars()` 값이 펀치홀 중심·상태바 높이와 일치하는지 | 3·5 |
| 3 | 오버레이 add/remove 1회 지연 · 동작 중 PSS · 배터리 | 7 |
| 4 | `FLAG_NOT_TOUCHABLE` 접근성 오버레이가 일반 터치·`dispatchGesture`·STOP 터치를 방해하지 않는지 | 3·5 |
| 5 | 접근성 오버레이 View 하드웨어 가속·60fps 실현(API 30~34) | 5·7 |
| 6 | 비대칭 펀치홀·폴더블·가로 모드 배치(가로는 숨김 기본) | 5 |
| 7 | 차단 목록 35+8 패키지명 실기기 대조(`adb shell pm list packages`) | 5 |
| 8 | API 30~33 보안 창 오류 코드 동작(검은 화면 "성공" 반환 여부 포함) | 3·5 |
| 9 | 메인 PC ↔ 폰 tailnet 실연결 지연·MagicDNS 해석·TLS DNS SAN 검증 · 페어링 QR→hello 왕복 | 5 |
| 10 | 화면 꺼짐(Doze) 중 연결 유지율·화면 켜짐 후 재연결 지연 | 5·7 |
| 11 | 250ms 리드타임 체감·제스처 1회 소요(≤600~850ms) | 5 |
| 12 | One UI 버전별 배터리 메뉴명·「제한된 설정 허용」 경로·Play Protect/Auto Blocker 문구 | 5 |
| 13 | 오버레이 창 `FLAG_KEEP_SCREEN_ON` 적용·해제 동작 | 3 |
| 14 | `adb install` 대체 경로(USB 디버깅 허용 절차) | 5 |
