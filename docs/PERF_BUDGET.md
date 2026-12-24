# PERF_BUDGET — 배터리·RAM·발열 예산 (실측 전 제안값)

정본: `PHONE_AGENT_MASTER_PLAN.md` v1.2 §8·§13-10. **아래 수치는 전부 제안값이며 실기기 검증 전 `[미확인]`이다.** 7단계에서 실측해 이 표를 확정한다.

## 1. 상태별 예산

| 상태 | 오버레이 창 | CPU·프레임 | RAM(PSS) | 네트워크 | 비고 |
|---|---|---|---|---|---|
| OFF(평소) | **0** | ≈0% · 프레임 0 | 잔류 RAM 실측 필요 | 0 | FGS·소켓·알림·유리판·STOP·아일랜드 창 0. 접근성 서비스 바인딩은 시스템이 유지할 수 있음(`disableSelf()` 미사용) |
| ARMED(켜짐·무동작) | STOP 1 (아일랜드 0) | 평균 <1% 목표 | 수십 MB ~ ≤120MB 목표 | 아웃바운드 WSS 1 · ping 30초 | wake lock 없음 · FGS `specialUse` |
| ARMED_SCREEN_OFF | 0 | ≈0% | 동일 | 끊김 허용(재연결 대기) | 명령 거부 · 화면 켜짐 시 재연결 |
| PAUSED_LOCKED | 0 | ≈0% | 동일 | 끊김 | 잠금 해제 시 직전 ARMED 계열만 복귀 |
| PREVIEW(250ms) | 유리판 1 + STOP 1 + 아일랜드 1(비터치) | 스프링 움직이는 동안만 60fps | 뷰 + 아바타 20dp 캐시 | 요청·응답 수 KB | 첫 프레임 기준 리드타임 시작 |
| ACTING·VERIFYING | 위와 같음 | 순간 피크 | 비트맵 ≤2장 | 스크린샷 응답 ≤150KB(요청 시) | 제스처 1회 ≤600~850ms(리드 250ms 포함) |
| 결과 유지(1.5초) | 알약+버블(또는 카드 1장) | 버블 분리·합류 동안만 | 같음 | 0 | 정지 후 removeView |
| 카드 펼침(자동, 최대 ~5초) | 창 1(높이 확장) | 같음 | + 카드 텍스트 레이아웃 | 0 | 블러·프로스트·글로우 0 |

## 2. 제외한 비용원

AGSL 프로스트(픽셀 캡처) · `RenderEffect` 블러 · 글로우 마스크 비트맵 · 오디오 캡처 · 파형 · 앨범 아트 색 추출 · Lottie · 알림 수신 · `CompositionSamplingListener` · 상시 wake lock · 폴링 · 센서 · 위치 · MediaProjection · 비디오 인코딩.

## 3. 구현이 지키는 절약 규칙

- `Spring`: 정지 판정(`|x|<thr && |v|<thr×60`) 시 `isAtRest=true` → `Choreographer` 자기 예약 중단(정지 시 0프레임).
- `IslandOverlayController.hideImmediately()` / `removeWindow()`: `removeViewImmediate` + `IslandView.release()`(비트맵 캐시 해제).
- `GlassOverlayView`: 1회 재생 후 `onFinished` → 창 제거(유휴 시 유리판 창 0).
- 노드 트리: 깊이 12 · 300노드 상한(`Guardrails.TREE_MAX_DEPTH/NODES`).
- 스크린샷: 보안 확인 캡처는 성공/실패 신호만, 비트맵 즉시 recycle. 요청 스크린샷은 폭 ≤720px JPEG.
- 감사 로그: 필드 화이트리스트(명령 ID·결과만) · 7일 로테이션.

## 4. 실측 계획 (7단계, `[미확인]`)

| 측정 | 명령/도구 | 목표 |
|---|---|---|
| OFF PSS | `adb shell dumpsys meminfo com.chunbong.phoneagent` | 잔류 RAM 기록(접근성 바인딩 포함) |
| ARMED PSS·CPU | 같은 명령 + `adb shell top -n 1` | PSS ≤120MB · CPU <1% |
| 아일랜드 add/remove 지연 | Perfetto / logcat 타임스탬프 | ≤30ms |
| 동작 중 PSS 증가 | 동작 100회 전후 dumpsys | ≤8MB |
| 배터리 | `dumpsys batterystats` · One UI 배터리 사용량 | ARMED 1시간 세션 |
| 화면 꺼짐 후 재연결 지연 | 화면 켜기 → AUTHENTICATED logcat | 기록(Doze 세션 유지율 포함) |
| 250ms 체감 | 실기기 화면 녹화 | 리플→탭 간격 |

## 5. `[미확인]` 번호(§13-11)

17. `TYPE_ACCESSIBILITY_OVERLAY` 의 One UI 상태바 대비 z-order → 겹치면 「행잉 아일랜드」 폴백(`IslandPlacement.HANGING`, 디자인 탭).
18. 접근성 서비스 컨텍스트의 `WindowMetrics`·`displayCutout`·`statusBars()` 값 정확도.
19. 오버레이 add/remove 1회 지연 · 동작 중 PSS · 배터리.
20. `FLAG_NOT_TOUCHABLE` 접근성 오버레이가 일반 터치·`dispatchGesture`·STOP 터치를 방해하지 않는지.
21. 접근성 오버레이 View 의 하드웨어 가속·60fps 실현(API 30~34, `setRequestedFrameRate` 미사용).
22. 비대칭 펀치홀·폴더블·가로 모드 배치(가로는 숨김 기본).
