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
import androidx.compose.runtime.mutableIntStateOf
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
import com.chunbong.phoneagent.core.AutoOnboardingState
import com.chunbong.phoneagent.core.OnboardingStep
import com.chunbong.phoneagent.core.PermissionOnboarding
import kotlinx.coroutines.delay

/**
 * v0.1.3 — 설치 후 첫 로딩 자동 전체 권한 온보딩.
 * v0.1.4 — **한 번에 한 단계만** 자동 실행하도록 진행 상태를 `AutoOnboardingState` 로 분리(연쇄 실행 버그 수정).
 *
 * 미승인 권한을 정해진 순서대로 **자동으로** 요청·안내한다:
 *   ① 알림(POST_NOTIFICATIONS) → ② 카메라(CAMERA) → ③ 배터리 최적화 예외(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
 *   → ④ 접근성 서비스(ACTION_ACCESSIBILITY_SETTINGS 직접 이동 + 복귀 시 자동 감지).
 * 각 단계는 대화상자·설정 화면이 뜨면(`pauseTick` 증가) 결과가 돌아올 때까지 기다린 뒤 다음 단계로 넘어간다.
 * 이미 승인된 단계는 건너뛰고, 거부·미완료로 돌아온 단계는 다시 자동 요청하지 않으며 카드 버튼으로 수동 재시도한다.
 * 모두 승인되면 [onAllGranted] 로 홈에 자동 진입한다. 「나중에」([onSkip])·뒤로가기는 홈 상단 배너로 1탭 재실행.
 */
@Composable
fun AutoOnboardingScreen(
    resumeTick: Int,
    pauseTick: Int = 0,
    onAllGranted: () -> Unit,
    onSkip: () -> Unit,
) {
    val context = LocalContext.current
    val look = LocalAurora.current
    var snapshot by remember { mutableStateOf(PermissionChecks.snapshot(context)) }
    var autoState by remember { mutableStateOf(AutoOnboardingState()) }
    var message by remember { mutableStateOf<String?>(null) }
    /** 실패로 실행하지 못한 단계를 건너뛰고 다음 단계를 다시 시도하기 위한 트리거. */
    var stepTick by remember { mutableIntStateOf(0) }

    fun refresh() {
        snapshot = PermissionChecks.snapshot(context)
    }

    val notificationsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        autoState = autoState.settle()
        if (granted) message = null
        else message = "알림 권한이 거부됐어요 — 「알림 허용」을 다시 누르거나 「시스템 설정」에서 켜 주세요."
        // 대화상자가 뜨지 않고 곧바로 결과 콜백이 오는 경우(2회 거부 후 「다시 묻지 않음」 등)에는
        // onPause/onResume 이 없어 resumeTick 이 변하지 않는다 → stepTick 으로 다음 단계를 이어 간다(v0.1.4 후속).
        stepTick += 1
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        autoState = autoState.settle()
        if (granted) message = null
        else message = "카메라 권한이 거부됐어요 — 「카메라 허용」을 다시 누르거나 QR을 붙여 넣어도 됩니다."
        stepTick += 1
    }

    /** 화면을 열지 못하면 그 단계를 건너뛰고 다음 단계 자동 요청을 이어 간다(대기 해제 + 트리거). */
    fun failAndContinue(failure: String) {
        message = failure
        autoState = autoState.settle()
        stepTick += 1
    }

    fun startSystem(intent: Intent, failure: String) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { failAndContinue(failure) }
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

    // 자동 순차 요청 — 화면 복귀(resumeTick)·단계 실패 건너뛰기(stepTick) 때마다 "다음 한 단계"만 판단한다.
    //  · 대기 중(pending) 단계가 있으면: 실제로 그 화면에 다녀왔을 때(pauseTick 증가)만 대기 해제.
    //  · 대기 해제 뒤 미승인·미시도 단계 1개를 예약하고 350ms 뒤 실행 → 결과가 돌아올 때까지 다음 단계 없음.
    LaunchedEffect(resumeTick, stepTick) {
        refresh()
        if (snapshot.allGranted) {
            onAllGranted()
            return@LaunchedEffect
        }
        autoState = autoState.onAppResumed(pauseTick)
        val (next, step) = autoState.launchNext(snapshot, pauseTick)
        if (step == null) return@LaunchedEffect
        // v0.1.9 A25 — 예약 세대를 잡아 둔 뒤 지연 뒤에 다시 확인한다.
        //  지연(350ms) 동안 수동 탭·결과 콜백이 들어오면 세대가 바뀌어 이 예약은 버려진다(이중 실행 0).
        val gen = next.generation
        autoState = next
        delay(350)
        if (!autoState.isScheduled(gen, step)) return@LaunchedEffect
        runStep(step)
    }

    // 시스템 뒤로가기 = 「나중에」와 같다(홈 상단 배너로 이어서 설정).
    BackHandler(onBack = onSkip)

    val activeStep = autoState.activeStep(snapshot)
    // v0.1.9 A25 — 대기 중(예약·대화상자·설정 화면)에는 수동 버튼을 잠가 중복 요청을 막는다.
    val busy = autoState.busy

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
            val attemptedMissing = !granted && step in autoState.attempted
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
                                    onClick = {
                                        autoState = autoState.launchManual(step, pauseTick)
                                        runStep(step)
                                    },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = look.accentColor, contentColor = Color.White),
                                ) { Text(PermissionOnboarding.actionLabel(step), fontWeight = FontWeight.Bold) }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        autoState = autoState.launchManual(step, pauseTick)
                                        runStep(step)
                                    },
                                    enabled = !busy,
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
