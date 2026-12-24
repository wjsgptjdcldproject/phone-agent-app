package com.chunbong.phoneagent.overlay.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 공식 AI 아바타 7종 리소스 내장 확인 — R.drawable 직접 참조(리소스 축소 안전) · 8명 체제(클로드 1호·2호 공유).
 */
class AvatarResourcesTest {

    @Test
    fun sevenOfficialAvatarsAreDirectDrawableReferences() {
        assertEquals(7, AgentMember.entries.size)
        assertEquals(7, AgentMember.AVATAR_COUNT)
        assertEquals(8, AgentMember.MEMBER_COUNT)
        // R.drawable 직접 참조: 0(미존재)이 아니고 모두 서로 다르다
        val ids = AgentMember.entries.map { it.avatarResId }
        assertTrue(ids.all { it != 0 })
        assertEquals(7, ids.distinct().size)
        AgentMember.entries.forEach { m ->
            assertTrue(m.avatarResName.startsWith("avatar_") && m.avatarResName.endsWith("_still"))
            assertNotEquals(0L, m.ringColor)
            assertNotEquals(0L, m.baseColor)
        }
    }

    @Test
    fun defaultActorIsChunbongWithGreenRing() {
        assertEquals(AgentMember.CHUNBONG, AgentMember.DEFAULT)
        assertEquals("#FF4ADE80", "#%08X".format(AgentMember.CHUNBONG.ringColor))
        assertEquals("#FF22C55E", "#%08X".format(AgentMember.CHUNBONG.baseColor))
        // 클로드 1호·2호는 같은 테라코타 아바타/링을 공유한다(8명 체제)
        assertEquals("#FFD97757", "#%08X".format(AgentMember.CLAUDE.baseColor))
        assertEquals("#FFD97757", "#%08X".format(AgentMember.CLAUDE.ringColor))
    }
}
