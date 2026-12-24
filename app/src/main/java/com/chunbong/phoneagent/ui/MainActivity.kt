package com.chunbong.phoneagent.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.core.AgentState
import com.chunbong.phoneagent.service.AgentController

/**
 * 앱 진입 — 홈 · 권한(5단계 마법사) · 디자인(테마·커서·아일랜드) · 설정 4탭.
 * 설정 탭의 「항상 켜짐 5」는 토글이 아니라 표시다(끌 수 없음).
 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = PhoneAgentApp.from(this).controller
        setContent {
            PhoneAgentTheme {
                PhoneAgentRoot(controller)
            }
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

    DisposableEffect(controller) {
        val listener: (AgentState) -> Unit = {
            state = it
            settings = controller.settingsStore.get()
        }
        controller.addStateListener(listener)
        onDispose { controller.removeStateListener(listener) }
    }

    val tabs = listOf("홈", "권한", "디자인", "설정")
    Column(Modifier.fillMaxSize().background(PickleColors.Ceramic)) {
        Text(
            text = "폰-에이전트",
            modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = PickleColors.Ink,
        )
        TabRow(selectedTabIndex = tab, containerColor = Color.White, contentColor = PickleColors.ChunbongGreen) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = tab == index,
                    onClick = { tab = index },
                    text = { Text(title, fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Normal) },
                )
            }
        }
        when (tab) {
            0 -> HomeScreen(
                controller = controller,
                state = state,
                settings = settings,
                onSettingsChanged = { settings = it },
                onOpenPermissions = { tab = 1 },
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
                onSettingsChanged = { settings = it },
                onOpenPermissions = { tab = 1 },
            )
        }
    }
}
