# 📱 [폰-에이전트-앱] Aurora Glass 디자인 정본 스펙

- 출처: `work/glass-stats-dashboard/app/src/glass-admin-web/looks.ts` (혜성 님 `2026-12-24 20:57` 직접 지정: `"이거랑 디자인 똑같이 해줘 에이전트 앱도"` + `"더 자세히 기록하고 명령해"`)
- 적용 대상: `📱 [폰-에이전트-앱]` (`com.chunbong.phoneagent`, `work/phone-agent-app-v1/`)
- 분리 원칙: `🥒 [피클과 아이들]`(`com.chunbong.aichatroom`)과는 완전히 별개 앱.

## 1. 5개 테마 토큰 (Verbatim from `looks.ts`)

기본 테마: **`aurora` (오로라)** — SharedPreferences/DataStore에 선택 테마 영구 저장.

### 1) `aurora` (기본 · dark)
- `base`: `#070A18`
- `lights`: `["#5B4BFF", "#13B8D6", "#D9468F"]`
- `glass`: `rgba(22, 26, 52, 0.42)` / `glassStrong`: `rgba(16, 19, 40, 0.58)`
- `rim`: `rgba(255, 255, 255, 0.12)` / `edge`: `rgba(255, 255, 255, 0.22)`
- `shadow`: `rgba(2, 3, 14, 0.55)`
- `ink`: `#F4F5FF` / `ink2`: `rgba(228, 231, 255, 0.66)` / `ink3`: `rgba(228, 231, 255, 0.40)`
- `line`: `rgba(255, 255, 255, 0.08)` / `well`: `rgba(255, 255, 255, 0.06)`
- `accent`: `#8C7DFF` / `accent2`: `#3DD6F0` / `accent3`: `#FF6FB1` / `accent4`: `#FFC25C`
- `up`: `#34D399` / `down`: `#FF5A6E`

### 2) `daylight` (light)
- `base`: `#E9EEF9` · `lights`: `["#9FB4FF", "#FFC2DD", "#9BE3F2"]`
- `glass`: `rgba(255, 255, 255, 0.52)` / `glassStrong`: `rgba(255, 255, 255, 0.68)`
- `rim`: `rgba(255, 255, 255, 0.85)` / `edge`: `#FFFFFF` · `shadow`: `rgba(40, 52, 110, 0.16)`
- `ink`: `#0D1226` / `ink2`: `rgba(13, 18, 38, 0.62)` / `ink3`: `rgba(13, 18, 38, 0.40)`
- `line`: `rgba(13, 18, 38, 0.07)` / `well`: `rgba(13, 18, 38, 0.05)`
- `accent`: `#4F46E5` / `accent2`: `#0EA5E9` / `accent3`: `#EC4899` / `accent4`: `#F59E0B`
- `up`: `#16A34A` / `down`: `#E11D48`

### 3) `sunset` (dark)
- `base`: `#130A0F` · `lights`: `["#FF6A3D", "#C2337A", "#6D3CE0"]`
- `glass`: `rgba(44, 20, 30, 0.42)` / `glassStrong`: `rgba(34, 15, 24, 0.60)`
- `rim`: `rgba(255, 228, 214, 0.13)` / `edge`: `rgba(255, 228, 214, 0.24)` · `shadow`: `rgba(10, 2, 6, 0.55)`
- `ink`: `#FFF4EE` / `ink2`: `rgba(255, 236, 226, 0.66)` / `ink3`: `rgba(255, 236, 226, 0.40)`
- `line`: `rgba(255, 236, 226, 0.08)` / `well`: `rgba(255, 236, 226, 0.06)`
- `accent`: `#FF8A4C` / `accent2`: `#FFC163` / `accent3`: `#FF5C9A` / `accent4`: `#B48CFF`
- `up`: `#4ADE80` / `down`: `#FF4D5E`

### 4) `lagoon` (light)
- `base`: `#E4F2F1` · `lights`: `["#7EE3D0", "#9CC9FF", "#E7F59A"]`
- `glass`: `rgba(255, 255, 255, 0.50)` / `glassStrong`: `rgba(255, 255, 255, 0.66)`
- `rim`: `rgba(255, 255, 255, 0.85)` / `edge`: `#FFFFFF` · `shadow`: `rgba(18, 74, 70, 0.15)`
- `ink`: `#08201E` / `ink2`: `rgba(8, 32, 30, 0.62)` / `ink3`: `rgba(8, 32, 30, 0.40)`
- `line`: `rgba(8, 32, 30, 0.07)` / `well`: `rgba(8, 32, 30, 0.05)`
- `accent`: `#0E8F82` / `accent2`: `#2F7CF6` / `accent3`: `#E2683C` / `accent4`: `#9A62F0`
- `up`: `#15A34A` / `down`: `#DC2F45`

### 5) `graphite` (dark)
- `base`: `#0A0B0D` · `lights`: `["#2B3A55", "#1F4FA8", "#3A3F48"]`
- `glass`: `rgba(38, 40, 46, 0.42)` / `glassStrong`: `rgba(28, 30, 35, 0.62)`
- `rim`: `rgba(255, 255, 255, 0.10)` / `edge`: `rgba(255, 255, 255, 0.20)` · `shadow`: `rgba(0, 0, 0, 0.60)`
- `ink`: `#F5F5F7` / `ink2`: `rgba(235, 235, 245, 0.62)` / `ink3`: `rgba(235, 235, 245, 0.38)`
- `line`: `rgba(255, 255, 255, 0.07)` / `well`: `rgba(255, 255, 255, 0.06)`
- `accent`: `#0A84FF` / `accent2`: `#64D2FF` / `accent3`: `#BF5AF2` / `accent4`: `#FFD60A`
- `up`: `#30D158` / `down`: `#FF453A`

## 2. 화면·컴포넌트 규격 (Compose)

- **배경 (`AuroraBackground`)**: `base` 단색 위에 `lights[0..2]` 방사형 그라데이션(`alpha 0.28~0.42`, 큰 반경) 3개 레이어 배치. 과도한 반사광으로 글씨 대비가 죽지 않도록 상단 카드 영역 가독성 유지.
- **글래스 카드 (`GlassCard`)**: `RoundedCornerShape(22.dp)`, 배경 `glass`, 상하단 얇은 `1.dp` 보더(`rim` → 상단 `edge` 하이라이트), 내부 패딩 `16.dp`, 카드 간격 `12.dp`.
- **핵심 수치/상태 뱃지**: `up`(`#34D399`, 정상·연결됨) / `down`(`#FF5A6E`, 차단·STOP·오류) / `accent`~`accent4`(진행·대기·도구 상태).
- **하단 플로팅 탭 바**: 높이 `60.dp`, `glassStrong` 배경 + `1.dp rim` 보더, 각 탭 터치 영역 최소 `48.dp × 48.dp`. 탭 4개(`홈` · `제어/보안` · `아일랜드/커서` · `테마/설정`).
- **타이포그래피**: 제목 `22~24sp Bold` (`ink`), 본문 `14~15sp` (`ink`), 보조 설명 `12sp` (`ink2`), 캡션/힌트 `11sp` (`ink3`).
- **아일랜드 오버레이 (`TYPE_ACCESSIBILITY_OVERLAY`)**:
  - 기본: `glassStrong` 반투명 다크 알약(`#101328` 88%) + `1.dp` `accent`/`accent2` 발광 테두리 + 공식 AI 아바타 원형 링 + **실시간 액션 문구**(예: `"커서 옮기는 중…"`, `"앱 여는 중…"`, `"완료! · 2.1초"`)
  - 터치 무방해(`FLAG_NOT_TOUCHABLE`), 동작 중에만 표시.
- **STOP 버튼 오버레이**: `down`(`#FF5A6E`) 글래스 알약 + 흰색 볼드 `STOP` 텍스트, `3위치 스냅`(좌하/우하/상단 중앙) + `48.dp` 이상 터치 영역.

## 3. 필수 구현·검증 체크리스트
1. `GlassTheme.kt`에 위 5개 테마 토큰을 **HEX/alpha 그대로** 정의(임의 변경 금지).
2. 테마 설정 탭에 5개 프리셋(`오로라 · 데이라이트 · 선셋 · 라군 · 그래파이트`) 실시간 전환 칩 + 저장(`DataStore`/`SharedPreferences`).
3. 모든 메인 화면(`홈 · 연결/QR · 보안/차단 · 아일랜드/커서 · 테마/설정`)에 `AuroraBackground` + `GlassCard` 적용.
4. 오버레이(아일랜드·커서·`STOP`)도 선택 테마의 `glassStrong`·`accent`·`down` 연동.
5. `./gradlew testDebugUnitTest` + `lint` + `assembleDebug` 통과(신규 테마/대비 테스트 포함).
6. 가능 시 Compose Preview 또는 렌더 스크린샷으로 `aurora` + `daylight` 확인.
