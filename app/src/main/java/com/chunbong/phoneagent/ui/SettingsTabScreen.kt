package com.chunbong.phoneagent.ui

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import com.chunbong.phoneagent.BuildConfig
import com.chunbong.phoneagent.core.AgentState
import com.chunbong.phoneagent.core.AppSettings
import com.chunbong.phoneagent.core.PairingState
import com.chunbong.phoneagent.core.PairingStatusPolicy
import com.chunbong.phoneagent.service.AgentController

/**
 * 설정 탭 — 초간단(§7-4).
 * **항상 켜짐 5**(토글 대신 표시): 시각화 · STOP 버튼 표시 · 민감 화면 자동 정지 · 선행 리드타임 250ms · 화면 꺼짐 실행 거부.
 * **사용자 토글 5**: 에이전트 ON/OFF(홈과 동일 · 폰에서만) · 소리·진동 · 1회성 스크린샷 · 감사 로그 · 자동 OFF(5/15/30/60분).
 */
@Composable
fun SettingsTabScreen(
    controller: AgentController,
    state: AgentState,
    settings: AppSettings,
    paired: Boolean,
    currentLookId: String = "aurora",
    onPickLook: (AuroraLook) -> Unit = {},
    onSettingsChanged: (AppSettings) -> Unit,
    onOpenPermissions: () -> Unit,
    onPairedChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var showAudit by remember { mutableStateOf(false) }
    var auditPreview by remember { mutableStateOf("") }
    var pairMessage by remember { mutableStateOf<String?>(null) }

    fun save(new: AppSettings) {
        controller.updateSettings { new }
        onSettingsChanged(controller.settingsStore.get())
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 테마 — Aurora Glass 5개 원형 컬러 칩(오로라 · 데이라이트 · 선셋 · 라군 · 그래파이트, 실시간 전환)
        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("테마 — Aurora Glass", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text("대시보드와 같은 5개 테마 · 선택 즉시 화면·아일랜드·STOP 색이 함께 바뀌고 저장됩니다", fontSize = 11.5.sp, color = LocalAurora.current.ink2Color)
                LookChipRow(currentId = currentLookId, onPick = onPickLook, modifier = Modifier.fillMaxWidth())
            }
        }

        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("항상 켜짐 (끌 수 없음)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                AlwaysOnRow("시각화(리플·커서·배너·빛 테두리)", "선행 시각 경고는 안전 장치 — 끄면 동작하지 않아요")
                AlwaysOnRow("STOP 버튼 표시(항상 터치 가능·3위치 스냅)", "즉시 중단 경로")
                AlwaysOnRow("민감 화면·금융·인증·OTP 자동 정지", "fail-closed · 승인으로도 해제 불가")
                AlwaysOnRow("선행 리드타임 250ms", "원격 우회 불가")
                AlwaysOnRow("화면 꺼짐 시 실행 거부", "리플을 볼 수 없는 탭 금지")
            }
        }

        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("사용자 설정", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                ToggleRow("에이전트 ON/OFF (홈 스위치와 동일)", state != AgentState.OFF && state != AgentState.STOPPED) { on ->
                    if (on) controller.setAgentOn(true) else controller.setAgentOn(false)
                    onSettingsChanged(controller.settingsStore.get())
                }
                ToggleRow("소리·진동", settings.soundAndVibration) { save(settings.copy(soundAndVibration = it)) }
                ToggleRow("요청 시 1회성 스크린샷 허용 (캡처 후 즉시 폐기)", settings.oneShotScreenshotAllowed) { save(settings.copy(oneShotScreenshotAllowed = it)) }
                ToggleRow("감사 로그 기록 (명령 ID·결과만)", settings.auditLogEnabled) { save(settings.copy(auditLogEnabled = it)) }
                // v0.2.0 — 고속 모드(폰 로컬 토글): 리드 250→80ms · 고정 650ms 후검증 대기 제거(이벤트 기반) · 중복 재읽기 축소
                ToggleRow("고속 모드 (리드 80ms · 이벤트 기반 후검증 · tap_node 180~330ms 목표)", settings.fastMode) { save(settings.copy(fastMode = it)) }
                Text(
                    "고속 모드는 폰에서만 바꿀 수 있어요. STOP·가드·재확인 불변식은 그대로이고 리드타임만 짧아집니다(기본은 꺼짐=리드 250ms).",
                    fontSize = 11.5.sp, color = LocalAurora.current.ink2Color,
                )
                Text("자동 OFF (무동작) · v0.1.12 「항상」 = 저전력 상시 대기", fontSize = 13.sp, color = LocalAurora.current.ink2Color)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppSettings.AUTO_OFF_CHOICES.forEach { min ->
                        val label = if (min <= 0) "항상" else "${min}분"
                        if (settings.autoOffMinutes == min) Button(onClick = {}) { Text(label) }
                        else OutlinedButton(onClick = { save(settings.copy(autoOffMinutes = min)) }) { Text(label) }
                    }
                }
            }
        }

        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("권한·장치", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text("권한 상태 · 허용 앱 고르기 · QR 재페어링", fontSize = 13.sp, color = LocalAurora.current.ink2Color)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenPermissions) { Text("권한·페어링 열기") }
                    OutlinedButton(onClick = {
                        val export = runCatching { com.chunbong.phoneagent.core.AuditLog(context.filesDir.resolve("audit")).exportAll() }.getOrDefault("")
                        auditPreview = export.lines().takeLast(20).joinToString("\n").ifEmpty { "(기록 없음)" }
                        showAudit = true
                    }) { Text("감사 로그 보기") }
                }
                if (showAudit) Text(auditPreview, fontSize = 11.sp, color = LocalAurora.current.ink2Color)
                Text(
                    "페어링: ${PairingStatusPolicy.label(if (paired) controller.pairingStatus() else PairingState.UNPAIRED, settings.bridgeHost)}",
                    fontSize = 12.sp,
                    color = LocalAurora.current.ink2Color,
                )
                // v0.1.5 — 페어링 해제(초기화): QA 브리지·서버 교체 시 앱 데이터 삭제 없이 재페어링.
                if (paired) {
                    OutlinedButton(
                        onClick = {
                            controller.unpair()
                            onPairedChanged(false)
                            onSettingsChanged(controller.settingsStore.get())
                            pairMessage = "페어링을 해제했어요 — 「권한·페어링 열기」에서 QR·수동 코드로 다시 페어링하세요."
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) { Text("페어링 해제 (초기화)", fontWeight = FontWeight.SemiBold) }
                }
                pairMessage?.let { Text(it, fontSize = 12.sp, color = LocalAurora.current.ink2Color) }
                val blocked = com.chunbong.phoneagent.PhoneAgentApp.from(context).blockedConfig
                Text(
                    if (blocked != null) "차단 목록 로드: 성공 · 차단 ${blocked.packages.size} · 시스템 하드 차단 ${blocked.systemHardBlock.size} · 키워드 ${blocked.sensitiveKeywords.size} (초안 · verified:false → 실기기 대조 전)"
                    else "차단 목록 로드: 실패 — 모든 동작 거부(fail-closed)",
                    fontSize = 12.sp,
                    color = if (blocked != null) LocalAurora.current.ink2Color else LocalAurora.current.downColor,
                )
            }
        }

        GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("앱 정보", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
                Text("버전 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · com.chunbong.phoneagent", fontSize = 12.sp, color = LocalAurora.current.ink2Color)
                Text("업데이트 확인 주소: https://ai-chatroom-download.pages.dev/phone-agent/version.json", fontSize = 11.sp, color = LocalAurora.current.ink2Color)
                Spacer(Modifier.height(4.dp))
                Text("오픈소스 라이선스", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = LocalAurora.current.inkColor)
                Text(
                    "dynamicisland (MIT) — Copyright (c) 2026 sampple-korea\n" +
                        "github.com/sampple-korea/dynamicisland @ 4fbf47f\n" +
                        "스프링·이징·액체 다리·메타볼·형상·타이밍을 이식했습니다. 전체 라이선스 전문은 저장소의 THIRD_PARTY_NOTICES.md 에 있습니다.",
                    fontSize = 11.sp, color = LocalAurora.current.ink2Color,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun AlwaysOnRow(title: String, why: String) {
    Column(Modifier.padding(vertical = 3.dp)) {
        Text("항상 켜짐 · $title", fontSize = 14.sp, color = LocalAurora.current.inkColor, fontWeight = FontWeight.Medium)
        Text(why, fontSize = 12.sp, color = LocalAurora.current.ink2Color)
    }
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), fontSize = 14.sp, color = LocalAurora.current.inkColor)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
