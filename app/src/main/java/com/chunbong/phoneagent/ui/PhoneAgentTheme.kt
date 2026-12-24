package com.chunbong.phoneagent.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.chunbong.phoneagent.overlay.ThemePresets

/**
 * 「피클과 아이들」 톤 — 화이트 세라믹(바탕 #F7F8FA · 링 실버 #C8CCD4) + 6 AI 궤도 링 6색.
 * 공식 3번 아이콘의 비드 6색 제안값: 초록 #34C759 · 차콜 #1F2937 · 펄 #F2F2F4 · 블루 #2563EB · 코랄 #E5533D · 골드 #F2B705.
 */
object PickleColors {
    val Ceramic = Color(ThemePresets.CERAMIC_BG)
    val SilverRing = Color(ThemePresets.RING_SILVER)
    val Orbit6 = ThemePresets.ORBIT_SIX.map { Color(it) }
    val Ink = Color(0xFF14161A)
    val InkMuted = Color(0xFF6B7280)
    val ChunbongGreen = Color(0xFF22C55E)
    val StopRed = Color(0xFFFF3B30)
    val CardWhite = Color(0xFFFFFFFF)
}

private val PickleColorScheme = lightColorScheme(
    primary = PickleColors.ChunbongGreen,
    onPrimary = Color.White,
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    background = PickleColors.Ceramic,
    onBackground = PickleColors.Ink,
    surface = PickleColors.CardWhite,
    onSurface = PickleColors.Ink,
    surfaceVariant = Color(0xFFF0F2F5),
    onSurfaceVariant = PickleColors.InkMuted,
    outline = PickleColors.SilverRing,
    error = Color(0xFFE5533D),
    onError = Color.White,
)

@Composable
fun PhoneAgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PickleColorScheme, content = content)
}
