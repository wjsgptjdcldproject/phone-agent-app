package com.chunbong.phoneagent.overlay

/**
 * v0.2.3 — 「C · 펄 글래스 오로라」 **AGSL 셰이더 정본**(RuntimeShader · API 33+).
 *
 *  · [TOUCH] — 터치 코어(진주빛 광원 렌즈 Ø172px≈57dp · 1.5px 콘익 오로라 림 · 리플 2겹 420ms):
 *    한 프로그램 3패스 — `uPass 0` 블룸+플래시(PLUS) · `uPass 1` 진주 광원 오브(SRC_OVER) · `uPass 2` 림+글린트+리플(PLUS).
 *  · [SWEEP] — 좌→우 앱 전환 스윕 720ms(투명 굴절 유리광 밴드 + 옛 화면 패럴럭스 + 진주 글린트 12점).
 *    `uOld`(옛 화면 스크린샷)은 `RuntimeShader.setInputShader` 로 묶는다. 옛 화면이 없으면 `uHasOld=0` → 밴드만.
 *
 * 두 셰이더는 오프라인 Skia(SkSL) 컴파일러로 렌더 대조 검증했다:
 * `work/phone-agent-v023-pearl-shader-2026-12-27/render_check.py` (시안 정본 frames/C_*.png 와 나란히 비교).
 * 셰이더의 좌표계는 View 로컬 픽셀(px)이다. 모든 치수는 시안(1080px·density 3) 픽셀 × 유니폼 배율.
 * 타임라인 계산은 셰이더가 하지 않는다 — Kotlin [com.chunbong.phoneagent.core.TouchTracePolicy]·
 * [com.chunbong.phoneagent.core.AuroraPearlPolicy] 가 유니폼으로 넘긴다.
 */
object AuroraPearlShaders {

    /** 터치 코어 유니폼 이름 — 셰이더 `uniform` 선언과 1:1 (단위 테스트로 대조). */
    val TOUCH_UNIFORMS: List<String> = listOf("uCenter", "uK", "uScale", "uAlpha", "uFlash", "uRot", "uWindowHalf", "uPass", "uRing1T", "uRing1R", "uRing1A", "uRing2T", "uRing2R", "uRing2A")

    /** 스윕 유니폼 이름 — 셰이더 `uniform` 선언과 1:1. */
    val SWEEP_UNIFORMS: List<String> = listOf("uSize", "uP", "uSx", "uHasOld")

    /** 스윕의 옛 화면 자식 셰이더 이름(`uniform shader uOld;`). */
    const val SWEEP_OLD_CHILD = "uOld"

    /** 터치 코어 AGSL — `half4 main(float2 p)` · 3패스(`uPass`). */
    const val TOUCH: String = """// ============================================================
// 폰-에이전트 v0.2.3 — 「C · 펄 글래스 오로라」 터치 코어 AGSL (RuntimeShader · API 33+)
//  · 1 프로그램 · 3 패스(uPass 0 = bloom + flash [PLUS] / 1 = 진주 광원 렌즈 오브 [SRC_OVER] / 2 = 콘익 림 + 글린트 + 2겹 리플 [PLUS])
//  · 시각 정본: work/phone-agent-v022-aurora-concepts-2026-12-27/src/aurora.js drawPearlTouch()
//  · 치수 단위: 「1080px · density 3」 시안 픽셀 × uK(density/3) × uScale(등장 스케일 0.55→1.0)
//  · 타임라인(등장 90ms · 탭 리드 80ms · 총 950ms · 페이드 650→950ms · 리플 420ms 2겹)은
//    Kotlin TouchTracePolicy 가 계산해 유니폼으로 넘긴다(셰이더는 시간 계산 0).
// ============================================================
const float PI = 3.14159265358979;
const float3 C_PEARL = float3(1.0, 0.9765, 0.9569);
const float3 C_PINK  = float3(1.0, 0.6510, 0.8078);
const float3 C_AQUA  = float3(0.4078, 0.8941, 0.8549);
const float3 C_LAV   = float3(0.7176, 0.6196, 1.0);
const float3 C_GOLD  = float3(1.0, 0.8157, 0.5176);
const float3 C_MINT  = float3(0.5961, 0.9255, 0.7529);
const float3 C_WHITE = float3(1.0, 1.0, 1.0);

uniform float2 uCenter;
uniform float  uK;
uniform float  uScale;
uniform float  uAlpha;
uniform float  uFlash;
uniform float  uRot;
uniform float  uWindowHalf;
uniform float  uPass;
uniform float  uRing1T;
uniform float  uRing1R;
uniform float  uRing1A;
uniform float  uRing2T;
uniform float  uRing2R;
uniform float  uRing2A;

float fract1(float x) { return x - floor(x); }

float2 rot2(float2 v, float a) {
  float c = cos(a);
  float s = sin(a);
  return float2(c * v.x - s * v.y, s * v.x + c * v.y);
}

// 콘익 오로라 팔레트 — aqua → pink → lav → mint → gold → aqua
float3 conicPalette(float f) {
  float u = fract1(f);
  if (u < 0.2) return mix(C_AQUA, C_PINK, u / 0.2);
  if (u < 0.4) return mix(C_PINK, C_LAV, (u - 0.2) / 0.2);
  if (u < 0.6) return mix(C_LAV, C_MINT, (u - 0.4) / 0.2);
  if (u < 0.8) return mix(C_MINT, C_GOLD, (u - 0.6) / 0.2);
  return mix(C_GOLD, C_AQUA, (u - 0.8) / 0.2);
}

// 오브 sheen(콘익) 불투명도 — aqua .82 · pink .80 · lav .84 · gold .76 · mint .76
float sheenAlpha(float f) {
  float u = fract1(f);
  if (u < 0.2) return mix(0.82, 0.80, u / 0.2);
  if (u < 0.42) return mix(0.80, 0.84, (u - 0.2) / 0.22);
  if (u < 0.62) return mix(0.84, 0.76, (u - 0.42) / 0.2);
  if (u < 0.8) return mix(0.76, 0.76, (u - 0.62) / 0.18);
  return mix(0.76, 0.82, (u - 0.8) / 0.2);
}

// 진주빛 블룸 — [0 white .34][.28 pearl .22][.52 lav .17][.76 aqua .09][1 lav 0]
float4 bloomRamp(float t) {
  if (t < 0.28) return float4(mix(C_WHITE, C_PEARL, t / 0.28), mix(0.34, 0.22, t / 0.28));
  if (t < 0.52) return float4(mix(C_PEARL, C_LAV, (t - 0.28) / 0.24), mix(0.22, 0.17, (t - 0.28) / 0.24));
  if (t < 0.76) return float4(mix(C_LAV, C_AQUA, (t - 0.52) / 0.24), mix(0.17, 0.09, (t - 0.52) / 0.24));
  return float4(mix(C_AQUA, C_LAV, clamp((t - 0.76) / 0.24, 0.0, 1.0)), mix(0.09, 0.0, clamp((t - 0.76) / 0.24, 0.0, 1.0)));
}

// 오브 기본 색 — [0 white 1][.22 pearl 1][.46 lav 1][.68 aqua .98][.86 pink .94][1 pink .66]
float4 orbBaseRamp(float t) {
  if (t < 0.22) return float4(mix(C_WHITE, C_PEARL, t / 0.22), 1.0);
  if (t < 0.46) return float4(mix(C_PEARL, C_LAV, (t - 0.22) / 0.24), 1.0);
  if (t < 0.68) return float4(mix(C_LAV, C_AQUA, (t - 0.46) / 0.22), 1.0);
  if (t < 0.86) return float4(mix(C_AQUA, C_PINK, (t - 0.68) / 0.18), mix(0.98, 0.94, (t - 0.68) / 0.18));
  float f = clamp((t - 0.86) / 0.14, 0.0, 1.0);
  return float4(C_PINK, mix(0.94, 0.66, f));
}

// 오브 내부 하이라이트 — [0 white 1][.36 pearl .74][.78 pearl .12][1 pearl 0]
float4 orbInnerRamp(float t) {
  if (t < 0.36) return float4(mix(C_WHITE, C_PEARL, t / 0.36), mix(1.0, 0.74, t / 0.36));
  if (t < 0.78) return float4(C_PEARL, mix(0.74, 0.12, (t - 0.36) / 0.42));
  return float4(C_PEARL, mix(0.12, 0.0, clamp((t - 0.78) / 0.22, 0.0, 1.0)));
}

// 부드러운 선(가우시안 단면) — |dist| ≤ halfW 는 1, 바깥은 σ 로 감쇠
float softBand(float dist, float halfW, float sigma) {
  float e = max(0.0, abs(dist) - halfW);
  float s = max(0.0001, sigma);
  return exp(-0.5 * (e * e) / (s * s));
}

// 오차함수 근사(Abramowitz–Stegun 7.1.27, 최대오차 5e-4)
float erfA(float x) {
  float s = sign(x);
  float ax = abs(x);
  float t = 1.0 / (1.0 + 0.278393 * ax + 0.230389 * ax * ax + 0.000972 * ax * ax * ax + 0.078108 * ax * ax * ax * ax);
  float tt = t * t;
  return s * (1.0 - tt * tt);
}

// CSS blur(σ) 를 적용한 획(폭 2·halfW) — 가우시안 컨볼루션(erf) 그대로
float blurBand(float dist, float halfW, float sigma) {
  float s = max(0.0001, sigma) * 1.41421356;
  return 0.5 * (erfA((halfW - dist) / s) + erfA((halfW + dist) / s));
}

// 또렷한 선
float crisp(float dist, float halfW) {
  return 1.0 - smoothstep(halfW - 0.5, halfW + 0.5, abs(dist));
}

// 원호(캔버스 arc+a0..a1·둥근 끝) — 반지름 radius 위, 각도 ang ∈ [a0, a1]
float arcCov(float d, float radius, float halfW, float ang, float a0, float a1) {
  float line = 1.0 - smoothstep(halfW - 0.5, halfW + 0.5, abs(d - radius));
  float pad = (halfW + 0.5) / max(radius, 1.0);
  float m = smoothstep(a0 - pad, a0 + pad, ang) * (1.0 - smoothstep(a1 - pad, a1 + pad, ang));
  return line * m;
}

// 리플 링 1겹 — 콘익 얇은 림 + 핑크/라벤더 글로우 + 내부 흰 굴절 호 + 글린트 점 (가산)
float3 rippleLayer(float2 q, float d, float ang, float t, float r, float ra, float idx, float rot, float k, float A) {
  if (t < 0.0 || t >= 1.0 || ra <= 0.002) return float3(0.0);
  float lw = max(2.0, (3.4 - idx * 0.5) * (1.0 - 0.32 * t)) * k;
  float st = idx * 0.25 + rot * 0.5;
  float3 cc = conicPalette((ang - st) / (2.0 * PI));
  float3 acc = float3(0.0);
  acc += C_PINK * (blurBand(d - r, lw * 4.0, 14.0 * k) * ra * 0.42);
  acc += C_LAV * (blurBand(d - r, lw * 2.0, 7.0 * k) * ra * 0.36);
  acc += cc * (blurBand(d - r, lw * 0.8, 1.2 * k) * ra * 0.65);
  acc += cc * (crisp(d - r, lw * 0.5) * ra);
  float rr = max(1.0, r - lw * 3.8);
  acc += C_WHITE * (arcCov(d, rr, lw * 0.45, ang, -PI * 0.88, -PI * 0.46) * ra * 0.78);
  acc += C_WHITE * (arcCov(d, rr, lw * 0.35, ang, PI * 0.12, PI * 0.36) * ra * 0.35);
  float2 dp = float2(cos(-1.15), sin(-1.15)) * r;
  float dg = length(q - dp) / max(1.0, lw * 7.0);
  float glow = 0.0;
  if (dg < 1.0) {
    if (dg < 0.42) glow = mix(1.0, 0.55, dg / 0.42);
    else glow = mix(0.55, 0.0, (dg - 0.42) / 0.58);
  }
  acc += C_WHITE * (glow * ra * 0.85);
  return acc;
}

half4 main(float2 p) {
  float2 q = p - uCenter;
  float d = length(q);
  float k = uK;
  float s = uScale;
  float A = clamp(uAlpha, 0.0, 1.0);
  if (A <= 0.003) return half4(0.0);
  float R = 86.0 * k * s;
  float winFade = 1.0 - smoothstep(uWindowHalf * 0.84, uWindowHalf * 0.99, d);
  float ang = atan(q.y, q.x);

  if (uPass < 0.5) {
    // ---------- pass 0 : 진주빛 블룸 + 탭 순간 플래시 (가산) ----------
    float3 acc = float3(0.0);
    float tb = d / max(1.0, 380.0 * k * s);
    if (tb < 1.0) {
      float4 c = bloomRamp(tb);
      acc += c.rgb * (c.a * A);
    }
    float2 l1 = rot2(q, -uRot);
    float t1 = length(float2(l1.x, l1.y / 0.625)) / max(1.0, 320.0 * k * s);
    if (t1 < 1.0) {
      float a1 = t1 < 0.5 ? mix(0.30, 0.15, t1 / 0.5) : mix(0.15, 0.0, (t1 - 0.5) / 0.5);
      acc += C_PINK * (a1 * A);
    }
    float2 l2 = rot2(q, -(uRot + PI * 0.5));
    float t2 = length(float2(l2.x, l2.y / (190.0 / 300.0))) / max(1.0, 300.0 * k * s);
    if (t2 < 1.0) {
      float a2 = t2 < 0.5 ? mix(0.26, 0.13, t2 / 0.5) : mix(0.13, 0.0, (t2 - 0.5) / 0.5);
      acc += C_AQUA * (a2 * A);
    }
    float fl = clamp(uFlash, 0.0, 1.0);
    if (fl > 0.01) {
      float tf = d / max(1.0, 220.0 * k * s);
      if (tf < 1.0) {
        float a;
        if (tf < 0.3) a = mix(0.27, 0.17, tf / 0.3);
        else if (tf < 0.6) a = mix(0.17, 0.12, (tf - 0.3) / 0.3);
        else a = mix(0.12, 0.0, (tf - 0.6) / 0.4);
        acc += mix(C_WHITE, C_PINK, smoothstep(0.0, 1.0, tf)) * (a * fl * A);
      }
      float fp = 1.0 - fl;
      float fr = (48.0 * s + 104.0 * fp) * k;
      float cov = blurBand(d - fr, 2.5 * (1.0 - 0.5 * fp) * k, 1.6 * k);
      acc += C_WHITE * (cov * fl * 0.62 * A);
    }
    acc *= winFade;
    float am = max(acc.x, max(acc.y, acc.z));
    return half4(acc.x, acc.y, acc.z, clamp(am, 0.0, 1.0));
  }

  if (uPass < 1.5) {
    // ---------- pass 1 : 진주 광원 렌즈 오브 (source-over) ----------
    if (d > R) return half4(0.0);
    float t = d / max(1.0, R);
    float4 c = orbBaseRamp(t);
    float fu = (ang - uRot) / (2.0 * PI);
    float3 sheen = conicPalette(fu);
    float sa = sheenAlpha(fu);
    c = float4(mix(c.rgb, sheen, sa), 1.0);
    float2 hp = p - (uCenter + float2(-0.08 * R, -0.10 * R));
    float ti = length(hp) / max(1.0, 0.54 * R);
    if (ti < 1.0) {
      float4 h = orbInnerRamp(ti);
      c.rgb = c.rgb + h.rgb * h.a;
    }
    float r70 = R * 0.70;
    c.rgb = mix(c.rgb, C_WHITE, arcCov(d, r70, R * 0.025, ang, -2.72, -2.02) * 0.50);
    c.rgb = mix(c.rgb, C_WHITE, arcCov(d, r70, R * 0.0175, ang, -1.96, -1.60) * 0.30);
    c.rgb = mix(c.rgb, C_PINK, arcCov(d, r70, R * 0.02, ang, 0.30, 1.05) * 0.75);
    c.rgb = mix(c.rgb, C_AQUA, arcCov(d, r70, R * 0.0175, ang, 1.75, 2.30) * 0.70);
    float2 sp = p - (uCenter + float2(-0.36 * R, -0.38 * R));
    float ts = length(sp) / max(1.0, 0.26 * R);
    if (ts < 1.0) {
      float a = ts < 0.5 ? mix(1.0, 0.5, ts / 0.5) : mix(0.5, 0.0, (ts - 0.5) / 0.5);
      c.rgb = mix(c.rgb, C_WHITE, a);
    }
    float te = clamp((t - 0.80) / 0.20, 0.0, 1.0);
    c.rgb = mix(c.rgb, float3(0.118, 0.078, 0.275), te * 0.20);
    float mask = 1.0 - smoothstep(0.93, 1.0, t);
    float alpha = c.a * mask * A;
    return half4(c.rgb.x * alpha, c.rgb.y * alpha, c.rgb.z * alpha, alpha);
  }

  // ---------- pass 2 : 1.5px 콘익 오로라 림 + 글린트 + 2겹 리플 (가산) ----------
  float3 acc = float3(0.0);
  float rRim = R * 0.985;
  acc += C_PINK * (blurBand(d - rRim, 8.0 * s * k, 10.0 * k) * 0.40 * A);
  float3 rc = conicPalette((ang - uRot) / (2.0 * PI));
  acc += rc * (blurBand(d - rRim, 1.7 * s * k, 1.2 * k) * 0.90 * A);
  acc += rc * (crisp(d - rRim, 0.95 * s * k) * 1.0 * A);
  acc += C_WHITE * (arcCov(d, rRim, 1.6 * s * k, ang, -2.55, -1.25) * 0.90 * A);
  float fl = clamp(uFlash, 0.0, 1.0);
  if (fl > 0.01) {
    float2 gv = rot2(p - (uCenter + float2(-0.12 * R, -0.14 * R)), -0.3);
    float len = max(1.0, 100.0 * s * k);
    float th = max(0.5, 3.4 * s * k);
    float v1 = 1.0 - (abs(gv.x) / (th * 2.0) + abs(gv.y) / len);
    float v2 = 1.0 - (abs(gv.x) / len + abs(gv.y) / (th * 2.0));
    float spk = clamp(max(v1, v2), 0.0, 1.0);
    acc += C_WHITE * (pow(spk, 1.6) * fl * 0.72 * A);
  }
  acc += rippleLayer(q, d, ang, uRing1T, uRing1R, uRing1A, 0.0, uRot, k, A);
  acc += rippleLayer(q, d, ang, uRing2T, uRing2R, uRing2A, 1.0, uRot, k, A);
  acc *= winFade;
  float am = max(acc.x, max(acc.y, acc.z));
  return half4(acc.x, acc.y, acc.z, clamp(am, 0.0, 1.0));
}"""

    /** 좌→우 스윕 AGSL — `half4 main(float2 p)` · `uniform shader uOld`. */
    const val SWEEP: String = """// ============================================================
// 폰-에이전트 v0.2.3 — 「C · 펄 글래스 오로라」 좌→우 앱 전환 스윕 AGSL (RuntimeShader · API 33+)
//  · 한 패스: 경계 오른쪽 = 옛 화면(uOld, +58px 패럴랙스) · 왼쪽 = 투명(뒤에서 실제 새 화면이 드러남)
//  · 720ms · front(p) = 20 + 1100·p^0.92 · 경계 곡선 58·(0.5−y/H) + 13·sin(2.2π·y/H + 0.4)
//  · 투명 굴절 유리광 밴드(−280 → +160) + 흰 물결 4줄 + 오로라 스트릭 5줄 + 유리 테두리 + 진주 글린트 12점
//  · 시각 정본: src/aurora.js drawPearlSwipe()  · 치수 단위: 1080px 시안 픽셀 × uSx(viewW/1080)
//  · 보안 화면 등 옛 화면 캡처가 없으면 uHasOld=0 — 밴드만 그린다(밴드 온리 폴백)
// ============================================================
const float PI = 3.14159265358979;
const float3 C_PEARL = float3(1.0, 0.9765, 0.9569);
const float3 C_PINK  = float3(1.0, 0.7255, 0.8471);
const float3 C_AQUA  = float3(0.4980, 0.9216, 0.8824);
const float3 C_LAV   = float3(0.7686, 0.6824, 1.0);
const float3 C_GOLD  = float3(1.0, 0.8627, 0.6275);
const float3 C_MINT  = float3(0.6824, 0.9490, 0.8118);
const float3 C_WHITE = float3(1.0, 1.0, 1.0);

uniform shader uOld;
uniform float2 uSize;
uniform float  uP;
uniform float  uSx;
uniform float  uHasOld;

float wrap1(float x, float y) { return x - y * floor(x / y); }

float softBand(float dist, float halfW, float sigma) {
  float e = max(0.0, abs(dist) - halfW);
  float s = max(0.0001, sigma);
  return exp(-0.5 * (e * e) / (s * s));
}

float erfA(float x) {
  float s = sign(x);
  float ax = abs(x);
  float t = 1.0 / (1.0 + 0.278393 * ax + 0.230389 * ax * ax + 0.000972 * ax * ax * ax + 0.078108 * ax * ax * ax * ax);
  float tt = t * t;
  return s * (1.0 - tt * tt);
}

float blurBand(float dist, float halfW, float sigma) {
  float s = max(0.0001, sigma) * 1.41421356;
  return 0.5 * (erfA((halfW - dist) / s) + erfA((halfW + dist) / s));
}

// 밴드 가로 그라데이션 — aqua 0@0 · aqua .16@.14 · pink .30@.34 · lav .30@.52 · gold .30@.68 · pearl .62@.82 · white .80@.92 · white 0@1
float4 bandRamp(float g) {
  float t = clamp(g, 0.0, 1.0);
  if (t < 0.14) return float4(C_AQUA, mix(0.0, 0.16, t / 0.14));
  if (t < 0.34) return float4(mix(C_AQUA, C_PINK, (t - 0.14) / 0.20), mix(0.16, 0.30, (t - 0.14) / 0.20));
  if (t < 0.52) return float4(mix(C_PINK, C_LAV, (t - 0.34) / 0.18), 0.30);
  if (t < 0.68) return float4(mix(C_LAV, C_GOLD, (t - 0.52) / 0.16), 0.30);
  if (t < 0.82) return float4(mix(C_GOLD, C_PEARL, (t - 0.68) / 0.14), mix(0.30, 0.62, (t - 0.68) / 0.14));
  if (t < 0.92) return float4(mix(C_PEARL, C_WHITE, (t - 0.82) / 0.10), mix(0.62, 0.80, (t - 0.82) / 0.10));
  return float4(C_WHITE, mix(0.80, 0.0, (t - 0.92) / 0.08));
}

float3 streakColor(float k) {
  if (k < 0.5) return C_AQUA;
  if (k < 1.5) return C_PINK;
  if (k < 2.5) return C_LAV;
  if (k < 3.5) return C_GOLD;
  return C_MINT;
}

half4 main(float2 p) {
  float p01 = clamp(uP, 0.0, 1.0);
  float H = max(1.0, uSize.y);
  float sx = uSx;
  float yn = p.y / H;
  float front = (20.0 + 1100.0 * pow(p01, 0.92)) * sx;
  float curve = (58.0 * (0.5 - yn) + 13.0 * sin(yn * PI * 2.2 + 0.4)) * sx;
  float bnd = front + curve;
  float dx = p.x - bnd;

  float3 add = float3(0.0);
  float baseA = 0.0;
  float3 baseC = float3(0.0);

  // ① 경계 오른쪽 = 옛 화면(패럴랙스 +58px)
  if (uHasOld > 0.5 && dx >= 0.0) {
    float enter = 1.0 - pow(1.0 - p01, 3.0);
    float oldOff = enter * 58.0 * sx;
    float2 sp = clamp(p - float2(oldOff, 0.0), float2(0.0), uSize - float2(1.0));
    half4 o = uOld.eval(sp);
    baseC = float3(o.rgb);
    baseA = o.a;
  }

  // ② 투명 굴절 유리광 밴드 (−280 .. +160)
  if (dx >= -290.0 * sx && dx <= 170.0 * sx) {
    if (dx >= -280.0 * sx && dx <= 160.0 * sx) {
      float gx = (p.x - (front - 280.0 * sx)) / (440.0 * sx);
      float4 g = bandRamp(gx);
      add += g.rgb * g.a;
      // 흰 물결 4줄
      for (int k = 0; k < 4; k++) {
        float kf = float(k);
        float off = (-176.0 + kf * 50.0) * sx;
        float amp = 12.0 * sx;
        float cx = off + amp * sin(yn * PI * 2.8 + kf * 1.1 + p01 * 5.0);
        float lw = (k == 1) ? 4.2 : 2.6;
        float cov = blurBand(dx - cx, lw * 0.5 * sx, 1.2 * sx);
        add += C_WHITE * (cov * (0.58 - kf * 0.08));
      }
      // 오로라 스트릭 5줄 (굵고 흐린 유리 굴절)
      for (int k = 0; k < 5; k++) {
        float kf = float(k);
        float off = (-220.0 + kf * 38.0) * sx;
        float amp = 10.0 * sx;
        float cx = off + amp * sin(yn * PI * 3.0 + kf * 0.9 + p01 * 4.0);
        float cov = blurBand(dx - cx, 7.0 * sx, 9.0 * sx) * 0.55;
        add += streakColor(kf) * cov;
      }
    }
    // ③ 유리 테두리·빛 번짐 (밴드 밖까지)
    add += C_WHITE * (blurBand(dx + 224.0 * sx, 1.0 * sx, 0.5 * sx) * 0.85);
    add += C_PINK * (blurBand(dx + 224.0 * sx, 14.0 * sx, 13.0 * sx) * 0.28);
    add += C_AQUA * (blurBand(dx + 9.0 * sx, 0.8 * sx, 0.5 * sx) * 0.85);
    add += C_AQUA * (blurBand(dx + 9.0 * sx, 6.0 * sx, 5.0 * sx) * 0.28);
    add += C_PEARL * (blurBand(dx, 17.0 * sx, 16.0 * sx) * 0.66);
    add += C_WHITE * (blurBand(dx, 2.3 * sx, 0.4 * sx) * 1.0);
    add += C_AQUA * (blurBand(dx - 4.0 * sx, 1.0 * sx, 0.5 * sx) * 0.90);
    add += C_PINK * (blurBand(dx + 4.0 * sx, 1.0 * sx, 0.5 * sx) * 0.90);
    add += C_PINK * (blurBand(dx - 50.0 * sx, 48.0 * sx, 30.0 * sx) * 0.18);
    add += C_WHITE * (blurBand(dx - 34.0 * sx, 17.0 * sx, 14.0 * sx) * 0.36);
    add += C_LAV * (blurBand(dx + 244.0 * sx, 50.0 * sx, 32.0 * sx) * 0.16);
    // ④ 진주 글린트 12점 (p 와 함께 흐르는 결정론적 위치)
    for (int s = 0; s < 12; s++) {
      float sf = float(s);
      float yyC = wrap1(sf * 220.0 + p01 * 700.0 + wrap1(sf, 4.0) * 31.0, 2400.0) - 30.0;
      float yDev = yyC * sx;
      if (abs(p.y - yDev) < 26.0 * sx) {
        float yn2 = yDev / H;
        float bnd2 = front + (58.0 * (0.5 - yn2) + 13.0 * sin(yn2 * PI * 2.2 + 0.4)) * sx;
        float xx = bnd2 + (-76.0 - wrap1(sf, 3.0) * 50.0) * sx;
        float sz = 2.4 + wrap1(sf, 3.0) * 1.3;
        float dg = length(p - float2(xx, yDev)) / max(1.0, sz * 3.8 * sx);
        if (dg < 1.0) {
          float glow = dg < 0.42 ? mix(1.0, 0.55, dg / 0.42) : mix(0.55, 0.0, (dg - 0.42) / 0.58);
          float ga = 0.62 + 0.3 * sin(sf * 1.7 + p01 * 5.0);
          float3 sc = (wrap1(sf, 2.0) < 0.5) ? C_WHITE : C_PEARL;
          add += sc * (glow * ga);
        }
      }
    }
  }

  float3 rgb = baseC + add;
  float a = clamp(max(baseA, max(add.x, max(add.y, add.z))), 0.0, 1.0);
  return half4(min(rgb.x, 1.0), min(rgb.y, 1.0), min(rgb.z, 1.0), a);
}"""
}
