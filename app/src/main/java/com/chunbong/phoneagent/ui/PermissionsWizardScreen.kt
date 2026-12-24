package com.chunbong.phoneagent.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunbong.phoneagent.core.AppSettings
import com.chunbong.phoneagent.net.PairingValidation
import com.chunbong.phoneagent.net.PcBridgeSpec
import com.chunbong.phoneagent.service.AgentAccessibilityService
import com.chunbong.phoneagent.service.AgentController

/**
 * 앱 안 권한 마법사 — 첫 실행 5단계(§7-2 B).
 * ① 제한된 설정 허용(Android 13+) ② 접근성 ③ 배터리 예외 ④ 폰 Tailscale 준비 ⑤ QR 페어링·허용 앱 고르기·0.25초 리플 체험.
 * QR 스캔(CameraX+ZXing)은 이 초안에서 수동 코드 입력으로 대체한다(카메라 권한 거부 시와 같은 경로).
 */
@Composable
fun PermissionsWizardScreen(
    controller: AgentController,
    settings: AppSettings,
    paired: Boolean,
    onSettingsChanged: (AppSettings) -> Unit,
    onPairedChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var host by remember { mutableStateOf(settings.bridgeHost) }
    var port by remember { mutableStateOf(settings.bridgePort.toString()) }
    var fingerprint by remember { mutableStateOf(settings.pinnedSha256) }
    var code by remember { mutableStateOf("") }

    fun openIntent(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { message = "이 기기에서 설정 화면을 열지 못했어요" }
    }

    if (showPicker) {
        AllowlistPicker(
            controller = controller,
            allowlist = settings.allowlist,
            onChange = { newSet ->
                controller.updateSettings { it.copy(allowlist = newSet) }
                onSettingsChanged(controller.settingsStore.get())
            },
            onClose = { showPicker = false },
        )
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WizardStep(
            number = "1",
            title = "제한된 설정 허용 (Android 13+)",
            body = "접근성 스위치가 회색이면 설정 → 앱 → 폰-에이전트-앱 → ⋮ → 제한된 설정 허용 후 기기 인증을 완료하세요.",
            actionLabel = "앱 정보 열기",
            onAction = {
                openIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            },
        )
        WizardStep(
            number = "2",
            title = "접근성 켜기",
            body = "AI가 누를 위치를 미리 보여주고 제어하려면 접근성을 켜세요(One UI 경고 시 확인). 별도 오버레이 권한은 필요 없습니다.",
            status = if (AgentAccessibilityService.isConnected()) "켜짐" else "꺼짐",
            actionLabel = "접근성 설정 열기",
            onAction = { openIntent(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        )
        WizardStep(
            number = "3",
            title = "배터리 예외",
            body = "중단 방지를 위해 절전 않을 앱 / 제한 없음으로 설정하세요. ①설정→배터리→백그라운드 사용 제한→절전 않을 앱 ②설정→앱→배터리→제한 없음 ③최근 앱→잠금.",
            actionLabel = "배터리 설정 열기",
            onAction = { openIntent(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
        )
        WizardStep(
            number = "4",
            title = "폰 Tailscale 준비",
            body = "Play 스토어에서 Tailscale 설치 → 메인 PC와 같은 계정 로그인 → VPN ON → MagicDNS 켬 → Tailscale도 배터리 예외(제한 없음). 브리지 호스트 ${PcBridgeSpec.HOST} 에 연결되는지 확인하세요.",
            actionLabel = "Tailscale 열기",
            onAction = {
                val launch = context.packageManager.getLaunchIntentForPackage("com.tailscale.ipn")
                if (launch != null) openIntent(launch) else openIntent(
                    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.tailscale.ipn"))
                )
            },
        )

        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("5 · QR 페어링 · 허용 앱 고르기 · 0.25초 리플 체험", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PickleColors.Ink)
                Text(
                    "메인 PC 브리지 화면의 QR 내용을 아래에 붙여 넣거나(수동 코드) 직접 입력하세요. 인증서 지문(SHA-256)은 QR로만 받습니다.",
                    fontSize = 13.sp, color = PickleColors.InkMuted,
                )
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("브리지 호스트 (MagicDNS)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("포트") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = fingerprint, onValueChange = { fingerprint = it }, label = { Text("인증서 지문 SHA-256 (hex 64)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("1회용 페어 코드 (TTL 120초)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val validation = controller.pairManual(host, port.toIntOrNull() ?: 0, fingerprint, code)
                        when (validation) {
                            PairingValidation.OK -> {
                                message = "페어링 저장 완료 · 지문 고정"
                                onPairedChanged(true)
                                onSettingsChanged(controller.settingsStore.get())
                            }

                            else -> message = "페어링 실패: ${validation.name}"
                        }
                    }) { Text("페어링 저장") }
                    OutlinedButton(onClick = { showPicker = true }) { Text("허용 앱 고르기 (${settings.allowlist.size})") }
                }
                Text(
                    "페어링 상태: ${if (paired) "완료" else "미완료"} · 리플 체험은 에이전트를 켠 뒤 메인 PC에서 첫 동작을 보내면 0.25초 선행 리플이 화면에 표시됩니다.",
                    fontSize = 12.sp, color = if (paired) PickleColors.ChunbongGreen else Color(0xFFE5533D),
                )
            }
        }
        message?.let { Text(it, fontSize = 13.sp, color = Color(0xFF2563EB)) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WizardStep(
    number: String,
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    status: String? = null,
) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$number", fontWeight = FontWeight.Bold, color = PickleColors.ChunbongGreen, fontSize = 18.sp)
                Spacer(Modifier.padding(start = 8.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PickleColors.Ink)
            }
            Text(body, fontSize = 13.sp, color = PickleColors.InkMuted)
            if (status != null) Text("상태: $status", fontSize = 12.sp, color = PickleColors.Ink)
            OutlinedButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/** 「허용 앱 고르기」 — 설치된 실행 가능 앱(LAUNCHER) 중 체크. 기본 0개 = 전부 거부. */
@Composable
fun AllowlistPicker(
    controller: AgentController,
    allowlist: Set<String>,
    onChange: (Set<String>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val apps = remember {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pm = context.packageManager
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri -> ri.activityInfo?.let { ai -> (pm.getApplicationLabel(ai.applicationInfo)?.toString() ?: ai.packageName) to ai.packageName } }
            .distinctBy { it.second }
            .sortedBy { it.first }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("허용 앱 고르기 (${allowlist.size})", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Button(onClick = onClose) { Text("완료") }
        }
        Spacer(Modifier.height(8.dp))
        Text("체크한 앱만 제어합니다. 금융·인증·설정·설치기·자기 앱은 체크해도 차단됩니다.", fontSize = 12.sp, color = PickleColors.InkMuted)
        Spacer(Modifier.height(8.dp))
        apps.forEach { (label, pkg) ->
            val checked = pkg in allowlist
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = { isChecked ->
                    val next = if (isChecked) allowlist + pkg else allowlist - pkg
                    controller.updateSettings { it.copy(allowlist = next) }
                    onChange(next)
                })
                Column {
                    Text(label, fontSize = 15.sp, color = PickleColors.Ink)
                    Text(pkg, fontSize = 11.sp, color = PickleColors.InkMuted)
                }
            }
        }
    }
}
