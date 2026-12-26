package com.chunbong.phoneagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.res.Configuration
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.engine.AccessibilityBackend
import com.chunbong.phoneagent.engine.NodeSnapshot
import com.chunbong.phoneagent.engine.NodeTreeReader
import com.chunbong.phoneagent.engine.PostVerifyPolicy
import com.chunbong.phoneagent.engine.Screenshotter
import com.chunbong.phoneagent.overlay.StopSnapPlanner
import com.chunbong.phoneagent.overlay.island.IslandGeometry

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
 *   접근성 서비스 컨텍스트 값이 펀치홀 중심·상태바 높이와 일치하는지는 `[미확인 18]`.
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                refreshWindows()
                PhoneAgentApp.from(this).controller.onWindowChanged(foregroundPackage)
            }
        }
    }

    override fun onInterrupt() = Unit

    /**
     * 화면 회전·분할 화면·폴드 변경 시 기하를 다시 읽는다(v0.1.4).
     * 이전에는 서비스 연결·세션 재개 때만 읽어, 회전 뒤 STOP 위치·아일랜드 기준선이 예전 화면 그대로였다.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshGeometry()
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
        runCatching { super.onDestroy() }
    }

    /** 컨트롤러에 서비스 해제를 한 번만 알린다 — 정리 중 예외가 나도 onUnbind/onDestroy 밖으로 던지지 않는다. */
    private fun reportDisconnected(reason: String) {
        if (disconnectReported) return
        disconnectReported = true
        runCatching { PhoneAgentApp.from(this).controller.onAccessibilityDisconnected(reason) }
            .onFailure { Log.w(TAG, "onAccessibilityDisconnected failed during $reason", it) }
    }

    /** 모든 애플리케이션 창 패키지 + 전경 패키지 갱신(분할 화면 포함). */
    fun refreshWindows() {
        val wins = runCatching { windows }.getOrNull().orEmpty()
        val appPackages = ArrayList<String>()
        for (w in wins) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val pkg = runCatching { w.root?.packageName?.toString() }.getOrNull()
            if (!pkg.isNullOrBlank()) appPackages.add(pkg)
        }
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (!activePkg.isNullOrBlank() && activePkg !in appPackages) appPackages.add(activePkg)
        // v0.1.8 A06 — 활성 루트를 확인하지 못하면 전경을 「불명(null)」으로 둔다.
        //  이전에는 이전 foregroundPackage 가 그대로 남아 있어 새 화면이 아닌 옛 패키지로 비교났다.
        foregroundPackage = activePkg?.takeIf { it.isNotBlank() }
        appWindowPackages = appPackages.distinct()
    }

    /**
     * v0.1.8 A05 — 활성 화면 지문(동작 전후 변화 관찰용): 전경 패키지 · 앱 창 목록 · 활성 창 트리 다이제스트.
     * 활성 루트를 읽지 못하면 null(관측 불가 — 빈 트리 지문으로 「변화」를 가장하지 않는다).
     */
    fun uiDigest(): PostVerifyPolicy.UiDigest? {
        refreshWindows()
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val tree = runCatching { treeReader.read(root) }.getOrNull() ?: return null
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
    fun rootWindowId(): Int? = runCatching { rootInActiveWindow?.windowId }.getOrNull()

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

    /** STOP 창 배치 계산기(고정 3위치). */
    fun stopSnapPlanner(): StopSnapPlanner? {
        val g = lastGeometry ?: refreshGeometry().let { lastGeometry } ?: return null
        val stopSize = g.density * STOP_SIZE_DP
        val margin = g.density * STOP_MARGIN_DP
        return StopSnapPlanner(
            screenW = g.screenW.toFloat(),
            screenH = g.screenH.toFloat(),
            navInsetBottom = g.navInsetBottom,
            statusBarInset = g.statusBarInset,
            stopSize = stopSize,
            margin = margin,
        )
    }

    companion object {
        private const val TAG = "AgentA11yService"

        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        const val STOP_SIZE_DP = 56f
        const val STOP_MARGIN_DP = 16f

        fun isConnected(): Boolean = instance != null
    }
}
