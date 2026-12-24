package com.chunbong.phoneagent.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.core.AgentState
import com.chunbong.phoneagent.overlay.withLook
import com.chunbong.phoneagent.service.AgentController

/**
 * 앱 진입 — Aurora Glass (DESIGN_SPEC_AURORA_GLASS.md · 대시보드 5 Look 그대로).
 * 상단: 앱 타일 + 제목 + 상태 뱃지 → 본문(GlassCard) → **하단 플로팅 탭 바**(60.dp · glassStrong · 1.dp rim · 터치 48.dp↑).
 * 탭 4개: `홈` · `제어/보안` · `아일랜드/커서` · `테마/설정`.
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = PhoneAgentApp.from(this).controller
        setContent {
            PhoneAgentRoot(controller)
        }
    }
}

@Composable
fun PhoneAgentRoot(controller: AgentController) {
    var tab by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(controller.state) }
    var settings by remember { mutableStateOf(controller.settingsStore.get()) }
    var theme by remember { mutableStateOf(controller.themeRepository.load()) }
    var paired by remember { mutableStateOf(controller.isPaired()) }
    val look = AuroraLooks.byId(theme.lookId)

    fun pickLook(l: AuroraLook) {
        val next = theme.withLook(l.id)
        theme = next
        controller.updateTheme(next)
    }

    DisposableEffect(controller) {
        val listener: (AgentState) -> Unit = {
            state = it
            settings = controller.settingsStore.get()
        }
        controller.addStateListener(listener)
        onDispose { controller.removeStateListener(listener) }
    }

    AuroraTheme(look) {
        AuroraBackground {
            Column(Modifier.fillMaxSize()) {
                // 상단 바 — 앱 타일 + 제목 + 상태 뱃지
                Row(
                    // Android 15+ edge-to-edge 강제 — 상태바만큼 내려서 시계·아이콘과 겹치지 않게 한다
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(look.accentColor, look.accent2Color, look.accent3Color))),
                        contentAlignment = Alignment.Center,
                    ) { Text("✳", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    Column(Modifier.weight(1f)) {
                        Text("폰-에이전트", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = look.inkColor)
                        Text("Aurora Glass · ${look.ko} · com.chunbong.phoneagent", fontSize = 11.sp, color = look.ink3Color)
                    }
                    GlowPill(
                        text = stateLabel(state),
                        color = when (state) {
                            AgentState.OFF, AgentState.STOPPED -> look.ink2Color
                            AgentState.ARMED -> look.upColor
                            AgentState.CONFIRM -> look.accent4Color
                            AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED -> look.ink2Color
                            else -> look.accent2Color
                        },
                    )
                }

                // 본문 (하단 플로팅 탭 바에 가리지 않게 아래 여백)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        0 -> HomeScreen(
                            controller = controller,
                            state = state,
                            settings = settings,
                            onSettingsChanged = { settings = it },
                            onOpenPermissions = { tab = 1 },
                            onOpenTheme = { tab = 3 },
                        )

                        1 -> PermissionsWizardScreen(
                            controller = controller,
                            settings = settings,
                            paired = paired,
                            onSettingsChanged = { settings = it },
                            onPairedChanged = { paired = it },
                        )

                        2 -> DesignTabScreen(
                            controller = controller,
                            theme = theme,
                            onThemeChanged = { theme = it; controller.updateTheme(it) },
                        )

                        else -> SettingsTabScreen(
                            controller = controller,
                            state = state,
                            settings = settings,
                            paired = paired,
                            currentLookId = theme.lookId,
                            onPickLook = { pickLook(it) },
                            onSettingsChanged = { settings = it },
                            onOpenPermissions = { tab = 1 },
                        )
                    }
                }

                // 하단 플로팅 탭 바 — 높이 60.dp · glassStrong · 1.dp rim · 터치 48.dp↑
                val tabs = listOf("홈", "제어/보안", "아일랜드/커서", "테마/설정")
                Row(
                    // 내비게이션 바(제스처·3버튼)만큼 위로 올려 탭이 가려지지 않게 한다
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)
                        .height(60.dp)
                        .shadow(elevation = 18.dp, shape = RoundedCornerShape(22.dp), ambientColor = look.shadowColor, spotColor = look.shadowColor)
                        .clip(RoundedCornerShape(22.dp))
                        .background(look.glassStrongColor)
                        .background(
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = if (look.dark) 0.10f else 0.35f),
                                0.5f to Color.Transparent,
                            ),
                            RoundedCornerShape(22.dp),
                        )
                        .border(1.dp, Brush.verticalGradient(listOf(look.edgeColor, look.rimColor)), RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    tabs.forEachIndexed { index, title ->
                        val selected = tab == index
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp) // 터치 48.dp↑
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) look.wellColor else Color.Transparent, RoundedCornerShape(18.dp))
                                .border(1.dp, if (selected) look.edgeColor else Color.Transparent, RoundedCornerShape(18.dp))
                                .clickable { tab = index },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                if (selected) StatusDot(look.accent2Color)
                                Text(
                                    title,
                                    fontSize = if (title.length > 5) 11.sp else 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) look.inkColor else look.ink2Color,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
