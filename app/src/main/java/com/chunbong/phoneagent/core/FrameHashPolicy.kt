package com.chunbong.phoneagent.core

/**
 * v0.2.0 — 스크린샷 해시 스킵 정책(순수 로직 · 단위 테스트 대상).
 *
 * `screenshot` 요청에 `if_none_match`(이전 응답의 `rev` 또는 `frame_hash`)가 오면, 화면이 그대로일 때
 * 이미지를 다시 만들지 않고 `{unchanged:true, rev}` 만 돌려준다(무변경 25~50ms 목표).
 * 해시는 축소(최대 720px) 비트맵을 **64×64 격자 샘플**한 밝기 값으로 64bit FNV 접기를 한다 — 이미지 전체를 비교하지 않는다.
 */
object FrameHashPolicy {
    const val GRID = 64

    /** FNV-1a 64bit 기본 오프셋. */
    const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325
    const val FNV_PRIME = 1099511628211L

    /**
     * 격자 샘플러로 64bit 해시를 만든다.
     * @param sample (x, y) → 0..255 밝기(또는 ARGB 값)
     */
    fun hashOf(width: Int, height: Int, sample: (Int, Int) -> Int): Long {
        if (width <= 0 || height <= 0) return 0L
        var h = FNV_OFFSET
        val gx = minOf(GRID, width)
        val gy = minOf(GRID, height)
        for (jy in 0 until gy) {
            val y = if (gy == 1) height / 2 else (jy * (height - 1)) / (gy - 1)
            for (jx in 0 until gx) {
                val x = if (gx == 1) width / 2 else (jx * (width - 1)) / (gx - 1)
                val v = sample(x, y).toLong() and 0xFFFFFFFFL
                h = (h xor v) * FNV_PRIME
            }
        }
        return h
    }

    /** 64bit 해시 → 16자 hex(소문자). */
    fun hexOf(hash: Long): String = java.lang.Long.toHexString(hash).padStart(16, '0')

    /** ARGB 픽셀 → 밝기(0..255) — R·G·B 가중 평균(정수). */
    fun luminance(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 77 + g * 150 + b * 29) shr 8
    }

    /**
     * v0.2.1 (F5) — `if_none_match` 가 숫자 `rev` 와 같은가(공백 허용).
     * 컨트롤러는 **fresh 트리 읽기(rev+1) 전에** 캐쳐한 rev 로 비교해야 한다.
     */
    fun matchesRev(ifNoneMatch: String?, rev: Long): Boolean {
        val v = ifNoneMatch?.trim().orEmpty()
        return v.isNotEmpty() && v == rev.toString()
    }

    /** v0.2.1 (F5) — `if_none_match` 가 16자 hex 프레임 해시와 같은가(대소문자 무시 · 0 은 미캐처라 불일치). */
    fun matchesHash(ifNoneMatch: String?, frameHash: Long): Boolean {
        val v = ifNoneMatch?.trim()?.lowercase().orEmpty()
        if (v.isEmpty() || frameHash == 0L) return false
        return v == hexOf(frameHash)
    }

    /**
     * `if_none_match` 값이 지금 상태와 같은가 — `rev`(숫자 문자열) 또는 `frame_hash`(hex) 중 하나와 일치하면 true.
     * 빈 값·null 이면 false(항상 새로 캡처).
     */
    fun matchesIfNoneMatch(ifNoneMatch: String?, rev: Long, frameHash: Long): Boolean =
        matchesRev(ifNoneMatch, rev) || matchesHash(ifNoneMatch, frameHash)
}
