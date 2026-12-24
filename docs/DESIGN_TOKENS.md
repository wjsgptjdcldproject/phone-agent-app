# DESIGN_TOKENS — Aurora Glass (대시보드 동일 5 Look) · 아일랜드 치수·색·모션 정본

> **2026-12-24 혜성 님 지시**: “이거랑 디자인 똑같이 해줘 에이전트 앱도” → `work/glass-stats-dashboard/app/src/glass-admin-web/looks.ts` 와
> `work/phone-agent-app-v1/DESIGN_SPEC_AURORA_GLASS.md` 를 정본으로 앱 UI · 오버레이를 Aurora Glass 로 통일했다.
> 구현: `ui/GlassTheme.kt`(`AuroraLook` · `AuroraLooks` 5종 · `AuroraBackground` · `GlassCard` · `LookChipRow` · 하단 플로팅 탭 바 60.dp) ·
> `overlay/ThemeModel.kt`(`ThemeModel.lookId` · `withLook()` · `islandConfig()`) · `overlay/island/IslandModels.kt`(`IslandColors.applyLook`).

## 1. Aurora Glass 5 Look (기본 `aurora` · `ThemeModel.lookId` 로 저장)

| Look | tone | base | lights | glass / glassStrong | accent · accent2 · accent3 · accent4 | up · down |
|---|---|---|---|---|---|---|
| `aurora` 오로라(기본) | dark | `#070A18` | `#5B4BFF` `#13B8D6` `#D9468F` | `rgba(22,26,52,.42)` / `rgba(16,19,40,.58)` | `#8C7DFF` `#3DD6F0` `#FF6FB1` `#FFC25C` | `#34D399` `#FF5A6E` |
| `daylight` 데이라이트 | light | `#E9EEF9` | `#9FB4FF` `#FFC2DD` `#9BE3F2` | `rgba(255,255,255,.52)` / `.68` | `#4F46E5` `#0EA5E9` `#EC4899` `#F59E0B` | `#16A34A` `#E11D48` |
| `sunset` 선셋 | dark | `#130A0F` | `#FF6A3D` `#C2337A` `#6D3CE0` | `rgba(44,20,30,.42)` / `.60` | `#FF8A4C` `#FFC163` `#FF5C9A` `#B48CFF` | `#4ADE80` `#FF4D5E` |
| `lagoon` 라군 | light | `#E4F2F1` | `#7EE3D0` `#9CC9FF` `#E7F59A` | `rgba(255,255,255,.50)` / `.66` | `#0E8F82` `#2F7CF6` `#E2683C` `#9A62F0` | `#15A34A` `#DC2F45` |
| `graphite` 그래파이트 | dark | `#0A0B0D` | `#2B3A55` `#1F4FA8` `#3A3F48` | `rgba(38,40,46,.42)` / `.62` | `#0A84FF` `#64D2FF` `#BF5AF2` `#FFD60A` | `#30D158` `#FF453A` |

- **컴포넌트 규격**: `AuroraBackground`(base + lights 3개 방사형 alpha 0.28~0.42 + 미세 점 그리드) · `GlassCard`(22.dp · glass · 1.dp edge→rim 보더 · 16.dp 패딩 · 그림자) ·
  `LookChipRow`(원형 컬러 칩 5개 — 칩마다 그 테마 자신의 `base → lights 1~3 → accent` 그라데이션으로 구분(`AuroraLook.chipSwatchColors()`) · 실시간 전환 · `theme.withLook(id)` 로 accent/border/orbit 동시 전환 후 저장) ·
  하단 플로팅 탭 바(60.dp · glassStrong · 1.dp rim · 탭 터치 52.dp · `홈 · 제어/보안 · 아일랜드/커서 · 테마/설정`).
- 타이포: 제목 22~24sp Bold(ink) · 본문 13.5~15sp(ink) · 보조 12sp(ink2) · 캡션 11sp(ink3).
- WCAG 대비 테스트: `GlassThemeSpecTest` (5 Look 전부 ink ≥ 7.0 · ink2 ≥ 4.5 · ink3 ≥ 2.0) · 칩 스와치 고정: `AuroraLooksTest.lookChipSwatchesUseEachThemesOwnBaseLightsAndAccent` (5칩 서로 다른 색 · base/accent 전부 구분).
- 검증 캡처(토큰 렌더 프리뷰 — 실제 Compose 렌더 아님): `shots/app_home_aurora_390x844.png` · `app_home_daylight_390x844.png` · `app_theme_aurora_390x844.png`.

## 1-1. 옛 「피클과 아이들」 프리셋(오버레이 강조색용 · `ThemePresets`)

| 토큰 | 값 |
|---|---|
| 화이트 세라믹 바탕(참고) | `#F7F8FA` (`ThemePresets.CERAMIC_BG`) |
| 링 실버(참고) | `#C8CCD4` (`ThemePresets.RING_SILVER`) |
| 6 AI 궤도 링(제안값 — 공식 3번 아이콘에서 눈으로 고른 값, 픽셀 추출 아님) | `#34C759` 초록 · `#1F2937` 차콜 · `#F2F2F4` 펄 · `#2563EB` 블루 · `#E5533D` 코랄 · `#F2B705` 골드 |
| 기본 강조(3단계 2차) | `#8C7DFF` Aurora 퍼플 · 빛 테두리 `#3DD6F0` · STOP `#FF5A6E` · 잉크 `#F4F5FF` · 보조 `rgba(228,231,255,.66)` |

프리셋 4종: `피클과 아이들` · `춘봉 초록` · `미니멀 화이트` · `네온` (`ThemePresets.ALL`) — Look 선택이 강조색·테두리·궤도색을 Aurora 토큰으로 함께 바꾼다(`withLook`).

## 2. 공식 AI 아바타 7종 · 8명 컬러 링 (`AgentMember`)

| 멤버 | 아바타 리소스 | 링 | 기본 |
|---|---|---|---|
| 춘봉 | `avatar_chunbong_still.png` | `#4ADE80` | `#22C55E` |
| 춘삼이 | `avatar_chunsam_still.png` | `#FACC15` | `#EAB308` |
| 뮤즈 | `avatar_muse_still.png` | `#3B82F6` | `#2563EB` |
| 클로드(1호·2호 공유) | `avatar_claude_still.png` | `#D97757` | `#D97757` |
| Codex(GPT) | `avatar_codex_still.png` | `#2F2F2F` | `#212121` |
| 제미나이 | `avatar_gemini_still.png` | `#CBD5E1` | `#64748B` |
| 그록 | `avatar_grok_still.png` | `#3A3F47` | `#16181D` |

원본: `work/ai-chatroom-ui-liquidglass-v4-2026-12-24/assets/` (공식 아바타 정본). 「누가」는 문구가 아니라 아바타 + 컬러 링이 말한다.
기본 행위자 = 춘봉(`AgentMember.DEFAULT`).

## 3. 아일랜드 치수 (dp, `IslandMetrics`)

`pillH 30` · `padding 9` · `holeGap 6` · `innerGap 8` · `leadSize(아바타) 20` · `ringSize 17` · `bubbleR 15` · `bubbleGap 6` ·
`minPillW 64` · `outlineW max(1.5px, 0.7dp)` · `cardRadius 28` · `cardGap 8` · `cardMargin 12`(태블릿 16) · `cardMaxW 420`(태블릿 380) ·
`WINDOW_MARGIN_DP 40` · `IDLE_MARGIN_DP 16` · `holeTextPadding 16`.

파생: `restWidth = holeD×0.92` (홀 없으면 `pillH×0.45`) · `idleWidth = max(minPillW, holeD+16dp)` · `cardWidth = min(screenW−2×margin, cardMaxW)` ·
`stackTop = cy + pillH/2 + 8dp` · `compactWindowHeight = round(cy + pillH/2 + 40dp)` · `windowHeightFor(bottom) = round(40dp + bottom)`.
자동 최대 폭: 폰 `min(0.56·screenW, 232dp)` · 태블릿 `min(0.40·screenW, 300dp)` · 홀 중심 좌우 여유 `2×min(cx, screenW−cx) − 16dp` 상한.

카메라 홀(`IslandGeometry`): 컷아웃 중심이 화면 중앙 ±10dp 면 `holeD = min(w,h)×0.78`, 아니면 0 · `cy = 0.53×statusBars().top`(폴백 30dp).

## 4. 아일랜드 색 (`IslandColors` — **선택 Look 토큰 연동**, `applyLook`) 3단계 2차

`IslandDirector.configure(IslandConfig)` 가 선택 Look 토큰을 `IslandColors.applyLook()` 로 반영한다:
- 몸체/카드 `glassStrong`(Aurora 는 `#101328` 88% = `0xE0101328`) · 발광 링 `accent`(`#8C7DFF`)·`accent2`(`#3DD6F0`) ·
  성공 `up`(`#34D399`) · 실패·STOP `down`(`#FF5A6E`) · 글자·외곽선은 `ink`(`#F4F5FF`) 알파 파생.
- 기본값(원본 이식 수치): `PILL_OUTLINE 0x47FFFFFF`→Aurora `ink 34%`, `MORPH_OUTLINE 0x70FFFFFF`→`ink 50%`,
  `RIM_TOP 0x38FFFFFF → RIM_BOTTOM 0x0FFFFFFF`, `TEXT_BODY 0xD9FFFFFF`, `TEXT_SECONDARY 0x99FFFFFF`.
- 글라스 톤 변경(3단계 2차): 알약 몸체 반투명 0.92 + 퍼플/시안 2겹 글로우(`drawPill`) · 카드 `glassStrong` · 배너 `glassStrong` + accent 발광 테두리.
- 커서: 공식 AI 아바타 7종 — `R.drawable` 직접 참조(`AgentMember.avatarResId`, `res/raw/keep.xml` 로 리소스 축소 보존) · 멤버 컬러 링 + 발광 헤일로.
- STOP 버튼: 선택 Look `down`(`#FF5A6E`) 글래스 알약/원 · 레드 발광 할로 · 56dp(≥48dp) · 3위치 스냅(`우하단 → 좌하단 → 우상단`).

## 5. 글자 (`IslandPaints`)

| 페인트 | 크기 | 서체 | 색 |
|---|---|---|---|
| trail(알약 문구) | 14.5sp, `tnum`, semibold | sans-serif-medium 계열 | WHITE |
| small | 12.0sp `tnum` medium | | `0x99FFFFFF` |
| title(카드 제목) | 18.0sp bold | | WHITE |
| body(카드 부제·행) | 14.5sp regular | | `0xD9FFFFFF` |

## 6. 모션 수치 (`Motion` 16 · `Springs` 13 · `IslandDirector`)

- 스프링: `PILL_GROW 0.42/0.6` · `PILL_DROP 0.36/0.55` · `PILL_RESIZE 0.34/0.72` · `PILL_SHRINK 0.32/0.78` · `PILL_GATHER 0.36/0.7` · `PILL_REGROW 0.4/0.58` ·
  `CARD_DROP 0.5/0.66` · `CARD_WIDEN 0.44/0.68` · `CARD_GROW 0.5/0.64` · `CARD_RETURN 0.3/0.9` · `CARD_FOLD 0.3/0.9` ·
  `BUBBLE_SPLIT 0.46/0.56` · `BUBBLE_MERGE 0.32/0.82` · `RUBBER_RELEASE 0.44/0.5` · `PRESS_DOWN 0.18/0.9` · `PRESS_UP 0.34/0.5`
- 씬 스프링 13: width/height 0.40/0.80(임계 0.4) · visibility 0.20/1.0 · suppress 0.25/1.0 · press 0.20/0.90 · pulse 0.30/0.55 · offsetX 0.35/0.70 · split 0.42/0.62 · pillBlob 0.20/1.0 · outlineFade 0.30/1.0 · stackDx/Dy 0.45/0.55 · shadeGate 0.30/0.90
- 카드 스프링: cy/w/h 0.45/0.75(임계 0.4) · dx 0.42/0.50(임계 0.3)
- squash & stretch: 알약 `0.12 @900dp/s` · `0.06 @400dp/s` · 카드 `0.05 @1200dp/s` · 버블 합침 반지름 `0.72×pillRadius`
- 액체: `LiquidBridge` — `MERGE_MS 110` · `RECOIL 75/190/420ms` · 스텁 `0.7/0.5` · `BASE_STRETCHED 0.55` · `FLARE 0.62` · `WAIST_HANDLE 0.28` · 허리 `min(a,b)×stretch^1.35`
- Metaball: `HANDLE_SIZE 2.4` · `MAX_NECK_SPREAD 0.55` · 허리 4dp 미만 안 그림 · 10dp 완전 불투명
- CardBridge: `BREAK 6.5dp / MERGE 2.0dp` · 킥 34/26dp(알약 height `impulse`) · `TUCK 0.75dp` · `ROUND_END 0.55` · `CARD_SPREAD 1.5` · `MIN_CARD_HALF_DP 14`
- 타이밍: `IN 260ms / OUT 110ms / SETTLE 320ms` · 슬라이드 18dp · `IN_SCALE_FROM 0.8` · `easeOutBack`(오버슈트 1.25) ·
  `ContentHandoff 220ms / COMPACT_FOCUS 380ms` · 카드 내용 230ms · 첫 내용 60ms · 등장 내용 90ms · 버블 분리(등장 후) 220ms · 버블 첫 내용 180ms · `pillBlob` 260ms 뒤 페이드 ·
  카드 내용 알파 `opening/0.25` · 접힘 38% 소멸 · 행 페이드 200ms · 스태거 30ms
- 등장: 높이 `min(rest, pillH)×0.55` · 폭 `rest×0.92` · `PILL_DROP` · 결과 유지 기본 1.5초(0.8~2.5) · 카드 자동 펼침 임계 1.5초(0.8~3.0) · 모션 속도 50~200% (`Spring.setPace`)
- 프레임: `Choreographer` 자기 예약 · 정지 시 0 · dt 상한 64ms · 그리기 예외 3회 재예약 · 정지 판정 `|x|<thr && |v|<thr×60`

## 7. 아일랜드 문구 템플릿 (`ActionPhrases.DEFAULT_TEMPLATES`)

| 동작 | 기본 문구 |
|---|---|
| cursor_move | `커서 옮기는 중…` |
| tap | `{앱} 누르는 중…` |
| long_press | `{앱} 길게 누르는 중…` |
| swipe | `{앱} 넘기는 중…` |
| type_text | `검색창에 입력 중…` (고정 — 입력 내용 금지) |
| key_back / key_home / key_recents | `뒤로 가는 중…` / `홈으로 가는 중…` / `최근 앱 여는 중…` |
| open_app | `{앱} 여는 중…` |
| screenshot | `화면 확인하는 중…` |
| 성공 | `완료! · 2.1초` |
| 미확인 | `완료 확인 못 함 · 다시 시도 안 함` |
| 보안 차단 | `잠깐 멈춤 (보안 화면)` |
| CONFIRM | `잠깐 멈춤 (확인 필요)` |
| STOP | `멈춤 — STOP` |
| 거부 | `안 됐어요 · 다시 시도 안 함` |

삽입 변수는 `{앱}` 하나뿐(`ActionPhrases.validateTemplate`). 이름 변수 없음.
