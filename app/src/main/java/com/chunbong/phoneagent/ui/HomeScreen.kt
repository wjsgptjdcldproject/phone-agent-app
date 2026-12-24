package com.chunbong.phoneagent.ui

import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.chunbong.phoneagent.core.AgentState
import com.chunbong.phoneagent.core.AppSettings
import com.chunbong.phoneagent.overlay.island.ActionPhrases
import com.chunbong.phoneagent.service.AgentAccessibilityService
import com.chunbong.phoneagent.service.AgentController

fun stateLabel(state: AgentState): String = when (state) {
    AgentState.OFF -> "꺼짐"
    AgentState.ARMED -> "대기 (켜짐)"
    AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING -> "동작 중"
    AgentState.CONFIRM -> "확인 대기 (CONFIRM)"
    AgentState.ARMED_SCREEN_OFF -> "화면 꺼짐 대기"
    AgentState.PAUSED_LOCKED -> "잠금 대기"
    AgentState.STOPPED -> "멈춤 — STOP"
}

fun stateColor(state: AgentState): Color = when (state) {
    AgentState.OFF, AgentState.STOPPED -> PickleColors.InkMuted
    AgentState.ARMED -> PickleColors.ChunbongGreen
    AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING -> Color(0xFF2563EB)
    AgentState.CONFIRM -> Color(0xFFF2B705)
    AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED -> Color(0xFF6B7280)
}

/**
 * 홈 — 큰 ON/OFF 스위치(폰에서만 재무장) · 상태 · 연결 상태 · 큰 STOP 버튼.
 * ON 은 접근성 서비스 연결 + QR 페어링이 준비됐을 때만.
 */
@Composable
fun HomeScreen(
    controller: AgentController,
    state: AgentState,
    settings: AppSettings,
    onSettingsChanged: (AppSettings) -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val pendingConfirm = controller.pendingConfirm()

    // CONFIRM 대기 → 폰 생체/기기 인증(BiometricPrompt). 원격 탭으로는 확인할 수 없다.
    LaunchedEffect(pendingConfirm?.id) {
        if (pendingConfirm != null) {
            val activity = context as? FragmentActivity
            if (activity == null) {
                message = "생체 인증 화면을 열 수 없어 취소했어요"
                controller.cancelConfirm()
                return@LaunchedEffect
            }
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity, executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        controller.approveConfirm(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        controller.cancelConfirm()
                    }
                },
            )
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("폰에서 확인해 주세요")
                    .setSubtitle("민감한 동작이에요 · 60초 안에 지문으로 확인")
                    .setNegativeButtonText("취소")
                    .build()
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))

        // 큰 ON/OFF 스위치
        Box(
            modifier = Modifier.size(160.dp).background(
                color = if (state == AgentState.OFF || state == AgentState.STOPPED) Color(0xFFE5E7EB) else Color(0xFFDCFCE7),
                shape = CircleShape,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (state == AgentState.OFF || state == AgentState.STOPPED) "꺼짐" else "켜짐",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = stateColor(state),
                )
                Text(text = stateLabel(state), fontSize = 13.sp, color = PickleColors.InkMuted)
            }
        }
        Spacer(Modifier.height(12.dp))

        val canTurnOn = AgentAccessibilityService.isConnected() && controller.isPaired()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    val turningOn = state == AgentState.OFF || state == AgentState.STOPPED
                    if (turningOn) {
                        val ok = controller.setAgentOn(true)
                        message = if (ok) null else "접근성 서비스와 QR 페어링을 먼저 마쳐 주세요"
                        if (ok) onSettingsChanged(controller.settingsStore.get())
                    } else {
                        controller.setAgentOn(false)
                        onSettingsChanged(controller.settingsStore.get())
                    }
                },
                enabled = (state != AgentState.OFF && state != AgentState.STOPPED) || canTurnOn,
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(if (state == AgentState.OFF || state == AgentState.STOPPED) "에이전트 켜기" else "에이전트 끄기")
            }
            Button(
                onClick = { onOpenPermissions() },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F2937)),
            ) {
                Text("권한·페어링")
            }
        }

        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = Color(0xFFE5533D), fontSize = 13.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                StatusRow("접근성 서비스", if (AgentAccessibilityService.isConnected()) "켜짐" else "꺼짐 — 권한 탭에서 켜세요")
                StatusRow("PC 브리지 연결", when (controller.linkState) {
                    com.chunbong.phoneagent.net.ReverseWssClient.LinkState.AUTHENTICATED -> "연결됨 (아웃바운드 WSS)"
                    com.chunbong.phoneagent.net.ReverseWssClient.LinkState.CONNECTING -> "연결 중…"
                    com.chunbong.phoneagent.net.ReverseWssClient.LinkState.RECONNECT_WAIT -> "재연결 대기"
                    com.chunbong.phoneagent.net.ReverseWssClient.LinkState.STOPPED -> "꺼짐"
                    else -> "대기"
                })
                StatusRow("페어링", if (controller.isPaired()) "지문 고정 완료 · ${settings.bridgeHost}" else "미완료 — QR 또는 수동 코드")
                StatusRow("자동 OFF", "${settings.autoOffMinutes}분 무동작")
                StatusRow("허용 앱", "${settings.allowlist.size}개 (기본 0개 = 전부 거부)")
            }
        }

        Spacer(Modifier.height(16.dp))

        // 큰 STOP 버튼 — 단일 STOP 경로
        Button(
            onClick = { controller.stopFromOverlay(); onSettingsChanged(controller.settingsStore.get()) },
            modifier = Modifier.fillMaxWidth().height(64.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PickleColors.StopRed),
            shape = RoundedCornerShape(24.dp),
        ) {
            Text("STOP — 즉시 중단", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "OFF · STOP 뒤에는 원격으로 켤 수 없어요. 폰의 이 스위치로만 다시 켜집니다.",
            fontSize = 12.sp,
            color = PickleColors.InkMuted,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(16.dp))
        Text(
            "미리보기 문구 예시: ${ActionPhrases.DONE_PREFIX} · 2.1초  |  ${ActionPhrases.CURSOR_MOVING}",
            fontSize = 12.sp,
            color = PickleColors.InkMuted,
        )
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp, color = PickleColors.InkMuted)
        Text(value, fontSize = 14.sp, color = PickleColors.Ink, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}
