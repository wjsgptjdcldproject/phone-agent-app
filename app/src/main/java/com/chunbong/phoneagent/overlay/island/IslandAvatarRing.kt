package com.chunbong.phoneagent.overlay.island

import androidx.annotation.DrawableRes
import com.chunbong.phoneagent.R

/**
 * 「누가」는 문구가 아니라 **아바타 + 멤버 컬러 링**이 말한다(§13-2).
 * 공식 아바타 7종(`*_still.png` → res/drawable/avatar_*_still.png) · 8명 체제(클로드 1호·2호가 같은 아바타/링).
 * 링 색 정본(§13-2):
 *  춘봉 #22c55e(링 #4ade80) · 춘삼이 #eab308(#facc15) · 뮤즈 #2563eb(#3b82f6)
 *  클로드 1호·2호 테라코타 #d97757 · GPT/Codex 다크 #212121(#2f2f2f)
 *  제미나이 화이트 #64748b(링 #cbd5e1) · 그록 다크 #16181d
 */
enum class AgentMember(
    val displayName: String,
    val avatarResName: String,
    @DrawableRes val avatarResId: Int,
    val ringColor: Long,
    val baseColor: Long,
) {
    CHUNBONG("춘봉", "avatar_chunbong_still", R.drawable.avatar_chunbong_still, 0xFF4ADE80, 0xFF22C55E),
    CHUNSAM("춘삼이", "avatar_chunsam_still", R.drawable.avatar_chunsam_still, 0xFFFACC15, 0xFFEAB308),
    MUSE("뮤즈", "avatar_muse_still", R.drawable.avatar_muse_still, 0xFF3B82F6, 0xFF2563EB),
    CLAUDE("클로드", "avatar_claude_still", R.drawable.avatar_claude_still, 0xFFD97757, 0xFFD97757),
    CODEX("Codex", "avatar_codex_still", R.drawable.avatar_codex_still, 0xFF2F2F2F, 0xFF212121),
    GEMINI("제미나이", "avatar_gemini_still", R.drawable.avatar_gemini_still, 0xFFCBD5E1, 0xFF64748B),
    GROK("그록", "avatar_grok_still", R.drawable.avatar_grok_still, 0xFF3A3F47, 0xFF16181D);

    /** 카드 헤더에 아바타 옆에 한 번 더 적는 이름(클로드 1호·2호는 같은 아바타). */
    fun cardName(): String = displayName

    companion object {
        /** 화면의 기본 행위자(춘봉 초록 링). */
        val DEFAULT: AgentMember = CHUNBONG

        /** 아바타 종류 7 · 사람 수 8(클로드 1호·2호 공유). */
        const val AVATAR_COUNT = 7
        const val MEMBER_COUNT = 8
    }
}
