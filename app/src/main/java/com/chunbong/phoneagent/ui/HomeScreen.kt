package com.chunbong.phoneagent.ui

import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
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
import com.chunbong.phoneagent.core.PairingState
import com.chunbong.phoneagent.core.PairingStatusPolicy
import com.chunbong.phoneagent.core.PermissionSnapshot
import com.chunbong.phoneagent.core.UiSnapshot
import com.chunbong.phoneagent.core.UiSnapshotPolicy
import com.chunbong.phoneagent.overlay.island.ActionPhrases
import com.chunbong.phoneagent.service.AgentAccessibilityService
import com.chunbong.phoneagent.service.AgentController

fun stateLabel(state: AgentState, standby: Boolean = false): String = when (state) {
    AgentState.OFF -> "꺼짐"
    // v0.1.12 — ARMED: 명령 직후 20초 active window 밖이면 「저전력 대기」(화면 유지 해제)
    AgentState.ARMED -> if (standby) "저전력 대기" else "대기 (켜짐)"
    AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING -> "동작 중"
    AgentState.CONFIRM -> "확인 대기 (CONFIRM)"
    AgentState.ARMED_SCREEN_OFF -> "화면 꺼짐 대기"
    AgentState.PAUSED_LOCKED -> "잠금 대기"
    AgentState.STOPPED -> "멈춤 — STOP"
}

@Composable
fun stateColor(state: AgentState): Color {
    val look = LocalAurora.current
    return when (state) {
        AgentState.OFF, AgentState.STOPPED -> look.ink2Color
        AgentState.ARMED -> look.upColor
        AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING -> look.accent2Color
        AgentState.CONFIRM -> look.accent4Color
        AgentState.ARMED_SCREEN_OFF, AgentState.PAUSED_LOCKED -> look.ink3Color
    }
}

/**
 * 홈 — Aurora Glass. 큰 ON/OFF 스위치(폰에서만 재무장) · 상태 · 연결 상태 · 발광 STOP 버튼.
 * ON 은 접근성 서비스 연결 + QR 페어링이 준비됐을 때만.
 */
@Composable
fun HomeScreen(
    controller: AgentController,
    state: AgentState,
    ui: UiSnapshot = UiSnapshot(),
    settings: AppSettings,
    onSettingsChanged: (AppSettings) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenTheme: () -> Unit = {},
    permissionSnapshot: PermissionSnapshot = PermissionSnapshot.ALL_GRANTED,
    onOpenOnboarding: () -> Unit = {},
) {
    val context = LocalContext.current
    val look = LocalAurora.current
    var message by remember { mutableStateOf<String?>(null) }
    val pendingConfirm = controller.pendingConfirm()
    val isOff = state == AgentState.OFF || state == AgentState.STOPPED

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
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(6.dp))

        // v0.1.3 — 「나중에」로 건너뛰어도 미승인 권한이 있으면 홈 상단 배너로 1탭 재실행
        if (!permissionSnapshot.allGranted) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(look.accent4Color.copy(alpha = if (look.dark) 0.18f else 0.14f))
                    .border(1.dp, look.accent4Color.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .clickable { onOpenOnboarding() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⚠", fontSize = 16.sp, color = look.accent4Color)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("권한 설정 ${permissionSnapshot.missingCount}개 남았어요", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = look.inkColor)
                    Text("탭하면 남은 권한을 순서대로 이어서 설정해요", fontSize = 12.sp, color = look.ink2Color)
                }
                Text("이어서 설정 ›", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = look.accent4Color)
            }
            Spacer(Modifier.height(10.dp))
        }

        // 큰 ON/OFF 스위치 — 발광 링(에메랄드 대기 / 레드 STOP / 회색 꺼짐)
        val ring = when {
            state == AgentState.STOPPED -> look.downColor
            isOff -> look.ink3Color
            state == AgentState.ARMED -> look.upColor
            else -> look.accent2Color
        }
        Box(
            modifier = Modifier.size(176.dp).clip(CircleShape)
                .shadow(elevation = 22.dp, shape = CircleShape, ambientColor = ring, spotColor = ring)
                .background(
                    Brush.radialGradient(
                        listOf(
                            ring.copy(alpha = if (isOff) 0.10f else 0.30f),
                            look.glassStrongColor,
                        )
                    ), CircleShape,
                )
                .border(2.dp, ring.copy(alpha = 0.85f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                StatusDot(ring)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (isOff) "꺼짐" else "켜짐",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = look.inkColor,
                )
                Text(text = stateLabel(state, ui.standby), fontSize = 13.sp, color = look.ink2Color)
            }
        }
        Spacer(Modifier.height(14.dp))

        // v0.1.9 A24 — 스냅샷(접근성 연결·페어링)으로 판단한다 — 재바인딩/연결 변화가 화면에 바로 반영된다.
        val canTurnOn = UiSnapshotPolicy.canTurnOn(ui)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    val turningOn = isOff
                    if (turningOn) {
                        val ok = controller.setAgentOn(true)
                        // v0.1.7 A02 — STOP 창 부착 실패 같은 구체 사유가 있으면 그 문구를 보여 준다.
                        message = if (ok) null else (controller.lastTurnOnError ?: "접근성 서비스와 QR 페어링을 먼저 마쳐 주세요")
                        if (ok) onSettingsChanged(controller.settingsStore.get())
                    } else {
                        controller.setAgentOn(false)
                        onSettingsChanged(controller.settingsStore.get())
                    }
                },
                enabled = !isOff || canTurnOn,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isOff) look.accentColor else look.accent2Color,
                    contentColor = Color.White,
                ),
            ) { Text(if (isOff) "에이전트 켜기" else "에이전트 끄기", fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = { onOpenPermissions() },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = look.inkColor),
            ) { Text("제어·페어링") }
            OutlinedButton(
                onClick = { onOpenTheme() },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = look.inkColor),
            ) { Text("테마") }
        }

        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = look.downColor, fontSize = 13.sp, textAlign = TextAlign.Center)
        }

        // v0.1.9 — 접근성 서비스가 시스템(uiautomator 억제·설정 변경)에 의해 해제·재바인딩됐을 때 안내(자동 재무장은 안 함).
        UiSnapshotPolicy.disconnectNotice(ui)?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = look.accent4Color, fontSize = 12.5.sp, textAlign = TextAlign.Center)
        }

        Spacer(Modifier.height(14.dp))

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            StatusRow("접근성 서비스", UiSnapshotPolicy.a11yLabel(ui.a11yConnected), if (ui.a11yConnected) look.upColor else look.downColor)
            StatusRow(
                "PC 브리지 연결",
                UiSnapshotPolicy.linkLabel(ui.link),
                if (ui.link == "AUTHENTICATED") look.accent2Color else look.ink2Color,
            )
            // v0.1.7 A14 — 등록 대기·인증 완료·재발급 필요·미완료를 나눠 보여 준다.
            val pairState = ui.pairing
            StatusRow(
                "페어링",
                PairingStatusPolicy.label(pairState, settings.bridgeHost),
                when (pairState) {
                    PairingState.VERIFIED -> look.upColor
                    PairingState.CODE_EXPIRED -> look.downColor
                    PairingState.AWAITING_VERIFY, PairingState.UNPAIRED -> look.accent4Color
                },
            )
            // v0.1.12 → v0.1.13 — 저전력 상시 대기 · 활성 작업 세션(아일랜드 상시 표시 사유).
            StatusRow(
                "대기 모드",
                when {
                    ui.sessionActive -> "작업 세션 진행 중 (화면 유지 · 아일랜드 위)"
                    ui.standby -> "저전력 대기 (화면 유지 꺼짐)"
                    state == AgentState.ARMED -> "활성"
                    else -> "—"
                },
                if (ui.standby) look.upColor else look.inkColor,
            )
            StatusRow("작업 세션", UiSnapshotPolicy.sessionLabelText(ui), if (ui.sessionActive) look.upColor else look.ink2Color)
            // v0.1.13 — 마지막 WSS 끊김 사유(정직한 구분) — 없으면 행을 그리지 않는다.
            UiSnapshotPolicy.disconnectReasonLabel(ui)?.let { reasonLabel ->
                StatusRow("마지막 연결 끊김", reasonLabel, look.accent4Color)
            }
            StatusRow("자동 OFF", AppSettings.autoOffLabel(settings.autoOffMinutes), look.inkColor)
            // v0.2.0 — 고속 모드(리드 80ms · 이벤트 기반 후검증) · 화면 변화 감시 스트림
            StatusRow("고속 모드", UiSnapshotPolicy.fastModeLabel(ui), if (ui.fastMode) look.upColor else look.ink2Color)
            StatusRow("화면 변화 감시", UiSnapshotPolicy.streamLabel(ui), if (ui.streamActive) look.upColor else look.ink2Color)
            StatusRow("허용 앱", "${settings.allowlist.size}개 (기본 0개 = 전부 거부)", look.inkColor)
        }

        Spacer(Modifier.height(14.dp))

        // 큰 STOP 버튼 — 단일 STOP 경로 · 레드 발광
        Button(
            onClick = { controller.stopFromOverlay(); onSettingsChanged(controller.settingsStore.get()) },
            modifier = Modifier.fillMaxWidth().height(62.dp)
                .shadow(elevation = 18.dp, shape = RoundedCornerShape(22.dp), ambientColor = look.downColor, spotColor = look.downColor),
            colors = ButtonDefaults.buttonColors(containerColor = look.downColor, contentColor = Color.White),
            shape = RoundedCornerShape(22.dp),
        ) {
            Text("STOP — 즉시 중단", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "OFF · STOP 뒤에는 원격으로 켤 수 없어요. 폰의 이 스위치로만 다시 켜집니다.",
            fontSize = 12.sp,
            color = look.ink3Color,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(12.dp))
        GlassCard(modifier = Modifier.fillMaxWidth(), strong = true) {
            Text("아일랜드 미리보기 문구", fontSize = 11.sp, color = look.ink3Color)
            Row(
                modifier = Modifier.clip(RoundedCornerShape(15.dp)).background(Color(0xE6161A34)).padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(look.accent2Color)
                Spacer(Modifier.width(6.dp))
                Text(
                    "${ActionPhrases.DONE_PREFIX} · 2.1초  |  ${ActionPhrases.CURSOR_MOVING}",
                    fontSize = 13.sp,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun StatusRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    val look = LocalAurora.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        // 라벨은 항상 한 줄(예: "페어링") — 오른쪽 값이 길어도 라벨이 줄바꿈되지 않게 폭을 먼저 확보한다.
        Text(
            label,
            fontSize = 13.5.sp,
            color = look.ink2Color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = 56.dp).padding(end = 8.dp),
        )
        Text(
            value,
            fontSize = 13.5.sp,
            color = if (valueColor == Color.Unspecified) look.inkColor else valueColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
    }
}
