package com.chunbong.phoneagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.res.Configuration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.chunbong.phoneagent.PhoneAgentApp
import com.chunbong.phoneagent.engine.AccessibilityBackend
import com.chunbong.phoneagent.engine.NodeTreeReader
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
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
        PhoneAgentApp.from(this).controller.onAccessibilityDisconnected()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        PhoneAgentApp.from(this).controller.onAccessibilityDisconnected()
        if (instance === this) instance = null
        super.onDestroy()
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
        if (!activePkg.isNullOrBlank()) {
            foregroundPackage = activePkg
            if (activePkg !in appPackages) appPackages.add(activePkg)
        } else if (foregroundPackage == null && appPackages.isNotEmpty()) {
            foregroundPackage = appPackages.first()
        }
        appWindowPackages = appPackages.distinct()
    }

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
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        const val STOP_SIZE_DP = 56f
        const val STOP_MARGIN_DP = 16f

        fun isConnected(): Boolean = instance != null
    }
}
