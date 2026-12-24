package com.chunbong.phoneagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.overlay.ThemeModel
import com.chunbong.phoneagent.overlay.ThemePresets
import com.chunbong.phoneagent.overlay.withLook
import com.chunbong.phoneagent.overlay.island.ActionPhrases
import com.chunbong.phoneagent.overlay.island.AgentMember
import com.chunbong.phoneagent.service.AgentController
import kotlinx.coroutines.delay

/**
 * 디자인 탭 — 테마 프리셋 · 커서(공식 AI 아바타 7종) · 리플 · 배너 · 빛 테두리 · **아일랜드 묶음(§13-8)**.
 * 시각화와 아일랜드는 「항상 켜짐」 장치의 일부라 끄기 토글이 없다.
 */
@Composable
fun DesignTabScreen(
    controller: AgentController,
    theme: ThemeModel,
    onThemeChanged: (ThemeModel) -> Unit,
) {
    var previewText by remember { mutableStateOf(ActionPhrases.CURSOR_MOVING) }
    var previewNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(previewNonce) {
        if (previewNonce == 0) return@LaunchedEffect
        val steps = listOf(
            ActionPhrases.CURSOR_MOVING,
            ActionPhrases.forAction(ActionKind.TAP, "카카오톡").text,
            ActionPhrases.formatDoneText(2100L),
        )
        for (s in steps) {
            previewText = s
            delay(900)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 미리보기 캔버스(간단 버전)
        GlassCard(strong = true, shape = RoundedCornerShape(28.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("미리보기", color = LocalAurora.current.ink3Color, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.background(Color(0xE6141730), RoundedCornerShape(15.dp)).padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("●", color = LocalAurora.current.upColor, fontSize = 14.sp)
                    Spacer(Modifier.padding(start = 6.dp))
                    Text(previewText, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(12.dp))
                // 실제 아일랜드 오버레이를 한 번 재생(페어링 없이 표시 전용 미리보기)
                Button(onClick = { previewNonce++; controller.previewIsland() }) { Text("미리보기 재생") }
            }
        }

        SectionTitle("화면 테마 — Aurora Glass Look (대시보드와 동일 5종)")
        LookChipRow(
            currentId = theme.lookId,
            onPick = { l -> onThemeChanged(theme.withLook(l.id)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Text("오로라 · 데이라이트 · 선셋 · 라군 · 그래파이트 (선택 즉시 전체 화면·아일랜드·STOP 에 적용)", fontSize = 11.sp, color = LocalAurora.current.ink3Color)

        SectionTitle("테마 프리셋 · 오버레이 강조색")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            val labels = listOf(
                ThemePresets.PICKLE_FRIENDS to "피클과 아이들",
                ThemePresets.CHUNBONG_GREEN to "춘봉 초록",
                ThemePresets.MINIMAL_WHITE to "미니멀 화이트",
                ThemePresets.NEON to "네온",
            )
            labels.forEach { (preset, name) ->
                val selected = theme.presetId == preset.presetId
                if (selected) {
                    Button(onClick = { onThemeChanged(preset.copy(island = theme.island).withLook(theme.lookId)) }, shape = RoundedCornerShape(14.dp)) { Text(name, fontSize = 12.sp) }
                } else {
                    OutlinedButton(onClick = { onThemeChanged(preset.copy(island = theme.island).withLook(theme.lookId)) }, shape = RoundedCornerShape(14.dp)) { Text(name, fontSize = 12.sp) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemePresets.ORBIT_SIX.forEach { c ->
                Spacer(Modifier.background(Color(c), RoundedCornerShape(50)).height(18.dp).weight(1f))
            }
        }

        SectionTitle("커서 아이콘 (공식 AI 아바타 7종 · 8명)")
        Text("점 · 링 · 십자 · 업로드 + AI 아바타", fontSize = 12.sp, color = LocalAurora.current.ink2Color)
        AgentMember.values().forEach { member ->
            val style = "avatar:${member.name}"
            val selected = theme.cursorStyle == style
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("${member.displayName}  (${style})", fontSize = 14.sp)
                    Text("링 #${"%06X".format(member.ringColor and 0xFFFFFF)}", fontSize = 11.sp, color = LocalAurora.current.ink2Color)
                }
                if (selected) Button(onClick = {}) { Text("선택됨") } else OutlinedButton(onClick = { onThemeChanged(theme.copy(cursorStyle = style)) }) { Text("고르기") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dot", "ring", "cross").forEach { s ->
                if (theme.cursorStyle == s) Button(onClick = {}) { Text(s) } else OutlinedButton(onClick = { onThemeChanged(theme.copy(cursorStyle = s)) }) { Text(s) }
            }
        }
        LabeledSlider("커서 크기", "${theme.cursorSizeDp}dp", theme.cursorSizeDp.toFloat(), 24f..120f, { onThemeChanged(theme.copy(cursorSizeDp = it.toInt())) })

        SectionTitle("리플 애니메이션")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("pulse", "ripple", "comet", "none").forEach { style ->
                if (theme.rippleStyle == style) Button(onClick = {}) { Text(style, fontSize = 12.sp) }
                else OutlinedButton(onClick = { onThemeChanged(theme.copy(rippleStyle = style)) }) { Text(style, fontSize = 12.sp) }
            }
        }
        LabeledSlider("리플 링 수", "${theme.rippleRings}개", theme.rippleRings.toFloat(), 1f..3f, { onThemeChanged(theme.copy(rippleRings = it.toInt())) })
        LabeledSlider("리플 속도 (≤0.6초)", "${theme.rippleSpeedMs}ms", theme.rippleSpeedMs.toFloat(), 100f..600f, { onThemeChanged(theme.copy(rippleSpeedMs = it.toInt())) })

        SectionTitle("빛 테두리")
        LabeledSlider("두께 (2~8dp)", "${theme.borderWidthDp}dp", theme.borderWidthDp.toFloat(), 2f..8f, { onThemeChanged(theme.copy(borderWidthDp = it.toInt())) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("모션 최소화", modifier = Modifier.weight(1f), fontSize = 14.sp)
            Switch(checked = theme.reducedMotion, onCheckedChange = { onThemeChanged(theme.copy(reducedMotion = it)) })
        }

        // ---------------- 아일랜드 묶음 (§13-8)
        SectionTitle("아일랜드")
        LabeledSlider("알약 높이 (85~115%)", "${theme.island.heightPercent}%", theme.island.heightPercent.toFloat(), 85f..115f, {
            onThemeChanged(theme.copy(island = theme.island.copy(heightPercent = it.toInt())))
        })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("최대 폭 자동 (232dp 상한)", modifier = Modifier.weight(1f), fontSize = 14.sp)
            Switch(
                checked = theme.island.maxWidthDp == 0,
                onCheckedChange = { auto ->
                    onThemeChanged(theme.copy(island = theme.island.copy(maxWidthDp = if (auto) 0 else 200)))
                },
            )
        }
        if (theme.island.maxWidthDp != 0) {
            LabeledSlider("최대 폭 (64~232dp)", "${theme.island.maxWidthDp}dp", theme.island.maxWidthDp.toFloat(), 64f..232f, {
                onThemeChanged(theme.copy(island = theme.island.copy(maxWidthDp = it.toInt())))
            })
        }
        LabeledSlider("결과 유지시간 (0.8~2.5초)", "${theme.island.resultHoldMs}ms", theme.island.resultHoldMs.toFloat(), 800f..2500f, {
            onThemeChanged(theme.copy(island = theme.island.copy(resultHoldMs = it.toInt())))
        })
        LabeledSlider("카드 자동 펼침 임계 (0.8~3.0초)", "${theme.island.cardAutoExpandMs}ms", theme.island.cardAutoExpandMs.toFloat(), 800f..3000f, {
            onThemeChanged(theme.copy(island = theme.island.copy(cardAutoExpandMs = it.toInt())))
        })
        LabeledSlider("모션 속도 (50~200%)", "${theme.island.motionSpeedPercent}%", theme.island.motionSpeedPercent.toFloat(), 50f..200f, {
            onThemeChanged(theme.copy(island = theme.island.copy(motionSpeedPercent = it.toInt())))
        })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("아바타 컬러 링", modifier = Modifier.weight(1f), fontSize = 14.sp)
            Switch(checked = theme.island.avatarRing, onCheckedChange = { onThemeChanged(theme.copy(island = theme.island.copy(avatarRing = it))) })
        }
        // 표시 위치 — 기본 「최상단 · 중앙→우측」(카메라 홀 오른쪽 모서리에서 시작해 오른쪽으로 자란다)
        Text("표시 위치", fontSize = 13.sp, color = LocalAurora.current.ink2Color)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                "TOP_RIGHT" to "최상단 중앙→우측",
                "HOLE_CENTER" to "홀 중심",
                "HANGING" to "홀 아래(행잉)",
            ).forEach { (id, label) ->
                if (theme.island.placement == id) {
                    Button(onClick = {}, shape = RoundedCornerShape(14.dp)) { Text(label, fontSize = 12.sp) }
                } else {
                    OutlinedButton(onClick = { onThemeChanged(theme.copy(island = theme.island.copy(placement = id))) }, shape = RoundedCornerShape(14.dp)) { Text(label, fontSize = 12.sp) }
                }
            }
        }

        val tapKey = ActionKind.TAP.key
        val currentTapTemplate = theme.island.templates[tapKey]?.takeIf { it.isNotBlank() } ?: ActionPhrases.DEFAULT_TEMPLATES[tapKey].orEmpty()
        OutlinedTextField(
            value = currentTapTemplate,
            onValueChange = { newValue ->
                val valid = newValue.isBlank() || ActionPhrases.validateTemplate(newValue)
                if (valid) {
                    onThemeChanged(theme.copy(island = theme.island.copy(templates = theme.island.templates + (tapKey to newValue))))
                }
            },
            label = { Text("탭 문구 템플릿 — 삽입 변수는 {앱} 만") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = !ActionPhrases.validateTemplate(currentTapTemplate),
        )
        Text("기본 문구: " + ActionPhrases.DEFAULT_TEMPLATES.entries.joinToString(" / ") { "${it.key}=${it.value}" }, fontSize = 11.sp, color = LocalAurora.current.ink2Color)

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = LocalAurora.current.inkColor)
}

@Composable
private fun LabeledSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 13.sp, color = LocalAurora.current.ink2Color)
            Text(valueText, fontSize = 13.sp, color = LocalAurora.current.inkColor, fontWeight = FontWeight.Medium)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
