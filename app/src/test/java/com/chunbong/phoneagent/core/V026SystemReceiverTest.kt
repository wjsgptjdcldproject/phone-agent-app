package com.chunbong.phoneagent.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v0.2.6 — 시스템 브로드캐스트 리시버 등록 플래그(RECEIVER_NOT_EXPORTED) + 실패 로그 · 6점 세라믹 런처 아이콘.
 *
 *  · Android 14+(targetSdk 35) 에서 플래그 없는 동적 리시버 등록이 예외로 실패해도
 *    runCatching 이 조용히 삼켜 리시버가 0건이던 결함(Android 17 실기기에서 잠금 해제 뒤 PAUSED_LOCKED 고착)을 고친다.
 *  · 런처 아이콘은 6점 세라믹 고해상도본의 적응형 아이콘(mipmap-* + adaptive foreground/background)으로 교체됐다.
 */
class V026SystemReceiverTest {

    private fun controllerSrc() =
        File("src/main/java/com/chunbong/phoneagent/service/AgentController.kt").readText()

    private fun manifest() = File("src/main/AndroidManifest.xml").readText()
    private fun res(rel: String) = File("src/main/res/$rel")

    @Test
    fun systemReceiverRegistersWithNotExportedFlagAndLogsFailure() {
        val c = controllerSrc()
        val block = c.substringAfter("private fun registerSystemReceivers()").substringBefore("private fun isInteractive()")
        assertTrue("RECEIVER_NOT_EXPORTED 플래그", block.contains("Context.RECEIVER_NOT_EXPORTED"))
        assertTrue(
            "3인자 registerReceiver",
            block.contains("context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)")
        )
        // 실패를 조용히 삼키지 않고 로그로 남긴다
        assertTrue("실패 로그", block.contains("Log.e(TAG"))
        assertTrue("onFailure 기록", block.contains(".onFailure"))
        // 시스템 이벤트 3종은 그대로
        for (a in listOf("Intent.ACTION_SCREEN_OFF", "Intent.ACTION_SCREEN_ON", "Intent.ACTION_USER_PRESENT")) {
            assertTrue("$a 유지", block.contains(a))
        }
    }

    @Test
    fun launcherUsesCeramicAdaptiveIcon() {
        val m = manifest()
        assertTrue(m.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(m.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))
        assertFalse(m.contains("@drawable/ic_launcher_phone_agent"))
        for (x in listOf("ic_launcher.xml", "ic_launcher_round.xml")) {
            val adaptive = res("mipmap-anydpi-v26/$x").readText()
            assertTrue(adaptive.contains("@mipmap/ic_launcher_background"))
            assertTrue(adaptive.contains("@mipmap/ic_launcher_foreground"))
        }
        for (d in listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")) {
            for (f in listOf("ic_launcher.png", "ic_launcher_round.png", "ic_launcher_foreground.png", "ic_launcher_background.png")) {
                val p = res("mipmap-$d/$f")
                assertTrue("mipmap-$d/$f 존재", p.exists() && p.length() > 0)
            }
        }
    }

    @Test
    fun versionBumpedToV026() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("versionCode = 20"))
        assertTrue(gradle.contains("versionName = \"0.2.6\""))
    }
}
