package com.chunbong.phoneagent.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
 * 앱 안 권한 마법사 — 첫 실행.
 * **설치 전 안내(2단)**: ① Play Protect 경고 → `자세히 → 그래도 설치 → 설치` ② 삼성 「보안 위험 자동 차단(Auto Blocker)」
 *   잠시 OFF → 설치 → 다시 ON (+ 완전 차단 시 PC `adb install` 대체 경로).
 * 5단계(§7-2 B): ① 제한된 설정 허용 ② 접근성 ③ 배터리 예외 ④ 폰 Tailscale ⑤ **QR 카메라 스캔(CameraX+ZXing)** · 수동 코드 · 허용 앱 · 리플 체험.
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
    var showScanner by remember { mutableStateOf(false) }
    var preInstallChecked by remember { mutableStateOf(false) }
    var qrText by remember { mutableStateOf("") }
    var host by remember { mutableStateOf(settings.bridgeHost) }
    var port by remember { mutableStateOf(settings.bridgePort.toString()) }
    var fingerprint by remember { mutableStateOf(settings.pinnedSha256) }
    var code by remember { mutableStateOf("") }

    fun openIntent(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { message = "이 기기에서 설정 화면을 열지 못했어요" }
    }

    fun onPairResult(validation: PairingValidation) {
        when (validation) {
            PairingValidation.OK -> {
                message = "페어링 저장 완료 · 지문 고정 · 다음 연결 때 1회용 페어 코드를 hello로 보내요"
                onPairedChanged(true)
                onSettingsChanged(controller.settingsStore.get())
            }

            // v0.1.8 A15 — 저장(암호화·커밋) 실패: 이전 페어링은 그대로 유지되고 다시 시도할 수 있다.
            PairingValidation.SAVE_FAILED -> message = "페어링 저장에 실패했어요 — 이전 설정을 그대로 두었어요. 다시 시도해 주세요."

            else -> message = "페어링 실패: ${validation.name}"
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            showScanner = true
            message = null
        } else {
            showScanner = false
            message = "카메라 권한이 없어요 — QR 내용을 붙여 넣거나 수동 코드로 입력하세요"
        }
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
        // ── 설치 전 안내 (2단 온보딩) ─────────────────────────────────
        GlassCard(strong = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("설치 전 안내 · 삼성 Play Protect 2단계", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text(
                    "플레이 스토어 밖(직접 받은 APK) 설치라서 경고가 뜰 수 있어요. 경고를 무시하는 게 아니라, 아래 두 단계만 확인하면 됩니다.",
                    fontSize = 12.5.sp, color = LocalAurora.current.ink2Color,
                )
                OnboardingStep(
                    number = "1단계",
                    title = "Play Protect 경고가 뜨면",
                    body = "`자세히` → `그래도 설치` → `설치`를 누르세요. Play Protect 자체(앱 검사)는 끄지 않습니다. 출처를 알 수 없는 앱 설치 허용을 묻는다면 이 앱에만 1회 허용하세요.",
                )
                OnboardingStep(
                    number = "2단계",
                    title = "삼성 「보안 위험 자동 차단」이 막으면",
                    body = "설정 → 보안 및 개인정보 보호 → 보안 위험 자동 차단 → 잠시 OFF → 설치 → 다시 ON. 그래도 안 되면 PC에서 adb install(USB 디버깅)로 설치하고, 안 되면 중단·보고하세요. (우회 시도 금지)",
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Checkbox(checked = preInstallChecked, onCheckedChange = { preInstallChecked = it })
                    Text("두 단계를 확인했어요", fontSize = 13.sp, color = LocalAurora.current.inkColor)
                }
                OutlinedButton(onClick = { openIntent(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) { Text("보안 설정 열기") }
            }
        }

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

        // 보안/차단 요약 — blocked_packages_kr.json 로드 상태(로드 실패 시 전 동작 거부)
        val blocked = com.chunbong.phoneagent.PhoneAgentApp.from(context).blockedConfig
        GlassCard(strong = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("보안 · 차단 정책", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text("기본 거부(default-deny) — 허용 앱만 제어 · 금융·결제·인증·OTP·설정·설치기·자기 앱은 허용해도 차단 · 보호 화면(FLAG_SECURE·키워드·비번 필드) fail-closed", fontSize = 12.5.sp, color = LocalAurora.current.ink2Color)
                Text(
                    if (blocked != null) "차단 목록 로드 ✔ · 금융·결제·인증 ${blocked.packages.size} · 시스템 하드 차단 ${blocked.systemHardBlock.size} · 키워드 ${blocked.sensitiveKeywords.size}"
                    else "차단 목록 로드 실패 — 모든 동작 거부(fail-closed)",
                    fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
                    color = if (blocked != null) LocalAurora.current.upColor else LocalAurora.current.downColor,
                )
            }
        }

        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("5 · QR 페어링 · 허용 앱 고르기 · 0.25초 리플 체험", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text(
                    "메인 PC 브리지 화면의 QR을 카메라로 스캔하세요(CameraX+ZXing). 카메라 권한을 거부하면 QR 내용 붙여넣기나 수동 코드로 대체합니다. 인증서 지문(SHA-256)은 QR로만 받습니다.",
                    fontSize = 13.sp, color = LocalAurora.current.ink2Color,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (hasCameraPermission(context)) {
                            showScanner = true
                            message = null
                        } else {
                            cameraPermission.launch(Manifest.permission.CAMERA)
                        }
                    }) { Text(if (showScanner) "스캔 중…" else "QR 카메라로 스캔") }
                    OutlinedButton(onClick = { showScanner = !showScanner }) { Text(if (showScanner) "스캔 닫기" else "닫힘") }
                }
                if (showScanner) {
                    QrScannerScreen(
                        onDecoded = { text ->
                            showScanner = false
                            val validation = controller.pairFromQr(text)
                            onPairResult(validation)
                            if (validation != PairingValidation.OK) qrText = text
                        },
                        onFailure = { reason ->
                            showScanner = false
                            message = "카메라 스캔 실패($reason) — 아래에 QR 내용을 붙여 넣어 주세요"
                        },
                        onCancel = { showScanner = false },
                    )
                }
                OutlinedTextField(
                    value = qrText,
                    onValueChange = { qrText = it },
                    label = { Text("QR 내용 붙여넣기 (phoneagent://pair?…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { onPairResult(controller.pairFromQr(qrText)) }, enabled = qrText.isNotBlank()) {
                    Text("QR 문자열로 페어링")
                }
                Text("— 또는 수동 입력 —", fontSize = 12.sp, color = LocalAurora.current.ink2Color)
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("브리지 호스트 (MagicDNS)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("포트") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = fingerprint, onValueChange = { fingerprint = it }, label = { Text("인증서 지문 SHA-256 (hex 64)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("1회용 페어 코드 (TTL 120초)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val validation = controller.pairManual(host, port.toIntOrNull() ?: 0, fingerprint, code)
                        onPairResult(validation)
                    }) { Text("페어링 저장") }
                    OutlinedButton(onClick = { showPicker = true }) { Text("허용 앱 고르기 (${settings.allowlist.size})") }
                }
                Text(
                    // v0.1.7 A14 — 저장만으로 「완료」라 하지 않는다: 등록 대기·인증 완료·재발급 필요 구분.
                    "페어링 상태: ${if (paired) controller.pairingStatus().let { com.chunbong.phoneagent.core.PairingStatusPolicy.label(it, settings.bridgeHost) } else "미완료"} · 리플 체험은 에이전트를 켠 뒤 메인 PC에서 첫 동작을 보내면 0.25초 선행 리플이 화면에 표시됩니다.",
                    fontSize = 12.sp, color = if (paired) LocalAurora.current.upColor else LocalAurora.current.downColor,
                )
            }
        }
        message?.let { Text(it, fontSize = 13.sp, color = LocalAurora.current.accent2Color) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun OnboardingStep(number: String, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(number, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LocalAurora.current.accent4Color)
        Column {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LocalAurora.current.inkColor)
            Text(body, fontSize = 12.5.sp, color = LocalAurora.current.ink2Color)
        }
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
    GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$number", fontWeight = FontWeight.Bold, color = LocalAurora.current.upColor, fontSize = 18.sp)
                Spacer(Modifier.padding(start = 8.dp))
                Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
            }
            Text(body, fontSize = 13.sp, color = LocalAurora.current.ink2Color)
            if (status != null) Text("상태: $status", fontSize = 12.sp, color = LocalAurora.current.inkColor)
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
        Text("체크한 앱만 제어합니다. 금융·인증·설정·설치기·자기 앱은 체크해도 차단됩니다.", fontSize = 12.sp, color = LocalAurora.current.ink2Color)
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
                    Text(label, fontSize = 15.sp, color = LocalAurora.current.inkColor)
                    Text(pkg, fontSize = 11.sp, color = LocalAurora.current.ink2Color)
                }
            }
        }
    }
}
