# THIRD_PARTY_NOTICES — 폰-에이전트-앱 (com.chunbong.phoneagent)

이 앱은 아래 제3자 소프트웨어의 일부를 우리 코드베이스(Kotlin)로 **재구현(Port)** 해 포함합니다.
MIT 조건에 따라 저작권 표시와 허가 표시를 원문 그대로 아래에 싣고, 이식 파일 머리 주석에도 같은 표기를 둡니다.

---

## 1. dynamicisland

- **원본**: https://github.com/sampple-korea/dynamicisland
- **기준 커밋**: `4fbf47ffa1012aea8af37c053db10a9bcd4753d6` (`4fbf47f`, 2026-12-23T13:20:01Z)
- **라이선스**: MIT License · Copyright (c) 2026 sampple-korea
- **이식 범위**: 원본의 SystemUI/LSPosed 후크(xposed/**, island/window/**, island/source/**, settings/**)는 쓰지 않았습니다.
  아래 파일의 수치·알고리즘·형상·타이밍을 노루팅 `TYPE_ACCESSIBILITY_OVERLAY` 구조에 맞게 옮겼습니다.
  원본 파일과 달라진 부분(Android `Path` → `BridgePath` 추상화, SystemUI 설정 제거, 미디어·글로우·프로스트 제거)은 각 파일 주석에 적었습니다.

### 이식(거의 그대로) — 13

| 우리 파일 (`app/src/main/java/com/chunbong/phoneagent/overlay/island/`) | 원본 파일 |
|---|---|
| `Spring.kt` | `island/graphics/Spring.java` |
| `Motion.kt` | `island/graphics/Motion.java` |
| `Easing.kt` | `island/graphics/Easing.java` |
| `LiquidBridge.kt` | `island/graphics/LiquidBridge.java` |
| `Metaball.kt` | `island/graphics/Metaball.java` |
| `Springs.kt` | `island/view/Springs.java` |
| `IslandModels.kt` (`IslandColors`) | `island/graphics/Colors.java` |
| `IslandShapes.kt` | `island/view/Shapes.java` |
| `IslandLayer.kt` | `island/view/Layer.java` |
| `IslandContentHandoff.kt` | `island/view/ContentHandoff.java` |
| `IslandCard.kt` | `island/view/Card.java` |
| `IslandCardBridge.kt` | `island/view/CardBridge.java` |
| `IslandPillPainter.kt` | `island/view/BubbleContent.java`(비율·링 상수), `island/view/CompactContent.java`(배치) |

### 적응 이식(수치·공식 이식, SystemUI 의존 제거) — 10

| 우리 파일 | 원본 파일 |
|---|---|
| `IslandMetrics.kt` (`IslandMetrics` · `IslandGeometry`) | `island/view/Metrics.java` · `island/IslandPlacement.java`(부분) |
| `IslandCompactContent.kt` | `island/view/CompactContent.java` |
| `IslandStackPainter.kt` | `island/view/StackPainter.java`(적응) |
| `IslandDirector.kt` | `island/view/Director.java`(적응 — iMode·peek·미디어·스택 제거) |
| `IslandView.kt` | `island/view/IslandView.java`(프레임 루프·paint 골격) |
| `IslandScene.kt` | `island/view/Scene.java`(불필요 플래그 제거) |
| `IslandBubbleContent.kt` | `island/view/BubbleContent.java`(글리프 대체) |
| `IslandPillPainter.kt` (`IslandPaints`) | `island/view/Paints.java`(글자 규격) |
| `IslandView.kt` (`DEFAULT_FRAME_DT`) | `island/graphics/FramePacer.java`(상수) |
| `IslandPillPainter.kt`(버블 목 spread) | `island/view/PillPainter.java`(일부) |

### 보류/참고(코드 미사용)

`island/material/FrostedSurface.java` · `MaterialPixels.java` · `MaterialShape.java` (AGSL 프로스트 유리 — API 33+ 보류, v1.2 미채택),
`island/model/IslandItem.java`(항목 모델 설계 참고), `island/window/FadeTiming.java`(결과 페이드 커브 참고), `island/view/ContentBlur.java`.

---

## 2. MIT License (원문)

```
MIT License

Copyright (c) 2026 sampple-korea

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

앱 안 「설정 → 앱 정보 → 오픈소스 라이선스」에도 같은 내용을 노출합니다(`SettingsTabScreen`).

---

## 3. 런타임 오픈소스 의존성 (Gradle)

`gradle/libs.versions.toml` 참고 — OkHttp(Apache-2.0) · kotlinx.serialization(Apache-2.0) · kotlinx.coroutines(Apache-2.0) ·
AndroidX Core/Lifecycle/Activity/Compose/Material3(Apache-2.0) · AndroidX Biometric(Apache-2.0) · CameraX(Apache-2.0) · ZXing core(Apache-2.0).
외부 분석 SDK·Firebase·광고·Shizuku API·LSPosed API 는 **포함하지 않았습니다**.
