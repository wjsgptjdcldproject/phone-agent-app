package com.chunbong.phoneagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.core.EventCoalescer
import com.chunbong.phoneagent.core.HybridReadPolicy
import com.chunbong.phoneagent.core.StreamConfig
import com.chunbong.phoneagent.core.UiDiffPolicy
import com.chunbong.phoneagent.engine.AccessibilityBackend
import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.NodeTreeReader
import com.chunbong.phoneagent.engine.PostVerifyPolicy
import com.chunbong.phoneagent.engine.SemanticTree
import com.chunbong.phoneagent.engine.SemanticTreePolicy
import com.chunbong.phoneagent.engine.TreeSnapshot
import com.chunbong.phoneagent.core.StopEdgeGeometry
import com.chunbong.phoneagent.engine.Screenshotter
import com.chunbong.phoneagent.overlay.island.IslandGeometry
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

data class ScreenGeometry(
    val screenW: Int,
    val screenH: Int,
    val cx: Float,
    val cy: Float,
    val holeD: Float,
    val statusBarInset: Float,
    val navInsetBottom: Float,
    val density: Float,
)

/**
 * 접근성 서비스 — 오버레이(`TYPE_ACCESSIBILITY_OVERLAY`) · 제스처 · 트리 · 스크린샷 신호의 유일한 Android 진입점.
 * · 리스닝 소켓 없음(0개) · SYSTEM_ALERT_WINDOW 없음 · Shizuku/셸/루트 없음
 * · OFF 여도 접근성 서비스 바인딩은 시스템이 유지할 수 있다(잔류 RAM 실측 `[미확인]`) — `disableSelf()` 는 쓰지 않는다.
 * · 화면 기하(`WindowMetrics`·`displayCutout`·`statusBars()`·`navigationBars()`)를 읽어 아일랜드·STOP 배치에 넘긴다.
 *
 * v0.2.0 — **실시간 화면 엔진(축 A)**:
 *  · `onAccessibilityEvent` 는 **즉시 반환**한다(카운터·시각·패키지·타입만 기록 · 트리 읽기 0 · `refreshWindows()` 0).
 *    v0.1.13 은 이벤트마다 `refreshWindows()`(창 전체 + 루트 Binder 조회)를 했다(B8).
 *  · 이벤트 스트림 구독(`stream_start`) 중이면 [EventCoalescer] 로 코얼레싱해 워커 스레드에서 **의미 스냅샷 diff** 를 만들어
 *    `ui_diff` 알림 프레임으로 역방향 WSS 에 태운다(구독 없으면 비용 0).
 *  · **스냅샷 저장소**: 한 번 읽은 의미 트리를 `snapshotRev` 와 함께 캐시해 같은 명령 안의 중복 재읽기(5~6회)를 1회로 줄인다.
 *  · **창 캐시**: `refreshWindowsCached(maxAgeMs)` — 이벤트가 있으면 dirty → 다음 조회 때만 갱신.
 */
class AgentAccessibilityService : AccessibilityService() {

    var backend: AccessibilityBackend? = null
        private set
    val treeReader: NodeTreeReader = NodeTreeReader()
    var screenshotter: Screenshotter? = null
        private set

    @Volatile
    var foregroundPackage: String? = null
        private set

    @Volatile
    var appWindowPackages: List<String> = emptyList()
        private set

    @Volatile
    var lastGeometry: ScreenGeometry? = null
        private set

    /**
     * v0.1.5 F-B — 시스템이 이 접근성 서비스를 bound 해제(onUnbind/onDestroy)하는 중인가.
     * 이 값이 true 인 동안에는 `TYPE_ACCESSIBILITY_OVERLAY` 창을 새로 addView 하면 안 된다(토큰 무효 → BadTokenException).
     */
    @Volatile
    var isUnbinding: Boolean = false
        private set

    /** onUnbind·onDestroy 중 컨트롤러에 해제를 한 번만 알리기 위한 플래그. */
    private var disconnectReported: Boolean = false

    // ------------------------------------------------------------ v0.2.0 화면 이벤트 허브 · 스냅샷 저장소
    /** 마지막으로 본 UI 이벤트 이후 단조 증가 번호 — `observePostVerify` 가 이벤트 대기(settle)에 쓴다. */
    private val uiEventSeq = AtomicLong(0)
    @Volatile
    var lastUiEventAtMs: Long = 0L
        private set
    @Volatile
    var lastUiEventType: String = ""
        private set
    @Volatile
    var lastUiEventPackage: String? = null
        private set

    /** 스냅샷 rev — 새 의미 트리를 읽을 때마다 1 증가(응답 `rev` · `ui_diff` rev · `if_none_match` 공용). */
    private val snapshotRev = AtomicLong(0)

    @Volatile
    private var cachedTree: TreeSnapshot? = null
    @Volatile
    private var cachedTreeAtMs: Long = 0L
    @Volatile
    private var cachedSemantic: SemanticTree? = null

    private var windowsAtMs: Long = 0L
    @Volatile
    private var windowsDirty: Boolean = true

    /** v0.2.7 — 창 메타 캐시(같은 명령 안 반복 `windowSnapshot()` Binder 조회 제거). `refreshWindows()` 가 함께 채운다. */
    @Volatile
    private var windowMetaCache: List<com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta>? = null
    @Volatile
    private var windowMetaAtMs: Long = 0L
    /** v0.2.7 — `refreshWindows()` 가 읽은 활성 루트 창 id·루트 노드(같은 명령 안 `rootInActiveWindow` 재조회 0). */
    @Volatile
    private var cachedRootWindowId: Int? = null
    @Volatile
    private var cachedActiveRoot: AccessibilityNodeInfo? = null

    /** 이벤트 스트림 구독(opt-in · 세션 동안만) — null 이면 구독 없음(비용 0). */
    @Volatile
    var streamConfig: StreamConfig? = null
        private set
    private var coalescer: EventCoalescer? = null
    @Volatile
    private var lastDiffNodes: List<com.chunbong.phoneagent.core.DiffNode> = emptyList()
    @Volatile
    private var lastDiffPkg: String = ""
    @Volatile
    private var lastDiffAtMs: Long = 0L
    @Volatile
    private var lastDiffChanged: Int = 0
    private var emitInFlight = false
    private var trailingScheduled = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val streamWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "phone-agent-events").apply { isDaemon = true }
    }

    /** `ui_diff` 알림 프레임 콜백 — 컨트롤러가 역방향 WSS 로 보낸다. */
    @Volatile
    var onUiDiff: ((String) -> Unit)? = null

    /** 이 인스턴스가 아직 살아 있고(해제 중이 아닌) 오버레이를 만들 수 있는 상태인가. */
    fun isUsable(): Boolean = !isUnbinding && instance === this

    override fun onServiceConnected() {
        super.onServiceConnected()
        isUnbinding = false
        disconnectReported = false
        instance = this
        Log.i(TAG, "onServiceConnected pid=${android.os.Process.myPid()}")
        // 모든 애플리케이션 창(분할 화면 포함) 열람
        val info = serviceInfo ?: return
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        runCatching { serviceInfo = info }
        backend = AccessibilityBackend(this)
        screenshotter = Screenshotter(this)
        refreshGeometry()
        refreshWindows()
        PhoneAgentApp.from(this).controller.onAccessibilityConnected(this)
    }

    /**
     * v0.2.0 — 이벤트 핸들러는 **즉시 반환**한다(AOSP 권고): 여기서 트리를 읽거나 `refreshWindows()` 를 부르지 않는다.
     * 카운터·타입·패키지만 기록하고, 스트림 구독 중이면 코얼레서로 워커 스냅샷을 예약한다.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        val mapped = when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> StreamConfig.TYPE_WINDOW_STATE
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> StreamConfig.TYPE_WINDOWS
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> StreamConfig.TYPE_CONTENT
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> StreamConfig.TYPE_SCROLL
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> StreamConfig.TYPE_CLICK
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> StreamConfig.TYPE_INPUT
            else -> null
        }
        val now = SystemClock.uptimeMillis()
        uiEventSeq.incrementAndGet()
        lastUiEventAtMs = now
        lastUiEventType = mapped ?: "other"
        val pkg = runCatching { event?.packageName?.toString() }.getOrNull()
        if (!pkg.isNullOrBlank()) lastUiEventPackage = pkg
        // 창 목록 캐시 무효화 — 실제 재조회는 다음 명령 시점에 1회만(이벤트마다 refreshWindows 금지).
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            windowsDirty = true
            if (!pkg.isNullOrBlank()) {
                // 새 창이 올라오면 그 패키지를 전경 후보로 반영(다음 refreshWindows 가 확정).
                foregroundProbabilityHint(pkg)
                // v0.2.4 PR-2 — 전경 이탈 판정은 **창 전환**(WINDOW_STATE_CHANGED · WINDOWS_CHANGED)에만 통지한다.
                //  콘텐츠 변경(CONTENT_CHANGED)은 다른 패키지(시스템 UI·키보드·오버레이 등)에서도 오므로 오탐이 된다.
                if (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                    PhoneAgentApp.from(this).controller.onWindowChanged(pkg)
                }
            }
        }
        val cfg = streamConfig
        if (cfg != null && mapped != null && cfg.includes(mapped)) onStreamEvent(mapped, now)
    }

    /** 전경 패키지 즉시 갱신은 refreshWindows 의 몫 — 여기서는 창 상태 이벤트의 패키지를 임시 반영만 한다. */
    private fun foregroundProbabilityHint(pkg: String) {
        foregroundPackage = pkg
    }

    override fun onInterrupt() = Unit

    /**
     * 화면 회전·분할 화면·폴드 변경 시 기하를 다시 읽는다(v0.1.4).
     * 이전에는 서비스 연결·세션 재개 때만 읽어, 회전 뒤 STOP 위치·아일랜드 기준선이 예전 화면 그대로였다.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshGeometry()
        invalidateSnapshot()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // v0.1.5 F-B — 해제를 먼저 표시해서, 아래 정리 경로(및 그 사이 프레임 콜백)가 새 오버레이 창을 addView 하지 않게 한다.
        isUnbinding = true
        Log.i(TAG, "onUnbind — 접근성 서비스 해제 감지(시스템·사용자·설정 변경). 오버레이 창 추가 금지 · 기존 창만 안전 제거")
        // v0.1.10 V19-F3 — instance 를 먼저 비운다. reportDisconnected → 컨트롤러 publishUi 가
        //  AgentAccessibilityService.isConnected()(= instance != null)를 읽으므로, 뒤에 두면 해제 직후 스냅샷이
        //  a11yConnected=true 로 남아 홈이 「접근성 켜짐 · 다시 연결됐어요」로 거짓 표시됐다.
        if (instance === this) instance = null
        reportDisconnected("onUnbind")
        // onUnbind 안에서 예외가 밖으로 나가면 ActivityThread.handleUnbindService 가 RuntimeException("Unable to unbind …") 으로 앱을 죽인다.
        return runCatching { super.onUnbind(intent) }.getOrDefault(false)
    }

    override fun onDestroy() {
        isUnbinding = true
        Log.i(TAG, "onDestroy — 접근성 서비스 파괴")
        // v0.1.10 V19-F3 — onUnbind 과 같은 순서(instance 먼저 비운 뒤 통지).
        if (instance === this) instance = null
        reportDisconnected("onDestroy")
        runCatching { streamWorker.shutdownNow() }
        runCatching { screenshotter?.shutdown() }
        runCatching { super.onDestroy() }
    }

    /** 컨트롤러에 서비스 해제를 한 번만 알린다 — 정리 중 예외가 나도 onUnbind/onDestroy 밖으로 던지지 않는다. */
    private fun reportDisconnected(reason: String) {
        if (disconnectReported) return
        disconnectReported = true
        runCatching { PhoneAgentApp.from(this).controller.onAccessibilityDisconnected(reason) }
            .onFailure { Log.w(TAG, "onAccessibilityDisconnected failed during $reason", it) }
    }

    /** 모든 애플리케이션 창 패키지 + 전경 패키지 갱신(분할 화면 포함). 항상 새로 읽는다. */
    fun refreshWindows() {
        val wins = runCatching { windows }.getOrNull().orEmpty()
        val appPackages = ArrayList<String>()
        // v0.2.7 — 한 번의 창 열거로 appPackages · WindowMeta(타입·포커스 포함)를 동시에 만든다(추가 Binder 0).
        val metas = ArrayList<com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta>(wins.size)
        for (w in wins) {
            val type = when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_APPLICATION
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD
                else -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_OVERLAY
            }
            // v0.2.7 — 오버레이·시스템 창(우리 아일랜드·STOP·상태바 등)은 패키지가 필요 없다(창당 w.root Binder 1회 절약).
            val needPkg = type != com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_OVERLAY
            val pkg = if (needPkg) runCatching { w.root?.packageName?.toString() }.getOrNull().orEmpty() else ""
            metas.add(
                com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta(
                    windowId = w.id,
                    displayId = w.displayId,
                    packageName = pkg,
                    type = type,
                    focused = w.isFocused,
                ),
            )
            if (type == com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_APPLICATION && pkg.isNotBlank()) appPackages.add(pkg)
        }
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = activeRoot?.packageName?.toString()
        if (!activePkg.isNullOrBlank() && activePkg !in appPackages) appPackages.add(activePkg)
        // v0.1.8 A06 — 활성 루트를 확인하지 못하면 전경을 「불명(null)」으로 둔다.
        //  이전에는 이전 foregroundPackage 가 그대로 남아 있어 새 화면이 아닌 옛 패키지로 비교났다.
        // v0.2.0 — 창 상태 이벤트의 임시 전경 힌트가 활성 루트와 다르면 활성 루트를 믿는다(위 activePkg).
        foregroundPackage = activePkg?.takeIf { it.isNotBlank() }
        appWindowPackages = appPackages.distinct()
        windowsAtMs = SystemClock.uptimeMillis()
        windowsDirty = false
        windowMetaCache = metas
        windowMetaAtMs = windowsAtMs
        cachedRootWindowId = activeRoot?.windowId
        cachedActiveRoot = activeRoot
    }

    /** v0.2.0 — 창 캐시: 최근 [maxAgeMs] 안에 읽었고 이벤트로 dirty 되지 않았으면 다시 읽지 않는다(요청당 refreshWindows 4~10회 → 1회). */
    fun refreshWindowsCached(maxAgeMs: Long = WINDOW_CACHE_MS): List<String> {
        val now = SystemClock.uptimeMillis()
        if (!windowsDirty && now - windowsAtMs <= maxAgeMs) return appWindowPackages
        refreshWindows()
        return appWindowPackages
    }

    // ------------------------------------------------------------ v0.2.0 스냅샷 저장소
    /** 지금 스냅샷 rev(새 의미 트리를 읽을 때마다 +1). */
    fun currentRev(): Long = snapshotRev.get()

    /** 다음 새 스냅샷의 rev. */
    fun nextRev(): Long = snapshotRev.incrementAndGet()

    /** 캐시 무효화(동작 직후 · 회전 · 이벤트 스트림 스냅샷 직후). */
    fun invalidateSnapshot() {
        cachedTree = null
        cachedSemantic = null
        cachedTreeAtMs = 0L
    }

    /**
     * 의미 트리 읽기 — 한 명령 안에서 스냅샷을 공유한다(중복 재읽기 5~6회 → 1회).
     * @param fresh true = 무조건 새로 읽기(새 rev) · false = [maxAgeMs] 안의 캐시가 있으면 재사용
     */
    fun readSemanticTree(fresh: Boolean = true, maxAgeMs: Long = 0L): TreeSnapshot =
        readSemanticTreeInternal(fresh = fresh, maxAgeMs = maxAgeMs, bumpRev = true)

    /**
     * v0.2.2 (N-5) — fresh 읽기이지만 스냅샷 rev 를 올리지 않는다(`if_none_match` 무변경 확인 전용).
     *  · 같은 화면이면 rev 를 그대로 돌려줘 호출자가 같은 rev 로 계속 스킵할 수 있다(v0.2.1 은 fresh 읽기로 매번 +1).
     *  · 실제로 캡처로 이어지면 뒤따르는 fresh 읽기(afterTree)가 rev 를 올린다.
     */
    fun peekSemanticTree(): TreeSnapshot = readSemanticTreeInternal(fresh = true, maxAgeMs = 0L, bumpRev = false)

    private fun readSemanticTreeInternal(fresh: Boolean, maxAgeMs: Long, bumpRev: Boolean): TreeSnapshot {
        val now = SystemClock.uptimeMillis()
        val cached = cachedTree
        if (!fresh && cached != null && now - cachedTreeAtMs <= maxAgeMs) return cached
        // 새 스냅샷이면 창 목록도 한 번 새로 읽는다(명령당 1회) · 재사용이면 캐시.
        if (fresh) refreshWindows() else refreshWindowsCached()
        // v0.2.7 — fresh 는 방금 refreshWindows 가 읽은 활성 루트 노드를 그대로 쓴다(rootInActiveWindow 재조회 0).
        val root = if (fresh) (cachedActiveRoot ?: runCatching { rootInActiveWindow }.getOrNull()) else runCatching { rootInActiveWindow }.getOrNull()
        val raw = runCatching { treeReader.read(root) }.getOrElse { TreeSnapshot(emptyList(), emptyList(), false, null) }
        val g = lastGeometry
        val sem = SemanticTreePolicy.toSemantic(raw.nodes, g?.screenW ?: 0, g?.screenH ?: 0)
        val merged = TreeSnapshot(
            nodes = sem.nodes,
            packageChain = raw.packageChain,
            truncated = raw.truncated || sem.truncated,
            rootPackage = raw.rootPackage,
            rootWindowId = raw.rootWindowId,
        )
        cachedTree = merged
        cachedSemantic = sem
        cachedTreeAtMs = now
        if (bumpRev) snapshotRev.incrementAndGet()
        return merged
    }

    /** 마지막 의미 트리의 투영(진단·hybrid 판단용) — 없으면 null. */
    fun lastSemantic(): SemanticTree? = cachedSemantic

    /** 마지막 의미 스냅샷의 나이(ms) — 없으면 Long.MAX_VALUE. */
    fun snapshotAgeMs(): Long {
        val at = cachedTreeAtMs
        return if (at <= 0L || cachedTree == null) Long.MAX_VALUE else SystemClock.uptimeMillis() - at
    }

    /**
     * v0.2.0 — 이벤트 기반 settle 대기: [afterSeq] 이후로 UI 이벤트가 하나라도 오면 true, 기한 초과면 false.
     * 컨트롤러의 후검증이 "고정 650ms 대기 + 100ms 폴링" 대신 이벤트가 올 때까지 자고 한 번 깨는 데 쓴다(폴링 0).
     */
    suspend fun awaitUiEvent(afterSeq: Long, timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            if (uiEventSeq.get() > afterSeq) return true
            val remaining = deadline - SystemClock.uptimeMillis()
            if (remaining <= 0L) return false
            kotlinx.coroutines.delay(minOf(remaining, EVENT_WAIT_POLL_MS))
        }
    }

    /** 이벤트 번호 스냅샷 — 후검증 시작 직전에 찍어 둔다. */
    fun eventSeq(): Long = uiEventSeq.get()

    // ------------------------------------------------------------ v0.2.0 이벤트 스트림(변화 diff)
    /** 구독 시작 — 설정을 정규화해 코얼레서를 만든다. 첫 스냅샷(added 전체)은 best-effort 로 바로 보낸다. */
    fun startStream(config: StreamConfig): StreamConfig {
        val cfg = config.normalized
        streamConfig = cfg
        coalescer = EventCoalescer(cfg)
        lastDiffNodes = emptyList()
        emitInitialStreamSnapshot()
        return cfg
    }

    /** 구독 해제 — 비용 0 상태로 돌아간다. */
    fun stopStream() {
        streamConfig = null
        coalescer?.reset()
        coalescer = null
        lastDiffNodes = emptyList()
        trailingScheduled = false
    }

    /** 스트림 진단 상태(JSON 값으로 쓸 맵). */
    fun streamState(): Map<String, Any?> {
        val c = coalescer
        return mapOf(
            "active" to (streamConfig != null),
            "config" to streamConfig,
            "emitted" to (c?.emittedCount ?: 0),
            "pending" to (c?.pending ?: false),
            "rev" to snapshotRev.get(),
            "last_diff_at_ms" to lastDiffAtMs,
            "last_diff_changed" to lastDiffChanged,
            "last_diff_pkg" to lastDiffPkg,
            "event_seq" to uiEventSeq.get(),
            "last_event_type" to lastUiEventType,
            "last_event_at_ms" to lastUiEventAtMs,
        )
    }

    private fun onStreamEvent(reason: String, now: Long) {
        val c = coalescer ?: return
        val due = c.offer(now, reason)
        if (due && !emitInFlight) {
            c.markEmitted(now)
            launchEmit(reason)
        } else if (!trailingScheduled) {
            scheduleTrailingPoll()
        }
    }

    private fun scheduleTrailingPoll() {
        if (trailingScheduled) return
        trailingScheduled = true
        val delay = coalescer?.nextPollDelayMs()?.let { if (it < 0L) 0L else it } ?: 0L
        mainHandler.postDelayed({
            trailingScheduled = false
            val c = coalescer ?: return@postDelayed
            val now = SystemClock.uptimeMillis()
            if (!emitInFlight && c.poll(now)) {
                val reason = c.pendingReason ?: StreamConfig.TYPE_CONTENT
                c.markEmitted(now)
                launchEmit(reason)
            } else if (c.pending) {
                scheduleTrailingPoll()
            }
        }, maxOf(delay, 16L))
    }

    private fun launchEmit(reason: String) {
        emitInFlight = true
        streamWorker.execute {
            try {
                emitDiffNow(reason)
            } catch (t: Throwable) {
                Log.w(TAG, "ui_diff emit failed", t)
            } finally {
                emitInFlight = false
                mainHandler.post { if (coalescer?.pending == true) scheduleTrailingPoll() }
            }
        }
    }

    /** 첫 스냅샷 — 구독 시작 직후 현재 화면 전체를 `added` 로 보낸다. */
    private fun emitInitialStreamSnapshot() {
        streamWorker.execute {
            try {
                emitDiffNow("stream_start")
            } catch (t: Throwable) {
                Log.w(TAG, "ui_diff initial emit failed", t)
            }
        }
    }

    /** 워커 스레드 — 의미 트리 스냅샷을 새로 읽어 이전 diff 와 비교한 `ui_diff` 알림을 만든다. */
    private fun emitDiffNow(reason: String) {
        val tree = readSemanticTree(fresh = true)
        val nodes = SemanticTreePolicy.toDiffNodes(tree.nodes)
        val rev = snapshotRev.get()
        val prev = lastDiffNodes
        val result = UiDiffPolicy.diff(prev, nodes, rev)
        lastDiffNodes = nodes
        lastDiffPkg = foregroundPackage ?: ""
        lastDiffAtMs = System.currentTimeMillis()
        lastDiffChanged = result.changedCount
        val params = UiDiffPolicy.eventJson(result, lastDiffAtMs, lastDiffPkg, reason, settled = true)
        onUiDiff?.invoke(UiDiffPolicy.notificationFrame(params))
    }

    /**
     * v0.1.8 A05 — 활성 화면 지문(동작 전후 변화 관찰용): 전경 패키지 · 앱 창 목록 · 활성 창 트리 다이제스트.
     * 활성 루트를 읽지 못하면 null(관측 불가 — 빈 트리 지문으로 「변화」를 가장하지 않는다).
     * v0.2.0 — 창 캐시 + 스냅샷 캐시([maxAgeMs])를 쓴다.
     */
    fun uiDigest(maxAgeMs: Long = 0L): PostVerifyPolicy.UiDigest? {
        refreshWindowsCached()
        val tree = readSemanticTree(fresh = false, maxAgeMs = maxAgeMs)
        if (tree.nodes.isEmpty() && foregroundPackage == null) return null
        return PostVerifyPolicy.UiDigest(
            foregroundPackage = foregroundPackage,
            windowPackages = appWindowPackages,
            treeDigest = PostVerifyPolicy.digestOf(tree.nodes),
        )
    }

    /** v0.1.8 A05 — 포커스된 편집 노드 스냅샷(입력 텍스트 일치 관찰에만 쓴다 · 원문 보관·전송 0). */
    fun focusedEditableSnapshot(): NodeSnapshot? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull() ?: return null
        return runCatching { treeReader.snapshotOf(focused) }.getOrNull()
    }

    /** v0.1.8 A06 — 활성 루트 창 id. 활성 루트가 없으면 null. */
    fun rootWindowId(): Int? {
        // v0.2.7 — 방금 refreshWindows 가 읽은 값이 있으면(같은 명령 안) rootInActiveWindow Binder 재조회 0.
        val now = SystemClock.uptimeMillis()
        if (!windowsDirty && now - windowsAtMs <= WINDOW_META_TTL_MS) {
            cachedRootWindowId?.let { return it }
        }
        return runCatching { rootInActiveWindow?.windowId }.getOrNull()
    }

    /** v0.2.4 PR-2 — 활성 루트(`rootInActiveWindow`)의 패키지. 읽지 못하면 null. */
    fun rootWindowPackage(): String? = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * v0.2.4 PR-2 — 접근성 창 목록 스냅샷(X21 · tree/screenshot payload `windows[]` · IME 창 예외 판정).
     *  · `window_id` · `display_id`(API 30+) · `package`(창 루트 패키지) · `type`(application|input_method|overlay) · `focused`.
     *  · 창 루트 패키지 조회는 창당 1회(Binder) — 이탈 후보·관찰 응답 시에만 불린다.
     */
    fun windowSnapshot(): List<com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta> {
        // v0.2.7 — 같은 명령 안(≤40ms · dirty 아님)의 반복 호출은 refreshWindows 가 채운 캐시를 그대로 쓴다.
        val now = SystemClock.uptimeMillis()
        val cached = windowMetaCache
        if (cached != null && !windowsDirty && now - windowMetaAtMs <= WINDOW_META_TTL_MS) return cached
        val wins = runCatching { windows }.getOrNull().orEmpty()
        val out = ArrayList<com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta>(wins.size)
        for (w in wins) {
            val type = when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_APPLICATION
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_INPUT_METHOD
                else -> com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_OVERLAY
            }
            val pkg = if (type == com.chunbong.phoneagent.core.V024GuardPolicy.WINDOW_TYPE_OVERLAY) "" else runCatching { w.root?.packageName?.toString() }.getOrNull().orEmpty()
            out.add(
                com.chunbong.phoneagent.core.V024GuardPolicy.WindowMeta(
                    windowId = w.id,
                    displayId = w.displayId,
                    packageName = pkg,
                    type = type,
                    focused = w.isFocused,
                ),
            )
        }
        windowMetaCache = out
        windowMetaAtMs = now
        return out
    }

    /** v0.1.8 A06 — 현재 화면 회전(Display rotation). 읽지 못하면 -1. */
    fun displayRotation(): Int = runCatching { display?.rotation ?: -1 }.getOrDefault(-1)

    /** 포커스된 편집 필드(입력 대상) — 없으면 null. */
    fun focusedEditable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }

    /** 접근성 서비스 컨텍스트에서 화면 기하를 측정한다(v1.2 §13-4). */
    fun refreshGeometry() {
        val geometry = runCatching {
            val wm = getSystemService(WindowManager::class.java)
            val windowMetrics = wm.currentWindowMetrics
            val bounds = windowMetrics.bounds
            val insets = windowMetrics.windowInsets
            val density = resources.displayMetrics.density
            // 컷아웃 사각형 여러 개(가로 모드의 가장자리 컷아웃 등) 중 위쪽 가운데 것 하나만 고른다(v0.1.4).
            val cutouts = insets.displayCutout?.boundingRects.orEmpty().map {
                IslandGeometry.CutoutRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
            }
            val cutout = IslandGeometry.pickTopCutout(cutouts, bounds.width(), density)
            // 컷아웃 사각형 자체의 min(w,h)×0.78 (SM_S928N: Rect(686,0-754,128) → 68×0.78 = 53.04px)
            val holeD = IslandGeometry.holeDiameter(
                bounds.width(),
                cutout?.left, cutout?.top, cutout?.right, cutout?.bottom,
                density,
            )
            val statusBar = insets.getInsets(WindowInsets.Type.statusBars()).top.toFloat()
            val navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom.toFloat()
            val cx = IslandGeometry.centerX(bounds.width(), cutout?.centerX, density)
            val cy = IslandGeometry.centerY(statusBar, density)
            ScreenGeometry(bounds.width(), bounds.height(), cx, cy, holeD, statusBar, navBottom, density)
        }.getOrNull() ?: return
        lastGeometry = geometry
        PhoneAgentApp.from(this).controller.onGeometryChanged(geometry)
    }

    /** v0.1.11 — STOP 엣지 배치용 화면 기하(우측 상단 엣지 핸들 · 아일랜드 아래 · 상태바 인셋). */
    fun stopEdgeGeometry(): StopEdgeGeometry? {
        val g = lastGeometry ?: refreshGeometry().let { lastGeometry } ?: return null
        return StopEdgeGeometry(
            screenW = g.screenW.toFloat(),
            screenH = g.screenH.toFloat(),
            statusBarInset = g.statusBarInset,
            density = g.density,
        )
    }

    /** v0.2.0 — 화면 읽기 모드 안내(hybrid): 지금 상태의 읽기 수단과 `needs_screenshot` 힌트. */
    fun readModeHint(appMapMatched: Boolean): Pair<String, Boolean> {
        val sem = cachedSemantic
        val needsShot = HybridReadPolicy.needsScreenshot(sem?.textNodeCount ?: 0, sem?.nodes?.size ?: 0)
        val mode = HybridReadPolicy.chooseMode(streamConfig != null, appMapMatched, needsShot)
        return mode.key to needsShot
    }

    companion object {
        private const val TAG = "AgentA11yService"

        /** 창 캐시 기본 수명(ms) — 이벤트로 dirty 되면 무시된다. */
        const val WINDOW_CACHE_MS = 120L
        /** v0.2.7 — windowSnapshot/rootWindowId 캐시 수명(ms) — 같은 명령 처리(수십 ms) 안의 반복 Binder 조회만 줄인다. */
        const val WINDOW_META_TTL_MS = 40L
        /** 이벤트 settle 대기 폴링 간격(ms) — 대기는 이벤트가 오면 즉시 깨는 짧은 잠자기다. */
        private const val EVENT_WAIT_POLL_MS = 20L

        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
