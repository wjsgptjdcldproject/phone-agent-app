package com.chunbong.phoneagent.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunbong.phoneagent.core.OnboardingStep
import com.chunbong.phoneagent.core.PermissionOnboarding
import kotlinx.coroutines.delay

/**
 * v0.1.3 — 설치 후 첫 로딩 자동 전체 권한 온보딩.
 *
 * 미승인 권한을 정해진 순서대로 **자동으로** 요청·안내한다:
 *   ① 알림(POST_NOTIFICATIONS) → ② 카메라(CAMERA) → ③ 배터리 최적화 예외(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
 *   → ④ 접근성 서비스(ACTION_ACCESSIBILITY_SETTINGS 직접 이동 + 복귀 시 자동 감지).
 * 각 단계는 이 화면에 들어온 뒤 한 번만 자동 실행하고, 거부·미완료면 카드의 버튼으로 수동 재시도한다.
 * 시스템 설정 화면에서 돌아오면 [resumeTick] 이 바뀌어 승인 상태를 다시 읽고 다음 단계로 자동 진행하며,
 * 모두 승인되면 [onAllGranted] 로 홈에 자동 진입한다. 「나중에」([onSkip])는 홈 상단 배너로 1탭 재실행할 수 있다.
 */
@Composable
fun AutoOnboardingScreen(
    resumeTick: Int,
    onAllGranted: () -> Unit,
    onSkip: () -> Unit,
) {
    val context = LocalContext.current
    val look = LocalAurora.current
    var snapshot by remember { mutableStateOf(PermissionChecks.snapshot(context)) }
    var attempted by remember { mutableStateOf(emptySet<OnboardingStep>()) }
    var message by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        snapshot = PermissionChecks.snapshot(context)
    }

    // 권한 대화상자·시스템 설정 화면에서 돌아올 때마다(Activity onResume) 상태를 다시 읽는다.
    LaunchedEffect(resumeTick) { refresh() }

    val notificationsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        if (granted) message = null
        else message = "알림 권한이 거부됐어요 — 「알림 허용」을 다시 누르거나 「시스템 설정」에서 켜 주세요."
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        if (granted) message = null
        else message = "카메라 권한이 거부됐어요 — 「카메라 허용」을 다시 누르거나 QR을 붙여 넣어도 됩니다."
    }

    fun startSystem(intent: Intent, failure: String) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { message = failure }
    }

    fun openBatteryRequest() {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        )
        runCatching { context.startActivity(direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure {
                startSystem(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                    "배터리 설정 화면을 열지 못했어요 — 설정 → 배터리에서 직접 설정해 주세요.",
                )
            }
    }

    fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        startSystem(intent, "알림 설정 화면을 열지 못했어요 — 설정 → 앱 → 폰-에이전트-앱 → 알림에서 직접 허용해 주세요.")
    }

    fun openAccessibilitySettings() {
        startSystem(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            "접근성 설정 화면을 열지 못했어요 — 설정 → 접근성 → 설치된 앱에서 직접 켜 주세요.",
        )
    }

    fun openAppSettings() {
        startSystem(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
            "앱 정보 화면을 열지 못했어요 — 설정 → 앱 → 폰-에이전트-앱에서 직접 허용해 주세요.",
        )
    }

    fun openBatteryList() {
        startSystem(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            "배터리 설정 화면을 열지 못했어요 — 설정 → 배터리에서 직접 설정해 주세요.",
        )
    }

    fun runStep(step: OnboardingStep) {
        message = null
        when (step) {
            OnboardingStep.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            }

            OnboardingStep.CAMERA -> cameraLauncher.launch(Manifest.permission.CAMERA)
            OnboardingStep.BATTERY_OPTIMIZATION -> openBatteryRequest()
            OnboardingStep.ACCESSIBILITY -> openAccessibilitySettings()
        }
    }

    // 자동 순차 요청 — 아직 시도하지 않은 남은 단계를 순서대로 한 번씩 자동 실행한다.
    // 거부한 단계는 건너뛰고 나머지 미승인 권한을 계속 요청한다(무한 반복 없음 · 수동 재시도 가능).
    LaunchedEffect(snapshot, attempted) {
        if (snapshot.allGranted) {
            onAllGranted()
            return@LaunchedEffect
        }
        val step = PermissionOnboarding.nextAutoStep(snapshot, attempted) ?: return@LaunchedEffect
        delay(350)
        attempted = attempted + step
        runStep(step)
    }

    // 시스템 뒤로가기 = 「나중에」와 같다(홈 상단 배너로 이어서 설정).
    BackHandler(onBack = onSkip)

    val firstMissing = PermissionOnboarding.nextStep(snapshot)
    val autoTarget = PermissionOnboarding.nextAutoStep(snapshot, attempted)
    val activeStep = autoTarget ?: firstMissing

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlassCard(strong = true, contentPadding = PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("권한 자동 설정", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = look.inkColor)
                Text(
                    "처음 실행이라 남은 권한을 순서대로 자동으로 요청할게요. 모두 승인하면 홈으로 바로 들어갑니다. " +
                        "(${snapshot.grantedCount}/${PermissionOnboarding.TOTAL} 완료)",
                    fontSize = 12.5.sp,
                    color = look.ink2Color,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    PermissionOnboarding.ORDER.forEach { st ->
                        val granted = snapshot.isGranted(st)
                        val active = st == activeStep
                        Box(
                            Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp))
                                .background(
                                    when {
                                        granted -> look.upColor
                                        active -> look.accent2Color
                                        else -> look.ink3Color.copy(alpha = 0.35f)
                                    }
                                )
                        )
                    }
                }
            }
        }

        PermissionOnboarding.ORDER.forEach { step ->
            val granted = snapshot.isGranted(step)
            val active = step == activeStep
            val attemptedMissing = !granted && step in attempted
            GlassCard(strong = active, contentPadding = PaddingValues(0.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.size(26.dp).clip(RoundedCornerShape(13.dp))
                                .background(
                                    when {
                                        granted -> look.upColor
                                        active -> look.accentColor
                                        else -> look.ink3Color.copy(alpha = 0.4f)
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (granted) "✓" else PermissionOnboarding.stepNumber(step).toString(),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            PermissionOnboarding.title(step),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = look.inkColor,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            when {
                                granted -> "완료"
                                active -> "진행 중"
                                attemptedMissing -> "필요"
                                else -> "대기"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                granted -> look.upColor
                                active -> look.accent2Color
                                attemptedMissing -> look.accent4Color
                                else -> look.ink3Color
                            },
                        )
                    }
                    Text(PermissionOnboarding.body(step), fontSize = 12.5.sp, color = look.ink2Color)
                    if (!granted) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (active) {
                                Button(
                                    onClick = { runStep(step) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = look.accentColor, contentColor = Color.White),
                                ) { Text(PermissionOnboarding.actionLabel(step), fontWeight = FontWeight.Bold) }
                            } else {
                                OutlinedButton(
                                    onClick = { runStep(step) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = look.inkColor),
                                ) { Text(PermissionOnboarding.actionLabel(step), fontWeight = FontWeight.SemiBold) }
                            }
                            if (step == OnboardingStep.NOTIFICATIONS || step == OnboardingStep.CAMERA) {
                                OutlinedButton(onClick = { openAppSettings() }, shape = RoundedCornerShape(14.dp)) { Text("시스템 설정") }
                            }
                            if (step == OnboardingStep.BATTERY_OPTIMIZATION) {
                                OutlinedButton(onClick = { openBatteryList() }, shape = RoundedCornerShape(14.dp)) { Text("배터리 목록") }
                            }
                        }
                    }
                }
            }
        }

        message?.let { Text(it, fontSize = 12.5.sp, color = look.downColor) }

        TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(
                "나중에 — 홈에서 이어서 설정 (남은 권한 ${snapshot.missingCount}개 배너 유지)",
                color = look.ink2Color,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
