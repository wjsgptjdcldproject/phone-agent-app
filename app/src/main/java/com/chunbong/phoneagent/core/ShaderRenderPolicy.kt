package com.chunbong.phoneagent.core

/**
 * v0.2.7 — **AGSL RuntimeShader 렌더 게이트**(순수 Kotlin · JVM 단위 테스트 대상).
 *
 * 실기기(SM_S928N · Galaxy S24 Ultra · Android 17)에서 확인한 결함:
 *  · AGSL `RuntimeShader` 는 SkSL 컴파일(`RuntimeShader(...)` 생성)은 통과하지만
 *    HWUI(Vulkan · Adreno) GPU 파이프라인 생성에서 실패한다.
 *    logcat: `AdrenoVK-0: Shader compilation failed for shaderType: 0` → `Pipeline create failed`
 *  · 그래서 v0.2.3~0.2.6 의 터치 코어 창(232dp)은 **아무것도 그리지 않았다**(투명 프레임).
 *    유리판(`GlassOverlayView`)은 `pearlActive=true` 로 v0.2.1 글래스 포인터·리플 링(③④)을 꺼 둔 상태라
 *    → 「클릭할 때 효과가 다시 안 나온다」.
 *
 * v0.2.7 해결:
 *  · **스프라이트(Canvas) 렌더러를 기본**으로 쓴다 — 같은 셰이더에서 구운 PNG(`pearl_bloom·orb·rim·ripple` ·
 *    `pearl_sweep_band`) + Canvas 원호·그라디언트라 어떤 GPU 에서도 보인다.
 *  · AGSL 은 `agslEnabled=true` 를 명시하고 API 33+ 일 때만 쓴다(기본 꺼짐).
 */
object ShaderRenderPolicy {
    const val RENDER_SPRITE = "sprite"
    const val RENDER_AGSL = "agsl"

    /** API 33(TIRAMISU) 미만이면 AGSL 불가. */
    const val AGSL_MIN_SDK = 33

    /** 지금 AGSL 머티리얼 셰이더를 쓸 수 있는가 — 기본 스프라이트(false). */
    fun useAgsl(agslEnabled: Boolean, sdkInt: Int): Boolean = agslEnabled && sdkInt >= AGSL_MIN_SDK

    /** 진단용 렌더러 이름 — `sprite` | `agsl`. */
    fun rendererName(agslEnabled: Boolean, sdkInt: Int): String =
        if (useAgsl(agslEnabled, sdkInt)) RENDER_AGSL else RENDER_SPRITE
}
