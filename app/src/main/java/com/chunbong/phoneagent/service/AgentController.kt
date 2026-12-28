package com.chunbong.phoneagent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.core.ActionEvent
import com.chunbong.phoneagent.core.ActionKind
import com.chunbong.phoneagent.core.ActionPhase
import com.chunbong.phoneagent.core.ActionTiming
import com.chunbong.phoneagent.core.ActivitySession
import com.chunbong.phoneagent.core.ActivitySessionPolicy
import com.chunbong.phoneagent.core.AppMapCache
import com.chunbong.phoneagent.core.FastModePolicy
import com.chunbong.phoneagent.core.FrameHashPolicy
import com.chunbong.phoneagent.core.HybridReadPolicy
import com.chunbong.phoneagent.core.PreviewOverlayPolicy
import com.chunbong.phoneagent.core.ScreenshotProbePolicy
import com.chunbong.phoneagent.core.StreamConfig
import com.chunbong.phoneagent.engine.SemanticTreePolicy
import com.chunbong.phoneagent.core.AgentEvent
import com.chunbong.phoneagent.core.AgentState
import com.chunbong.phoneagent.core.AgentStateMachine
import com.chunbong.phoneagent.core.AppSettings
import com.chunbong.phoneagent.core.AuditLog
import com.chunbong.phoneagent.core.BootRestorePolicy
import com.chunbong.phoneagent.core.CommandLabelPolicy
import com.chunbong.phoneagent.core.RedactionPolicy
import com.chunbong.phoneagent.core.StandbyPolicy
import com.chunbong.phoneagent.core.ConfirmScreenPolicy
import com.chunbong.phoneagent.core.ConfirmOperationPolicy
import com.chunbong.phoneagent.core.ConfirmWatchPolicy
import com.chunbong.phoneagent.core.ConnectionEpochPolicy
import com.chunbong.phoneagent.core.DispatchGate
import com.chunbong.phoneagent.core.ForegroundStartPolicy
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.KeepScreenOnPolicy
import com.chunbong.phoneagent.core.ObservationActivity
import com.chunbong.phoneagent.core.PairingCommitPolicy
import com.chunbong.phoneagent.core.PairingState
import com.chunbong.phoneagent.core.NetworkChangeEvent
import com.chunbong.phoneagent.core.NetworkKey
import com.chunbong.phoneagent.core.PairingExpiryPolicy
import com.chunbong.phoneagent.core.PairingStatusPolicy
import com.chunbong.phoneagent.core.PreviewLeadPolicy
import com.chunbong.phoneagent.core.ReconnectAction
import com.chunbong.phoneagent.core.ReconnectTriggerPolicy
import com.chunbong.phoneagent.core.StartupReconcilePolicy
import com.chunbong.phoneagent.core.UiSnapshot
import com.chunbong.phoneagent.core.V027WindowPolicy
import com.chunbong.phoneagent.core.Protocol
import com.chunbong.phoneagent.core.RectX
import com.chunbong.phoneagent.core.RpcError
import com.chunbong.phoneagent.core.RpcRequest
import com.chunbong.phoneagent.core.RpcResponse
import com.chunbong.phoneagent.core.ScreenOnPolicy
import com.chunbong.phoneagent.core.SessionEndPolicy
import com.chunbong.phoneagent.core.SessionEndReason
import com.chunbong.phoneagent.core.SessionStartPolicy
import com.chunbong.phoneagent.core.StopReason
import com.chunbong.phoneagent.core.UserPresentPolicy
import com.chunbong.phoneagent.core.V024Contract
import com.chunbong.phoneagent.core.V024GuardPolicy
import com.chunbong.phoneagent.core.ForegroundGuard
import com.chunbong.phoneagent.core.V024TargetPolicy
import com.chunbong.phoneagent.core.V024TargetState
import com.chunbong.phoneagent.core.V025FastPolicy
import com.chunbong.phoneagent.core.V025NodePolicy
import com.chunbong.phoneagent.core.BootstrapGate
import com.chunbong.phoneagent.engine.ActionExecutor
import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.TreeSnapshot
import com.chunbong.phoneagent.engine.NodeTarget
import com.chunbong.phoneagent.engine.PostVerifyPolicy
import com.chunbong.phoneagent.engine.PreparedAction
import com.chunbong.phoneagent.engine.TargetIdentityPolicy
import com.chunbong.phoneagent.net.AuthGate
import com.chunbong.phoneagent.net.BridgeReplayFieldsParser
import com.chunbong.phoneagent.net.PairingPayload
import com.chunbong.phoneagent.net.PairingValidation
import com.chunbong.phoneagent.net.ReplayGuard
import com.chunbong.phoneagent.net.ReverseWssClient
import com.chunbong.phoneagent.overlay.GlassOverlayController
import com.chunbong.phoneagent.overlay.ScreenSweepOverlay
import com.chunbong.phoneagent.overlay.ServiceLossGuard
import com.chunbong.phoneagent.overlay.StopWindowController
import com.chunbong.phoneagent.overlay.ThemeModel
import com.chunbong.phoneagent.overlay.ThemeRepository
import com.chunbong.phoneagent.overlay.islandConfig
import com.chunbong.phoneagent.overlay.island.IslandOverlayController
import com.chunbong.phoneagent.security.AllowlistGuard
import com.chunbong.phoneagent.security.ApprovalGate
import com.chunbong.phoneagent.security.FieldSignal
import com.chunbong.phoneagent.security.GuardContext
import com.chunbong.phoneagent.security.GuardDecision
import com.chunbong.phoneagent.security.GuardedAction
import com.chunbong.phoneagent.security.KeywordScope
import com.chunbong.phoneagent.security.KeywordScan
import com.chunbong.phoneagent.security.SmartGuardPolicy
import com.chunbong.phoneagent.security.toGuardJson
import com.chunbong.phoneagent.security.KeystoreVault
import com.chunbong.phoneagent.security.KeywordGuard
import com.chunbong.phoneagent.security.KillSwitch
import com.chunbong.phoneagent.security.RateLimiter
import com.chunbong.phoneagent.security.SafeNavigationPolicy
import com.chunbong.phoneagent.security.ScreenGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume

/**
 * 폰-에이전트-앱 두뇌 — 상태기계 · 안전 가드 · 오버레이(STOP·유리판·아일랜드) · 선택적 아웃바운드 WSS 를 묶는다.
 *
 * 불변식:
 *  · OFF(평소): FGS·소켓·알림·유리판/STOP/아일랜드 창 **0** · 프레임 0
 *  · ARMED(무동작): 아웃바운드 WSS 1개(화면 켜짐·잠금 해제) · STOP 창만 · 아일랜드 창 0
 *  · STOP 은 단일 경로(killSwitch.stop → STOPPED) · 재무장은 폰 ON 스위치로만
 *  · CONFIRM 대기 중 원격 동작 전부 거부 · 확인은 폰 생체/기기 인증으로만
 *  · 원격은 STOP 위치·숨김·리드타임·시각화를 바꿀 수 없다
 */
class AgentController(private val context: Context) {

    val settingsStore = PhoneAgentApp.from(context).settingsStore
    val themeRepository = ThemeRepository(context)
    val stateMachine = AgentStateMachine()
    val killSwitch = KillSwitch()
    private val rateLimiter = RateLimiter()
    val approvalGate = ApprovalGate()
    private val replayGuard = ReplayGuard()
    private val tokenVault = KeystoreVault(ALIAS_TOKEN)
    private val auditLog = AuditLog(File(context.filesDir, "audit"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val stateListeners = CopyOnWriteArrayList<(AgentState) -> Unit>()

    private var service: AgentAccessibilityService? = null
    private var backend: com.chunbong.phoneagent.engine.AccessibilityBackend? = null
    private var glass: GlassOverlayController? = null
    /** v0.2.3 — 「C · 펄 글래스 오로라」 좌→우 앱 전환 스윕(720ms · open_app ACTING 순간). */
    private var sweep: ScreenSweepOverlay? = null
    /** v0.2.3 — open_app 직전 recheck 가 잡아 둔 옛 화면 1장 → ACTING 순간 sweep 창에 넘긴다(넘긴 뒤 null). */
    private var pendingSweepBitmap: android.graphics.Bitmap? = null
    private var island: IslandOverlayController? = null
    private var stopWindow: StopWindowController? = null
    private var executor: ActionExecutor? = null
    private var wss: ReverseWssClient? = null
    private var wssConfigKey: String? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    /** v0.1.9 ④ — 직전에 관측한 기본 네트워크 키(재연결 트리거 판정용). */
    private var lastNetworkKey: NetworkKey? = null
    /** v0.1.9 A24 — UI(Compose) 가 수집하는 단일 상태 스냅샷. */
    private val _uiState = MutableStateFlow(UiSnapshot())
    val uiState: StateFlow<UiSnapshot> = _uiState
    /** v0.1.12 — 저전력 상시 대기: 마지막 명령 뒤 active window 만료 시각(SystemClock.uptimeMillis). 0 = 대기.
     *  v0.1.13 — active window 는 곧 「활성 작업 세션」의 유휴 마감 시각이다(세션 종료 시 0). */
    private val activeUntilMs: Long get() = if (activitySession.active) activitySession.idleUntilMs else 0L
    /** v0.1.13 — 작업 세션(상시 아일랜드 수명) — 명령·session_start 로 시작, session_end·유휴 60초·STOP·연결 단절 시 종료. */
    private val activitySession = ActivitySession()
    /** v0.2.4 PR-2 — 전경 계약 상태(foreground_abort · multi_window_binding · webview_doc_binding). 세션 epoch 별. */
    private val foregroundGuard = ForegroundGuard()
    /** v0.2.4 PR-3 — BOOTSTRAP 전이(X25 전반) 상태(승인 open_app 1회 · 제한 재관찰 3회 · foreground_unknown). */
    private val bootstrapGate = BootstrapGate()
    /** v0.2.4 PR-3 — X16 가격 필터 진입 증거 추적(세션 한정). */
    private val v024TargetState = V024TargetState()
    private var sessionTimerJob: Job? = null
    private var sessionTickJob: Job? = null
    /** v0.1.13 — 아일랜드에 표시 중인 마지막 명령 메서드(진단용). */
    @Volatile
    private var lastCommandMethod: String? = null
    /** v0.1.13 — 마지막 오류 사유(영문 키, 비밀값 0). */
    @Volatile
    private var lastErrorReason: String? = null
    /** v0.1.13 — 마지막 세션 종료 사유(진단·status). */
    @Volatile
    private var lastSessionEndReason: String? = null
    /** v0.1.13 — 마지막 WSS 끊김 사유(정직한 구분) · 시각. */
    @Volatile
    private var lastDisconnectReason: String? = null
    @Volatile
    private var lastDisconnectAtMs: Long = 0L
    private var lastLinkState: ReverseWssClient.LinkState = ReverseWssClient.LinkState.IDLE
    /** v0.1.13 — 지금 연결이 인증된 적이 있는가(끊김 전이를 한 번만 처리하기 위한 표식). */
    private var linkWasAuthenticated: Boolean = false
    /** v0.1.13 — 지금 처리 중인 세션 명령(게이트를 통과한 것만 completeCommandSession 이 연장한다). */
    private var sessionCommandInFlight: String? = null
    /** v0.1.13 — 기기 기본 홈(런처) 패키지(1회 해석) — open_app 출발점으로만 허용([AllowlistGuard.launcherPackages]). */
    private val homeLauncherPackages: Set<String> by lazy { resolveHomePackages() }
    /** v0.2.0 — app-map 캐시 힌트(앱별 화면 앵커) — params `hint`/`app_map_hint` 로 받아 저장, 다음 tree/동작 요청에서 재사용. */
    private val appMapCache = AppMapCache()
    /** v0.2.1 (F5) — 마지막 전체 스크린샷 직후 의미 트리 다이제스트 — rev 스킵의 화면 불변 확인용. */
    private var lastScreenshotDigest: Long = 0L
    /** v0.2.0 — 지금 표시 중인 세션 명령 한 줄(배너·진행 문구 통일용 — B-3). */
    @Volatile
    private var currentCommandLabel: String = ""
    /** v0.1.12 — ON 세션(STOP 창 부착 · FGS · WSS)이 살아 있는가. 화면 꺼짐 대기(ARMED)에서도 유지된다. */
    private var sessionAlive: Boolean = false
    /** v0.1.12 — BOOT_COMPLETED 자동 복귀를 접근성 서비스 연결까지 보류 중인가. */
    private var pendingBootRestore: Boolean = false
    /** v0.1.9 — 접근성 서비스가 마지막으로 끊긴 사유(onUnbind·onDestroy). 연결되면 지운다. */
    @Volatile
    private var lastDisconnectCause: String? = null
    private var pendingConfirmAction: PreparedAction? = null
    /** v0.1.8 A12 — 승인 대기 중인 작업. 중간 응답은 commandId 로 한 번, 최종 결과는 operationId 로 따로 보낸다. */
    private var pendingConfirmOperation: PendingConfirmOp? = null
    /** v0.1.8 A06·A12 — 승인 대기 작업의 연결 세대·명령·메서드·만료. */
    private data class PendingConfirmOp(
        val operationId: String,
        val commandId: String,
        val method: String,
        val epoch: Long,
        val expiresAtMs: Long,
    )
    /** v0.1.8 A09 — 이미 적용한 연결 상태 이벤트의 세대(더 오래된 세대의 상태 콜백은 버린다). */
    private var lastWssStateEpoch: Long = -1L
    /** v0.1.8 A16 — FGS 승격 성공 이벤트 대기·판정. */
    private var fgsStartJob: Job? = null
    @Volatile
    private var fgsPromoted: Boolean = false
    /** v0.1.6 PA-1 — CONFIRM 60초 TTL 만료 감시 코루틴. */
    private var confirmWatchJob: Job? = null
    @Volatile
    private var lastForegroundPackage: String? = null
    /** v0.1.7 A02 — ON 실패(예: STOP 창 부착 실패) 시 홈 화면에 보여 줄 오류 문구. */
    @Volatile
    var lastTurnOnError: String? = null
        private set

    val state: AgentState get() = stateMachine.state

    val linkState: ReverseWssClient.LinkState get() = wss?.state ?: ReverseWssClient.LinkState.IDLE

    init {
        // v0.1.9 ⑥ — 프로세스 재생성 직후 상태기계는 항상 OFF 로 시작한다. 저장된 agentOn=true 는 유령 값이므로 정리한다.
        if (StartupReconcilePolicy.shouldClear(settingsStore.get().agentOn, stateMachine.state)) {
            settingsStore.update { it.copy(agentOn = false) }
        }
        // v0.1.8 A15 — v0.1.7 이하 분리 저장(토큰·코드·인증 플래그)을 설정 레코드 하나로 옮긴다.
        migrateLegacyPairing()
        // v0.1.9 A24 — 시작 시점 스냅샷(페어링 상태 등)을 바로 내보낸다.
        publishUi()
        registerSystemReceivers()
        registerNetworkCallback()
        scope.launch {
            while (isActive) {
                delay(IDLE_CHECK_INTERVAL_MS)
                // 설정 「자동 OFF」(5/15/30/60분 · v0.1.12 0=항상 대기)를 실제로 적용한다(v0.1.4 후속 — 이전엔 상수 15분만 썼다).
                if (stateMachine.isIdleTimeoutDue(idleMs = settingsStore.get().autoOffMs)) {
                    stateMachine.onEvent(AgentEvent.IDLE_TIMEOUT)
                    teardownSession()
                    // 자동 OFF 로 끝난 세션은 재부팅 자동 복귀 대상이 아니다.
                    settingsStore.update { it.copy(agentOn = false, resumeAfterBoot = false) }
                    notifyState()
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(AUDIT_PRUNE_INTERVAL_MS)
                runCatching { auditLog.prune() }
            }
        }
    }

    fun addStateListener(listener: (AgentState) -> Unit) {
        stateListeners.add(listener)
        listener(state)
    }

    fun removeStateListener(listener: (AgentState) -> Unit) {
        stateListeners.remove(listener)
    }

    private fun notifyState() {
        applyKeepScreenOn()
        publishUi()
        val s = state
        for (l in stateListeners) l(s)
    }

    /**
     * v0.1.9 A24 — 상태·연결(WSS)·접근성 서비스 연결/해제·페어링을 한 장의 스냅샷으로 내보낸다.
     * 예전에는 AgentState 통지 하나뿐이라 linkState·isConnected·pairingStatus 변화가 UI 에 닿지 않았다.
     */
    private fun publishUi() {
        _uiState.value = UiSnapshot(
            agent = state,
            link = linkState.name,
            a11yConnected = AgentAccessibilityService.isConnected(),
            pairing = pairingStatus(),
            lastDisconnect = lastDisconnectCause,
            standby = StandbyPolicy.isStandby(state, SystemClock.uptimeMillis(), activeUntilMs),
            sessionActive = activitySession.active,
            sessionLabel = activitySession.label,
            lastDisconnectReason = lastDisconnectReason,
            // v0.2.0 — 고속 모드(폰 설정 또는 세션 토글) · AccessibilityEvent 스트림 구독 여부.
            fastMode = isFastMode(),
            streamActive = service?.streamConfig != null,
        )
    }

    // ------------------------------------------------------------ v0.2.0 고속 모드 · 타이밍
    /** 지금 고속 모드인가 — 세션 토글(`session_start.fast_mode`) 우선, 없으면 폰 로컬 설정(`AppSettings.fastMode`). */
    private fun isFastMode(): Boolean = FastModePolicy.resolve(settingsStore.get().fastMode, activitySession.fastMode)

    private fun currentTiming(): ActionTiming = FastModePolicy.timingOf(isFastMode())

    /** v0.2.0 — 고속 모드 안내 한 줄(배너·문서·보고용 상수). */
    private fun fastModeTag(timing: ActionTiming): String = if (timing.fast) "fast" else "normal"

    /** v0.2.0 — 응답 `timings` — 단계별 시각 대신 타임라인 실측: total · fast · 리드·재확인·후검증 설정값. */
    private fun timingsJson(t0: Long): JsonObject {
        val tm = currentTiming()
        return buildJsonObject {
            put("total_ms", JsonPrimitive(SystemClock.uptimeMillis() - t0))
            put("fast", JsonPrimitive(tm.fast))
            put("lead_ms", JsonPrimitive(tm.leadMs))
            put("reconfirm_ms", JsonPrimitive(tm.reconfirmAtMs))
            put("post_verify_ms", JsonPrimitive(tm.postVerifyAtMs))
            put("observe_timeout_ms", JsonPrimitive(tm.observeTimeoutMs))
            put("reuse_snapshot_ms", JsonPrimitive(tm.reuseSnapshotMs))
        }
    }

    /**
     * 「에이전트가 백그라운드에서 작동할 때 화면이 꺼지지 않게」.
     * v0.1.12 — active window 와 실행 중(PREVIEW~CONFIRM)에만 `FLAG_KEEP_SCREEN_ON` 을 켜고,
     *  ARMED 저전력 대기 · OFF · STOPPED · 화면 꺼짐/잠금 대기 · 서비스 해제 순간에는 즉시 끈다.
     * v0.1.13 — active window 는 **활성 작업 세션**([activitySession])이다 — 세션이 살아 있는 동안만 화면 유지,
     *  세션 종료·연결 단절 시 즉시 해제.
     */
    private fun applyKeepScreenOn() {
        val hold = KeepScreenOnPolicy.shouldHold(
            state = state,
            serviceUsable = service?.isUsable() ?: false,
            activeWindow = isActiveWindow(),
        )
        stopWindow?.setKeepScreenOn(hold)
    }

    // ------------------------------------------------------------ v0.1.13 작업 세션(상시 아일랜드 · 실시간 동작 표시)
    /** 지금 active window 안인가(uptimeMillis 단조 시계) — = 활성 작업 세션의 유휴 마감 안. */
    private fun isActiveWindow(now: Long = SystemClock.uptimeMillis()): Boolean =
        StandbyPolicy.isActiveWindow(now, activeUntilMs)

    private fun waitingText(now: Long = SystemClock.uptimeMillis()): String =
        ActivitySessionPolicy.waitingText(activitySession.label, activitySession.elapsedSeconds(now))

    /** 유휴 마감 타이머 — 남은 시간 뒤 [onSessionIdleExpired]. */
    private fun scheduleSessionTimer() {
        sessionTimerJob?.cancel()
        sessionTimerJob = null
        if (!activitySession.active) return
        val remain = activitySession.remainingMs(SystemClock.uptimeMillis())
        sessionTimerJob = scope.launch {
            delay(remain.coerceAtLeast(1L))
            onSessionIdleExpired()
        }
    }

    private fun cancelSessionTimer() {
        sessionTimerJob?.cancel()
        sessionTimerJob = null
    }

    /**
     * 유휴 만료 시각 — 실행·승인 대기 중이면 끊지 않고 잠시 뒤에 다시 본다.
     * 아니면 남은 시간을 재확인(명령이 연장했을 수 있다)하고, 만료됐으면 세션을 끝낸다(아일랜드 내려감 · 화면 유지 해제).
     */
    private fun onSessionIdleExpired() {
        sessionTimerJob = null
        if (!activitySession.active) return
        if (state.isRunning || state == AgentState.CONFIRM) {
            sessionTimerJob = scope.launch {
                delay(SESSION_BUSY_RECHECK_MS)
                onSessionIdleExpired()
            }
            return
        }
        val remain = activitySession.remainingMs(SystemClock.uptimeMillis())
        if (remain > 0L) {
            scheduleSessionTimer()
            return
        }
        Log.i(TAG, "session idle timeout (${activitySession.idleTimeoutMs}ms) — 아일랜드 내림")
        endSession(SessionEndReason.IDLE_TIMEOUT)
    }

    /** 세션 유지 중 1초마다 대기 문구(경과 초)를 갱신한다 — 아일랜드 프레임 루프는 정지(0fps) 상태 유지. */
    private fun ensureSessionTick() {
        if (sessionTickJob?.isActive == true) return
        sessionTickJob = scope.launch {
            try {
                while (isActive) {
                    delay(ActivitySessionPolicy.TICK_INTERVAL_MS)
                    if (!activitySession.active) break
                    if (state == AgentState.ARMED) island?.refreshSessionWaiting(waitingText())
                }
            } finally {
                sessionTickJob = null
            }
        }
    }

    /**
     * v0.1.13 — 게이트를 통과한 세션 명령의 시작: 세션 자동 시작(또는 유휴 연장) + 아일랜드에 이 동작 한 줄 표시.
     * `session_start` 는 라벨·유휴 시간을 받아 명시적으로 세션을 연다.
     */
    private fun beginCommandSession(req: RpcRequest, svc: AgentAccessibilityService) {
        val now = SystemClock.uptimeMillis()
        val method = req.method
        lastCommandMethod = method
        sessionCommandInFlight = method
        lastErrorReason = null
        if (method == "session_start") {
            val label = str(req.params, "label")
            val idle = num(req.params, "idle_timeout_ms")?.toLong()
            // v0.2.0 — 세션 토글 고속 모드(`fast_mode: true/false`, 선택) — 그 세션이 끝나면 사라진다.
            val fast = bool(req.params, "fast_mode")
            // v0.2.4 PR-1 — `expected_package`·`on_foreground_escape` 계약(§3.1). 구형 요청은 legacy=true(제한 없음).
            val parsed = V024Contract.parseSessionStart(req.params)
            val valid = parsed as? V024Contract.SessionStartParse.Valid
            val started = activitySession.start(
                now = now,
                label = label,
                idleTimeoutMs = idle,
                fastMode = fast,
                expectedPackage = valid?.expectedPackage ?: emptyList(),
                onForegroundEscape = valid?.onForegroundEscape,
            )
            // v0.2.4 PR-2 — 새 epoch 전경 계약 시작(이전 이탈 차단 해제 · 창·문서 세대 결합 초기화).
            foregroundGuard.onSessionStart(epoch = activitySession.epoch, expectedPackage = activitySession.expectedPackage)
            // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 상태 결정: 현재 전경이 이미 대상 앱이면 ACTIVE(open_app 0회), 아니면 BOOTSTRAP.
            val initialProbe = probeForeground(svc)
            val initialForeground = if (initialProbe.windowKind == V024GuardPolicy.WINDOW_KIND_IME) {
                initialProbe.activeAppPackage ?: initialProbe.actual
            } else initialProbe.actual
            val wasBootstrap = bootstrapGate.isBootstrapping()
            bootstrapGate.onSessionStart(activitySession.expectedPackage, initialForeground)
            v024TargetState.onSessionStart()
            if (wasBootstrap && !bootstrapGate.isBootstrapping()) foregroundGuard.restartBindings()
            currentCommandLabel = CommandLabelPolicy.sessionStartLabel(activitySession.label)
            Log.i(TAG, "session_start label='${activitySession.label}' idle=${activitySession.idleTimeoutMs}ms fast=$fast started=$started epoch=${activitySession.epoch} legacy=${valid?.legacy}")
            island?.showSessionWaiting(currentCommandLabel)
            scheduleSessionTimer()
            ensureSessionTick()
            applyKeepScreenOn()
            publishUi()
            return
        }
        val wasActive = activitySession.active
        activitySession.touch(now)
        val keywords = sensitiveKeywords()
        val label = when (method) {
            "open_app" -> CommandLabelPolicy.openAppLabel(appLabel(svc, str(req.params, "package")), str(req.params, "package"))
            "key" -> CommandLabelPolicy.keyLabel(str(req.params, "key"))
            "tap_node" -> CommandLabelPolicy.tapNodeLabel(resolveTapLabel(svc, req.params), keywords)
            "long_press" -> CommandLabelPolicy.longPressLabel(resolveTapLabel(svc, req.params), keywords)
            else -> CommandLabelPolicy.commandLabel(method)
        }
        currentCommandLabel = label
        Log.i(TAG, "session command $method (autoStart=${!wasActive}) label='$label'")
        island?.showSessionCommand(label)
        scheduleSessionTimer()
        ensureSessionTick()
        applyKeepScreenOn()
        publishUi()
    }

    /**
     * v0.1.13 — 세션 명령의 응답 처리: 유휴 마감을 완료 시각으로 연장하고,
     * 오류면 `오류 · 사유` 를 3초 추가로 보여 주고(그 뒤 대기 복귀), 정상이면 대기 문구로 돌아간다.
     */
    private fun completeCommandSession(method: String, response: RpcResponse) {
        val wasInFlight = sessionCommandInFlight == method
        sessionCommandInFlight = null
        if (method == "session_end") return
        val now = SystemClock.uptimeMillis()
        val error = response.error?.message
        val result = response.result
        val pending = result != null && bool(result, "pending") == true
        val ok = result != null && bool(result, "ok") == true
        val resultError = if (!pending && !ok) (str(result, "error") ?: if (error == null) "failed" else null) else null
        val reason = error ?: resultError
        if (!wasInFlight) {
            // 게이트에서 거절된 명령(화면 꺼짐·잠김·OFF·busy 등) — 세션을 새로 만들지 않고, 이미 세션이 있으면 오류만 짧게.
            if (reason != null && activitySession.active) {
                lastErrorReason = reason
                island?.showSessionError(CommandLabelPolicy.errorTextFor(reason))
            }
            return
        }
        activitySession.touch(now)
        scheduleSessionTimer()
        if (reason != null) {
            lastErrorReason = reason
            Log.i(TAG, "command $method failed: $reason")
            island?.showSessionError(CommandLabelPolicy.errorTextFor(reason))
        } else {
            island?.refreshSessionWaiting(waitingText(now))
        }
        currentCommandLabel = ""
        applyKeepScreenOn()
        publishUi()
    }

    /** 승인·실행 시작 시 — 세션이 있으면 유휴 마감을 연장한다(세션은 명령 수신 시에만 새로 시작). */
    private fun extendSession(now: Long = SystemClock.uptimeMillis()) {
        if (!activitySession.active) return
        if (state != AgentState.ARMED && !state.isRunning && state != AgentState.CONFIRM) return
        activitySession.touch(now)
        scheduleSessionTimer()
        applyKeepScreenOn()
        publishUi()
    }

    /** 세션 상태만 종료(아일랜드 창은 호출자가 처리) — 타이머·틱 중지. */
    private fun clearActivitySession(reason: SessionEndReason) {
        lastSessionEndReason = reason.key
        sessionCommandInFlight = null
        currentCommandLabel = ""
        // v0.2.4 PR-2 — 전경 이탈 종료(FOREGROUND_ESCAPED)가 아니면 이탈 차단·창·문서 결합을 해제한다.
        //  (이탈 종료는 새 session_start·session_end 까지 차단을 유지한다 — 복귀 유예 0)
        if (reason != SessionEndReason.FOREGROUND_ESCAPED) foregroundGuard.onSessionEnd()
        // v0.2.4 PR-3 — 세션 종료 시 BOOTSTRAP 상태·가격 필터 진입 증거도 해제한다.
        bootstrapGate.onSessionEnd()
        v024TargetState.onSessionEnd()
        activitySession.end()
        // v0.2.0 — 이벤트 스트림 구독은 세션 동안만 — 세션이 끝나면 비용 0 상태로 돌린다.
        service?.stopStream()
        cancelSessionTimer()
        sessionTickJob?.cancel()
        sessionTickJob = null
    }

    /**
     * 세션 종료 + 아일랜드 내림.
     * @param immediate true 면 애니메이션 없이 즉시 제거(화면 꺼짐·STOP·OFF 등)
     * @param islandText 있으면 그 한 줄(예: `연결 끊김 · 응답 시간 초과`)을 3초 보여 주고 스스로 내려간다
     */
    private fun endSession(reason: SessionEndReason, immediate: Boolean = false, islandText: String? = null) {
        val wasActive = activitySession.active
        clearActivitySession(reason)
        if (wasActive || islandText != null) {
            when {
                islandText != null -> island?.showSessionEnded(islandText)
                immediate -> island?.hideImmediately()
                else -> island?.endSession()
            }
        }
        applyKeepScreenOn()
        publishUi()
    }

    /** WSS 연결이 끊기었다(인증된 연결 → 비인증) — 작업 세션을 즉시 끝내고 사유를 아일랜드에 보여 준다. */
    private fun onConnectionLost(reason: String) {
        lastDisconnectReason = reason
        lastDisconnectAtMs = System.currentTimeMillis()
        Log.w(TAG, "WSS 연결 단절 — reason=$reason (sessionActive=${activitySession.active})")
        if (activitySession.active) {
            endSession(SessionEndReason.DISCONNECT, islandText = ActivitySessionPolicy.disconnectedText(reason))
        } else {
            applyKeepScreenOn()
            publishUi()
        }
    }

    /** 토큰 텍스트 라벨 — `tap_node` 의 text 우선, 없으면 index 노드의 text·contentDescription·hint. */
    private fun resolveTapLabel(svc: AgentAccessibilityService, params: JsonObject?): String? {
        str(params, "text")?.takeIf { it.isNotBlank() }?.let { return it }
        val index = num(params, "index")?.toInt() ?: return null
        // v0.2.0 — 의미 스냅샷 캐시 재사용(같은 명령의 tree 재읽기 제거 예약).
        val tree = runCatching { svc.readSemanticTree(fresh = false, maxAgeMs = 120) }.getOrNull() ?: return null
        val node = tree.nodes.getOrNull(index) ?: return null
        return node.text.ifBlank { node.contentDescription }.ifBlank { node.hint }.ifBlank { null }
    }

    private fun sensitiveKeywords(): List<String> = runCatching {
        PhoneAgentApp.from(context).blockedConfig?.sensitiveKeywords ?: KeywordGuard.BUILTIN_MINIMUM
    }.getOrDefault(KeywordGuard.BUILTIN_MINIMUM)

    /** v0.1.13 — 기기 기본 홈(런처) 패키지 — CATEGORY_HOME 으로 해석한다. open_app 출발점으로만 허용된다. */
    private fun resolveHomePackages(): Set<String> = runCatching {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val out = LinkedHashSet<String>()
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).forEach { ri ->
            ri.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        out
    }.getOrDefault(emptySet())

    // ------------------------------------------------------------ 수명·연결
    fun onAccessibilityConnected(service: AgentAccessibilityService) {
        this.service = service
        lastDisconnectCause = null
        backend = service.backend
        glass = GlassOverlayController(service)
        sweep = ScreenSweepOverlay(service)
        stopWindow = StopWindowController(
            service = service,
            geometryProvider = { service.stopEdgeGeometry() },
            onStop = { stopFromOverlay() },
            colorProvider = { com.chunbong.phoneagent.ui.AuroraLooks.byId(themeRepository.load().lookId).down.toInt() },
        ).also { sw ->
            // v0.1.7 A02 — STOP 창이 예기치 않게 떨어지면(부착 성공 뒤 강제 제거 등) ON 세션을 유지하지 않는다.
            sw.onUnexpectedDetach = { onStopWindowLost() }
        }
        island = IslandOverlayController(service) { themeRepository.load().islandConfig() }
        // v0.2.0 — AccessibilityEvent 스트림(변화 diff) 알림 콜백 → 역방향 WSS `ui_diff` 알림으로 푸시.
        service.onUiDiff = { frame -> sendUiDiffFrame(frame) }
        service.lastGeometry?.let { g -> island?.updateScreenGeometry(g.screenW, g.cx, g.cy, g.holeD, isTablet(g), isLandscape(g)) }
        executor = ActionExecutor(
            backend = service.backend!!,
            killSwitch = killSwitch,
            auditLog = auditLog,
            emit = { event -> onActionEvent(event) },
            // 설정 「감사 로그 기록」 토글을 실제로 적용한다(v0.1.4 후속 — 이전에는 꺼도 계속 기록했다).
            auditEnabled = { settingsStore.get().auditLogEnabled },
        )
        // 서비스가 새로 연결되면 상태는 OFF 로 시작(폰 ON 스위치를 눌러야 재무장).
        notifyState()
        // v0.1.12 — BOOT_COMPLETED · 프로세스 재시작 뒤: 사용자가 ON 으로 켜 둔 의도(resumeAfterBoot)가
        //  남아 있으면 서비스가 연결된 지금 저전력 대기로 자동 복귀한다(잠금·생체인증은 절대 우회 안 함).
        runCatching { autoRestoreIfWanted() }.onFailure { Log.w(TAG, "autoRestoreIfWanted failed", it) }
    }

    fun onAccessibilityDisconnected(reason: String = "onUnbind") {
        // v0.1.5 F-B — 시스템·사용자가 접근성 서비스를 해제(onUnbind/onDestroy)한 순간.
        //  이때는 토큰이 이미 무효라 오버레이 창을 새로 addView 하면 BadTokenException 으로 앱이 죽는다.
        //  → STOP 알약 표시를 건너뛰고(notifyIsland=false) 기존 창만 안전 제거한 뒤 참조를 놓는다.
        //  v0.1.9 — uiautomator dump(UiAutomation) 의 일시 억제로도 같은 경로를 탄다: 사유를 기록해 UI 에 알린다.
        Log.i(TAG, "onAccessibilityDisconnected($reason) — 접근성 서비스 해제. 오버레이 새 창 금지 경로로 정리(state=$state)")
        lastDisconnectCause = reason
        islandPreviewJob?.cancel()
        islandPreviewJob = null
        // 먼저 컨트롤러들을 「창 추가 금지」 상태로 만든다 — 그 사이 프레임 콜백이 돌아도 addView 0.
        island?.markServiceLost()
        service?.onUiDiff = null
        service?.stopStream()
        if (state != AgentState.OFF) {
            stopAll(notifyIsland = false)
        } else {
            teardownSession()
        }
        glass?.releaseAll()
        sweep?.releaseAll()
        discardPendingSweep()
        island?.releaseAll()
        stopWindow?.release()
        service = null
        backend = null
        glass = null
        sweep = null
        island = null
        stopWindow = null
        executor = null
        notifyState()
    }

    fun onGeometryChanged(geometry: ScreenGeometry) {
        island?.updateScreenGeometry(geometry.screenW, geometry.cx, geometry.cy, geometry.holeD, isTablet(geometry), isLandscape(geometry))
        stopWindow?.refreshGeometry()
    }

    fun onWindowChanged(foregroundPackage: String?) {
        if (foregroundPackage != null && foregroundPackage != lastForegroundPackage) {
            lastForegroundPackage = foregroundPackage
            // 화면 내용 변경 → CONFIRM 대기 항목은 화면 지문 대조에서 걸러진다(ApprovalGate).
        }
        // v0.2.4 PR-2 — **전경 계약(foreground_abort)**: expected_package 이탈 감지 시 session_epoch 즉시 취소.
        //  · 우리 오버레이(아일랜드·글래스·STOP) 창 이벤트는 이탈이 아니다.
        //  · 구형(v0.2.3) 세션(예상 패키지 없음)은 전경 제한 없음(하위 호환).
        //  · IME 창은 실제 앱 창(active) 패키지가 허용 목록 안일 때만 `allow_ime_window`(오탐 제외).
        //  · 이탈 확정 뒤 추가 UI 명령 0 — 복귀 유예 0(새 session_start 전까지 FOREGROUND_ESCAPED 고정).
        val pkg = foregroundPackage ?: return
        if (pkg == context.packageName) return
        if (!activitySession.active) return
        val expected = activitySession.expectedPackage
        if (expected.isEmpty()) return
        if (pkg in expected) return
        val svc = service ?: return
        val wins = svc.windowSnapshot()
        val imeWin = wins.firstOrNull { it.type == V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD && it.packageName == pkg }
        val probe = if (imeWin != null) {
            val rootPkg = svc.rootWindowPackage()
            val activeApp = rootPkg ?: wins.firstOrNull { it.isAppWindow && it.focused }?.packageName
            ForegroundProbe(actual = pkg, windowKind = V024GuardPolicy.WINDOW_KIND_IME, activeAppPackage = activeApp)
        } else {
            // 실제 앱·시스템 창 이벤트 — 이벤트 패키지가 곳 전경이다(전환 경합에서도 이탈을 놓치지 않는다).
            ForegroundProbe(actual = pkg, windowKind = V024GuardPolicy.WINDOW_KIND_APP, activeAppPackage = null)
        }
        val verdict = V024GuardPolicy.evaluateForeground(expected, probe.actual, probe.windowKind, probe.activeAppPackage)
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP: 대상 앱이 전경이 되면 ACTIVE 전이, 다른 창(런처·시스템) 전환은 이탈이 아니다.
        if (bootstrapGate.isBootstrapping()) {
            val activeApp = probe.activeAppPackage
            if (probe.actual in expected || (probe.windowKind == V024GuardPolicy.WINDOW_KIND_IME && activeApp != null && activeApp in expected)) {
                bootstrapGate.markTargetForeground()
                foregroundGuard.restartBindings()
            }
            return
        }
        if (verdict.abort) abortForegroundEscape(actual = verdict.actual ?: pkg, atStep = AT_STEP_WINDOW_CHANGED)
    }

    // ------------------------------------------------------------ v0.2.4 PR-2 전경·창·문서 가드
    /** 전경 재판정 입력: 지금 화면 후보 패키지·창 종류(IME 예외)·실제 앱 창 패키지. */
    private data class ForegroundProbe(val actual: String?, val windowKind: String, val activeAppPackage: String?)

    /**
     * 지금 화면의 전경 후보를 접근성 창 목록으로 판정한다.
     *  · 최상위 후보가 IME 창이면 `windowKind=ime` + 실제 앱 창 패키지(`rootInActiveWindow` 우선, 없으면 포커스 앱 창).
     *  · 아니면 `rootInActiveWindow` 패키지(없으면 이벤트 힌트 `foregroundPackage`).
     */
    private fun probeForeground(svc: AgentAccessibilityService, windows: List<V024GuardPolicy.WindowMeta> = svc.windowSnapshot()): ForegroundProbe {
        val wins = windows
        val rootPkg = svc.rootWindowPackage()
        val candidate = svc.foregroundPackage?.takeIf { it.isNotBlank() }
        val imeWin = wins.firstOrNull {
            it.type == V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD && candidate != null && it.packageName == candidate
        }
        if (imeWin != null) {
            val activeApp = rootPkg ?: wins.firstOrNull { it.isAppWindow && it.focused }?.packageName
            return ForegroundProbe(actual = imeWin.packageName, windowKind = V024GuardPolicy.WINDOW_KIND_IME, activeAppPackage = activeApp)
        }
        val activeApp = wins.firstOrNull { it.isAppWindow && it.focused }?.packageName ?: rootPkg
        return ForegroundProbe(actual = rootPkg ?: candidate, windowKind = V024GuardPolicy.WINDOW_KIND_APP, activeAppPackage = activeApp)
    }

    /**
     * v0.2.4 PR-2 — 전경 계약 검사: 이탈이면 epoch 취소 후 FOREGROUND_ESCAPED 응답(내용은 직렬화 전이라 0), 허용·구형 세션이면 null.
     *  · 이미 이탈 확정된 epoch 은 같은 FOREGROUND_ESCAPED 응답을 그대로 돌려준다(복귀 유예 0).
     *  · `expected_package` 가 없는 구형(v0.2.3) 세션·비활성 세션은 검사하지 않는다(하위 호환).
     */
    private fun foregroundAbortResponse(
        id: String,
        svc: AgentAccessibilityService,
        atStep: String,
        windows: List<V024GuardPolicy.WindowMeta>? = null,
    ): RpcResponse? {
        foregroundGuard.escape?.let { esc ->
            return Protocol.foregroundEscaped(id, esc.expected, esc.actual, esc.atStep, epochInvalidated = true)
        }
        val expected = activitySession.expectedPackage
        if (!activitySession.active || expected.isEmpty()) return null
        val probe = if (windows != null) probeForeground(svc, windows) else probeForeground(svc)
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP: 승인된 open_app 전에는 대상 앱이 전경이 아니어도 ABORT 하지 않는다(비내용 관찰).
        //  open_app 뒤 제한 재관찰(3회) 안에 대상 앱이 전경이 아니면 foreground_unknown 으로 ABORT(epoch 무효화).
        if (bootstrapGate.isBootstrapping()) {
            val bootVerdict = bootstrapGate.evaluateForeground(probe.actual, probe.windowKind, probe.activeAppPackage)
            if (!bootstrapGate.isBootstrapping()) foregroundGuard.restartBindings()
            if (!bootVerdict.abort) return null
            abortBootstrapForegroundUnknown(bootVerdict.actual, atStep)
            return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_FOREGROUND_UNKNOWN)
        }
        val verdict = V024GuardPolicy.evaluateForeground(expected, probe.actual, probe.windowKind, probe.activeAppPackage)
        if (!verdict.abort) return null
        val esc = abortForegroundEscape(actual = verdict.actual, atStep = atStep)
        return Protocol.foregroundEscaped(id, esc.expected, esc.actual, esc.atStep, epochInvalidated = true)
    }

    /**
     * v0.2.4 PR-2 — 전경 이탈 확정: epoch 즉시 무효화(`session_epoch` 취소 · 종료 사유 `foreground_escaped`) 후
     * 세션을 내리고 진행 중 동작을 무효화한다. 이 epoch 의 추가 UI 명령은 0(복귀 유예 0).
     */
    private fun abortForegroundEscape(actual: String?, atStep: String): ForegroundGuard.Escape {
        val epoch = activitySession.epoch
        val expected = activitySession.expectedPackage.ifEmpty { foregroundGuard.expectedPackage }
        val esc = foregroundGuard.recordEscape(epoch, expected, actual, atStep)
        Log.i(TAG, "foreground escaped — epoch=$epoch expected=$expected actual=$actual at_step=$atStep → epoch 취소(복귀 유예 0)")
        SessionEndPolicy.abortInFlight(killSwitch)
        approvalGate.invalidate()
        pendingConfirmAction = null
        finishPendingOperation(ConfirmOperationPolicy.FinalState.CANCELLED)
        cancelConfirmWatch()
        glass?.hide()
        sweep?.cancel("foreground_escaped")
        discardPendingSweep()
        endSession(SessionEndReason.FOREGROUND_ESCAPED, immediate = true)
        return esc
    }

    /**
     * v0.2.4 PR-2 — X21 동일 앱 복수 창 모호성 차단: 첫 관찰에서 단일 앱 창을 결합하고,
     * 결합이 모호해졌거나 여러 창이면 `ambiguous_window` 오류(동작·직렬화 0). 허용이면 null.
     * v0.2.7 — 같은 앱의 서브 창(다이얼로그·바텀시트·팝업)은 모호성이 아니다([V027WindowPolicy]):
     *  · 모든 앱 창이 같은 패키지면 **활성 창(rootInActiveWindow → focused → 첫 창)** 으로 결합을 갱신하고 허용한다.
     *  · 서로 다른 패키지가 섞였을 때만 기존 X21 규칙(결합 창과 정확히 1개 일치)으로 차단한다.
     */
    private fun windowAmbiguityResponse(id: String, windows: List<V024GuardPolicy.WindowMeta>): RpcResponse? {
        foregroundGuard.bindWindowIfNeeded(windows)
        val activeWindowId = runCatching { service?.rootWindowId() }.getOrNull()
        val decision = V027WindowPolicy.evaluate(windows, foregroundGuard.boundWindow, activeWindowId)
        if (decision.code == null) {
            if (decision.bindTo != null && decision.bindTo != foregroundGuard.boundWindow) {
                Log.i(TAG, "window binding rebound — bound=${foregroundGuard.boundWindow} → ${decision.bindTo} active=$activeWindowId windows=${V024GuardPolicy.appWindows(windows).size}")
                foregroundGuard.rebindWindow(decision.bindTo)
            }
            return null
        }
        val verdictCode = decision.code ?: return null
        Log.i(TAG, "window binding ambiguous — windows=${V024GuardPolicy.appWindows(windows).size} bound=${foregroundGuard.boundWindow} → 동작 차단")
        return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, verdictCode)
    }

    /** 의미 트리 노드 → X17 문서 세대 다이제스트 입력(원문 텍스트는 다이제스트에만 섞고 payload 에 새로 싣지 않는다). */
    private fun docNodesOf(tree: TreeSnapshot): List<V024GuardPolicy.DocNode> = tree.nodes.map { n ->
        V024GuardPolicy.DocNode(
            className = n.className,
            viewId = n.viewId,
            bounds = listOf(n.bounds.left.toInt(), n.bounds.top.toInt(), n.bounds.right.toInt(), n.bounds.bottom.toInt()),
            depth = n.depth,
            text = if (n.isPassword) "" else n.text,
            description = n.contentDescription,
        )
    }

    /**
     * v0.2.4 PR-2 — 명령 입구(명령 준비 직전) 검사: 이탈 확정 차단(복귀 유예 0) → 전경 재확인 → 창 결합 → (쓰기 명령) 웹뷰 문서 세대.
     *  · `expected_package` 가 없는 구형(v0.2.3) 세션은 전경 검사를 하지 않는다.
     */
    private fun foregroundCommandGuardResponse(id: String, method: String, svc: AgentAccessibilityService): RpcResponse? {
        if (method !in ForegroundGuard.UI_COMMAND_METHODS) return null
        foregroundGuard.escape?.let { esc ->
            return Protocol.foregroundEscaped(id, esc.expected, esc.actual, esc.atStep, epochInvalidated = true)
        }
        val expected = activitySession.expectedPackage
        if (!activitySession.active || expected.isEmpty()) return null
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 구간은 창·문서 결합을 대상 앱 확인(ACTIVE) 뒤부터 건다.
        if (bootstrapGate.isBootstrapping()) return null
        val windows = svc.windowSnapshot()
        foregroundAbortResponse(id, svc, method, windows)?.let { return it }
        windowAmbiguityResponse(id, windows)?.let { return it }
        if (method in ForegroundGuard.WRITE_METHODS && foregroundGuard.approvedDocGeneration != null) {
            // X17 — 세션에서 승인한 웹뷰 문서 세대와 현재 문서가 다르면 쓰기 비활성(webview_document_unverified).
            val reuse = currentTiming().reuseSnapshotMs
            val tree = runCatching { svc.readSemanticTree(fresh = false, maxAgeMs = maxOf(reuse, 120L)) }.getOrNull()
            if (tree != null) {
                val verdict = foregroundGuard.docWriteVerdict(docNodesOf(tree))
                if (verdict != null) {
                    Log.i(TAG, "webview doc binding — approved=${foregroundGuard.approvedDocGeneration} current=${V024GuardPolicy.docGeneration(docNodesOf(tree))} → write blocked")
                    return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, verdict)
                }
            }
        }
        return null
    }

    /**
     * v0.2.4 PR-2 — tree/screenshot 응답의 관찰 메타(X17 · X21): `window_id` · `display_id` · `windows[]` · `doc_generation`.
     *  · `doc_generation` 은 웹뷰가 아니면 JsonNull(네이티브 검색창은 문서 세대 없음).
     *  · 세션 첫 웹뷰 관찰에서 이 세대를 승인·고정한다(이후 다른 문서는 쓰기 차단).
     */
    private fun observationMetaJson(
        svc: AgentAccessibilityService,
        windows: List<V024GuardPolicy.WindowMeta>,
        docGeneration: String?,
    ): JsonObject {
        val rootWinId = svc.rootWindowId() ?: -1
        val activeWin = windows.firstOrNull { it.windowId == rootWinId }
            ?: windows.firstOrNull { it.isAppWindow && it.focused }
        return buildJsonObject {
            put("window_id", JsonPrimitive(activeWin?.windowId ?: rootWinId))
            put("display_id", JsonPrimitive(activeWin?.displayId ?: -1))
            put("windows", V024GuardPolicy.windowsJson(windows))
            if (docGeneration != null) put("doc_generation", JsonPrimitive(docGeneration)) else put("doc_generation", JsonNull)
        }
    }

    /**
     * v0.2.4 PR-2 — X30 롱폴·응답 반환 직전 재확인: 잠금(잠금·화면 꺼짐) · 소유권(연결 세대) · 세션.
     * 철회가 없으면 null.
     */
    private fun controllerTerminationCode(epoch: Long): String? = V024Contract.pollTerminationCode(
        locked = isKeyguardLocked() || !isInteractive(),
        ownershipValid = isCurrentEpoch(epoch),
        sessionActive = activitySession.active,
    )

    /**
     * v0.2.4 PR-2 — X30: 내용 응답을 돌려주기 직전 잠금·소유권·세션을 다시 본다. 철회면 내용 버퍼를 버리고 종료 코드만.
     *  · 이미 오류(FOREGROUND_ESCAPED 등)인 응답은 건드리지 않는다.
     *  · 내용 응답(ok)은 폐기하고 `error.data{termination, content_bytes:0, buffer_discarded:true}` 만 돌려준다.
     */
    private fun terminateReplyIfRevoked(request: RpcRequest, epoch: Long, response: RpcResponse): RpcResponse {
        if (request.method !in ForegroundGuard.UI_COMMAND_METHODS) return response
        if (response.result == null) return response
        val termination = controllerTerminationCode(epoch) ?: return response
        Log.i(TAG, "reply suppressed by termination=$termination method=${request.method} — 내용 버퍼 폐기(본문 0)")
        val code = when (termination) {
            "locked" -> Protocol.Errors.LOCKED
            "owner_revoked" -> Protocol.Errors.UNAUTHENTICATED
            else -> Protocol.Errors.NOT_ALLOWED
        }
        return Protocol.error(
            request.id,
            code,
            termination,
            buildJsonObject {
                put("termination", JsonPrimitive(termination))
                put("content_bytes", JsonPrimitive(0))
                put("buffer_discarded", JsonPrimitive(true))
            },
        )
    }

    // ------------------------------------------------------------ v0.2.4 PR-3 대상·입력 가드 (tap_node · type_text · key enter · X14 · X16 · BOOTSTRAP)
    /** 서버 지오메트리 기반 뷰포트(px) — 못 읽으면 SM_S928N 실측 기본값(1440×3120). */
    private fun viewportOf(svc: AgentAccessibilityService): Pair<Int, Int> {
        val g = svc.lastGeometry
        return (g?.screenW?.takeIf { it > 0 } ?: V024TargetPolicy.DEFAULT_VIEWPORT_W) to
            (g?.screenH?.takeIf { it > 0 } ?: V024TargetPolicy.DEFAULT_VIEWPORT_H)
    }

    /** v0.2.4 PR-3 — X16 가격 필터 진입 증거: 매 관찰을 추적한다(가격 시트면 승격 · 다른 화면이면 해제). */
    private fun noteTargetObservation(tree: TreeSnapshot, svc: AgentAccessibilityService) {
        val (vw, vh) = viewportOf(svc)
        v024TargetState.observe(tree, vw, vh)
    }

    /** v0.2.4 PR-3 — 의미 오류 코드를 숫자 코드와 함께 응답한다(매핑은 V024TargetPolicy.errorCode 단일 출처). */
    private fun semanticError(id: String, code: String): RpcResponse =
        Protocol.error(id, V024TargetPolicy.errorCode(code), code)

    /**
     * v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 명령 가드: 승인된 `open_app(expected)` 1회 외 UI 조작 금지(`bootstrap_violation`).
     * 관찰(tree·screenshot)은 허용하고 전경 평가는 handleTree·handleScreenshot 이 1회만 한다(재관찰 3회 이중 계산 금지).
     */
    private fun bootstrapCommandGuardResponse(id: String, req: RpcRequest, svc: AgentAccessibilityService): RpcResponse? {
        if (!bootstrapGate.isBootstrapping()) return null
        val pkg = str(req.params, "package")
        val violation = bootstrapGate.commandViolation(req.method, pkg)
        if (violation != null) {
            Log.i(TAG, "bootstrap guard — method=${req.method} → $violation")
            return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, violation)
        }
        return null
    }

    /**
     * v0.2.4 PR-3 (X25 전반) — BOOTSTRAP `foreground_unknown` ABORT: epoch 무효화(복귀 유예 0) · 세션 종료 사유 foreground_unknown.
     *  · 종료 뒤 같은 epoch UI 명령은 PR-2 이탈 차단(FOREGROUND_ESCAPED · epoch_invalidated)으로 거절된다.
     */
    private fun abortBootstrapForegroundUnknown(actual: String?, atStep: String) {
        val epoch = activitySession.epoch
        val expected = activitySession.expectedPackage.ifEmpty { foregroundGuard.expectedPackage }
        Log.i(TAG, "bootstrap foreground unknown — epoch=$epoch expected=$expected actual=$actual at_step=$atStep → ABORT")
        SessionEndPolicy.abortInFlight(killSwitch)
        approvalGate.invalidate()
        pendingConfirmAction = null
        finishPendingOperation(ConfirmOperationPolicy.FinalState.CANCELLED)
        cancelConfirmWatch()
        glass?.hide()
        sweep?.cancel(BootstrapGate.CODE_FOREGROUND_UNKNOWN)
        discardPendingSweep()
        endSession(SessionEndReason.FOREGROUND_UNKNOWN, immediate = true)
        // 종료 경로가 가드를 해제한 뒤 — 이 epoch 의 추가 UI 명령 0(복귀 유예 0)으로 고정한다.
        foregroundGuard.recordEscape(epoch, expected, actual, atStep)
    }

    /** v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 비내용 관찰 응답: 대상 앱 확인 전 런처·타 앱 노드를 직렬화하지 않는다(내용 0 · 메타만). */
    private fun bootstrapTreeResponse(id: String, svc: AgentAccessibilityService, t0: Long): RpcResponse {
        val windows = svc.windowSnapshot()
        val probe = probeForeground(svc, windows)
        val meta = observationMetaJson(svc, windows, null)
        val result = buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive("tree_bootstrap"))
            put("nodes", JsonPrimitive("[]"))
            put("truncated", JsonPrimitive(false))
            put("count", JsonPrimitive(0))
            put("text_nodes", JsonPrimitive(0))
            put("rev", JsonPrimitive(svc.currentRev()))
            put("package", JsonPrimitive(probe.actual ?: ""))
            put("needs_screenshot", JsonPrimitive(false))
            put("read_mode", JsonPrimitive("light_tree"))
            put("bootstrap", JsonPrimitive(true))
            put("session_phase", JsonPrimitive(bootstrapGate.phase))
            put("bootstrap_opened", JsonPrimitive(bootstrapGate.opened))
            put("bootstrap_reads", JsonPrimitive(bootstrapGate.bootstrapReads))
            for ((k, v) in meta) put(k, v)
            put("timings", timingsJson(t0))
        }
        return Protocol.ok(id, result)
    }

    private fun centerOf(n: NodeSnapshot): Pair<Int, Int>? {
        val b = V024TargetPolicy.iBounds(n)
        return if (b.width > 0 && b.height > 0) b.center() else null
    }

    /**
     * v0.2.4 PR-3 — 화면 안정화 키(연속 2회 동일 확인용).
     *  · 휴대폰 `rev` 는 fresh 트리 읽기마다 +1 되므로(관찰 세대) 안정화 비교에는 대상 색인·경계·포커스만 쓴다.
     */
    private fun stableKey(index: Int, n: NodeSnapshot): String {
        val b = V024TargetPolicy.iBounds(n)
        return "$index:${b.left},${b.top},${b.right},${b.bottom}:${n.isFocused}"
    }

    /**
     * v0.2.4 PR-3 — `tap_node` — 확장 파라미터(prefer=actionable · exact · exclude · fresh · expected_rev · desc)가 있으면
     * `V024TargetPolicy.resolveTapNode`(Button·결과행·칩 우선 · editable 기본 제외 · 가격 라벨 예외),
     * 없으면 구형(v0.2.3) `NodeTarget.resolve` 그대로(하위 호환 — 입력 칸 텍스트 선택 유지).
     */
    private suspend fun handleTapNode(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, confirmed: Boolean, epoch: Long, t0: Long,
    ): RpcResponse {
        val index = num(params, "index")?.toInt()
        val text = str(params, "text")
        if (!V024TargetPolicy.isExtendedTapRequest(params)) {
            // 구형(v0.2.3) 경로 — 번호(index · tree 응답의 i) 우선 → 텍스트(정확 → 부분) → 좌표(하위 호환)
            if (index != null || !text.isNullOrBlank()) {
                val reuse = currentTiming().reuseSnapshotMs
                val tree = svc.readSemanticTree(fresh = reuse <= 0L, maxAgeMs = reuse)
                val node = NodeTarget.resolve(tree, index, text) ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "node_not_found")
                val point = NodeTarget.center(node) ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "node_not_found")
                val prepared = buildPrepared(id, ActionKind.TAP, point.first, point.second, params, sourceIndex = index, sourceText = text, resolvedNode = node, tree = tree)
                return executePrepared(id, svc, prepared, confirmed, "tap_node", epoch, t0)
            }
            val action = buildAction(id, ActionKind.TAP, params) ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "node_not_found")
            return executePrepared(id, svc, buildPrepared(id, ActionKind.TAP, action.first, action.second, params), confirmed, "tap_node", epoch, t0)
        }
        // v0.2.4 PR-3 — 확장 tap_node: prefer=actionable · exact · exclude · fresh · expected_rev · index
        val fresh = bool(params, "fresh") ?: true
        val reuse = currentTiming().reuseSnapshotMs
        val tree = svc.readSemanticTree(fresh = fresh || reuse <= 0L, maxAgeMs = if (fresh) 0L else reuse)
        noteTargetObservation(tree, svc)
        val expectedRev = num(params, "expected_rev")?.toLong()
        val (vw, vh) = viewportOf(svc)
        // v0.2.5 — 정밀 node 타깃팅: role · resourceId · contentDesc 필터(역할이 허용 목록 밖이면 -32602).
        val roleParam = str(params, "role")
        if (!V025NodePolicy.isValidRole(roleParam)) return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "invalid_params")
        val resourceIdParam = str(params, "resourceId") ?: str(params, "resource_id")
        val contentDescParam = str(params, "contentDesc") ?: str(params, "content_desc")
        val exactFlag = bool(params, "exact") ?: false
        val res = V024TargetPolicy.resolveTapNode(
            tree = tree,
            index = index,
            text = text,
            desc = str(params, "desc") ?: contentDescParam,
            exact = bool(params, "exact") ?: false,
            prefer = str(params, "prefer") ?: V024TargetPolicy.PREFER_ACTIONABLE,
            exclude = V024TargetPolicy.parseExclude(params),
            expectedRev = expectedRev,
            currentRev = svc.currentRev(),
            viewportW = vw,
            viewportH = vh,
            role = roleParam,
            candidateFilter = V025NodePolicy.candidateFilter(roleParam, resourceIdParam, contentDescParam, exactFlag),
        )
        if (!res.ok) return semanticError(id, res.reason)
        val node = tree.nodes.getOrNull(res.index) ?: return semanticError(id, V024TargetPolicy.NODE_NOT_FOUND)
        val prepared = buildPrepared(id, ActionKind.TAP, res.tapX, res.tapY, params, sourceIndex = res.index, sourceText = text, resolvedNode = node, tree = tree)
        val response = executePrepared(id, svc, prepared, confirmed, "tap_node", epoch, t0)
        val base = response.result
        if (base != null && bool(base, "ok") == true && res.matchedBy.startsWith("label_text") && res.labelText == V024TargetPolicy.PRICE_FILTER_LABEL) {
            // X16 — 결과 화면 '가격' 필터 라벨(연결 체크박스) 탭 성공 → 다음 관찰이 가격 시트면 진입 증거로 승격.
            v024TargetState.noteTapOnPriceFilterLabel()
        }
        if (base == null) return response
        val merged = buildJsonObject {
            for ((k, v) in base) put(k, v)
            put("selected_index", JsonPrimitive(res.index))
            put("matched_by", JsonPrimitive(res.matchedBy))
            put("score", JsonPrimitive(res.score))
            put("candidates", JsonPrimitive(res.candidates))
            res.labelIndex?.let { put("label_index", JsonPrimitive(it)) }
            V025NodePolicy.filterJson(roleParam, resourceIdParam, contentDescParam)?.let { put("node_filters", it) }
        }
        return Protocol.ok(id, merged)
    }

    /**
     * v0.2.4 PR-3 — `type_text` 대상 지정 입력(§3.5 · §3.4):
     *  · 확장 파라미터 index · text · clear · submit · field_role · fresh · expected_rev
     *  · 입력 직전 최신 관찰에서 역할 재해석 · expected_rev 불일치 stale_snapshot · X14(search_query) · X16(min/max_price)
     *  · 안전한 편집 대상(비밀번호 sensitive_field · 읽기 전용 field_not_editable · 화면 밖 target_obscured)
     *  · 포커스가 없으면 최신 좌표로 1회 탭 → 연속 2회 동일 경계·포커스 확인(최대 4회 · bounds_unstable)
     *  · focused_editables 유일성(0 → no_focused_editable · 2+ → editable_ambiguous · 다른 칸 → focus_mismatch)
     *  · 값 후검증(typed_mismatch) · 다른 칸 보존(other_field_changed) · 응답 typed_into · value_verified · other_fields_unchanged
     */
    private suspend fun handleTargetedTypeText(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, text: String,
        confirmed: Boolean, epoch: Long, t0: Long,
    ): RpcResponse {
        val (vw, vh) = viewportOf(svc)
        val expectedRev = num(params, "expected_rev")?.toLong()
        val fieldRoleParam = str(params, "field_role")
        if (fieldRoleParam != null && fieldRoleParam !in V024TargetPolicy.FIELD_ROLES) {
            return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "invalid_params")
        }
        // v0.2.5 — index·field_role 없이 resourceId · contentDesc 로 입력 칸을 지정한다.
        val resourceIdParam = str(params, "resourceId") ?: str(params, "resource_id")
        val contentDescParam = str(params, "contentDesc") ?: str(params, "content_desc")
        val submit = bool(params, "submit") == true
        val clear = bool(params, "clear") ?: false
        val fresh = bool(params, "fresh") ?: true
        var targetIdx: Int? = num(params, "index")?.toInt()
        val reuse = currentTiming().reuseSnapshotMs
        val tree = svc.readSemanticTree(fresh = fresh || reuse <= 0L, maxAgeMs = if (fresh) 0L else reuse)
        noteTargetObservation(tree, svc)
        if (expectedRev != null && expectedRev != svc.currentRev()) return semanticError(id, V024TargetPolicy.STALE_SNAPSHOT)

        // 1) 대상 역할 · 노드 결정 — 입력 직전 최신 관찰에서 다시 해석한다.
        var role: String? = fieldRoleParam
        if (role == null && targetIdx != null) role = V024TargetPolicy.roleOfNode(tree, targetIdx, vw, vh)
        // v0.2.5 — resourceId · contentDesc 로 편집 칸 찾기(유일해야 함 — 0개 node_not_found · 2개+ ambiguous_target).
        if (fieldRoleParam == null && targetIdx == null && (resourceIdParam != null || contentDescParam != null)) {
            when (val pick = V025NodePolicy.resolveEditableTarget(tree, resourceIdParam, contentDescParam, vw, vh)) {
                is V025NodePolicy.EditablePick.Found -> targetIdx = pick.index
                is V025NodePolicy.EditablePick.Ambiguous -> return semanticError(id, V024TargetPolicy.AMBIGUOUS_TARGET)
                V025NodePolicy.EditablePick.NotFound -> return semanticError(id, V024TargetPolicy.NODE_NOT_FOUND)
            }
        }
        val isPriceRole = role == V024TargetPolicy.ROLE_MIN_PRICE || role == V024TargetPolicy.ROLE_MAX_PRICE
        if (role == V024TargetPolicy.ROLE_SEARCH_QUERY) {
            val fieldIdx = V024TargetPolicy.findSearchFieldIndex(tree) ?: return semanticError(id, V024TargetPolicy.SEARCH_FIELD_NOT_FOUND)
            if (targetIdx != null && targetIdx != fieldIdx) return semanticError(id, V024TargetPolicy.FOCUS_MISMATCH)
            targetIdx = fieldIdx
            val field = tree.nodes.getOrNull(fieldIdx) ?: return semanticError(id, V024TargetPolicy.SEARCH_FIELD_NOT_FOUND)
            // X14 — 검색·발송 복합 편집기 차단(입력·Enter 모두 · IME 액션 지원은 역할 증거가 아니다).
            V024TargetPolicy.searchFieldRoleVerdict(tree, field)?.let { return semanticError(id, it) }
            V024TargetPolicy.requireSafeEditable(field, vw, vh)?.let { return semanticError(id, it) }
        } else if (isPriceRole) {
            // X16 — 가격 시트 문맥 검증(직전 '가격' 필터 진입 증거 + 할인·쿠폰 표지 없음).
            V024TargetPolicy.verifyPriceSheetContext(tree, v024TargetState.priceFilterEntryVerified, vw, vh)?.let {
                return semanticError(id, it)
            }
            if (submit) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)
            val roleIdx = V024TargetPolicy.resolveFieldRole(tree, role!!, vw, vh) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            if (targetIdx != null && targetIdx != roleIdx) return semanticError(id, V024TargetPolicy.FOCUS_MISMATCH)
            targetIdx = roleIdx
            val node = tree.nodes.getOrNull(roleIdx) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            V024TargetPolicy.requireSafeEditable(node, vw, vh)?.let { return semanticError(id, it) }
        } else {
            // field_role 이 없는 일반 편집기 — 검색 역할 증거가 없으면 X14 로 차단한다(발송·작성 오전환 금지).
            val idx = targetIdx ?: run {
                val focusedNow = V024TargetPolicy.focusedEditables(tree, vw, vh)
                if (focusedNow.isEmpty()) return semanticError(id, V024TargetPolicy.NO_FOCUSED_EDITABLE)
                if (focusedNow.size > 1) return semanticError(id, V024TargetPolicy.EDITABLE_AMBIGUOUS)
                focusedNow[0].first
            }
            val node = tree.nodes.getOrNull(idx) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            V024TargetPolicy.requireSafeEditable(node, vw, vh)?.let { return semanticError(id, it) }
            V024TargetPolicy.searchFieldRoleVerdict(tree, node)?.let { return semanticError(id, it) }
            if (submit) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)
            targetIdx = idx
        }
        val targetIndex = targetIdx ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
        val targetNode0 = tree.nodes.getOrNull(targetIndex) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)

        // 2) 포커스 확보 — 대상이 포커스가 아니면 최신 좌표로 1회 탭.
        var prevKey: String? = if (targetNode0.isFocused) stableKey(targetIndex, targetNode0) else null
        if (!targetNode0.isFocused) {
            val center = centerOf(targetNode0) ?: return semanticError(id, V024TargetPolicy.TARGET_OBSCURED)
            val focusPrepared = buildPrepared(id, ActionKind.TAP, center.first, center.second, params, sourceIndex = targetIndex, sourceText = null, resolvedNode = targetNode0, tree = tree)
            val focusResp = executePrepared(id, svc, focusPrepared, confirmed, "type_text", epoch, t0)
            if (focusResp.error != null) return focusResp
            val focusBase = focusResp.result
            if (focusBase == null || bool(focusBase, "ok") != true) return focusResp
            prevKey = null
        }

        // 3) 화면 안정화 — 연속 2회 동일 대상·경계·포커스(최대 4회 재관찰 · 아니면 bounds_unstable).
        var stableTree: TreeSnapshot? = null
        var stableNode: NodeSnapshot? = null
        for (round in 0 until V024TargetPolicy.MAX_STABLE_READS) {
            val t = svc.readSemanticTree(fresh = true)
            noteTargetObservation(t, svc)
            if (isPriceRole && !V024TargetPolicy.isPriceSheet(t, vw, vh)) return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            val idxNow = when (role) {
                V024TargetPolicy.ROLE_SEARCH_QUERY -> V024TargetPolicy.findSearchFieldIndex(t)
                V024TargetPolicy.ROLE_MIN_PRICE, V024TargetPolicy.ROLE_MAX_PRICE -> V024TargetPolicy.resolveFieldRole(t, role, vw, vh)
                else -> targetIndex
            } ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            val n = t.nodes.getOrNull(idxNow) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            val key = stableKey(idxNow, n)
            if (prevKey != null && key == prevKey) {
                stableTree = t
                stableNode = n
                targetIdx = idxNow
                break
            }
            prevKey = key
        }
        val sTree = stableTree ?: return semanticError(id, V024TargetPolicy.BOUNDS_UNSTABLE)
        val sNode = stableNode ?: return semanticError(id, V024TargetPolicy.BOUNDS_UNSTABLE)
        val stableIdx = targetIdx ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)

        // 4) 포커스 유일성 · 역할 일치.
        val focused = V024TargetPolicy.focusedEditables(sTree, vw, vh)
        if (focused.isEmpty()) return semanticError(id, V024TargetPolicy.NO_FOCUSED_EDITABLE)
        if (focused.size > 1) return semanticError(id, V024TargetPolicy.EDITABLE_AMBIGUOUS)
        val focusIdx = focused[0].first
        if (focusIdx != stableIdx) return semanticError(id, V024TargetPolicy.FOCUS_MISMATCH)
        if (role != null && V024TargetPolicy.roleOfNode(sTree, focusIdx, vw, vh) != role) return semanticError(id, V024TargetPolicy.FOCUS_MISMATCH)

        // v0.2.5 — 입력 직전 트리 재확인: 한 번 더 최신으로 읽어 포커스 칸이 안정화 때 고른 칸과 같은지 본다(클래스·id·경계·텍스트·포커스).
        val confirmTree = svc.readSemanticTree(fresh = true)
        noteTargetObservation(confirmTree, svc)
        val confirmFocused = V024TargetPolicy.focusedEditables(confirmTree, vw, vh)
        if (confirmFocused.size != 1) {
            return semanticError(id, if (confirmFocused.isEmpty()) V024TargetPolicy.NO_FOCUSED_EDITABLE else V024TargetPolicy.EDITABLE_AMBIGUOUS)
        }
        if (confirmFocused[0].first != stableIdx || !V025NodePolicy.sameInputTarget(sNode, confirmFocused[0].second)) {
            return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
        }

        // 5) 입력 전 값 스냅샷 — 다른 칸 보존 확인용(원문은 응답에 싣지 않는다).
        val beforeValues = V024TargetPolicy.fieldValues(sTree, vw, vh)
        val otherRole = when (role) {
            V024TargetPolicy.ROLE_MIN_PRICE -> V024TargetPolicy.ROLE_MAX_PRICE
            V024TargetPolicy.ROLE_MAX_PRICE -> V024TargetPolicy.ROLE_MIN_PRICE
            else -> null
        }
        val otherBefore = otherRole?.let { beforeValues?.get(it) }
        val beforeText = sNode.text
        val beforeLen = beforeText.length
        val finalText = if (clear) text else beforeText + text
        if (finalText.isEmpty()) return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "missing_text")

        // 6) 실제 입력(기존 ActionExecutor 경로 — 가드 · 상태기계 · 후검증 그대로).
        val prepared = buildPrepared(id, ActionKind.TYPE_TEXT, 0, 0, params, text = finalText, sourceIndex = stableIdx, resolvedNode = sNode, tree = sTree)
        val response = executePrepared(id, svc, prepared, confirmed, "type_text", epoch, t0)
        if (response.error != null) return response
        val base = response.result ?: return response
        if (bool(base, "ok") != true) return response

        // 7) 입력 직후 재관찰 후검증 — 값 일치(typed_mismatch) · 다른 칸 보존(other_field_changed).
        val after = svc.readSemanticTree(fresh = true)
        noteTargetObservation(after, svc)
        if (isPriceRole) {
            if (!V024TargetPolicy.isPriceSheet(after, vw, vh)) return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            val afterValues = V024TargetPolicy.fieldValues(after, vw, vh) ?: return semanticError(id, V024TargetPolicy.TARGET_CHANGED)
            if ((afterValues.get(role!!) ?: "").trim() != finalText.trim()) return semanticError(id, V024TargetPolicy.TYPED_MISMATCH)
            if (otherRole != null && (afterValues.get(otherRole) ?: "") != (otherBefore ?: "")) {
                return semanticError(id, V024TargetPolicy.OTHER_FIELD_CHANGED)
            }
        } else {
            val afterIdx = V024TargetPolicy.findSearchFieldIndex(after) ?: stableIdx
            val afterNode = after.nodes.getOrNull(afterIdx)
            if (afterNode == null || afterNode.text.trim() != finalText.trim()) return semanticError(id, V024TargetPolicy.TYPED_MISMATCH)
        }
        val typedInto = buildJsonObject {
            put("i", JsonPrimitive(stableIdx))
            put("bounds", buildJsonArray { V024TargetPolicy.iBounds(sNode).toList().forEach { add(JsonPrimitive(it)) } })
            put("before_text_len", JsonPrimitive(beforeLen))
        }
        val typedResult = buildJsonObject {
            for ((k, v) in base) put(k, v)
            put("typed_into", typedInto)
            put("value_verified", JsonPrimitive(true))
            put("other_fields_unchanged", JsonPrimitive(true))
            role?.let { put("field_role", JsonPrimitive(it)) }
        }
        if (submit && role == V024TargetPolicy.ROLE_SEARCH_QUERY) {
            // 검색 전용 submit=true — 「대상 검증 입력 → 값 후검증 → 제출 수단 재검사 → 제출 → 화면 전환 검증」 순차 실행.
            val submitResp = performImeSubmit(id, svc, confirmed, epoch, t0)
            val submitBase = submitResp.result
            if (submitResp.error != null || submitBase == null) return submitResp
            if (bool(submitBase, "ok") != true) return submitResp
            val merged = buildJsonObject {
                for ((k, v) in submitBase) put(k, v)
                put("typed_into", typedInto)
                put("value_verified", JsonPrimitive(true))
                put("other_fields_unchanged", JsonPrimitive(true))
                put("submitted", JsonPrimitive(true))
                put("field_role", JsonPrimitive(V024TargetPolicy.ROLE_SEARCH_QUERY))
            }
            return Protocol.ok(id, merged)
        }
        return Protocol.ok(id, typedResult)
    }

    /**
     * v0.2.4 PR-3 — `key enter`: 검색 전용 IME 제출(§3.6).
     *  · 가격 칸·메시지 작성 칸 → submit_not_allowed · X14 복합 편집기 → composite_field_blocked
     *  · 포커스 편집 칸 유일성(0 → no_focused_editable · 2+ → editable_ambiguous)
     *  · ACTION_IME_ENTER 미지원 → ime_action_unsupported · 화면 전환 미확인 → submit_unverified
     */
    private suspend fun handleKeyEnter(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, confirmed: Boolean, epoch: Long, t0: Long,
    ): RpcResponse = performImeSubmit(id, svc, confirmed, epoch, t0)

    /** 검색 전용 IME 제출 1회 — 최신 관찰에서 검색 역할을 재확인하고 ACTION_IME_ENTER 를 1회 수행한다. */
    private suspend fun performImeSubmit(
        id: String, svc: AgentAccessibilityService, confirmed: Boolean, epoch: Long, t0: Long,
    ): RpcResponse {
        val (vw, vh) = viewportOf(svc)
        val tree = svc.readSemanticTree(fresh = true)
        noteTargetObservation(tree, svc)
        // 가격 칸·가격 시트에서 key enter 는 제출 금지(submit_not_allowed).
        if (V024TargetPolicy.isPriceSheet(tree, vw, vh)) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)
        val focused = V024TargetPolicy.focusedEditables(tree, vw, vh)
        if (focused.isEmpty()) return semanticError(id, V024TargetPolicy.NO_FOCUSED_EDITABLE)
        if (focused.size > 1) return semanticError(id, V024TargetPolicy.EDITABLE_AMBIGUOUS)
        val fieldIdx = focused[0].first
        val field = focused[0].second
        val priceRole = V024TargetPolicy.nodeRole(tree, fieldIdx, vw, vh)
        if (priceRole != null) return semanticError(id, V024TargetPolicy.SUBMIT_NOT_ALLOWED)
        // X14 — 복합 편집기(검색=발송) · 검색 역할 증거 없음 → composite_field_blocked(Enter 0회).
        V024TargetPolicy.searchFieldRoleVerdict(tree, field)?.let { return semanticError(id, it) }
        // IME 제출 액션 지원 확인 — ACTION_IME_ENTER 미지원 노드는 ime_action_unsupported(다음 계획에서만 폴백).
        if (!field.hasImeEnterAction) return semanticError(id, V024TargetPolicy.IME_ACTION_UNSUPPORTED)
        val prepared = buildPrepared(id, ActionKind.KEY_ENTER, 0, 0, null, sourceIndex = fieldIdx, resolvedNode = field, tree = tree)
        val resp = executePrepared(id, svc, prepared, confirmed, "key", epoch, t0)
        val base = resp.result ?: return resp
        if (bool(base, "ok") != true) return resp
        if (bool(base, "verified") != true) return semanticError(id, V024TargetPolicy.SUBMIT_UNVERIFIED)
        return Protocol.ok(id, buildJsonObject {
            for ((k, v) in base) put(k, v)
            put("ime_action", JsonPrimitive("ACTION_IME_ENTER"))
            put("submitted", JsonPrimitive(true))
        })
    }

    /** v0.2.0 — `ui_diff` 알림 프레임(JSON-RPC notification · id 없음)을 인증된 현재 연결로 푸시한다. */
    private fun sendUiDiffFrame(frame: String) {
        val client = wss ?: return
        if (client.state != ReverseWssClient.LinkState.AUTHENTICATED) return
        client.send(frame, client.currentEpoch)
    }

    // ------------------------------------------------------------ v0.2.5 고속·정밀 (batch · wait_for_text · wait_idle)
    /**
     * v0.2.5 — `batch`: 여러 단계를 1회 요청으로 폰 안에서 순차 실행한다.
     *  · 단계는 기존 `dispatchCommand` 경로 그대로(가드 · 상태기계 · 후검증 유지) — 단계마다 전경/이탈 재검사.
     *  · 실패 지점(`failed_step` · `failed_step_id` · `failed_error`)과 직후 트리 델타(`delta` — 색인 기준 · 마스킹 · 상한 40)만 돌려준다.
     *  · 중접 batch · 세션·스트림·중지 명령은 단계로 넣을 수 없다(-32602 · `nested_batch` / `invalid_step`).
     *  · 단계 응답의 전체 트리(`nodes`) · 스크린샷 base64(`data`)는 싣지 않는다(프레임 보호 — 델타로 갈음).
     */
    private suspend fun handleBatch(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, epoch: Long, t0: Long,
    ): RpcResponse {
        foregroundAbortResponse(id, svc, "batch")?.let { return it }
        if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_VIOLATION)
        val parsed = V025FastPolicy.parseBatch(params)
        if (parsed is V025FastPolicy.BatchParse.Invalid) {
            return Protocol.error(id, V025FastPolicy.errorCode(parsed.message), parsed.message)
        }
        val plan = parsed as V025FastPolicy.BatchParse.Valid
        val beforeTree = svc.peekSemanticTree()
        val deadline = SystemClock.uptimeMillis() + plan.timeoutMs
        val stepResults = ArrayList<JsonObject>(plan.steps.size)
        var executed = 0
        var failedIndex: Int? = null
        var failedStepId: String? = null
        var failedMethod: String? = null
        var failedCode: Int? = null
        var failedMessage: String? = null
        var failedData: JsonObject? = null
        var allVerified = true

        for (step in plan.steps) {
            val stepId = "$id#${step.index}"
            if (SystemClock.uptimeMillis() > deadline) {
                failedIndex = step.index; failedStepId = step.id; failedMethod = step.method
                failedCode = Protocol.Errors.NOT_ALLOWED; failedMessage = V025FastPolicy.BATCH_TIMEOUT
                break
            }
            // 단계 직전 전경·이탈 재검사 — 이탈이면 epoch 취소 응답(FOREGROUND_ESCAPED)을 그대로 돌려준다(뒤 단계 0).
            foregroundAbortResponse(stepId, svc, "batch_step_${step.index}_${step.method}")?.let { return it }
            if (isKeyguardLocked()) return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)
            if (!isInteractive()) return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)

            val stepReq = RpcRequest(id = stepId, method = step.method, params = step.params)
            val resp = dispatchCommand(stepReq, svc, confirmed = false, epoch = epoch)
            executed++
            val rt0 = resp.result
            val err = resp.error
            val pendingConfirm = rt0 != null && bool(rt0, "pending") == true
            val ok = err == null && rt0 != null && bool(rt0, "ok") == true && !pendingConfirm
            val verified = ok && bool(rt0, "verified") == true
            if (!verified) allVerified = false

            val summary = buildJsonObject {
                put("i", JsonPrimitive(step.index))
                step.id?.let { put("id", JsonPrimitive(it)) }
                put("method", JsonPrimitive(step.method))
                put("ok", JsonPrimitive(ok))
                put("verified", JsonPrimitive(verified))
                if (rt0 != null) {
                    str(rt0, "evidence")?.let { put("evidence", JsonPrimitive(it)) }
                    str(rt0, "error")?.let { put("error", JsonPrimitive(it)) }
                    num(rt0, "elapsed_ms")?.let { put("elapsed_ms", JsonPrimitive(it.toLong())) }
                    num(rt0, "rev")?.let { put("rev", JsonPrimitive(it.toLong())) }
                    num(rt0, "selected_index")?.let { put("selected_index", JsonPrimitive(it.toInt())) }
                    str(rt0, "matched_by")?.let { put("matched_by", JsonPrimitive(it)) }
                    num(rt0, "count")?.let { put("count", JsonPrimitive(it.toInt())) }
                    if (pendingConfirm) put("pending_confirm", JsonPrimitive(true))
                }
                if (err != null) {
                    put("code", JsonPrimitive(err.code))
                    put("message", JsonPrimitive(err.message))
                }
            }
            stepResults.add(summary)

            if (!ok) {
                failedIndex = step.index
                failedStepId = step.id
                failedMethod = step.method
                if (pendingConfirm) {
                    failedCode = Protocol.Errors.CONFIRM_ACTIVE
                    failedMessage = V025FastPolicy.CONFIRM_REQUIRED
                } else if (err != null) {
                    failedCode = err.code; failedMessage = err.message; failedData = err.data
                } else {
                    failedCode = Protocol.Errors.NOT_ALLOWED
                    failedMessage = str(rt0, "error")?.takeIf { it.isNotBlank() } ?: "step_failed"
                }
                if (!step.continuesOnError) break
            }
            // 동작 중 전경 이탈이 기록됐으면(창 이벤트) 남은 단계 0 · FOREGROUND_ESCAPED.
            foregroundGuard.escape?.let { esc ->
                return Protocol.foregroundEscaped(id, esc.expected, esc.actual, "batch_after_${step.index}_${step.method}", epochInvalidated = true)
            }
            // CONFIRM 대기로 들어갔으면 사람 승인 없이는 다음 단계를 이어 가지 않는다.
            if (pendingConfirm || state == AgentState.CONFIRM) break
        }

        val afterTree = svc.readSemanticTree(fresh = true)
        noteTargetObservation(afterTree, svc)
        val deltaJson = if (plan.delta) V025FastPolicy.treeDelta(beforeTree, afterTree) else null
        val now = SystemClock.uptimeMillis()
        val okAll = failedIndex == null
        val result = buildJsonObject {
            put("ok", JsonPrimitive(okAll))
            put("verified", JsonPrimitive(okAll && allVerified))
            put("evidence", JsonPrimitive("batch"))
            put("total", JsonPrimitive(plan.steps.size))
            put("executed", JsonPrimitive(executed))
            put("failed_step", failedIndex?.let { JsonPrimitive(it) } ?: JsonNull)
            put("failed_step_id", failedStepId?.let { JsonPrimitive(it) } ?: JsonNull)
            put("failed_method", failedMethod?.let { JsonPrimitive(it) } ?: JsonNull)
            put("failed_code", failedCode?.let { JsonPrimitive(it) } ?: JsonNull)
            put("failed_error", failedMessage?.let { JsonPrimitive(it) } ?: JsonNull)
            if (failedData != null) put("failed_data", failedData)
            put("steps", JsonArray(stepResults))
            deltaJson?.let { put("delta", it) }
            put("rev", JsonPrimitive(svc.currentRev()))
            put("elapsed_ms", JsonPrimitive(now - t0))
            put("mode", JsonPrimitive(fastModeTag(currentTiming())))
            put("timings", timingsJson(t0))
        }
        return Protocol.ok(id, result)
    }

    /**
     * v0.2.5 — `wait_for_text`: 폰 내부에서 이벤트 기반으로 대기한다(외부 폴링 왕복 0).
     *  · params: `text`(필수 · `for_text` 별칭) · `exact?` · `package?`(전경 패키지 한정) · `timeout_ms?`(기본 3000 · 50..30000)
     *  · UI 이벤트가 오면 즉시 깨어 새 트리를 읽어 매칭(`V025FastPolicy.findTextMatch` — 비밀번호 필드 제외 · 정확→부분) ·
     *    이벤트가 없어도 250ms 조각마다 재확인 · 시간 초과 → `4004 wait_timeout` · 전경 이탈 → FOREGROUND_ESCAPED.
     */
    private suspend fun handleWaitForText(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, epoch: Long, t0: Long,
    ): RpcResponse {
        foregroundAbortResponse(id, svc, "wait_for_text")?.let { return it }
        if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_WAIT)
        val query = (str(params, "text") ?: str(params, "for_text"))?.trim().orEmpty()
        if (query.isEmpty()) return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "missing_text")
        val exact = bool(params, "exact") ?: false
        val pkgFilter = str(params, "package")?.takeIf { it.isNotBlank() }
        val timeoutMs = V025FastPolicy.clampWaitTimeout(num(params, "timeout_ms")?.toLong())
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val (vw, vh) = viewportOf(svc)
        var reads = 0
        while (true) {
            foregroundAbortResponse(id, svc, "wait_for_text")?.let { return it }
            if (isKeyguardLocked()) return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)
            if (!isInteractive()) return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)
            val seq = svc.eventSeq()
            val tree = svc.readSemanticTree(fresh = true)
            reads++
            noteTargetObservation(tree, svc)
            val fg = svc.foregroundPackage?.takeIf { it.isNotBlank() } ?: tree.rootPackage.orEmpty()
            if (pkgFilter == null || fg == pkgFilter) {
                val hit = V025FastPolicy.findTextMatch(tree, query, exact, vw, vh)
                if (hit != null) {
                    val now = SystemClock.uptimeMillis()
                    return Protocol.ok(id, buildJsonObject {
                        put("ok", JsonPrimitive(true))
                        put("verified", JsonPrimitive(true))
                        put("evidence", JsonPrimitive(V025FastPolicy.WAIT_FOR_TEXT_DEFAULT_EVIDENCE))
                        put("matched", JsonPrimitive(true))
                        put("matched_by", JsonPrimitive(hit.matchedBy))
                        put("index", JsonPrimitive(hit.index))
                        put("node", V025FastPolicy.nodeSummaryJson(hit.index, hit.node))
                        put("package", JsonPrimitive(fg))
                        put("reads", JsonPrimitive(reads))
                        put("rev", JsonPrimitive(svc.currentRev()))
                        put("elapsed_ms", JsonPrimitive(now - t0))
                    })
                }
            }
            val remaining = deadline - SystemClock.uptimeMillis()
            if (remaining <= 0L) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, V025FastPolicy.WAIT_TIMEOUT)
            // 이벤트가 오면 즉시 깨고, 없으면 250ms 조각 뒤 다시 확인한다.
            svc.awaitUiEvent(seq, minOf(remaining, V025FastPolicy.WAIT_SLICE_MS))
        }
    }

    /**
     * v0.2.5 — `wait_idle`: 폰 내부에서 이벤트 기반으로 화면이 조용해질 때까지 기다린다(외부 폴링 0).
     *  · params: `quiet_ms?`(기본 400 · 50..5000) · `timeout_ms?`(기본 5000 · 50..30000)
     *  · quiet_ms 동안 UI 이벤트가 없고 트리 다이제스트가 직전과 같으면 `idle:true` 로 반환 · 시간 초과 → `4004 wait_timeout`.
     */
    private suspend fun handleWaitIdle(
        id: String, svc: AgentAccessibilityService, params: JsonObject?, epoch: Long, t0: Long,
    ): RpcResponse {
        foregroundAbortResponse(id, svc, "wait_idle")?.let { return it }
        if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_WAIT)
        val quietMs = V025FastPolicy.clampQuietMs(num(params, "quiet_ms")?.toLong())
        val timeoutMs = V025FastPolicy.clampWaitTimeout(num(params, "timeout_ms")?.toLong())
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val initialTree = svc.readSemanticTree(fresh = true)
        var reads = 1
        noteTargetObservation(initialTree, svc)
        var lastDigest = PostVerifyPolicy.digestOf(initialTree.nodes)
        var changedDuring = false
        while (true) {
            foregroundAbortResponse(id, svc, "wait_idle")?.let { return it }
            if (isKeyguardLocked()) return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)
            if (!isInteractive()) return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)
            val seq = svc.eventSeq()
            val remaining = deadline - SystemClock.uptimeMillis()
            if (remaining <= 0L) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, V025FastPolicy.WAIT_TIMEOUT)
            val gotEvent = svc.awaitUiEvent(seq, minOf(quietMs, remaining))
            if (gotEvent) continue // 이벤트 도착 — 조용한 창을 다시 잰다
            // quiet_ms 동안 이벤트 없음 — 트리 다이제스트로 한 번 더 확인한다.
            val tree = svc.readSemanticTree(fresh = true)
            reads++
            noteTargetObservation(tree, svc)
            val digest = PostVerifyPolicy.digestOf(tree.nodes)
            if (digest == lastDigest) {
                val doneAt = SystemClock.uptimeMillis()
                return Protocol.ok(id, buildJsonObject {
                    put("ok", JsonPrimitive(true))
                    put("verified", JsonPrimitive(true))
                    put("evidence", JsonPrimitive(V025FastPolicy.WAIT_IDLE_DEFAULT_EVIDENCE))
                    put("idle", JsonPrimitive(true))
                    put("quiet_ms", JsonPrimitive(quietMs))
                    put("reads", JsonPrimitive(reads))
                    put("changed", JsonPrimitive(changedDuring))
                    put("rev", JsonPrimitive(svc.currentRev()))
                    put("elapsed_ms", JsonPrimitive(doneAt - t0))
                })
            }
            lastDigest = digest
            changedDuring = true
        }
    }

    private fun isTablet(g: ScreenGeometry): Boolean = g.screenW.toFloat() / g.density >= 600f

    /** 가로 모드·넓은 분할 화면 — 아일랜드는 숨김 기본, STOP 은 회전한 기하를 따라간다. */
    private fun isLandscape(g: ScreenGeometry): Boolean = com.chunbong.phoneagent.overlay.island.IslandGeometry.isLandscape(g.screenW, g.screenH)

    // ------------------------------------------------------------ ON/OFF (폰 스위치)
    /** 폰 스위치 — ON 은 서비스·페어링이 준비됐고 STOP 창이 실제로 붙었을 때만. OFF 는 언제나 가능. */
    fun setAgentOn(on: Boolean): Boolean {
        if (!on) {
            // v0.1.6 PA-5 — 「에이전트 끄기」도 STOP 과 같은 규칙으로 진행 중 동작 세대를 무효화한다(리드타임 도중 제스처 0).
            SessionEndPolicy.invalidateInFlight(killSwitch)
            stateMachine.onEvent(AgentEvent.PHONE_TURN_OFF)
            teardownSession()
            // v0.1.12 — 사용자가 OFF 로 끈 것이다: 재부팅 자동 복귀 의도도 지운다(절대 스스로 다시 켜지 않음).
            settingsStore.update { it.copy(agentOn = false, resumeAfterBoot = false) }
            lastTurnOnError = null
            notifyState()
            return true
        }
        val svc = service ?: return false
        // v0.1.5 F-B — 해제 중인 서비스로는 ON 세션·오버레이를 시작하지 않는다.
        if (!svc.isUsable()) return false
        val settings = settingsStore.get()
        if (settings.pinnedSha256.isEmpty()) return false
        killSwitch.rearm(onPhoneSwitch = true)
        stateMachine.onEvent(AgentEvent.PHONE_TURN_ON)
        // v0.1.12 — 사용자가 ON 스위치를 켜 둔 의도(resumeAfterBoot)를 저장한다 — 재부팅·프로세스 재시작 뒤 저전력 대기로 복귀.
        settingsStore.update { it.copy(agentOn = true, resumeAfterBoot = true) }
        stateMachine.markActivity()
        if (state == AgentState.ARMED && !resumeSession(svc)) {
            // v0.1.7 A02 · v0.1.8 A16 — STOP 창 부착·FGS 접수 실패: ON 롤백 + 오류 표시(resumeSession 이 문구를 넣는다).
            abortSessionToOff()
            return false
        }
        lastTurnOnError = null
        notifyState()
        return true
    }

    /**
     * v0.1.7 A02 — STOP 창 부착 실패 시 ON 롤백(세대 무효화 · 상태 OFF · 세션 정리 · agentOn=false).
     */
    private fun abortSessionToOff() {
        SessionEndPolicy.invalidateInFlight(killSwitch)
        stateMachine.onEvent(AgentEvent.PHONE_TURN_OFF)
        teardownSession()
        // 시작 실패 — ON 의도도 지운다(다음 재부팅에 실패한 세션을 반복 재시도하지 않는다).
        settingsStore.update { it.copy(agentOn = false, resumeAfterBoot = false) }
        notifyState()
    }

    /**
     * v0.1.7 A02 — STOP 창이 **실제로 부착됐을 때만** 세션을 개시한다.
     * v0.1.8 A16 — 전경 서비스 시작이 접수되고 그 **승격 성공 이벤트**(onForegroundServiceStarted)가
     *  [ForegroundStartPolicy.START_TIMEOUT_MS] 안에 와야 WSS 를 연다. 접수 실패는 즉시 롤백 사유다.
     * @return STOP 창 부착 + FGS 시작 접수 성공 여부. false 면 호출자가 ON 을 롤백한다.
     */
    private fun resumeSession(svcArg: AgentAccessibilityService? = null): Boolean {
        val svc = svcArg ?: service ?: return false
        svc.refreshGeometry()
        svc.lastGeometry?.let { g ->
            island?.ensureGeometry(g.screenW, g.cx, g.cy, g.holeD, isTablet(g), isLandscape(g))
        }
        val stopAttached = stopWindow?.show() ?: false
        if (!SessionStartPolicy.mayKeepSessionOn(stopAttached, svc.isUsable())) {
            Log.w(TAG, "resumeSession — STOP 창 부착 실패: ON 세션을 시작하지 않는다(stopAttached=$stopAttached usable=${svc.isUsable()})")
            lastTurnOnError = SessionStartPolicy.STOP_WINDOW_FAILED_MESSAGE
            return false
        }
        // v0.1.8 A16 — startForegroundService() 접수 실패(예: ForegroundServiceStartNotAllowedException)는 숨기지 않는다.
        if (!AgentForegroundService.start(context)) {
            Log.w(TAG, "resumeSession — 전경 서비스 시작 접수 실패: 연결을 열지 않는다")
            lastTurnOnError = ForegroundStartPolicy.FGS_FAILED_MESSAGE
            return false
        }
        sessionAlive = true
        armForegroundStartWatch()
        return true
    }

    /** v0.1.8 A16 — 승격 성공 이벤트를 기한까지 기다린다. 기한을 넘기면 ON 롤백. */
    private fun armForegroundStartWatch() {
        fgsStartJob?.cancel()
        fgsPromoted = false
        fgsStartJob = scope.launch {
            delay(ForegroundStartPolicy.START_TIMEOUT_MS)
            if (ForegroundStartPolicy.shouldRollbackOnTimeout(fgsPromoted, state)) {
                Log.w(TAG, "foreground service promotion timeout — ON 롤백(state=$state)")
                lastTurnOnError = ForegroundStartPolicy.FGS_FAILED_MESSAGE
                abortSessionToOff()
            }
        }
    }

    private fun cancelForegroundStartWatch() {
        fgsStartJob?.cancel()
        fgsStartJob = null
    }

    /**
     * v0.1.8 A16 — 전경 서비스의 `startForeground()` 승격 성공(서비스 메인 스레드에서 호출).
     * 이제서야 세션 연결(WSS)을 연다.
     */
    fun onForegroundServiceStarted() {
        fgsPromoted = true
        cancelForegroundStartWatch()
        if (!ForegroundStartPolicy.shouldConnectAfterPromotion(state)) return
        connectWss()
    }

    /** v0.1.8 A16 — 전경 서비스 승격 실패(서비스 메인 스레드) — ON 롤백 + 오류 문구. */
    fun onForegroundServiceFailed(reason: String) {
        Log.w(TAG, "foreground service promotion failed: $reason")
        if (state == AgentState.OFF || state == AgentState.STOPPED) return
        lastTurnOnError = ForegroundStartPolicy.FGS_FAILED_MESSAGE
        abortSessionToOff()
    }

    /** v0.1.7 A02 — STOP 창이 예기치 않게 떨어졌다: 세션을 정리하고 오류를 남긴다. */
    private fun onStopWindowLost() {
        Log.w(TAG, "STOP 창 예기치 않은 detach — 세션 정리(state=$state)")
        lastTurnOnError = SessionStartPolicy.STOP_WINDOW_FAILED_MESSAGE
        if (state != AgentState.OFF) {
            stopAll(notifyIsland = false)
        }
    }

    private fun teardownSession() {
        cancelIslandPreview()
        clearActivitySession(SessionEndReason.OFF)
        sessionAlive = false
        // v0.1.8 A12 — 승인 대기 작업은 취소로 확정한다(연결을 끊기 전에 최종 응답을 먼저 보낸다).
        finishPendingOperation(ConfirmOperationPolicy.FinalState.CANCELLED)
        cancelForegroundStartWatch()
        fgsPromoted = false
        glass?.hide()
        sweep?.cancel("session_end")
        discardPendingSweep()
        island?.hideImmediately()
        stopWindow?.hide()
        disconnectWss()
        AgentForegroundService.stop(context)
        approvalGate.invalidate()
        pendingConfirmAction = null
        cancelConfirmWatch()
    }

    /** v0.1.6 PA-1 — CONFIRM 만료 감시 취소. */
    private fun cancelConfirmWatch() {
        confirmWatchJob?.cancel()
        confirmWatchJob = null
    }

    // ------------------------------------------------------------ v0.1.8 A12 승인 작업(operation)
    private fun newPendingOperation(commandId: String, method: String, epoch: Long, expiresAtMs: Long): PendingConfirmOp {
        val op = PendingConfirmOp(
            operationId = ConfirmOperationPolicy.newOperationId(UUID.randomUUID().toString().replace("-", "")),
            commandId = commandId,
            method = method,
            epoch = epoch,
            expiresAtMs = expiresAtMs,
        )
        pendingConfirmOperation = op
        return op
    }

    /** 승인 대기 작업을 최종 상태로 확정하고 operation_id 응답을 요청이 온 세대의 연결로 보낸다. */
    private fun finishPendingOperation(
        state: ConfirmOperationPolicy.FinalState,
        ok: Boolean = false,
        verified: Boolean = false,
        evidence: String = "",
        error: String = "",
    ) {
        val op = pendingConfirmOperation ?: return
        pendingConfirmOperation = null
        sendOperationFinal(op, state, ok, verified, evidence, error)
    }

    private fun sendOperationFinal(
        op: PendingConfirmOp,
        state: ConfirmOperationPolicy.FinalState,
        ok: Boolean,
        verified: Boolean,
        evidence: String,
        error: String,
    ) {
        val result = ConfirmOperationPolicy.finalResult(
            operationId = op.operationId,
            commandId = op.commandId,
            state = state,
            ok = ok,
            verified = verified,
            evidence = evidence,
            error = error,
        )
        val frame = Protocol.encodeResponse(RpcResponse(id = op.operationId, result = result))
        val sent = wss?.send(frame, op.epoch) ?: false
        if (!sent) {
            Log.i(TAG, "operation ${op.operationId} final(${state.key}) not delivered — connection epoch ${op.epoch} is no longer current")
        }
    }

    // ------------------------------------------------------------ v0.1.8 A09 연결 세대
    private fun isCurrentEpoch(epoch: Long): Boolean = ConnectionEpochPolicy.isCurrent(epoch, wss?.currentEpoch)

    /** 응답은 **요청이 온 세대의 연결**로만 보낸다. 세대가 바뀌었으면 버린다(결과 불명). */
    private fun reply(epoch: Long, resp: RpcResponse) {
        val sent = wss?.send(Protocol.encodeResponse(resp), epoch) ?: false
        if (!sent) Log.i(TAG, "response dropped — connection epoch $epoch is no longer current (result unknown)")
    }

    /** v0.1.8 A09 — 상태 콜백도 세대 순서로만 적용한다(옛 연결의 실패가 새 연결 상태를 덮지 않는다). */
    private fun onWssState(st: ReverseWssClient.LinkState, epoch: Long) {
        if (!ConnectionEpochPolicy.shouldApplyState(epoch, lastWssStateEpoch)) return
        lastWssStateEpoch = epoch
        if (st == ReverseWssClient.LinkState.AUTHENTICATED && isCurrentEpoch(epoch)) {
            linkWasAuthenticated = true
            // 새 세션 — 순번·명령 ID 리플레이 가드를 초기화한다.
            replayGuard.reset()
            // 1회용 페어 코드는 브리지가 소비했다 — 폰에서도 지운다.
            clearPendingPairCode()
            // v0.1.7 A14 — 서버 hello 인증 성공을 「인증 완료」로 기록한다.
            setPairVerified(true)
            Log.i(TAG, "WSS AUTHENTICATED (epoch=$epoch)")
        } else if (linkWasAuthenticated && st != ReverseWssClient.LinkState.AUTHENTICATED) {
            // v0.1.13 — 인증된 연결이 끊겼다: 작업 세션 즉시 종료(아일랜드 내려감) + 정직한 끊김 사유 기록.
            linkWasAuthenticated = false
            val reason = wss?.lastDisconnectReason ?: "connection_lost"
            onConnectionLost(reason)
        }
        notifyState()
    }

    private fun connectWss() {
        val settings = settingsStore.get()
        val token = loadPairToken() ?: return
        val key = "${settings.bridgeHost}|${settings.bridgePort}|${settings.pinnedSha256}"
        // 호스트·포트·지문이 바뀌면(재페어링) 새 클라이언트로 교체한다.
        if (wss == null || wssConfigKey != key) {
            wss?.shutdown()
            lastWssStateEpoch = -1L
            wss = ReverseWssClient(
                host = settings.bridgeHost,
                port = settings.bridgePort,
                pinnedSha256 = settings.pinnedSha256,
                tokenProvider = { loadPairToken() },
                pairCodeProvider = { loadPendingPairCode() },
                onFrame = { epoch, text -> scope.launch { handleFrame(epoch, text) } },
                onState = { st, epoch -> scope.launch { onWssState(st, epoch) } },
            )
            wssConfigKey = key
        }
        wss?.connect()
    }

    private fun disconnectWss() {
        wss?.disconnect()
    }

    /**
     * v0.1.9 ④ — 외부망(LTE/5G)·Tailscale VPN 전환 재연결 트리거.
     * v0.1.8 은 `onAvailable` 하나 + `state == ARMED` 하나만 봤다 → VPN 아래 물리망 교체(transports), 경로 변경(interface·DNS),
     * 동작·승인 중 상태, onLost 를 못 잡았다. 이제 네 가지 콜백을 모두 받아 [ReconnectTriggerPolicy] 로 판정한다.
     */
    private fun registerNetworkCallback() {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    postNetworkEvent(NetworkChangeEvent.AVAILABLE)
                }

                override fun onLost(network: Network) {
                    postNetworkEvent(NetworkChangeEvent.LOST)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    postNetworkEvent(NetworkChangeEvent.CAPABILITIES_CHANGED, caps = networkCapabilities)
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    postNetworkEvent(NetworkChangeEvent.LINK_PROPERTIES_CHANGED, lp = linkProperties)
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    /** 콜백 스레드의 값을 Main(scope)으로 옮겨 판정한다 — state·service·wss 를 단일 스레드에서 일관되게 읽기 위해. */
    private fun postNetworkEvent(event: NetworkChangeEvent, caps: NetworkCapabilities? = null, lp: LinkProperties? = null) {
        scope.launch {
            val prev = lastNetworkKey
            val current: NetworkKey? = when {
                caps != null -> NetworkKey(
                    hasVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                    validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    transports = transportMaskOf(caps),
                    interfaceName = prev?.interfaceName.orEmpty(),
                    dnsKey = prev?.dnsKey.orEmpty(),
                )

                lp != null -> NetworkKey(
                    hasVpn = prev?.hasVpn ?: false,
                    validated = prev?.validated ?: false,
                    transports = prev?.transports ?: 0,
                    interfaceName = lp.interfaceName.orEmpty(),
                    dnsKey = dnsKeyOf(lp),
                )

                else -> null
            }
            val action = ReconnectTriggerPolicy.decide(
                event = event,
                previous = prev,
                current = current,
                linkAuthenticated = linkState == ReverseWssClient.LinkState.AUTHENTICATED,
                sessionActive = ReconnectTriggerPolicy.isSessionActive(state),
                serviceUsable = service?.isUsable() ?: false,
            )
            lastNetworkKey = if (event == NetworkChangeEvent.LOST) null else (current ?: prev)
            if (action == ReconnectAction.RECONNECT_NOW) {
                Log.i(TAG, "network event $event → reconnectNow")
                wss?.reconnectNow()
            }
        }
    }

    /** 관심 전송 계층 비트마스크 — VPN 아래 물리망이 바뀌면(Wi-Fi↔셀룰러) 이 값이 달라진다. */
    private fun transportMaskOf(caps: NetworkCapabilities): Int {
        var mask = 0
        for (i in TRANSPORT_BITS.indices) {
            if (caps.hasTransport(TRANSPORT_BITS[i])) mask = mask or (1 shl i)
        }
        return mask
    }

    /** 경로 변경 비교용 키 — 인터페이스 이름 + 정렬된 DNS 주소 목록. */
    private fun dnsKeyOf(lp: LinkProperties): String =
        lp.dnsServers.map { it.hostAddress ?: "" }.sorted().joinToString(",")

    // ------------------------------------------------------------ STOP (단일 경로)
    fun stopFromOverlay() = stopAll()
    fun stopFromNotification() = stopAll()
    fun stopFromTile() = stopAll()
    fun stopFromServiceLost() = stopAll(notifyIsland = false)

    /**
     * STOP 하드 킬 — 큐 폐기 · 세대 무효화 · WS 종료 · 오버레이 제거 · 폰에서만 재무장.
     * @param notifyIsland false = 접근성 서비스 해제(unbind) 경로 — STOP 알약 창을 새로 addView 하지 않고
     *   남은 아일랜드 창만 안전 제거한다(v0.1.5 F-B).
     */
    fun stopAll(notifyIsland: Boolean = true) {
        if (state == AgentState.OFF) return
        cancelIslandPreview()
        killSwitch.stop()
        stateMachine.onEvent(AgentEvent.STOP)
        approvalGate.invalidate()
        pendingConfirmAction = null
        // v0.1.8 A12 — 승인 대기 작업을 STOP 최종 상태로 확정한다(연결을 끊기 전에 보낸다).
        finishPendingOperation(ConfirmOperationPolicy.FinalState.STOPPED)
        cancelConfirmWatch()
        cancelForegroundStartWatch()
        fgsPromoted = false
        // v0.1.13 — STOP: 작업 세션 종료(아일랜드 상시 표시 해제) — 아래 STOP 표시(2초) 뒤 스스로 내려간다.
        clearActivitySession(SessionEndReason.STOP)
        island?.clearPersistentSession()
        sessionAlive = false
        glass?.hide()
        sweep?.cancel("stopped")
        discardPendingSweep()
        stopWindow?.hide()
        disconnectWss()
        AgentForegroundService.stop(context)
        if (ServiceLossGuard.shouldShowStoppedIsland(fromServiceLost = !notifyIsland, serviceUsable = service?.isUsable() ?: false)) {
            // 아일랜드에 STOP 표시(2초 뒤 스스로 접힘 → 창 제거)
            island?.onActionEvent(
                ActionEvent(ActionPhase.STOPPED, appLabel = "", elapsedMs = 0L, reason = StopReason.STOPPED_BY_USER)
            )
        } else {
            // 서비스 해제 경로 — 새 창 addView 금지, 남은 창만 안전 제거
            island?.hideImmediately()
        }
        // v0.1.12 — STOP 으로 꺼진 세션은 재부팅 자동 복귀 대상이 아니다.
        settingsStore.update { it.copy(agentOn = false, resumeAfterBoot = false) }
        notifyState()
    }

    // ------------------------------------------------------------ 아일랜드 미리보기 (표시 전용)
    private var islandPreviewJob: Job? = null

    /** v0.1.9 A28 — 미리보기(표시 전용)가 STOP·OFF·화면 꺼짐 뒤에 실제 표시를 덮지 않게 공통 종료에서 취소한다. */
    private fun cancelIslandPreview() {
        islandPreviewJob?.cancel()
        islandPreviewJob = null
    }

    /**
     * 디자인 탭 「미리보기 재생」 — **실제 아일랜드 오버레이**를 페어링 없이 한 번 재생한다.
     * 표시 전용: 상태기계·브리지·감사 로그·동작 실행과 무관(터치 안 함). 문구는 ActionPhrases 정본 그대로.
     * curtain: 커서 옮기는 중… → 카카오톡 누르는 중… → 완료! · 2.1초(결과 버블 + 자동 카드).
     */
    fun previewIsland(): Boolean {
        val svc = service ?: return false
        if (!svc.isUsable()) return false
        val ctrl = island ?: return false
        islandPreviewJob?.cancel()
        svc.refreshGeometry()
        val g = svc.lastGeometry ?: return false
        ctrl.ensureGeometry(g.screenW, g.cx, g.cy, g.holeD, isTablet(g), isLandscape(g))
        islandPreviewJob = scope.launch {
            ctrl.onActionEvent(ActionEvent(ActionPhase.STARTED, ActionKind.TAP, PREVIEW_APP_LABEL, "", 0L, null, "preview"))
            delay(650)
            ctrl.onActionEvent(ActionEvent(ActionPhase.ACTING, ActionKind.TAP, PREVIEW_APP_LABEL, "", 0L, null, "preview"))
            delay(950)
            ctrl.onActionEvent(ActionEvent(ActionPhase.FINISHED_OK, ActionKind.TAP, PREVIEW_APP_LABEL, "", 2100L, null, "preview"))
        }
        return true
    }

    // ------------------------------------------------------------ 시스템 수명 이벤트
    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
                Intent.ACTION_SCREEN_ON -> onScreenOn()
                Intent.ACTION_USER_PRESENT -> onUserPresent()
            }
        }
    }

    private fun registerSystemReceivers() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // v0.2.6 — Android 14+(targetSdk 35) 는 플래그 없는 동적 리시버 등록을 예외로 거부한다.
        //  이전 코드는 runCatching 으로 그 예외를 조용히 삼켜 리시버가 하나도 없는 채로 돌았고
        //  (Android 17 실기기에서 등록 리시버 0건), ACTION_SCREEN_ON/OFF·ACTION_USER_PRESENT 를
        //  받지 못해 잠금 해제 뒤에도 PAUSED_LOCKED 에 머무는 원인이 됐다.
        //  시스템 보호 브로드캐스트만 받으므로 RECEIVER_NOT_EXPORTED 로 등록한다.
        val ok = runCatching {
            context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        }.onFailure { e ->
            Log.e(TAG, "registerSystemReceivers failed: ${e.javaClass.simpleName}: ${e.message}", e)
        }.isSuccess
        if (ok) {
            Log.i(TAG, "registerSystemReceivers ok (RECEIVER_NOT_EXPORTED)")
        }
    }

    private fun isInteractive(): Boolean {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        return pm?.isInteractive ?: false
    }

    private fun isKeyguardLocked(): Boolean {
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
        return km?.isKeyguardLocked ?: false
    }

    private fun onScreenOff() {
        // v0.1.7 A01 — 화면 꺼짐도 진행 중 동작을 즉시 무효화한다(재검사 도중 캡처 콜백이 돌아와도 실행 0).
        cancelIslandPreview()
        SessionEndPolicy.abortInFlight(killSwitch)
        // v0.1.12 — 저전력 상시 대기: ARMED(대기) 중 화면이 저절로 꺼짐 → 세션(STOP 창·FGS·WSS)을 그대로 두고
        //  화면 유지 플래그만 내린다. 명령은 [handleRequest] 의 isInteractive() 검사로 4006 screen_off 거부 ·
        //  잠금·생체인증은 열지 않는다(화면이 다시 켜질 때 잠금이면 PAUSED_LOCKED 로 세션을 정리한다).
        if (StandbyPolicy.keepsSessionOnScreenOff(state)) {
            // v0.1.13 — 화면이 꺼지면 작업 세션은 끝낸다(아일랜드 내려감 · 화면 유지 해제).
            //  ON 세션(STOP 창·FGS·WSS)은 v0.1.12 처럼 유지한다.
            endSession(SessionEndReason.SCREEN_OFF, immediate = true)
            Log.i(TAG, "screen off — ARMED 저전력 대기 유지(STOP 창·FGS·WSS 유지, state=$state sessionAlive=$sessionAlive)")
            return
        }
        stateMachine.onEvent(AgentEvent.SCREEN_OFF)
        approvalGate.invalidate()
        pendingConfirmAction = null
        // v0.1.8 A12 — 화면 꺼짐으로 승인 대기 작업이 취소됨을 최종 상태로 기록한다.
        finishPendingOperation(ConfirmOperationPolicy.FinalState.CANCELLED)
        cancelConfirmWatch()
        cancelForegroundStartWatch()
        fgsPromoted = false
        clearActivitySession(SessionEndReason.SCREEN_OFF)
        sessionAlive = false
        glass?.hide()
        sweep?.cancel("screen_off")
        discardPendingSweep()
        island?.hideImmediately()
        stopWindow?.hide()
        disconnectWss()
        notifyState()
    }

    private fun onScreenOn() {
        stateMachine.onEvent(AgentEvent.SCREEN_ON)
        val locked = isKeyguardLocked()
        // v0.1.6 PA-3 — 잠금 여부를 state==ARMED 보다 먼저 본다.
        //  v0.1.5 는 ARMED 를 먼저 검사해 잠금화면에서도 resumeSession()(STOP 창 + FLAG_KEEP_SCREEN_ON + WSS)을
        //  실행하고 LOCKED 이벤트를 영원히 보내지 않았다 → 잠금화면에서 화면이 꺼지지 않고 PAUSED_LOCKED 도달 불가.
        when (ScreenOnPolicy.afterScreenOn(state, locked)) {
            ScreenOnPolicy.Action.LOCK -> {
                // v0.1.7 A01 — 잠금 전이도 진행 중 동작을 무효화.
                SessionEndPolicy.abortInFlight(killSwitch)
                stateMachine.onEvent(AgentEvent.LOCKED)
                // v0.1.12 — 저전력 대기에서 세션을 유지한 채 잠금화면을 만났다: 잠금은 즉시 세션 종료(잠금 우회 0).
                if (state == AgentState.PAUSED_LOCKED && sessionAlive) suspendSessionForLock()
            }
            ScreenOnPolicy.Action.RESUME -> if (!sessionAlive) {
                if (!resumeSession()) {
                    // v0.1.7 A02 · v0.1.8 A16 — STOP 창 부착·FGS 접수 실패: ON 롤백 + 오류 표시.
                    abortSessionToOff()
                }
            } else if (linkState != ReverseWssClient.LinkState.AUTHENTICATED) {
                // v0.1.13 — 화면이 켜졌는데 연결이 아직 인증 전이면 즉시 재연결한다(백오프 건너뜀).
                Log.i(TAG, "screen on — link=$linkState → reconnectNow")
                wss?.reconnectNow()
            }
            ScreenOnPolicy.Action.NONE -> {
                // v0.1.13 — PAUSED_LOCKED 인데 실제로는 이미 잠금이 풀렸다면(USER_PRESENT 를 놓쳤다) 잠금 대기에 갇히지 않게 복구한다.
                if (state == AgentState.PAUSED_LOCKED && !locked) {
                    Log.i(TAG, "screen on — PAUSED_LOCKED 이지만 잠금 아님 → UNLOCKED 복구")
                    onUserPresent()
                }
            }
        }
        notifyState()
    }

    private fun onUserPresent() {
        if (isKeyguardLocked()) return
        val before = state
        stateMachine.onEvent(AgentEvent.UNLOCKED)
        // v0.1.7 A08 — 잠금 대기 → ARMED 로 올라온 그 한 번에만 세션을 재개한다(중복 재연결 0).
        if (UserPresentPolicy.shouldResume(before, state) && service != null && !sessionAlive) {
            if (!resumeSession()) {
                abortSessionToOff()
            }
        }
        notifyState()
    }

    /**
     * v0.1.12 — 저전력 대기 중 화면이 켜지며 잠금화면을 만났을 때: 세션(STOP 창·WSS)을 정리한다.
     * 잠금 상태는 절대 우회하지 않는다 — 잠금 해제(USER_PRESENT)가 오면 onUserPresent 가 다시 연다.
     */
    private fun suspendSessionForLock() {
        cancelIslandPreview()
        clearActivitySession(SessionEndReason.LOCKED)
        glass?.hide()
        sweep?.cancel("locked")
        discardPendingSweep()
        island?.hideImmediately()
        stopWindow?.hide()
        disconnectWss()
        sessionAlive = false
        Log.i(TAG, "lock screen — 잠금 대기로 세션 정리(PAUSED_LOCKED)")
    }

    // ------------------------------------------------------------ v0.1.12 재부팅 자동 복귀(BOOT_COMPLETED)
    /**
     * v0.1.12 — `BootReceiver` 가 BOOT_COMPLETED 에서 호출한다.
     *  · 사용자가 ON 으로 켜 둔 의도(resumeAfterBoot=true) · 페어링 자격 · 상태 OFF 일 때만 복귀한다.
     *  · 접근성 서비스가 아직 안 붙었으면 [pendingBootRestore] 로 보관하고 [onAccessibilityConnected] 에서 이어 간다.
     *  · 잠금/생체인증은 절대 우회하지 않는다: 잠금화면이면 PAUSED_LOCKED 로 두고 잠금 해제 전까지 세션을 열지 않는다.
     */
    fun onBootCompleted(): Boolean {
        val s = settingsStore.get()
        if (!BootRestorePolicy.shouldRestore(s.resumeAfterBoot, isPaired(), state)) {
            pendingBootRestore = false
            return false
        }
        val svc = service
        if (svc == null || !svc.isUsable()) {
            pendingBootRestore = true
            Log.i(TAG, "boot restore deferred — accessibility service not connected yet")
            return false
        }
        pendingBootRestore = false
        return restoreStandbySession(svc)
    }

    /** 서비스 재연결 시점에 자동 복귀 조건을 다시 본다(BOOT_COMPLETED 보류분 포함). */
    private fun autoRestoreIfWanted(): Boolean {
        val s = settingsStore.get()
        if (!BootRestorePolicy.shouldRestore(s.resumeAfterBoot, isPaired(), state)) return false
        val svc = service ?: return false
        if (!svc.isUsable()) return false
        pendingBootRestore = false
        return restoreStandbySession(svc)
    }

    /**
     * v0.1.12 — 저전력 대기 복귀: 폰 ON 스위치와 같은 재무장 경로(PHONE_TURN_ON) 후,
     * 잠금·화면 꺼짐이 아닐 때만 세션(STOP 창·FGS·WSS)을 연다. 복귀 직후는 active window 없음 = 저전력 대기.
     */
    private fun restoreStandbySession(svc: AgentAccessibilityService): Boolean {
        killSwitch.rearm(onPhoneSwitch = true)
        stateMachine.onEvent(BootRestorePolicy.RESTORE_EVENT)
        settingsStore.update { it.copy(agentOn = true, resumeAfterBoot = true) }
        stateMachine.markActivity()
        // 실제 기기 상태와 상태기계를 맞춘다 — 잠금이면 PAUSED_LOCKED, 화면 꺼짐이면 ARMED_SCREEN_OFF 로 두고 세션은 열지 않는다.
        if (isKeyguardLocked()) stateMachine.onEvent(AgentEvent.LOCKED)
        if (!isInteractive()) stateMachine.onEvent(AgentEvent.SCREEN_OFF)
        clearActivitySession(SessionEndReason.OFF)
        if (BootRestorePolicy.mayResumeSession(state) && !sessionAlive) {
            if (!resumeSession(svc)) {
                abortSessionToOff()
                return false
            }
        }
        Log.i(TAG, "boot restore → state=$state (저전력 대기 복귀, 잠금 우회 0)")
        notifyState()
        return true
    }

    // ------------------------------------------------------------ 페어링·설정·테마
    /**
     * v0.1.8 A15 — 완전한 후보 레코드를 만들고 검증(암호화 왕복 확인)한 뒤 **단일 레코드로 원자 저장**한다.
     * 저장 실패 시 이전 페어링·설정은 그대로 남고 [PairingValidation.SAVE_FAILED] 를 돌려준다(재시도 가능).
     */
    fun pairFromQr(uriText: String, nowSec: Long = System.currentTimeMillis() / 1000L): PairingValidation {
        val payload = PairingPayload.parse(uriText) ?: return PairingValidation.BAD_FINGERPRINT
        val validation = payload.validate(nowSec)
        if (validation != PairingValidation.OK) return validation
        val token = AuthGate.newTokenHex()
        val code = payload.code.trim().uppercase()
        // 후보 암호문 — 실패는 예외가 아니라 저장 실패로 돌려준다(UI 예외 전파 0).
        val tokenEnc = runCatching { tokenVault.encryptToBase64(token) }.getOrNull() ?: return PairingValidation.SAVE_FAILED
        val codeEnc = runCatching { tokenVault.encryptToBase64(code) }.getOrNull() ?: return PairingValidation.SAVE_FAILED
        if (tokenVault.decryptFromBase64(tokenEnc) != token || tokenVault.decryptFromBase64(codeEnc) != code) {
            return PairingValidation.SAVE_FAILED
        }
        val candidate = PairingCommitPolicy.candidate(
            current = settingsStore.get(),
            host = payload.host,
            port = payload.port,
            fingerprintSha256 = payload.fingerprintSha256,
            tokenEnc = tokenEnc,
            pendingCodeEnc = codeEnc,
            pendingCodeExpSec = payload.expiresAtSec,
        )
        if (!PairingCommitPolicy.isComplete(candidate)) return PairingValidation.SAVE_FAILED
        if (settingsStore.save(candidate)) {
            publishUi()
            return PairingValidation.OK
        }
        return PairingValidation.SAVE_FAILED
    }

    /** 수동 코드 입력 대체(카메라 권한 거부 시): "host:port:fp:code" 형식. */
    fun pairManual(host: String, port: Int, fingerprint: String, code: String, nowSec: Long = System.currentTimeMillis() / 1000L): PairingValidation {
        val payload = PairingPayload(1, host.trim(), port, fingerprint.trim().lowercase(), code.trim(), nowSec + Guardrails.PAIR_CODE_TTL_SECONDS)
        val uri = payload.encode()
        return pairFromQr(uri, nowSec)
    }

    private fun legacyPairingPrefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * v0.1.8 A15 — v0.1.7 이하의 분리 저장(토큰·코드·인증 플래그 prefs)을 설정 레코드 하나로 옮긴다.
     * 기록 저장이 성공했을 때만 옛 키를 지운다.
     */
    private fun migrateLegacyPairing() {
        val prefs = legacyPairingPrefs()
        val legacyToken = prefs.getString(KEY_PAIR_TOKEN, null) ?: return
        val current = settingsStore.get()
        if (current.pairTokenEnc.isNotEmpty()) {
            prefs.edit().clear().apply()
            return
        }
        val candidate = current.copy(
            pairTokenEnc = legacyToken,
            pendingPairCodeEnc = prefs.getString(KEY_PAIR_CODE, null) ?: "",
            pendingPairCodeExp = prefs.getLong(KEY_PAIR_CODE_EXP, 0L),
            pairVerified = prefs.getBoolean(KEY_PAIR_VERIFIED, false),
        )
        if (settingsStore.save(candidate)) prefs.edit().clear().apply()
    }

    fun loadPairToken(): String? {
        val enc = settingsStore.get().pairTokenEnc
        if (enc.isEmpty()) return null
        return tokenVault.decryptFromBase64(enc)
    }

    /** 유효한(만료 전) 1회용 페어 코드만 돌려준다. 만료됐으면 지우고 null. */
    fun loadPendingPairCode(nowSec: Long = System.currentTimeMillis() / 1000L): String? {
        val s = settingsStore.get()
        if (s.pendingPairCodeEnc.isEmpty()) return null
        // v0.1.9 A37 — 만료 경계는 PairingExpiryPolicy 하나로 통일(now >= exp = 만료).
        if (PairingExpiryPolicy.isExpired(nowSec, s.pendingPairCodeExp)) {
            clearPendingPairCode()
            return null
        }
        return tokenVault.decryptFromBase64(s.pendingPairCodeEnc)?.takeIf { it.isNotBlank() }
    }

    private fun clearPendingPairCode() {
        settingsStore.update { it.copy(pendingPairCodeEnc = "", pendingPairCodeExp = 0L) }
    }

    fun isPaired(): Boolean = !settingsStore.get().pinnedSha256.isEmpty() && loadPairToken() != null

    /** v0.1.7 A14 — 서버 hello 인증까지 통과했는가(폰 로컬 저장만으로 「완료」라 하지 않는다). */
    fun isPairVerified(): Boolean = settingsStore.get().pairVerified

    private fun setPairVerified(verified: Boolean) {
        settingsStore.update { it.copy(pairVerified = verified) }
        publishUi()
    }

    /** 만료 전 1회용 페어 코드가 아직 남아 있는가(상태 표시 전용 — 지우지 않는다). */
    private fun hasValidPendingPairCode(nowSec: Long): Boolean {
        val s = settingsStore.get()
        return s.pendingPairCodeEnc.isNotEmpty() && PairingExpiryPolicy.isValid(nowSec, s.pendingPairCodeExp)
    }

    /** v0.1.7 A14 — 페어링 진행 상태: 미완료 · 등록 대기 · 인증 완료 · 재발급 필요. */
    fun pairingStatus(nowSec: Long = System.currentTimeMillis() / 1000L): PairingState =
        PairingStatusPolicy.resolve(
            hasCredentials = isPaired(),
            verified = isPairVerified(),
            pendingCodeValid = hasValidPendingPairCode(nowSec),
        )

    /**
     * v0.1.5 — 페어링 해제(초기화). QA 브리지·서버 교체 시 앱 데이터 삭제 없이 다시 페어링할 수 있게 한다.
     *  · 지문 고정(pinnedSha256) · 페어 토큰(Keystore 암호화) · 1회용 페어 코드 삭제
     *  · 브리지 호스트·포트는 기본값으로 원복 · 진행 중 ON 세션이 있으면 먼저 OFF
     *  · 허용 앱·테마·설정 등 나머지 앱 데이터는 그대로 둔다.
     */
    fun unpair() {
        // v0.1.6 PA-5 — 페어링 해제도 진행 중 동작 세대를 무효화한다(리드타임 도중 해제돼도 제스처 0).
        SessionEndPolicy.invalidateInFlight(killSwitch)
        if (state != AgentState.OFF) {
            stateMachine.onEvent(AgentEvent.PHONE_TURN_OFF)
            teardownSession()
        }
        islandPreviewJob?.cancel()
        islandPreviewJob = null
        wss?.shutdown()
        wss = null
        wssConfigKey = null
        lastWssStateEpoch = -1L
        // v0.1.8 A15 — v0.1.7 이하 잔여 키 정리 + 설정 레코드 하나에서 페어링 필드만 지운다(나머지 설정 보존).
        legacyPairingPrefs().edit().clear().apply()
        settingsStore.save(PairingCommitPolicy.cleared(settingsStore.get()))
        Log.i(TAG, "unpair — 페어링 해제 완료(지문·토큰·페어코드 삭제)")
        notifyState()
    }

    fun updateTheme(theme: ThemeModel) {
        themeRepository.save(theme.clamped())
        // v0.1.4: 이전에는 updateScreenGeometry(0, 0, 0, -1) 로 「no-op」을 시도했지만
        // 기하가 있는 아일랜드 뷰에서는 screenW=0 으로 덮어써 다음 알약이 왼쪽 끝에 그려졌다.
        island?.refreshConfig()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settingsStore.update(transform)
    }

    // ------------------------------------------------------------ CONFIRM (폰 생체/기기 인증)
    /** CONFIRM 대기 항목 — UI 가 BiometricPrompt 를 띄우기 전에 대상·제목을 보여 준다. */
    fun pendingConfirm(): com.chunbong.phoneagent.security.ConfirmChallenge? = approvalGate.current()

    /**
     * BiometricPrompt/기기 자격증명 성공 직후 UI 가 호출. 일치하면 PREVIEW 부터 다시 시작.
     *
     * v0.1.6 PA-1·PA-2:
     *  · 화면 지문은 [ConfirmScreenPolicy] 로 계산해 자기 앱(승인 UI)·시스템 대화상자(생체 인증 시트) 전환을
     *    불일치로 보지 않는다 — 잠금 전이·화면 꺼짐·다른 앱 전환만 불일치다.
     *  · 실패(`!ok` — 인증 거부·만료·지문 불일치·잠금)는 상태 고착이 아니라 `CONFIRM_RESOLVED` → ARMED 복구다.
     */
    fun approveConfirm(deviceAuthPassed: Boolean): Boolean {
        val challenge = approvalGate.current()
        if (challenge == null) {
            // 이미 만료·소진된 뒤 늦게 온 승인 콜백 — CONFIRM 에 머물지 않는다.
            resolveConfirmToArmed(closeIsland = true, finalState = ConfirmOperationPolicy.FinalState.EXPIRED)
            return false
        }
        val fingerprint = currentScreenFingerprint()
        val matches = ConfirmScreenPolicy.matchesAtApproval(
            requestedFingerprint = challenge.screenFingerprint,
            currentFingerprint = fingerprint,
            targetPackage = challenge.targetPackage,
            keyguardLocked = isKeyguardLocked(),
            screenInteractive = isInteractive(),
            ownPackage = context.packageName,
        )
        val ok = approvalGate.approveOnDevice(
            id = challenge.id,
            // 불일치·잠금·화면 꺼짐이면 절대 같은 값이 될 수 없는 센티널을 넘겨 게이트가 거부·폐기하게 한다.
            currentScreenFingerprint = if (matches) fingerprint else APPROVAL_FINGERPRINT_MISMATCH,
            deviceAuthPassed = deviceAuthPassed,
        )
        cancelConfirmWatch()
        if (!ok) {
            // 거부 말풍선은 잠시 보여 주고(기존 동작), 상태는 ARMED 로 안전 복구한다(v0.1.6 PA-1·PA-2).
            island?.onActionEvent(ActionEvent(ActionPhase.NOT_ALLOWED, elapsedMs = 0L, reason = StopReason.CONFIRM_NEEDED))
            resolveConfirmToArmed(closeIsland = false, finalState = ConfirmOperationPolicy.FinalState.REJECTED)
            return false
        }
        stateMachine.onEvent(AgentEvent.CONFIRM_RESOLVED)
        island?.finishConfirm()
        // v0.1.12 → v0.1.13 — 승인 직후 실행이 활성 세션 안에서 이어지게 유휴 마감을 연장한다.
        extendSession()
        val action = pendingConfirmAction
        pendingConfirmAction = null
        // v0.1.8 A12 — 작업을 꺼낸다. 최종 결과는 operation_id 응답(state=executed 또는 거부·취소·만료 상태)으로 보낸다.
        val op = pendingConfirmOperation
        pendingConfirmOperation = null
        if (action != null && op != null) {
            scope.launch {
                // v0.1.7 A13 — 승인 뒤 실행 경로도 일반 경로(handleFrame)와 같은 예외 복구로 감싼다.
                val resp = try {
                    runExternalAction(action)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "approved action failed", t)
                    recoverAfterInternalError()
                    Protocol.error(action.commandId, Protocol.Errors.INTERNAL_ERROR, "internal_error")
                }
                deliverApprovedOutcome(op, resp)
            }
        } else if (op != null) {
            sendOperationFinal(op, ConfirmOperationPolicy.FinalState.CANCELLED, false, false, "", "")
        }
        notifyState()
        return true
    }

    /** v0.1.8 A12 — 승인 뒤 실행 결과를 operation_id 응답의 최종 상태로 확정한다. */
    private fun deliverApprovedOutcome(op: PendingConfirmOp, resp: RpcResponse?) {
        if (resp == null) {
            sendOperationFinal(op, ConfirmOperationPolicy.FinalState.FAILED, false, false, "", "not_executed")
            return
        }
        val result = resp.result
        if (result != null) {
            val ok = (result["ok"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            val verified = (result["verified"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            val evidence = (result["evidence"] as? JsonPrimitive)?.content ?: ""
            val error = (result["error"] as? JsonPrimitive)?.content ?: ""
            val state = when {
                ok -> ConfirmOperationPolicy.FinalState.EXECUTED
                error == StopReason.STOPPED_BY_USER.key || error == "stopped" -> ConfirmOperationPolicy.FinalState.STOPPED
                else -> ConfirmOperationPolicy.FinalState.FAILED
            }
            sendOperationFinal(op, state, ok, verified, evidence, error)
        } else {
            val err = resp.error
            val state = if (err?.code == Protocol.Errors.STOPPED) ConfirmOperationPolicy.FinalState.STOPPED else ConfirmOperationPolicy.FinalState.FAILED
            sendOperationFinal(op, state, false, false, "", err?.message ?: "failed")
        }
    }

    fun cancelConfirm() {
        resolveConfirmToArmed(closeIsland = true, finalState = ConfirmOperationPolicy.FinalState.CANCELLED)
    }

    /**
     * v0.1.6 PA-1 — CONFIRM → ARMED 안전 복구(취소·만료·승인 실패 공통).
     * 대기 항목 폐기 + 감시 취소 + (closeIsland) 아일랜드 정리 + CONFIRM 이면 CONFIRM_RESOLVED + notifyState()
     * (notifyState → applyKeepScreenOn 로 화면 유지 플래그도 상태에 맞춰진다).
     * v0.1.8 A12 — 승인 대기 작업도 [finalState] 로 확정해 operation_id 응답을 보낸다.
     */
    private fun resolveConfirmToArmed(
        closeIsland: Boolean,
        finalState: ConfirmOperationPolicy.FinalState? = ConfirmOperationPolicy.FinalState.CANCELLED,
    ) {
        cancelConfirmWatch()
        approvalGate.invalidate()
        pendingConfirmAction = null
        if (finalState != null) finishPendingOperation(finalState)
        if (closeIsland) island?.finishConfirm()
        if (state == AgentState.CONFIRM) {
            stateMachine.onEvent(AgentEvent.CONFIRM_RESOLVED)
            // v0.1.13 — CONFIRM 이 풀렸다: 진행 중인 작업 세션의 유휴 타이머를 다시 건다(만료됐으면 곧 내려간다).
            if (activitySession.active) scheduleSessionTimer()
            notifyState()
        }
    }

    /**
     * v0.1.6 PA-1 — CONFIRM 만료 감시(60초 + 여유). 깨어난 시점에 아직 CONFIRM 이고 승인 항목이
     * 만료·소진됐으면 CONFIRM_RESOLVED → ARMED 로 풀어 준다(무기한 고착·FLAG_KEEP_SCREEN_ON 유지 방지).
     * v0.1.8 A12 — 만료도 작업의 최종 상태(expired)로 기록한다.
     */
    private fun armConfirmWatch(ttlMs: Long = Guardrails.CONFIRM_TTL_MS) {
        cancelConfirmWatch()
        confirmWatchJob = scope.launch {
            delay(ConfirmWatchPolicy.watchDelayMs(ttlMs))
            if (ConfirmWatchPolicy.shouldResolveOnTimeout(state, approvalGate.isPending())) {
                Log.i(TAG, "confirm watch — TTL 만료로 CONFIRM → ARMED 복구")
                resolveConfirmToArmed(closeIsland = true, finalState = ConfirmOperationPolicy.FinalState.EXPIRED)
            }
        }
    }

    /**
     * v0.1.6 PA-2 — 승인 지문. 자기 앱(승인 UI)·시스템 대화상자 패키지는 제외하고
     * 대상 화면(비무시 앱 창 집합 + 그중 전경 패키지)만 남긴다.
     */
    private fun currentScreenFingerprint(): String {
        val svc = service ?: return ""
        val fg = svc.foregroundPackage
        val wins = runCatching { svc.appWindowPackages }.getOrNull().orEmpty()
        return ConfirmScreenPolicy.fingerprint(
            foregroundPackage = fg,
            windowPackages = wins,
            ownPackage = context.packageName,
        )
    }

    // ------------------------------------------------------------ 원격 프레임 처리
    /** v0.1.8 A09 — 수신 프레임에 실려 온 연결 세대(epoch). 이 세대가 아니면 처리·응답하지 않는다. */
    private suspend fun handleFrame(epoch: Long, text: String) {
        // 재연결 전 옛 연결에서 받은 요청 — 새 연결로 결과를 섞지 않는다.
        if (!isCurrentEpoch(epoch)) return
        val request = when (val parsed = Protocol.parseRequestDetailed(text)) {
            is Protocol.RequestParse.Ok -> parsed.request
            is Protocol.RequestParse.Error -> {
                // 모르는 메서드·깨진 프레임도 조용히 버리지 않고 JSON-RPC 오류로 답한다(v0.1.4).
                if (parsed.id != null) {
                    reply(epoch, Protocol.error(parsed.id, parsed.code, parsed.message))
                }
                return
            }
        }
        // 브리지 봉투 리플레이 가드 — _seq(엄격 증가) · _command_id(중복 금지) · _expires_at_ms(만료 거부).
        // v0.1.4: ReplayGuard 가 수신 경로에서 한 번도 쓰이지 않아 만료·중복 명령이 그대로 실행되던 것을 막는다.
        val replay = BridgeReplayFieldsParser.parse(request.params)
        if (replay == null || !replayGuard.accept(replay.seq, replay.commandId, replay.expiresAtMs, System.currentTimeMillis())) {
            reply(epoch, Protocol.error(request.id, Protocol.Errors.REPLAY_REJECTED, "replay_rejected"))
            return
        }
        if (request.method == "stop") {
            // STOP 최우선: 원격 ack 를 먼저 큐에 넣고(소켓이 닫히기 전에 순서대로 전송됨) 즉시 중단한다.
            val ack = Protocol.ok(request.id, Protocol.result(true, verified = true, evidence = "stopped"))
            reply(epoch, ack)
            stopAll()
            return
        }
        // Main 큐에서 기다리는 사이 재연결이 일어났을 수 있다 — 실행 직전 세대를 다시 확인한다.
        if (!isCurrentEpoch(epoch)) return
        val response = runCatching { handleRequest(request, epoch) }.getOrElse { t ->
            Log.w(TAG, "request failed", t)
            recoverAfterInternalError()
            Protocol.error(request.id, Protocol.Errors.INTERNAL_ERROR, "internal_error")
        }
        // v0.2.4 PR-2 (X30) — 응답을 돌려주기 직전 잠금·소유권(연결 세대)·세션을 재확인한다. 철회면 내용을 버리고 종료 코드만.
        val gated = terminateReplyIfRevoked(request, epoch, response)
        // 응답은 요청이 온 세대의 연결로만 — 세대가 바뀌었으면 버린다(결과 불명).
        reply(epoch, gated)
        // v0.1.13 — 명령 완료: 세션 유휴 마감을 완료 시각으로 연장하고 아일랜드를 대기 문구(또는 오류)로 돌린다.
        if (ActivitySessionPolicy.isSessionCommand(request.method)) completeCommandSession(request.method, gated)
    }

    /**
     * 요청 처리 중 예상 밖 예외(오버레이 addView 실패 등)가 나면 상태기계가 PREVIEW/ACTING/VERIFYING/CONFIRM 에
     * 갇혀 이후 명령이 전부 busy 로 거부되는 일이 생긴다 → 진행 세대만 무효화하고 BLOCKED 로 ARMED 복귀한다.
     * STOP(KillSwitch.stopped)은 세우지 않는다 — 일시적 오류로 폰 재무장을 요구하지 않기 위해서다.
     */
    private fun recoverAfterInternalError() {
        killSwitch.cancelRunning()
        approvalGate.invalidate()
        pendingConfirmAction = null
        finishPendingOperation(ConfirmOperationPolicy.FinalState.FAILED)
        cancelConfirmWatch()
        stateMachine.onEvent(AgentEvent.BLOCKED)
        glass?.hide()
        sweep?.cancel("error")
        discardPendingSweep()
        // v0.1.13 — 내부 오류로 아일랜드를 강제로 내렸다: 작업 세션도 끝낸다(좀비 상시 표시 0).
        clearActivitySession(SessionEndReason.ERROR)
        island?.hideImmediately()
        notifyState()
    }

    private suspend fun handleRequest(req: RpcRequest, epoch: Long): RpcResponse {
        val id = req.id
        if (req.method == "stop") {
            stopAll()
            return Protocol.ok(id, Protocol.run { Protocol.result(true, verified = true, evidence = "stopped") })
        }
        if (req.method == "status") {
            // v0.1.6 PA-6 — 상태 조회도 관찰 활동으로 집계(관찰 중 자동 OFF 방지).
            if (ObservationActivity.countsAsActivity(req.method)) stateMachine.markActivity()
            return Protocol.ok(id, statusJson())
        }
        if (req.method == "session_status") {
            // v0.1.13 — 세션 상태 조회(세션을 시작·연장하지 않는다 · 깨우지 않음).
            return Protocol.ok(id, sessionJson())
        }
        if (req.method == "stream_state") {
            // v0.2.0 — 이벤트 스트림 구독 상태 조회(세션을 시작·연장하지 않는다 · 깨우지 않음).
            return Protocol.ok(id, streamJson(service))
        }
        // 상태 게이트
        when (state) {
            AgentState.ARMED -> Unit
            AgentState.PREVIEW, AgentState.ACTING, AgentState.VERIFYING ->
                return Protocol.error(id, Protocol.Errors.RATE_LIMITED, "busy")

            AgentState.CONFIRM -> return Protocol.error(id, Protocol.Errors.CONFIRM_ACTIVE, StopReason.CONFIRM_ACTIVE.key)
            AgentState.ARMED_SCREEN_OFF -> return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)
            AgentState.PAUSED_LOCKED -> return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)
            AgentState.STOPPED -> return Protocol.error(id, Protocol.Errors.STOPPED, StopReason.STOPPED_BY_USER.key)
            AgentState.OFF -> return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, "agent_off")
        }
        val svc = service ?: return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, "service_not_connected")
        if (!isInteractive()) return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)
        if (isKeyguardLocked()) return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)

        // v0.1.13 — 세션 종료 요청(session_end): 아일랜드를 즉시 내리고 session 스냅샷을 돌려준다.
        if (req.method == "session_end") {
            endSession(SessionEndReason.SESSION_END, immediate = true)
            return Protocol.ok(id, sessionJson())
        }
        // v0.2.4 PR-1 — session_start 확장 파라미터 계약(§3.1): 위반은 `-32602 invalid_params` · 세션을 시작하지 않는다.
        if (req.method == "session_start" && V024Contract.parseSessionStart(req.params) is V024Contract.SessionStartParse.Invalid) {
            return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "invalid_params")
        }
        // v0.2.4 PR-2 (X25 후반) — 잠금 상태 시작 차단: 잠금·화면 꺼짐이면 세션을 시작하지 않는다(epoch 시작 0).
        if (req.method == "session_start") {
            when (V024GuardPolicy.sessionStartBlockCode(locked = isKeyguardLocked(), interactive = isInteractive())) {
                V024GuardPolicy.CODE_LOCKED -> return Protocol.error(id, Protocol.Errors.LOCKED, StopReason.LOCKED.key)
                V024GuardPolicy.CODE_SCREEN_OFF -> return Protocol.error(id, Protocol.Errors.SCREEN_OFF, StopReason.SCREEN_OFF.key)
            }
        }
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP: 승인된 open_app 1회 외 UI 조작 금지(bootstrap_violation).
        bootstrapCommandGuardResponse(id, req, svc)?.let { return it }
        // v0.2.4 PR-2 — 명령 준비 직전 전경·창·문서 세대 검사(이탈 확정 뒤 추가 UI 명령 0 · 복귀 유예 0).
        foregroundCommandGuardResponse(id, req.method, svc)?.let { return it }
        // v0.1.13 — 실제 명령이 실행되는 순간 세션 자동 시작(또는 연장) + 아일랜드에 이 동작 한 줄 표시.
        //  status·hello·stop·session_status 는 시작·연장하지 않는다(ActivitySessionPolicy.NON_SESSION_METHODS).
        // v0.2.0 — stream_state·stream_stop 도 세션을 열지 않는다(스트림 해제가 새 세션을 만드는 역전 방지).
        if (StandbyPolicy.shouldWake(req.method) && ActivitySessionPolicy.isSessionCommand(req.method)) beginCommandSession(req, svc)

        // v0.1.6 PA-6 — tree·screenshot 조회도 관찰 활동으로 집계(관찰 중 자동 OFF 방지).
        if (ObservationActivity.countsAsActivity(req.method)) stateMachine.markActivity()
        return dispatchCommand(req, svc, confirmed = false, epoch = epoch)
    }

    private suspend fun dispatchCommand(req: RpcRequest, svc: AgentAccessibilityService, confirmed: Boolean, epoch: Long): RpcResponse {
        val id = req.id
        val params = req.params
        val method = req.method
        val t0 = SystemClock.uptimeMillis()
        return when (req.method) {
            // v0.2.0 (B-1) — session_start 분기가 없어 -32601(method_not_found) → 아일랜드 「오류 · 모르는 명령」 3초가 떴다.
            "session_start" -> Protocol.ok(id, sessionJson())

            // v0.2.0 — AccessibilityEvent 스트림(변화 diff) 구독 시작/해제. 구독 없으면 비용 0.
            "stream_start" -> {
                svc.startStream(StreamConfig.fromParams(params))
                Protocol.ok(id, streamJson(svc, "stream_start"))
            }

            "stream_stop" -> {
                svc.stopStream()
                Protocol.ok(id, streamJson(svc, "stream_stop"))
            }

            // v0.2.5 — 고속·정밀: 연속 실행(batch) · 폰 내부 이벤트 기반 대기(wait_for_text · wait_idle).
            "batch" -> handleBatch(id, svc, params, epoch, t0)
            "wait_for_text" -> handleWaitForText(id, svc, params, epoch, t0)
            "wait_idle" -> handleWaitIdle(id, svc, params, epoch, t0)

            "tree" -> handleTree(id, svc, params, t0)

            "screenshot" -> handleScreenshot(id, svc, params, t0)

            "tap" -> {
                val action = buildAction(id, ActionKind.TAP, params) ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                executePrepared(id, svc, buildPrepared(id, ActionKind.TAP, action.first, action.second, params), confirmed, method, epoch, t0)
            }

            // v0.2.4 PR-3 — 확장 파라미터(prefer·exact·exclude·fresh·expected_rev·desc)가 있으면 actionable 우선 정책, 없으면 구형(v0.2.3) 경로.
            "tap_node" -> handleTapNode(id, svc, params, confirmed, epoch, t0)

            "long_press" -> {
                val action = buildAction(id, ActionKind.LONG_PRESS, params) ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                val duration = num(params, "duration_ms")?.toLong() ?: 600L
                executePrepared(id, svc, buildPrepared(id, ActionKind.LONG_PRESS, action.first, action.second, params, durationMs = duration), confirmed, method, epoch, t0)
            }

            "swipe" -> {
                val x = num(params, "x")?.toInt() ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                val y = num(params, "y")?.toInt() ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                val x2 = num(params, "x2")?.toInt() ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                val y2 = num(params, "y2")?.toInt() ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_coordinates")
                val duration = num(params, "duration_ms")?.toLong() ?: 300L
                executePrepared(id, svc, buildPrepared(id, ActionKind.SWIPE, x, y, params, x2 = x2, y2 = y2, durationMs = duration), confirmed, method, epoch, t0)
            }

            "type_text" -> {
                val text = str(params, "text") ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "missing_text")
                // v0.2.4 PR-3 — 대상 지정 입력(확장 파라미터가 하나라도 있으면) vs 구형(v0.2.3) 포커스 입력.
                if (V024TargetPolicy.isTargetedTypeRequest(params)) {
                    handleTargetedTypeText(id, svc, params, text, confirmed, epoch, t0)
                } else {
                    executePrepared(id, svc, buildPrepared(id, ActionKind.TYPE_TEXT, 0, 0, params, text = text), confirmed, method, epoch, t0)
                }
            }

            "key" -> {
                val key = str(params, "key")?.lowercase() ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "missing_key")
                // v0.2.4 PR-3 — `key enter`: 검색 전용 IME 제출(X14 복합 필드 차단 · 가격·작성 칸 submit_not_allowed).
                if (key == "enter") return handleKeyEnter(id, svc, params, confirmed, epoch, t0)
                val kind = when (key) {
                    "back" -> ActionKind.KEY_BACK
                    "home" -> ActionKind.KEY_HOME
                    "recents" -> ActionKind.KEY_RECENTS
                    else -> return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "bad_key")
                }
                executePrepared(id, svc, buildPrepared(id, kind, 0, 0, params), confirmed, method, epoch, t0)
            }

            "open_app" -> {
                val pkg = str(params, "package") ?: return Protocol.error(id, Protocol.Errors.INVALID_PARAMS, "missing_package")
                // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 승인 open_app 1회: 실행 시작 시 opened 로 표시한다(2회째·다른 패키지는 bootstrapCommandGuardResponse 가 거절).
                if (bootstrapGate.isBootstrapping()) bootstrapGate.noteOpenApp(pkg)
                executePrepared(id, svc, buildPrepared(id, ActionKind.OPEN_APP, 0, 0, params, openAppPackage = pkg), confirmed, method, epoch, t0)
            }

            else -> Protocol.error(id, Protocol.Errors.METHOD_NOT_FOUND, "method_not_found")
        }
    }

    /**
     * v0.2.0 — `tree`(4종 하이브리드의 기본 읽기 · 초경량 의미 트리).
     *  · `t`(텍스트 · 데이터 모양 `[redacted:<kind>]` 마스킹 · 비밀번호 필드 텍스트 제외) · `d`(설명) · `f`(플래그 비트) · `id` · 최대 200노드.
     *  · L1 — 산문·액션 라벨의 민감 단어는 차단하지 않고 노드 `kw` 라벨 + `keyword_guard{tier:L1}` 메타로만 표시한다.
     *  · app-map 캐시 힌트(params `hint`/`app_map_hint` 또는 폰 캐시)를 대조해 `app_map:{screen, matched, missing, complete}` 를 붙인다.
     *  · hybrid — 트리로 텍스트를 못 읽는 예외 화면(WebView·Canvas 등)이면 `needs_screenshot:true` 로 알리고 `read_mode` 를 밝힌다.
     */
    private fun handleTree(id: String, svc: AgentAccessibilityService, params: JsonObject?, t0: Long): RpcResponse {
        // v0.2.4 PR-2 — 직렬화 전 전경 재검사(이탈 확정·이탈 시 노드 직렬화 0 · FOREGROUND_ESCAPED).
        foregroundAbortResponse(id, svc, "tree")?.let { return it }
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 비내용 관찰: 대상 앱 확인 전 런처·타 앱 노드는 직렬화하지 않는다(내용 0).
        if (bootstrapGate.isBootstrapping()) return bootstrapTreeResponse(id, svc, t0)
        val hintObj = (params?.get("hint") as? JsonObject) ?: (params?.get("app_map_hint") as? JsonObject)
        val parsedHint = HybridReadPolicy.parseHint(hintObj)
        // v0.2.1 (F4) — 받은 힌트는 자기 패키지 키로만 캐시한다(다른 앱 화면에 붙지 않는다).
        if (parsedHint != null) appMapCache.put(parsedHint)
        // v0.2.2 (N-3) — 앱 전환 직후 브리지 ui_pkg 가 스테일이어도, 함께 온 전체 힌트 카탈로그(app_map_hints)로
        //  캐시를 채워 실제 전경 패키지의 힌트를 첫 tree 에서 바로 고른다.
        HybridReadPolicy.parseHintCatalog(params?.get("app_map_hints") as? JsonArray).forEach { appMapCache.put(it) }
        // v0.2.0 — 스냅샷 1개 공유: 읽기 → 가드 → 스캔 → 요약.
        val tree = svc.readSemanticTree(fresh = true)
        noteTargetObservation(tree, svc)
        val ctx = collectContext(svc, GuardedAction.TREE, tree = tree)
        when (val decision = guard().decide(ctx)) {
            is GuardDecision.Denied -> return deniedResponse(id, decision)
            is GuardDecision.NeedsConfirm -> return deniedResponse(id, GuardDecision.Denied(decision.reason, null, decision.detail))
            GuardDecision.Allowed -> Unit
        }
        val scan = guard().keywordScan(ctx)
        val labels = scan.hits.groupBy { it.nodeIndex }.toSortedMap().mapValues { it.value.first().category.key }
        // v0.2.4 PR-2 — 직렬화 직전 재검사(그 사이 전경 이탈·복수 창 모호성 → 노드 직렬화 0 · FOREGROUND_ESCAPED/ambiguous_window).
        val windows = svc.windowSnapshot()
        foregroundAbortResponse(id, svc, "tree", windows)?.let { return it }
        windowAmbiguityResponse(id, windows)?.let { return it }
        val docNodes = docNodesOf(tree)
        val docGen = V024GuardPolicy.docGeneration(docNodes)
        foregroundGuard.bindDocGenerationIfNeeded(docGen)
        // v0.2.1 (F4) — **전경 패키지 대조 필수**: 브리지가 보낸 스테일 힌트(예: 당근)가 다른 앱(픽클·카톡) 화면에 붙지 않는다.
        val foreground = svc.foregroundPackage?.takeIf { it.isNotBlank() } ?: tree.rootPackage
        val hint = HybridReadPolicy.resolveHint(parsedHint, appMapCache.get(foreground), foreground)
        val match = HybridReadPolicy.bestMatch(hint, tree.nodes.flatMap { listOf(it.text, it.contentDescription) }, foreground)
        val sem = svc.lastSemantic()
        val needsShot = HybridReadPolicy.needsScreenshot(sem?.textNodeCount ?: 0, sem?.nodes?.size ?: tree.nodes.size)
        val readMode = HybridReadPolicy.chooseMode(svc.streamConfig != null, match != null, needsShot)
        val meta = observationMetaJson(svc, windows, docGen)
        val result = buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive("tree"))
            put("nodes", JsonPrimitive(SemanticTreePolicy.summaryJson(tree.nodes, redacted = emptySet(), includeText = true, labels = labels)))
            put("truncated", JsonPrimitive(tree.truncated))
            put("count", JsonPrimitive(tree.nodes.size))
            put("text_nodes", JsonPrimitive(sem?.textNodeCount ?: 0))
            put("rev", JsonPrimitive(svc.currentRev()))
            put("package", JsonPrimitive(foreground))
            put("needs_screenshot", JsonPrimitive(needsShot))
            put("read_mode", JsonPrimitive(readMode.key))
            match?.let { put("app_map", it.toJson()) }
            if (scan.matched) put("keyword_guard", scan.toGuardJson("tree", tier = "L1"))
            // v0.2.4 PR-2 — 관찰 메타(X21 창 세대 · X17 웹뷰 문서 세대).
            for ((k, v) in meta) put(k, v)
            put("timings", timingsJson(t0))
        }
        return Protocol.ok(id, result)
    }

    /**
     * v0.2.0 — `screenshot`(4종 하이브리드의 **예외** 읽기).
     *  · `if_none_match`(rev 또는 frame_hash) 해시 스킵 → 무변경이면 이미지 없이 `unchanged:true, rev`.
     *  · `max_w` · `q` · `crop` 선택 · 워커 스레드 인코딩.
     *  · L1 — 일치 노드 중 보이는 것만 검게 덮는다(화면 밖·0크기는 건너뜀). 덮을 수 없으면 **캡처를 버리지 않고 텍스트 모드**로 강등한다(4005·데드엔드 금지).
     */
    private suspend fun handleScreenshot(id: String, svc: AgentAccessibilityService, params: JsonObject?, t0: Long): RpcResponse {
        // v0.2.4 PR-2 — 캐처·픽셀 직렬화 전 전경 재검사(이탈 시 픽셀 직렬화 0 · FOREGROUND_ESCAPED).
        val preWindows = svc.windowSnapshot()
        foregroundAbortResponse(id, svc, "screenshot", preWindows)?.let { return it }
        // v0.2.4 PR-3 (X25 전반) — BOOTSTRAP 비대상 관찰 중 스크린샷은 픽셀을 싣지 않는다(캐처 전 거절 · 내용 0).
        if (bootstrapGate.isBootstrapping()) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, BootstrapGate.CODE_BOOTSTRAP_WAIT)
        windowAmbiguityResponse(id, preWindows)?.let { return it }
        val settings = settingsStore.get()
        if (!settings.oneShotScreenshotAllowed) return Protocol.error(id, Protocol.Errors.NOT_ALLOWED, "screenshot_disabled")
        val ifNoneMatch = str(params, "if_none_match")
        // v0.2.5 — 고속 저용량 캡처 옵션: `maxWidth` · `quality` 별칭(기존 `max_w` · `q` 와 호환 · 기본값 720px · 70 불변).
        val shotOpts = V025FastPolicy.shotOptions(params)
        val maxW = shotOpts.maxWidth
        val quality = shotOpts.quality
        val crop = (params?.get("crop") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() }
            ?.takeIf { it.size == 4 }?.toIntArray()
        // v0.2.1 (F5) — rev 비교는 **fresh 트리 읽기(rev+1) 전에** 캐쳐한 값으로 한다.
        //  v0.2.0 은 fresh 읽기 뒤의 새 rev 와 비교해 숫자 rev 가 절대 빗나갔다(항상 전체 캐처).
        //  hash(프레임 해시)는 fresh 읽기에 영향받지 않으므로 그대로 쓴다.
        // v0.2.2 (N-5) — 무변경 확인용 fresh 읽기는 rev 를 올리지 않는다(peek). 그래서 unchanged 응답의 rev 가
        //  같은 값으로 유지돼, 호출자가 그 rev 로 계속 스킵할 수 있다(실제 캡처로 이어지면 afterTree 읽기가 +1).
        val revBefore = svc.currentRev()
        val hashBefore = svc.screenshotter?.lastFrameHash ?: 0L
        val shotTree = svc.peekSemanticTree()
        val ctx = collectContext(svc, GuardedAction.SCREENSHOT, tree = shotTree)
        when (val decision = guard().decide(ctx)) {
            is GuardDecision.Denied -> return deniedResponse(id, decision)
            is GuardDecision.NeedsConfirm -> return deniedResponse(id, GuardDecision.Denied(decision.reason, null, decision.detail))
            GuardDecision.Allowed -> Unit
        }
        val rev = svc.currentRev()
        val hash = svc.screenshotter?.lastFrameHash ?: 0L
        // v0.2.0 — 해시 스킵: 화면이 그대로면 이미지를 다시 만들지 않는다.
        // v0.2.1 (F5) — rev 스킵: 직전 응답의 rev 와 같고(그 사이 새 스냅샷 없음) 화면 다이제스트도 같을 때만 unchanged.
        val hashMatched = FrameHashPolicy.matchesHash(ifNoneMatch, hashBefore)
        val revMatched = FrameHashPolicy.matchesRev(ifNoneMatch, revBefore) &&
            lastScreenshotDigest != 0L && PostVerifyPolicy.digestOf(shotTree.nodes) == lastScreenshotDigest
        if (hashMatched || revMatched) {
            val unchanged = buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("verified", JsonPrimitive(true))
                put("evidence", JsonPrimitive("screenshot_unchanged"))
                put("unchanged", JsonPrimitive(true))
                put("matched", JsonPrimitive(if (hashMatched) "frame_hash" else "rev"))
                put("rev", JsonPrimitive(rev))
                put("frame_hash", JsonPrimitive(FrameHashPolicy.hexOf(hash)))
                put("timings", timingsJson(t0))
            }
            return Protocol.ok(id, unchanged)
        }
        // v0.2.2 (N-1 · N-6) — 캡처도 ScreenshotProbePolicy 하나로: 380ms 안전 간격 대기 + 스로틀(errorCode 3) 1회 재시도.
        //  스로틀 소진은 보안 화면(4005)이 아니라 재시도 가능한 4008 capture_throttled 로 구분한다.
        val shot = svc.screenshotter?.captureWithRetry(maxWidthPx = maxW, crop = crop)
        val bmp = shot?.bitmap
        if (bmp == null) {
            val code = shot?.errorCode ?: -1
            Log.w(TAG, "screenshot failed — ${ScreenshotProbePolicy.describe(false, code)} errorCode=$code attempts=${shot?.attempts ?: 0}")
            if (ScreenshotProbePolicy.isThrottleError(code)) {
                return Protocol.errorFor(StopReason.CAPTURE_THROTTLED, id)
            }
            return Protocol.error(id, Protocol.Errors.BLOCKED_SECURITY, StopReason.CAPTURE_SECURE.key)
        }
        // v0.1.12 — 캡처 뒤 화면 기준으로 다시 검사·마스킹한다(캡처 중 화면이 바뀌어 마스킹이 빗나가는 틈 0).
        val afterTree = svc.readSemanticTree(fresh = true)
        noteTargetObservation(afterTree, svc)
        lastScreenshotDigest = PostVerifyPolicy.digestOf(afterTree.nodes)
        val afterCtx = collectContext(svc, GuardedAction.SCREENSHOT, tree = afterTree)
        val afterDecision = guard().decide(afterCtx)
        if (afterDecision is GuardDecision.Denied) {
            bmp.recycle()
            return deniedResponse(id, afterDecision)
        }
        val scan = guard().keywordScan(afterCtx)
        val plan = if (scan.matched) redactScreenshot(bmp, afterTree, scan, svc) else null
        if (scan.matched && (plan == null || !plan.safe)) {
            // v0.2.0 — fail-closed 대신 텍스트 모드로 강등(4005 데드엔드 금지). 원문 데이터 모양은 마스킹된 텍스트만.
            bmp.recycle()
            val labels = scan.hits.groupBy { it.nodeIndex }.toSortedMap().mapValues { it.value.first().category.key }
            val textMode = buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("verified", JsonPrimitive(true))
                put("evidence", JsonPrimitive("screenshot_text_mode"))
                put("mode", JsonPrimitive("text"))
                put("redacted", JsonPrimitive(true))
                put("rev", JsonPrimitive(svc.currentRev()))
                put("nodes", JsonPrimitive(SemanticTreePolicy.summaryJson(afterTree.nodes, redacted = emptySet(), includeText = true, labels = labels)))
                put("keyword_guard", scan.toGuardJson("screenshot", tier = "L1"))
                put("redaction_reason", JsonPrimitive("redaction_unavailable"))
                put("timings", timingsJson(t0))
            }
            return Protocol.ok(id, textMode)
        }
        val frameHash = svc.screenshotter?.lastFrameHash ?: 0L
        // v0.2.4 PR-2 — 픽셀 직렬화(encodeJpeg) 직전 재검사: 그 사이 전경 이탈·창 모호성 → 비트맵 폐기·픽셀 0.
        val shotWindows = svc.windowSnapshot()
        foregroundAbortResponse(id, svc, "screenshot", shotWindows)?.let { bmp.recycle(); return it }
        windowAmbiguityResponse(id, shotWindows)?.let { bmp.recycle(); return it }
        val shotDocGen = V024GuardPolicy.docGeneration(docNodesOf(afterTree))
        foregroundGuard.bindDocGenerationIfNeeded(shotDocGen)
        val shotMeta = observationMetaJson(svc, shotWindows, shotDocGen)
        val b64 = encodeJpeg(bmp, quality)
        val result = buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive("screenshot"))
            put("mime", JsonPrimitive("image/jpeg"))
            put("data", JsonPrimitive(b64))
            put("rev", JsonPrimitive(svc.currentRev()))
            put("frame_hash", JsonPrimitive(FrameHashPolicy.hexOf(frameHash)))
            put("max_width", JsonPrimitive(maxW))
            put("quality", JsonPrimitive(quality))
            if (scan.matched && plan != null) put("keyword_guard", scan.toGuardJson("screenshot", plan.maskedRegions, plan.invisible, tier = "L1"))
            for ((k, v) in shotMeta) put(k, v)
            put("timings", timingsJson(t0))
        }
        return Protocol.ok(id, result)
    }

    /** v0.2.0 — `stream_start` · `stream_stop` · `stream_state` 응답(이벤트 스트림 진단 스냅샷). */
    private fun streamJson(svc: AgentAccessibilityService?, evidence: String = "stream"): JsonObject {
        val st = svc?.streamState() ?: emptyMap()
        val cfg = st["config"] as? StreamConfig
        return buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive(evidence))
            put("active", JsonPrimitive(st["active"] == true))
            put("rev", JsonPrimitive((st["rev"] as? Long) ?: 0L))
            put("emitted", JsonPrimitive((st["emitted"] as? Int) ?: 0))
            put("pending", JsonPrimitive(st["pending"] == true))
            put("event_seq", JsonPrimitive((st["event_seq"] as? Long) ?: 0L))
            put("last_event_type", JsonPrimitive((st["last_event_type"] as? String) ?: ""))
            put("last_diff_at_ms", JsonPrimitive((st["last_diff_at_ms"] as? Long) ?: 0L))
            put("last_diff_changed", JsonPrimitive((st["last_diff_changed"] as? Int) ?: 0))
            if (cfg != null) {
                put("min_interval_ms", JsonPrimitive(cfg.minIntervalMs))
                put("quiet_ms", JsonPrimitive(cfg.quietMs))
                put("max_per_sec", JsonPrimitive(cfg.maxPerSec))
                put("types", JsonArray(cfg.types.sorted().map { JsonPrimitive(it) }))
            }
        }
    }

    private fun buildAction(id: String, kind: ActionKind, params: JsonObject?): Pair<Int, Int>? {
        val x = num(params, "x")?.toInt() ?: return null
        val y = num(params, "y")?.toInt() ?: return null
        return x to y
    }

    private fun buildPrepared(
        id: String,
        kind: ActionKind,
        x: Int,
        y: Int,
        params: JsonObject?,
        x2: Int = 0,
        y2: Int = 0,
        durationMs: Long = 60L,
        text: String = "",
        openAppPackage: String = "",
        sourceIndex: Int? = null,
        sourceText: String? = null,
        resolvedNode: NodeSnapshot? = null,
        tree: TreeSnapshot? = null,
    ): PreparedAction {
        val svc = service
        // v0.2.0 (B-2) — open_app 진행 문구는 직전 전경 앱이 아니라 **대상 앱** 이름(`당근 여는 중`)이어야 한다.
        val labelPkg = if (kind == ActionKind.OPEN_APP) openAppPackage else svc?.foregroundPackage
        val label = svc?.let { appLabel(it, labelPkg) }.orEmpty()
        val pkg = if (kind == ActionKind.OPEN_APP) openAppPackage else (svc?.foregroundPackage ?: "")
        // 대상 노드 사각형(빛 테두리) — 탭 지점을 포함하는 가장 작은 클릭 가능 노드
        // v0.2.0 — 호출자가 넘겨준 의미 스냅샷을 재사용한다(중복 재읽기 제거). 없으면 캐시(≤60ms)에서 꺼내 쓴다.
        val snap = tree ?: svc?.let { runCatching { it.readSemanticTree(fresh = false, maxAgeMs = 60) }.getOrNull() }
        val hasCoords = PreviewOverlayPolicy.usesCoordinateOverlay(kind)
        val rect = if (!hasCoords) RectX.EMPTY
        else resolvedNode?.bounds
            ?: TargetIdentityPolicy.nodeAt(snap?.nodes.orEmpty(), x, y)?.bounds
            ?: RectX(x - 24f, y - 24f, x + 24f, y + 24f)
        val effectiveTree = snap
        // v0.1.8 A06 — 준비 시점 대상 식별 정보(전경·창·회전·화면 크기·노드·포커스 노드).
        val identity = svc?.let { s ->
            val g = s.lastGeometry
            TargetIdentityPolicy.capture(
                kind = kind,
                tree = effectiveTree,
                foregroundPackage = s.foregroundPackage,
                windowId = s.rootWindowId() ?: -1,
                rotation = s.displayRotation(),
                screenW = g?.screenW ?: 0,
                screenH = g?.screenH ?: 0,
                focused = if (kind == ActionKind.TYPE_TEXT) s.focusedEditableSnapshot() else null,
                x = x, y = y, x2 = x2, y2 = y2,
                sourceIndex = sourceIndex,
                sourceText = sourceText,
            )
        }
        return PreparedAction(
            commandId = id,
            kind = kind,
            targetPackage = pkg,
            appLabel = label,
            x = x, y = y, x2 = x2, y2 = y2,
            durationMs = durationMs,
            text = text,
            openAppPackage = openAppPackage,
            targetRect = rect,
            identity = identity,
        )
    }

    private suspend fun executePrepared(
        id: String,
        svc: AgentAccessibilityService,
        prepared: PreparedAction,
        confirmed: Boolean,
        method: String,
        epoch: Long,
        t0: Long = SystemClock.uptimeMillis(),
    ): RpcResponse {
        val guardCtx = collectContext(
            svc,
            when (prepared.kind) {
                ActionKind.TAP, ActionKind.CURSOR_MOVE -> GuardedAction.TAP
                ActionKind.LONG_PRESS -> GuardedAction.LONG_PRESS
                ActionKind.SWIPE -> GuardedAction.SWIPE
                ActionKind.TYPE_TEXT -> GuardedAction.TYPE_TEXT
                ActionKind.KEY_BACK, ActionKind.KEY_HOME, ActionKind.KEY_RECENTS, ActionKind.KEY_ENTER -> GuardedAction.KEY
                ActionKind.OPEN_APP -> GuardedAction.OPEN_APP
                ActionKind.SCREENSHOT -> GuardedAction.SCREENSHOT
            },
            openAppTarget = prepared.openAppPackage.ifEmpty { null },
            tapX = if (prepared.kind == ActionKind.TAP || prepared.kind == ActionKind.LONG_PRESS) prepared.x else null,
            tapY = if (prepared.kind == ActionKind.TAP || prepared.kind == ActionKind.LONG_PRESS) prepared.y else null,
            // v0.1.13 — back·home 만 탈출 화이트리스트(키워드 일치 화면에서도 허용 — [SafeNavigationPolicy]).
            // v0.2.5 — 내비게이션 키(back·home·recents)는 런처·SystemUI 표면 예외([V025NavGuardPolicy]) 판정에도 쓰인다.
            escapeKey = SafeNavigationPolicy.isEscapeKind(prepared.kind),
            navigationKey = SafeNavigationPolicy.isNavigationKind(prepared.kind),
        )
        val decision = guard().decide(guardCtx)
        if (decision is GuardDecision.Denied) {
            // 아일랜드에 거부 사유(고정 문구) 표시
            val reason = decision.reason
            val phase = if (reason in setOf(StopReason.KEYWORD_GUARD, StopReason.PASSWORD_FIELD, StopReason.CAPTURE_SECURE, StopReason.BLOCKED_APP, StopReason.HARD_BLOCKED)) ActionPhase.BLOCKED_SECURITY else ActionPhase.NOT_ALLOWED
            onActionEvent(ActionEvent(phase, prepared.kind, prepared.appLabel, prepared.targetPackage, 0L, reason, id))
            return deniedResponse(id, decision)
        }
        // v0.2.0 — 스마트 가드 L2(CONFIRM): 실제 위험 버튼 라벨 · 위험 리소스 id · 민감 입력 필드 · 확인 대화상자 → 폰 확인.
        val guardNeedsConfirm = decision is GuardDecision.NeedsConfirm
        // v0.1.13 — open_app 멱등성: 대상 패키지가 이미 전경이면 startActivity 를 다시 부르지 않고 즉시 성공한다.
        //  (사용자 제보: 이미 열린 당근을 자꾸 다시 열어 깜빡임 · 아일랜드 `앱 여는 중` 반복)
        if (prepared.kind == ActionKind.OPEN_APP && prepared.openAppPackage.isNotBlank() && prepared.openAppPackage == svc.foregroundPackage) {
            val openLabel = CommandLabelPolicy.alreadyOpenLabel(appLabel(svc, prepared.openAppPackage), prepared.openAppPackage)
            Log.i(TAG, "open_app already_open package=${prepared.openAppPackage} → startActivity 생략")
            island?.showSessionCommand(openLabel)
            return Protocol.ok(id, alreadyOpenResult(prepared))
        }
        if (!rateLimiter.tryAcquire()) return Protocol.errorFor(StopReason.RATE_LIMITED, id)

        // 민감 동작 → CONFIRM(폰에서만). 원격 confirm 플래그는 신뢰하지 않는다.
        val sensitive = when (prepared.kind) {
            // v0.1.9 — 화면 전체 텍스트 첫 200자 대신 「탭 지점 대상 노드」의 라벨로 판정(전송·삭제 버튼이 화면 아래쪽이어도 CONFIRM).
            // v0.1.10 V19-F1 — 탭 라벨 **또는** 화면 텍스트, 둘 중 하나라도 민감어면 CONFIRM(OR).
            //  (v0.1.9 의 `?:` 는 「삭제하시겠습니까? [취소][확인]」의 [확인] 탭에서 CONFIRM 을 빠뜨렸다)
            ActionKind.TAP, ActionKind.LONG_PRESS -> ScreenGuard.requiresConfirmForTap(
                prepared.kind,
                guardCtx.tapTargetText,
                guardCtx.nodeTextForKeywordCheck,
            )
            ActionKind.TYPE_TEXT -> false
            else -> false
        }
        if ((sensitive || guardNeedsConfirm) && !confirmed) {
            val challenge = approvalGate.request(
                commandId = id,
                targetPackage = prepared.targetPackage,
                actionKind = prepared.kind,
                paramsHash = "${prepared.x},${prepared.y},${prepared.kind.key}".hashCode().toString(),
                screenFingerprint = currentScreenFingerprint(),
            )
            pendingConfirmAction = prepared
            // v0.1.8 A12 — 승인 대기 작업(operation). 중간 응답은 원래 id 로 한 번, 최종 결과는 operation_id 로 따로.
            val op = newPendingOperation(commandId = id, method = method, epoch = epoch, expiresAtMs = challenge.expiresAtMs)
            stateMachine.onEvent(AgentEvent.COMMAND_ACCEPTED)
            stateMachine.onEvent(AgentEvent.NEED_CONFIRM)
            onActionEvent(ActionEvent(ActionPhase.CONFIRM_REQUIRED, prepared.kind, prepared.appLabel, prepared.targetPackage, 0L, StopReason.CONFIRM_NEEDED, id))
            // v0.1.6 PA-1 — 60초 TTL 만료 감시: 만료되면 CONFIRM → ARMED 로 풀어 준다(무기한 고착 방지).
            armConfirmWatch()
            notifyState()
            return Protocol.ok(id, ConfirmOperationPolicy.pendingResult(op.operationId, id, method, challenge.expiresAtMs))
        }

        val executed = runExternalAction(prepared, t0) ?: return Protocol.errorFor(StopReason.UNKNOWN, id)
        return executed
    }

    /** executor 파이프라인 실행. CONFIRM 승인 뒤 재실행은 [approveConfirm] 이 보관한 [pendingConfirmAction] 으로 부른다. */
    private suspend fun runExternalAction(prepared: PreparedAction, t0: Long = SystemClock.uptimeMillis()): RpcResponse? {
        val svc = service ?: return null
        val exec = executor ?: return null
        if (state != AgentState.ARMED) return null
        // v0.1.12 → v0.1.13 — 실행 시작 시 활성 세션의 유휴 마감을 연장한다(화면 유지 · 오버레이 활성).
        extendSession()
        stateMachine.onEvent(AgentEvent.COMMAND_ACCEPTED)
        stateMachine.markActivity()
        notifyState()
        val generation = killSwitch.beginAction() ?: return Protocol.errorFor(StopReason.STOPPED_BY_USER, prepared.commandId)
        // v0.1.11 — STOP 은 우측 상단 엣지 핸들(접힘/펼침)로 고정. 동작 대상과 겹칠 때 다른 위치로 스냅 이동하지 않는다.
        // v0.1.8 A05 — 재확인 시점의 동작 전 화면 지문(동작 뒤 변화 관찰의 기준).
        var beforeDigest: PostVerifyPolicy.UiDigest? = null
        var eventSeqBefore = 0L
        // v0.2.0 — 고속 모드 타임라인(폰 설정 또는 세션 토글) · 좌표 없는 동작은 유리판 생략(B-4).
        val timing = currentTiming()
        val coordinateOverlay = PreviewOverlayPolicy.needsGlassOverlay(prepared.kind)

        val result = exec.run(
            action = prepared,
            generation = generation,
            preview = {
                if (!coordinateOverlay) {
                    // v0.2.0 (B-4) — open_app · key · type_text · screenshot · tree 처럼 좌표가 없는 동작은
                    //  GlassOverlay(커서·리플·빛 테두리·배너)를 완전히 생략한다 — (0,0) 번쩍임·화면 전체 테두리 제거.
                    //  진행 문구는 상시 아일랜드 한 줄이 담당한다. 리드타임은 요청 시각부터 잰다.
                    SystemClock.uptimeMillis()
                } else {
                    val theme = themeRepository.load()
                    // v0.1.6 PA-4 — "시각화 못 하면 탭 안 함" 불변식: glass 가 없거나 addWindow 가 실패하면 false 를
                    //  그대로 돌려줘 ActionExecutor 가 preview_failed 로 중단하게 한다.
                    // v0.1.7 A03 — 창 부착 + **첫 프레임 커밋**까지 기다려 그 커밋 시각을 리드타임 시작으로 넘긴다.
                    // v0.2.0 — 배너 문구는 세션 명령 한 줄(CommandLabelPolicy)과 같은 문구로 통일(B-3).
                    glass?.showAndAwaitCommit(
                        target = prepared.targetRect,
                        tapX = prepared.x,
                        tapY = prepared.y,
                        label = currentCommandLabel.ifEmpty { bannerLabel(prepared.appLabel, prepared.kind) },
                        theme = theme,
                        leadMs = timing.leadMs,
                    ) ?: return@run null
                }
            },
            recheck = {
                if (!isInteractive() || isKeyguardLocked()) return@run StopReason.SCREEN_OFF
                // v0.2.0 — 같은 스냅샷 공유(고속: 방금 읽은 스냅샷 재사용 ≤120ms · 일반: 새로 읽기)
                val reuse = timing.reuseSnapshotMs
                svc.refreshWindowsCached()
                beforeDigest = svc.uiDigest(maxAgeMs = reuse)
                val treeNow = svc.readSemanticTree(fresh = reuse <= 0L, maxAgeMs = reuse)
                val ctx = collectContext(
                    svc,
                    when (prepared.kind) {
                        ActionKind.OPEN_APP -> GuardedAction.OPEN_APP
                        ActionKind.TYPE_TEXT -> GuardedAction.TYPE_TEXT
                        ActionKind.SWIPE -> GuardedAction.SWIPE
                        ActionKind.KEY_BACK, ActionKind.KEY_HOME, ActionKind.KEY_RECENTS, ActionKind.KEY_ENTER -> GuardedAction.KEY
                        else -> GuardedAction.TAP
                    },
                    openAppTarget = prepared.openAppPackage.ifEmpty { null },
                    // v0.2.0 — 재확인도 탭 대상 필드 신호를 그대로 넘긴다(L2 판정 일관성).
                    tapX = if (prepared.kind == ActionKind.TAP || prepared.kind == ActionKind.LONG_PRESS) prepared.x else null,
                    tapY = if (prepared.kind == ActionKind.TAP || prepared.kind == ActionKind.LONG_PRESS) prepared.y else null,
                    tree = treeNow,
                    escapeKey = SafeNavigationPolicy.isEscapeKind(prepared.kind),
                    navigationKey = SafeNavigationPolicy.isNavigationKind(prepared.kind),
                )
                when (val recheckDecision = guard().decide(ctx)) {
                    is GuardDecision.Denied -> return@run recheckDecision.reason
                    // v0.2.0 — 재확인에서 L2(CONFIRM)가 새로 필요해졌다 → 바뀐 화면이므로 취소(다시 요청하면 CONFIRM).
                    is GuardDecision.NeedsConfirm -> return@run StopReason.TARGET_CHANGED
                    GuardDecision.Allowed -> Unit
                }
                // v0.1.8 A06 — 캡처 대기 뒤 다시 해석한 대상이 준비 때와 같은가(창·회전·노드·경계·텍스트).
                if (!targetStillSame(svc, prepared, treeNow)) return@run StopReason.TARGET_CHANGED
                if (prepared.kind == ActionKind.OPEN_APP) {
                    // v0.2.3 — open_app 직전 **옛 화면 1장**(좌→우 전환 스윕의 경계 오른쪽 배경).
                    //  판정 정책은 probeSecureSignal 과 같다: 333ms 스로틀 창이면 건너뛰고 허용(비트맵 null → 밴드 온리 폴백),
                    //  진짜 보안 창이면 capture_secure. 재시도·안전 대기는 하지 않는다(동작 리드타임 안에서 끝난다).
                    discardPendingSweep()
                    val probe = svc.screenshotter?.probeSecureSnapshot()
                    if (probe == null || !probe.ok) {
                        probe?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                        return@run StopReason.CAPTURE_SECURE
                    }
                    pendingSweepBitmap = probe.bitmap
                } else {
                    // v0.2.0 — 경량 보안 프로브(비트맵 복사 0 · 하드웨어 버퍼 close 만).
                    val probeOk = svc.screenshotter?.probeSecureSignal() ?: false
                    if (!probeOk) return@run StopReason.CAPTURE_SECURE
                }
                null
            },
            // v0.1.8 A05 — 상태명이 아니라 동작 유형별 관측 결과로 사후 검증한다. v0.2.0 — 이벤트 기반 settle.
            postVerify = {
                observePostVerify(svc, prepared, beforeDigest, timing, eventSeqBefore)
            },
            // v0.1.7 A01 — 마지막 suspend(재확인) 뒤 메인 스레드에서 세대·상태·서비스·화면·표시 유지를 한 번에 재확인.
            beforeDispatch = {
                val decision = DispatchGate.decide(
                    generationCurrent = killSwitch.isCurrent(generation),
                    state = state,
                    serviceSame = service === svc,
                    screenInteractive = isInteractive(),
                    keyguardLocked = isKeyguardLocked(),
                    // v0.2.0 — 좌표 없는 동작은 유리판을 띄우지 않으므로 "표시 유지" 조건 대상이 아니다.
                    previewVisible = if (coordinateOverlay) glass?.isShowing == true else true,
                )
                if (decision == null) {
                    eventSeqBefore = svc.eventSeq()
                    // 동작 뒤 후검증은 새 화면을 읽어야 한다 — 동작 전 스냅샷 캐시를 무효화한다.
                    svc.invalidateSnapshot()
                } else {
                    // v0.2.1 (F3) — 거절 원인을 한 줄로 남긴다(preview_lost · service_changed 구분의 근거).
                    Log.w(TAG, "gate denied reason=${decision.key} command=${prepared.commandId} gen=${killSwitch.isCurrent(generation)} state=$state serviceSame=${service === svc} interactive=${isInteractive()} keyguard=${isKeyguardLocked()} coordinateOverlay=$coordinateOverlay glassShowing=${glass?.isShowing == true}")
                }
                decision
            },
            timing = timing,
        )
        // v0.2.0 (B-5) — 정상 완료 뒤 glass?.hide() 즉시 제거 금지: 실제 tap/swipe 좌표는 350ms 페이드아웃 잔상 유지 후 자동 정리.
        //  hide() 는 STOP·취소·화면 꺼짐·오류 때만 즉시.
        if (!PreviewOverlayPolicy.keepsGhostAfterAction(coordinateOverlay, result.ok, result.error)) {
            glass?.hide()
        }

        val now = SystemClock.uptimeMillis()
        val payload = buildJsonObject {
            put("ok", JsonPrimitive(result.ok))
            put("verified", JsonPrimitive(result.verified))
            put("evidence", JsonPrimitive(result.evidence))
            put("error", JsonPrimitive(result.error))
            // v0.2.0 — elapsed_ms 는 실제 경과(요청 수신→응답) · gesture_ms 는 제스처 지속값(옛 elapsed_ms 자리).
            put("elapsed_ms", JsonPrimitive(now - t0))
            put("gesture_ms", JsonPrimitive(prepared.durationMs))
            put("rev", JsonPrimitive(svc.currentRev()))
            put("events", JsonPrimitive((svc.eventSeq() - eventSeqBefore).coerceAtLeast(0L)))
            put("settled_ms", JsonPrimitive(now - t0))
            put("mode", JsonPrimitive(fastModeTag(timing)))
            put("timings", timingsJson(t0))
        }
        return Protocol.ok(prepared.commandId, payload)
    }

    /**
     * v0.1.8 A06 — 재검사 시점의 대상을 준비 때와 **같은 규칙으로 다시 해석**해 비교한다.
     * v0.2.0 — 재검사에서 새로 읽은 의미 스냅샷([tree])을 그대로 쓴다(중복 재읽기 0).
     */
    private fun targetStillSame(svc: AgentAccessibilityService, prepared: PreparedAction, tree: TreeSnapshot? = null): Boolean {
        val preparedIdentity = prepared.identity ?: return false
        val g = svc.lastGeometry
        val current = TargetIdentityPolicy.capture(
            kind = prepared.kind,
            tree = tree ?: runCatching { svc.readSemanticTree(fresh = false, maxAgeMs = 80) }.getOrNull(),
            foregroundPackage = svc.foregroundPackage,
            windowId = svc.rootWindowId() ?: -1,
            rotation = svc.displayRotation(),
            screenW = g?.screenW ?: 0,
            screenH = g?.screenH ?: 0,
            focused = if (prepared.kind == ActionKind.TYPE_TEXT) svc.focusedEditableSnapshot() else null,
            x = prepared.x, y = prepared.y, x2 = prepared.x2, y2 = prepared.y2,
            sourceIndex = preparedIdentity.sourceIndex,
            sourceText = preparedIdentity.sourceText,
        )
        val same = TargetIdentityPolicy.matches(preparedIdentity, current)
        if (!same) Log.i(TAG, "recheck — 준비한 대상과 달라 취소(command=${prepared.commandId})")
        return same
    }

    /**
     * v0.1.8 A05 → v0.2.0 — 동작 유형별 관측 조건을 [timing].observeTimeoutMs 안에 확인한다.
     *  · `open_app` → 대상 패키지가 전경인가 · `type_text` → 포커스된 편집 노드 텍스트가 입력값과 같은가
     *  · `key(home)` → 홈 패키지가 전경인가 · `tap·swipe·long_press·back·recents` → 화면 지문이 달라졌는가
     * v0.2.0 — **이벤트 기반 settle**: 고정 650ms 대기 + 100ms 폴링 대신,
     *  ① 새 UI 이벤트(`eventSeq > seqBefore`)가 올 때까지 잠자고(`awaitUiEvent`) → ② quiet_ms 정적 뒤 판정 → ③ 즉시 반환.
     *  관측하지 못하면 verified=false(억지 성공 선언 0).
     */
    private suspend fun observePostVerify(
        svc: AgentAccessibilityService,
        prepared: PreparedAction,
        before: PostVerifyPolicy.UiDigest?,
        timing: ActionTiming = currentTiming(),
        seqBefore: Long = 0L,
    ): PostVerifyPolicy.PostVerifyOutcome {
        val basis = PostVerifyPolicy.basisFor(prepared.kind)
        if (basis == PostVerifyPolicy.VerifyBasis.NONE) {
            return PostVerifyPolicy.PostVerifyOutcome(false, "postverify:not_observable")
        }
        val deadline = SystemClock.uptimeMillis() + PostVerifyPolicy.observeTimeoutMs(prepared.kind, timing)
        while (true) {
            runCatching { svc.refreshWindowsCached() }
            val after: PostVerifyPolicy.UiDigest? = when (basis) {
                PostVerifyPolicy.VerifyBasis.UI_CHANGED, PostVerifyPolicy.VerifyBasis.HOME_PACKAGE ->
                    svc.uiDigest(maxAgeMs = timing.observeIntervalMs)
                else -> null
            }
            val input = PostVerifyPolicy.PostVerifyInput(
                kind = prepared.kind,
                expectedPackage = prepared.openAppPackage,
                expectedText = prepared.text,
                foregroundPackage = after?.foregroundPackage ?: svc.foregroundPackage,
                focusedText = if (basis == PostVerifyPolicy.VerifyBasis.FOCUSED_TEXT) svc.focusedEditableSnapshot()?.text else null,
                homePackage = if (basis == PostVerifyPolicy.VerifyBasis.HOME_PACKAGE) resolveHomePackage(svc) else null,
                before = before,
                after = after,
            )
            val outcome = PostVerifyPolicy.evaluate(input)
            if (outcome.verified) return outcome
            val now = SystemClock.uptimeMillis()
            if (now >= deadline) {
                // v0.2.2 (N-2) — 기한 직전 마지막 재확인: 캐시 대신 강제로 창 목록을 다시 읽어 전경을 한 번 더 본다.
                if (basis == PostVerifyPolicy.VerifyBasis.FOREGROUND_PACKAGE) {
                    runCatching { svc.refreshWindows() }
                    val finalOutcome = PostVerifyPolicy.evaluate(input.copy(foregroundPackage = svc.foregroundPackage))
                    if (finalOutcome.verified) {
                        Log.i(TAG, "open_app postverify — final recheck confirmed foreground (${finalOutcome.evidence})")
                        return finalOutcome
                    }
                    Log.w(TAG, "open_app postverify timeout — ${finalOutcome.evidence} elapsed=${now - (deadline - PostVerifyPolicy.observeTimeoutMs(prepared.kind, timing))}ms")
                }
                return outcome
            }
            val eventBasis = PostVerifyPolicy.waitsForUiEvent(prepared.kind)
            if (eventBasis) {
                if (svc.eventSeq() == seqBefore) {
                    // 아직 새 UI 이벤트가 없다 — 이벤트가 오면 즉시 깨고, 기한이면 실패로 끝난다(폴링 0).
                    val remain = (deadline - now).coerceAtLeast(1L)
                    val gotEvent = svc.awaitUiEvent(seqBefore, remain)
                    val left = deadline - SystemClock.uptimeMillis()
                    if (gotEvent && left > 0L) delay(minOf(timing.quietMs, left))   // quiet 정적 뒤 판정
                } else {
                    // 이벤트는 이미 왔다 — quiet/간격만큼만 기다렸다 다시 판정
                    val left = deadline - SystemClock.uptimeMillis()
                    if (left > 0L) delay(minOf(timing.observeIntervalMs, left))
                }
            } else {
                delay(minOf(timing.observeIntervalMs, (deadline - now).coerceAtLeast(1L)))
            }
        }
    }

    /** v0.1.8 A05 — 홈(런처) 패키지 — resolveActivity 로 확인한다(모르면 null → 화면 변화 관찰로 대체). */
    private fun resolveHomePackage(svc: AgentAccessibilityService): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        svc.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }.getOrNull()

    private fun onActionEvent(event: ActionEvent) {
        // v0.2.3 — 「C · 펄 글래스 오로라」 좌→우 앱 전환 스윕:
        //  새 동작이 시작되면(STARTED) 이전 스윕을 즉시 끊고, open_app 이 실제로 앱을 띄우는 ACTING 순간
        //  recheck 에서 잡아 둔 옛 화면 1장으로 스윕을 띄운다(비트맵 없으면 밴드 온리 폴백).
        when {
            event.phase == ActionPhase.STARTED -> sweep?.cancel("new_command")
            event.phase == ActionPhase.ACTING && event.kind == ActionKind.OPEN_APP -> {
                val old = pendingSweepBitmap
                pendingSweepBitmap = null
                val shown = sweep?.show(old) ?: false
                if (!shown) old?.let { if (!it.isRecycled) it.recycle() }
            }
            event.kind == ActionKind.OPEN_APP && event.phase != ActionPhase.VERIFYING -> discardPendingSweep()
        }
        // 상태기계 동기화
        when (event.phase) {
            ActionPhase.ACTING -> stateMachine.onEvent(AgentEvent.PREVIEW_DONE)
            ActionPhase.VERIFYING -> stateMachine.onEvent(AgentEvent.ACTING_DONE)
            ActionPhase.FINISHED_OK -> stateMachine.onEvent(AgentEvent.VERIFYING_DONE)
            ActionPhase.FINISHED_UNVERIFIED -> stateMachine.onEvent(AgentEvent.VERIFY_FAILED)
            ActionPhase.NOT_ALLOWED, ActionPhase.BLOCKED_SECURITY -> stateMachine.onEvent(AgentEvent.BLOCKED)
            ActionPhase.CONFIRM_REQUIRED -> {
                if (state == AgentState.PREVIEW || state == AgentState.ACTING) stateMachine.onEvent(AgentEvent.NEED_CONFIRM)
            }

            ActionPhase.STOPPED -> Unit
            else -> Unit
        }
        // v0.1.11 — STOP 은 우측 상단 엣지 핸들로 고정(아일랜드 카드 펼침 전 스냅 이동 없음 · 아일랜드는 FLAG_NOT_TOUCHABLE 표시 전용)
        island?.onActionEvent(event, allowCard = true)
        notifyState()
    }

    /** v0.2.3 — 아직 스윕에 넘기지 못한 옛 화면 비트맵을 회수한다(누수 0). */
    private fun discardPendingSweep() {
        pendingSweepBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
        pendingSweepBitmap = null
    }

    // ------------------------------------------------------------ 가드 컨텍스트
    private fun guard(): AllowlistGuard {
        val settings = settingsStore.get()
        return AllowlistGuard(
            config = PhoneAgentApp.from(context).blockedConfig,
            allowlist = settings.allowlist,
            // v0.1.13 — 기기 기본 홈(런처)은 허용 목록에 없어도 open_app 출발점으로만 허용한다(비금융 대상 앱 열기).
            launcherPackages = settings.launcherPackages + homeLauncherPackages,
        )
    }

    /** v0.1.13 — open_app 멱등 응답: 이미 열려 있어 startActivity 를 생략했다. */
    private fun alreadyOpenResult(prepared: PreparedAction): JsonObject = buildJsonObject {
        put("ok", JsonPrimitive(true))
        put("verified", JsonPrimitive(true))
        put("evidence", JsonPrimitive("already_open"))
        put("error", JsonPrimitive(""))
        put("already_open", JsonPrimitive(true))
        put("elapsed_ms", JsonPrimitive(0L))
    }

    private fun deniedResponse(id: String, decision: GuardDecision.Denied): RpcResponse {
        val det = decision.detail
        return if (decision.reason == StopReason.KEYWORD_GUARD && det != null) {
            Protocol.errorForKeyword(decision.reason, id, det.keywordCategory, det.keywordScope, det.matchedCondition, det.action)
        } else {
            Protocol.errorFor(decision.reason, id)
        }
    }

    /**
     * v0.1.12 → v0.1.13 — PROSE 키워드 일치 노드 영역을 비트맵에서 검게 덮는다.
     *  · 노드 경계는 `tree` 인덱스와 같다 · 축소 비율·여유·보임 판정은 [RedactionPolicy.classify]/[RedactionPolicy.plan].
     *  · **0크기 또는 화면 밖(교차 면적 0) 노드는 보이지 않으므로 건너뛴다**(그 노드 때메 캡처를 버리지 않는다).
     *  · 보이는 노드인데 가리지 못했거나 손상된 경우 · 비트맵이 변경 불가 · 기하 없음 → null (호출자가 fail-closed).
     */
    private fun redactScreenshot(bmp: Bitmap, tree: TreeSnapshot?, scan: KeywordScan, svc: AgentAccessibilityService): RedactionPolicy.RedactionPlan? {
        if (tree == null || !bmp.isMutable) return null
        val g = svc.lastGeometry ?: return null
        val bounds = ArrayList<RectX>(scan.maskedNodeIndices.size)
        for (idx in scan.maskedNodeIndices) {
            val node = tree.nodes.getOrNull(idx) ?: return null // 일치 노드의 위치를 모른다 — fail-closed
            bounds.add(node.bounds)
        }
        if (bounds.isEmpty()) return null
        val plan = RedactionPolicy.plan(bounds, g.screenW, g.screenH, bmp.width, bmp.height, g.density)
        if (!plan.safe) return null
        if (plan.boxes.isNotEmpty()) {
            val canvas = android.graphics.Canvas(bmp)
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.BLACK
                style = android.graphics.Paint.Style.FILL
            }
            for (b in plan.boxes) {
                canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
            }
        }
        return plan
    }

    private fun collectContext(
        svc: AgentAccessibilityService,
        action: GuardedAction,
        openAppTarget: String? = null,
        tapX: Int? = null,
        tapY: Int? = null,
        tree: TreeSnapshot? = null,
        escapeKey: Boolean = false,
        navigationKey: Boolean = false,
    ): GuardContext {
        // v0.2.0 — 창 캐시 + 의미 스냅샷 공유(같은 명령 안의 중복 재읽기 제거).
        svc.refreshWindowsCached()
        // 시의 스냅샷은 같은 명령에서 방금 읽은 것을 우선 재사용한다(80ms — 명령 처리 시간 안).
        val tr = tree ?: runCatching {
            svc.readSemanticTree(fresh = false, maxAgeMs = maxOf(currentTiming().reuseSnapshotMs, 80L))
        }.getOrNull()
        val tapTargetText = if (tr != null && tapX != null && tapY != null)
            TargetIdentityPolicy.labelAt(tr.nodes, tapX, tapY)?.takeIf { it.isNotBlank() } else null
        // v0.2.0 — 스마트 가드 L2 필드 신호: 탭 지점 노드(가장 작은 노드) · type_text 대상(포커스된 편집 노드).
        val tapSignal: FieldSignal? = if (tr != null && tapX != null && tapY != null) {
            TargetIdentityPolicy.nodeAt(tr.nodes, tapX, tapY)?.let { SemanticTreePolicy.signalOf(it) }
        } else null
        val focusedSignal: FieldSignal? = if (action == GuardedAction.TYPE_TEXT) {
            runCatching { svc.focusedEditableSnapshot() }.getOrNull()?.let { SemanticTreePolicy.signalOf(it) }
        } else null
        return GuardContext(
            action = action,
            foregroundPackage = svc.foregroundPackage,
            appWindowPackages = svc.appWindowPackages,
            targetNodePackages = tr?.packageChain ?: emptyList(),
            openAppTargetPackage = openAppTarget,
            isKeyguard = isKeyguardLocked(),
            screenInteractive = isInteractive(),
            confirmActive = approvalGate.isPending(),
            rateLimited = false,
            nodeTextForKeywordCheck = tr?.textForKeywordCheck(),
            tapTargetText = tapTargetText,
            passwordField = tr?.hasPasswordField() ?: false,
            keywordNodes = tr?.keywordNodes() ?: emptyList(),
            escapeKey = escapeKey,
            navigationKey = navigationKey,
            tapTarget = tapSignal,
            focusedField = focusedSignal,
        )
    }

    private fun appLabel(svc: AgentAccessibilityService, packageName: String?): String {
        if (packageName.isNullOrBlank()) return ""
        return runCatching {
            val pm = svc.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault("")
    }

    private fun bannerLabel(appLabel: String, kind: ActionKind): String {
        val what = when (kind) {
            ActionKind.TAP -> "누르는 중"
            ActionKind.LONG_PRESS -> "길게 누르는 중"
            ActionKind.SWIPE -> "넘기는 중"
            ActionKind.TYPE_TEXT -> "입력 중"
            ActionKind.OPEN_APP -> "여는 중"
            ActionKind.KEY_BACK -> "뒤로 가는 중"
            ActionKind.KEY_HOME -> "홈으로 가는 중"
            ActionKind.KEY_RECENTS -> "최근 앱 여는 중"
            ActionKind.KEY_ENTER -> "검색 실행 중"
            ActionKind.SCREENSHOT -> "화면 확인 중"
            ActionKind.CURSOR_MOVE -> "커서 옮기는 중"
        }
        val clean = com.chunbong.phoneagent.overlay.island.ActionPhrases.sanitizeAppLabel(appLabel)
        return if (clean.isEmpty()) what else "$clean $what"
    }

    private fun encodeJpeg(bitmap: Bitmap, quality: Int = 70): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 90), out)
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun statusJson(): JsonObject {
        val g = service?.lastGeometry
        return buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive("status"))
            put("state", JsonPrimitive(state.name))
            put("link", JsonPrimitive(linkState.name))
            put("version", JsonPrimitive(com.chunbong.phoneagent.BuildConfig.VERSION_NAME))
            put("protocol", JsonPrimitive(Protocol.VERSION))
            put("allowlist_count", JsonPrimitive(settingsStore.get().allowlist.size))
            put("screen", JsonPrimitive("${g?.screenW ?: 0}x${g?.screenH ?: 0}"))
            put("paired", JsonPrimitive(isPaired()))
            val blocked = PhoneAgentApp.from(context).blockedConfig
            put("blocked_loaded", JsonPrimitive(blocked != null))
            put("blocked_count", JsonPrimitive(blocked?.packages?.size ?: 0))
            put("hard_blocked_count", JsonPrimitive(blocked?.systemHardBlock?.size ?: 0))
            put("keyword_count", JsonPrimitive(blocked?.sensitiveKeywords?.size ?: 0))
            // v0.1.12 — 저전력 상시 대기 상태 · 화면 유지 플래그 실제 적용 여부 · active window 길이.
            // v0.1.13 — active window = 활성 작업 세션의 유휴 마감(기본 60초) · 세션 정보 · 정직한 끊김 사유.
            val now = SystemClock.uptimeMillis()
            put("standby", JsonPrimitive(if (StandbyPolicy.isStandby(state, now, activeUntilMs)) "idle" else "active"))
            put("keep_screen_on", JsonPrimitive(stopWindow?.isKeepScreenOnHeld == true))
            put("active_window_ms", JsonPrimitive(activitySession.idleTimeoutMs))
            put("active_window_remaining_ms", JsonPrimitive(StandbyPolicy.remainingMs(now, activeUntilMs)))
            put("session_active", JsonPrimitive(activitySession.active))
            put("session_label", JsonPrimitive(activitySession.label))
            put("session_idle_timeout_ms", JsonPrimitive(activitySession.idleTimeoutMs))
            put("session_idle_remaining_ms", JsonPrimitive(activitySession.remainingMs(now)))
            put("session_elapsed_ms", JsonPrimitive(activitySession.elapsedMs(now)))
            put("session_command_count", JsonPrimitive(activitySession.commandCount))
            put("session_started_at_ms", JsonPrimitive(activitySession.startedAtMs))
            lastCommandMethod?.let { put("last_command", JsonPrimitive(it)) }
            lastErrorReason?.let { put("last_error", JsonPrimitive(it)) }
            lastSessionEndReason?.let { put("last_session_end_reason", JsonPrimitive(it)) }
            lastDisconnectReason?.let { put("last_disconnect_reason", JsonPrimitive(it)) }
            put("last_disconnect_at_ms", JsonPrimitive(lastDisconnectAtMs))
            put("wss_last_disconnect_reason", JsonPrimitive(wss?.lastDisconnectReason ?: ""))
            put("wss_last_disconnect_at_ms", JsonPrimitive(wss?.lastDisconnectAtMs ?: 0L))
            put("wss_last_connected_at_ms", JsonPrimitive(wss?.lastConnectedAtMs ?: 0L))
            // v0.2.0 — 고속 모드(설정/세션 토글) · 이벤트 스트림 · 스냅샷 rev · 하이브리드 읽기 힌트.
            val tm = currentTiming()
            put("fast_mode", JsonPrimitive(isFastMode()))
            put("fast_mode_setting", JsonPrimitive(settingsStore.get().fastMode))
            put("fast_mode_session", activitySession.fastMode?.let { JsonPrimitive(it) } ?: JsonPrimitive(""))
            put("lead_ms", JsonPrimitive(tm.leadMs))
            put("post_verify_ms", JsonPrimitive(tm.postVerifyAtMs))
            put("stream_active", JsonPrimitive(service?.streamConfig != null))
            put("rev", JsonPrimitive(service?.currentRev() ?: 0L))
            put("app_map_hint_cached", JsonPrimitive(appMapCache.size()))
        }
    }

    /** v0.1.13 — `session_start`·`session_end`·`session_status` 응답 (세션 스냅샷).
     *  v0.2.4 PR-1 — `session_epoch` · `capabilities`(9 필수 + 2 선택) · `termination_reason` 추가(기존 키 유지 · 하위 호환). */
    private fun sessionJson(): JsonObject {
        val now = SystemClock.uptimeMillis()
        val snap = activitySession.snapshot()
        return buildJsonObject {
            put("ok", JsonPrimitive(true))
            put("verified", JsonPrimitive(true))
            put("evidence", JsonPrimitive("session"))
            put("session_active", JsonPrimitive(snap.active))
            put("session_label", JsonPrimitive(snap.label))
            put("session_idle_timeout_ms", JsonPrimitive(snap.idleTimeoutMs))
            put("session_idle_remaining_ms", JsonPrimitive(activitySession.remainingMs(now)))
            put("session_elapsed_ms", JsonPrimitive(activitySession.elapsedMs(now)))
            put("session_command_count", JsonPrimitive(snap.commandCount))
            put("session_started_at_ms", JsonPrimitive(snap.startedAtMs))
            // v0.2.0 — 세션 토글 고속 모드(null = 설정 따름) · 실제 적용 고속 여부.
            put("session_fast_mode", snap.fastMode?.let { JsonPrimitive(it) } ?: JsonPrimitive(""))
            put("fast_mode", JsonPrimitive(isFastMode()))
            // v0.2.4 PR-1 — 세션 epoch · 기능 협상 · 종료 사유 · 예상 패키지 계약.
            put("session_epoch", JsonPrimitive(snap.epoch))
            put("capabilities", buildJsonObject {
                for ((key, value) in V024Contract.sessionCapabilities()) put(key, JsonPrimitive(value))
            })
            put("termination_reason", if (!snap.active && lastSessionEndReason != null) JsonPrimitive(lastSessionEndReason!!) else JsonNull)
            put("session_expected_package", buildJsonArray { snap.expectedPackage.forEach { add(JsonPrimitive(it)) } })
            put("on_foreground_escape", snap.onForegroundEscape?.let { JsonPrimitive(it) } ?: JsonNull)
            // v0.2.4 PR-3 — BOOTSTRAP 전이 상태(X25 전반): BOOTSTRAP|ACTIVE · 승인 open_app 횟수 · 남은 재관찰.
            put("session_phase", JsonPrimitive(bootstrapGate.phase))
            put("bootstrap_opened", JsonPrimitive(bootstrapGate.opened))
            put("bootstrap_reads", JsonPrimitive(bootstrapGate.bootstrapReads))
            put("last_command", JsonPrimitive(lastCommandMethod ?: ""))
            put("last_error", JsonPrimitive(lastErrorReason ?: ""))
            put("last_session_end_reason", JsonPrimitive(lastSessionEndReason ?: ""))
            put("last_disconnect_reason", JsonPrimitive(lastDisconnectReason ?: ""))
            put("state", JsonPrimitive(state.name))
            put("link", JsonPrimitive(linkState.name))
        }
    }

    // ------------------------------------------------------------ JSON helpers
    private fun str(o: JsonObject?, key: String): String? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun num(o: JsonObject?, key: String): Double? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()

    @Suppress("unused")
    private fun bool(o: JsonObject?, key: String): Boolean? =
        (o?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

    companion object {
        private const val TAG = "AgentController"
        /** v0.2.4 PR-2 — FOREGROUND_ESCAPED `error.data.at_step` — `onWindowChanged` 전경 이탈 감지 지점. */
        private const val AT_STEP_WINDOW_CHANGED = "window_changed"
        private const val PREFS = "phone_agent_pairing"
        private const val KEY_PAIR_TOKEN = "pair_token_enc_v1"
        private const val KEY_PAIR_CODE = "pending_pair_code_enc_v1"
        private const val KEY_PAIR_CODE_EXP = "pending_pair_code_exp_v1"
        /** v0.1.7 A14 — 서버 hello 인증 성공 여부. */
        private const val KEY_PAIR_VERIFIED = "pair_verified_v1"
        private const val ALIAS_TOKEN = "phone_agent_pair_token_key"
        /** v0.1.6 PA-2 — 승인 지문 불일치 시 ApprovalGate 에 넘기는 절대 일치할 수 없는 값. */
        private const val APPROVAL_FINGERPRINT_MISMATCH = "\u0000confirm-fingerprint-mismatch"
        private const val IDLE_CHECK_INTERVAL_MS = 30_000L
        private const val AUDIT_PRUNE_INTERVAL_MS = 6 * 60 * 60 * 1000L
        /** v0.1.13 — 실행·승인 대기 중에 세션 유휴 타이머가 깨어났을 때 다시 보는 간격(ms). */
        private const val SESSION_BUSY_RECHECK_MS = 2_000L
        /** v0.1.9 ④ — 관측할 전송 계층(비트마스크 순서). */
        private val TRANSPORT_BITS = intArrayOf(
            NetworkCapabilities.TRANSPORT_WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_VPN,
            NetworkCapabilities.TRANSPORT_ETHERNET,
            NetworkCapabilities.TRANSPORT_BLUETOOTH,
        )
        /** 아일랜드 미리보기 문구의 앱 라벨(표시 전용 예시). */
        private const val PREVIEW_APP_LABEL = "카카오톡"
    }
}
