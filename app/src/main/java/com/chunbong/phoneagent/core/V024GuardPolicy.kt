package com.chunbong.phoneagent.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.security.MessageDigest

/**
 * v0.2.4 **PR-2 — 전경·취소 보강** 가드 정책 (순수 Kotlin · Android 의존 0 · JVM 단위 테스트 대상).
 *
 * 정본: `docs/V024_CONTRACTS.md` · `work/phone-agent-v024-prep-2026-12-27/CONTRACTS.md` §3.2·§3.3·§3.9
 * 감사 근거: `V024_AUDIT_EDGE30.md` X17 · X21 · X25 · X30.
 *
 *  · **foreground_abort(X17 인접 · X21 전경)** — `expected_package` 밖 전경이면 즉시 ABORT(복귀 유예 0).
 *    IME 창은 **실제 애플리케이션 창 소유 패키지(`activeAppPackage`)가 허용 목록 안일 때만** `allow_ime_window`.
 *  · **multi_window_binding(X21)** — 애플리케이션 창 후보(`type=application` · 패키지 있음)가 2개 이상이면
 *    첫 관찰에서 결합한 `(window_id, display_id)` 가 정확히 하나와 일치할 때만 허용, 아니면 `ambiguous_window`.
 *  · **webview_doc_binding(X17)** — 웹뷰 트리는 문서 세대 `doc_generation`(구조·텍스트 SHA-256 다이제스트 16자 · 원문 미저장)을
 *    세션에서 승인·고정하고, 승인 세대와 다르거나 없으면 쓰기 비활성(`webview_document_unverified`).
 *  · **X25 후반** — 잠금(`locked`)·화면 꺼짐(`screen_off`) 상태에서 세션 시작 차단.
 *  · **X30** — 롱폴 반환 직전 재확인 코드는 PR-1 `V024Contract.pollTerminationCode` 를 그대로 쓴다(브리지도 같은 우선순위).
 */
object V024GuardPolicy {

    const val WINDOW_TYPE_APPLICATION = "application"
    const val WINDOW_TYPE_INPUT_METHOD = "input_method"
    const val WINDOW_TYPE_OVERLAY = "overlay"

    const val WINDOW_KIND_APP = "app"
    const val WINDOW_KIND_IME = "ime"

    const val CODE_OK = "ok"
    const val CODE_ALLOW_IME_WINDOW = "allow_ime_window"
    const val CODE_FOREGROUND_ESCAPED = V024Contract.FOREGROUND_ESCAPED
    const val CODE_AMBIGUOUS_WINDOW = "ambiguous_window"
    const val CODE_WEBVIEW_DOCUMENT_UNVERIFIED = "webview_document_unverified"
    const val CODE_LOCKED = "locked"
    const val CODE_SCREEN_OFF = "screen_off"

    // ────────────────────────────────────────────────────────────────
    // 1. 창 메타 (X21 · tree/screenshot payload 의 windows[] · window_id · display_id)
    // ────────────────────────────────────────────────────────────────

    /** 접근성 창 1개 — `windows[] = {window_id, display_id, package, type: application|input_method|overlay, focused}`. */
    data class WindowMeta(
        val windowId: Int,
        val displayId: Int,
        val packageName: String,
        val type: String = WINDOW_TYPE_APPLICATION,
        val focused: Boolean = false,
    ) {
        val windowRef: Pair<Int, Int> get() = windowId to displayId

        /** X21 후보 — 애플리케이션 창(`type=application`)이고 패키지가 있는 창. IME·오버레이 창은 제외. */
        val isAppWindow: Boolean get() = type == WINDOW_TYPE_APPLICATION && packageName.isNotBlank()

        fun toJson(): JsonObject = buildJsonObject {
            put("window_id", JsonPrimitive(windowId))
            put("display_id", JsonPrimitive(displayId))
            put("package", JsonPrimitive(packageName))
            put("type", JsonPrimitive(type))
            put("focused", JsonPrimitive(focused))
        }

        companion object {
            fun parse(o: JsonObject?): WindowMeta? {
                if (o == null) return null
                val id = (o["window_id"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull() ?: return null
                val display = (o["display_id"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull() ?: -1
                val pkg = (o["package"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                val type = (o["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: WINDOW_TYPE_APPLICATION
                val focused = (o["focused"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull() ?: false
                return WindowMeta(windowId = id, displayId = display, packageName = pkg, type = type, focused = focused)
            }

            fun parseList(arr: JsonArray?): List<WindowMeta> =
                arr?.mapNotNull { (it as? JsonObject)?.let { o -> parse(o) } }.orEmpty()
        }
    }

    /** 창 목록 JSON 배열(`windows[]`). */
    fun windowsJson(windows: List<WindowMeta>): JsonArray = JsonArray(windows.map { it.toJson() })

    /** 앱 창 후보 — `type=application` + 패키지 있음(IME·오버레이 제외). */
    fun appWindows(windows: List<WindowMeta>): List<WindowMeta> = windows.filter { it.isAppWindow }

    /**
     * X21 — 첫 관찰에서 결합할 승인 창 세대. 앱 창이 **정확히 1개**일 때만 `(window_id, display_id)` 결합, 아니면 null(모호).
     */
    fun bindWindow(windows: List<WindowMeta>): Pair<Int, Int>? {
        val apps = appWindows(windows)
        return if (apps.size == 1) apps[0].windowRef else null
    }

    /**
     * X21 — 동일 앱 복수 창 판정. null 이면 허용, `ambiguous_window` 면 동작 차단.
     *  · 앱 창 ≤ 1: 결합한 창이 있는데 그 창이 바뀌었으면 `ambiguous_window`(재결합 전 동작 금지)
     *  · 앱 창 ≥ 2: 결합 창이 null 이거나, 일치 창이 정확히 1개가 아니면 `ambiguous_window`
     */
    fun windowBindingVerdict(windows: List<WindowMeta>, boundWindow: Pair<Int, Int>?): String? {
        val wins = appWindows(windows)
        if (wins.size <= 1) {
            if (boundWindow != null && wins.isNotEmpty() && wins[0].windowRef != boundWindow) return CODE_AMBIGUOUS_WINDOW
            return null
        }
        if (boundWindow == null) return CODE_AMBIGUOUS_WINDOW
        return if (wins.count { it.windowRef == boundWindow } == 1) null else CODE_AMBIGUOUS_WINDOW
    }

    // ────────────────────────────────────────────────────────────────
    // 2. 전경 정책 (X25 · foreground_abort)
    // ────────────────────────────────────────────────────────────────

    /** 전경 판정 결과. `abort=true` 면 즉시 ABORT(복귀 유예 0). */
    data class ForegroundVerdict(
        val code: String,
        val abort: Boolean,
        val actual: String?,
        val detail: String = "",
    ) {
        val allowed: Boolean get() = !abort
    }

    /** BOOTSTRAP 단계에서 `open_app` 뒤 허용되는 제한 재관찰 횟수(프로토타입 `MAX_BOOTSTRAP_READS = 3`). */
    const val MAX_BOOTSTRAP_READS = 3

    const val PHASE_BOOTSTRAP = "BOOTSTRAP"
    const val PHASE_ACTIVE = "ACTIVE"

    /**
     * BOOTSTRAP → ACTIVE 전경 판단(프로토타입 `evaluate_foreground` 와 같은 규칙).
     *  · `expected` 가 비어 있으면 구형(v0.2.3) 세션 — 전경 제한 없음(`ok`)
     *  · `actual ∈ expected` → `ok`
     *  · IME 창(`windowKind == "ime"`)이고 실제 앱 창(`activeAppPackage`)이 허용 목록 안이면 `allow_ime_window`
     *    — 키보드 패키지를 허용 목록에 넣지 않는다.
     *  · BOOTSTRAP: 아직 열지 않았으면 `bootstrap_allow_open_only` · 재관찰 3회 초과면 `foreground_unknown`(abort) · 그 전엔 `bootstrap_wait`
     *  · ACTIVE(기본): 허용 밖이면 `foreground_escaped`(abort) — 복귀 유예 0.
     */
    fun evaluateForeground(
        expected: List<String>,
        actual: String?,
        windowKind: String = WINDOW_KIND_APP,
        activeAppPackage: String? = null,
        phase: String = PHASE_ACTIVE,
        opened: Boolean = false,
        bootstrapReads: Int = 0,
    ): ForegroundVerdict {
        if (expected.isEmpty()) return ForegroundVerdict(CODE_OK, abort = false, actual = actual)
        if (actual != null && actual in expected) return ForegroundVerdict(CODE_OK, abort = false, actual = actual)
        if (windowKind == WINDOW_KIND_IME && activeAppPackage != null && activeAppPackage in expected) {
            return ForegroundVerdict(CODE_ALLOW_IME_WINDOW, abort = false, actual = actual)
        }
        if (phase == PHASE_BOOTSTRAP) {
            if (!opened) return ForegroundVerdict("bootstrap_allow_open_only", abort = false, actual = actual)
            if (bootstrapReads >= MAX_BOOTSTRAP_READS) {
                return ForegroundVerdict("foreground_unknown", abort = true, actual = actual, detail = "target app not foreground after open_app")
            }
            return ForegroundVerdict("bootstrap_wait", abort = false, actual = actual)
        }
        return ForegroundVerdict(
            CODE_FOREGROUND_ESCAPED,
            abort = true,
            actual = actual,
            detail = "${actual ?: "null"} not in $expected",
        )
    }

    // ────────────────────────────────────────────────────────────────
    // 3. 웹뷰 문서 세대 (X17 · webview_doc_binding)
    // ────────────────────────────────────────────────────────────────

    /** 문서 세대 다이제스트 입력 노드 — 원문 텍스트는 결과에 싣지 않고 SHA-256 입력으로만 섞는다. */
    data class DocNode(
        val className: String,
        val viewId: String,
        val bounds: List<Int>,
        val depth: Int,
        val text: String = "",
        val description: String = "",
    )

    private val WEBVIEW_MARKERS = listOf("WebView", "webview")

    fun isWebviewNode(className: String, viewId: String): Boolean {
        val idLower = viewId.lowercase()
        return WEBVIEW_MARKERS.any { className.contains(it) || idLower.contains(it.lowercase()) }
    }

    fun isWebview(nodes: List<DocNode>): Boolean = nodes.any { isWebviewNode(it.className, it.viewId) }

    /**
     * 문서 세대 — 웹뷰가 아닌 네이티브 트리면 null. 웹뷰면 노드 구조·텍스트를 섞은 SHA-256 앞 16자(`doc-…`).
     * 같은 문서면 같은 값, 문서가 교체되면 값이 달라진다(X17). 원문 텍스트 자체는 payload 에 새로 싣지 않는다.
     */
    fun docGeneration(nodes: List<DocNode>): String? {
        if (!isWebview(nodes)) return null
        val digest = MessageDigest.getInstance("SHA-256")
        fun put(s: String) {
            digest.update(s.toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        for (n in nodes) {
            put(n.className)
            put(n.viewId)
            put(n.bounds.joinToString(","))
            put(n.depth.toString())
            put(n.text.length.toString())
            put(n.description.length.toString())
            put(n.text)
            put(n.description)
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return "doc-" + hex.take(16)
    }

    /**
     * X17 — 웹뷰 쓰기 판정. null 이면 허용, `webview_document_unverified` 면 쓰기 비활성.
     *  · 웹뷰가 아니면(네이티브 검색창 — 양성 대조) 문서 세대 없이도 허용
     *  · 웹뷰면 문서 세대가 없거나 승인 세대와 다르면 차단
     */
    fun webviewWriteVerdict(nodes: List<DocNode>, approvedDocGeneration: String?): String? {
        if (!isWebview(nodes)) return null
        val doc = docGeneration(nodes) ?: return CODE_WEBVIEW_DOCUMENT_UNVERIFIED
        if (approvedDocGeneration.isNullOrBlank() || doc != approvedDocGeneration) return CODE_WEBVIEW_DOCUMENT_UNVERIFIED
        return null
    }

    // ────────────────────────────────────────────────────────────────
    // 4. 세션 시작 차단 (X25 후반 — 잠금·화면 꺼짐)
    // ────────────────────────────────────────────────────────────────

    /** 잠금 상태 시작 차단 — `locked` 또는 `screen_off`, 아니면 null(시작 허용). 세션·epoch 를 만들지 않는다. */
    fun sessionStartBlockCode(locked: Boolean, interactive: Boolean): String? = when {
        locked -> CODE_LOCKED
        !interactive -> CODE_SCREEN_OFF
        else -> null
    }
}

/**
 * v0.2.4 PR-2 — **세션 epoch 별 전경 계약 상태**(`foreground_abort` · `multi_window_binding` · `webview_doc_binding`).
 *
 * 컨트롤러는 명시 `session_start`(새 epoch)마다 [onSessionStart] 로 계약을 걸고,
 * `onWindowChanged`·직렬화 전 재검사에서 이탈이 확정되면 [recordEscape] 로 같은 epoch 의 추가 UI 명령을 0으로 만든다
 * (복귀 유예 0 — 새 `session_start` 또는 `session_end` 전까지 `blocksCommand` 가 참).
 */
class ForegroundGuard {

    /** 전경 이탈 확정 기록 — 4012 응답의 `expected`·`actual`·`at_step` 원본. */
    data class Escape(val epoch: Long, val expected: List<String>, val actual: String?, val atStep: String)

    var epoch: Long = 0L
        private set
    var expectedPackage: List<String> = emptyList()
        private set
    var escape: Escape? = null
        private set
    /** X21 — 첫 관찰로 결합한 승인 창 세대 `(window_id, display_id)`. */
    var boundWindow: Pair<Int, Int>? = null
        private set
    /** X17 — 세션에서 승인한 웹뷰 문서 세대(첫 웹뷰 관찰에서 고정). */
    var approvedDocGeneration: String? = null
        private set

    /** 명시 `session_start` — 새 epoch 계약 시작(이전 이탈 차단 해제 · 창·문서 결합 초기화). */
    fun onSessionStart(epoch: Long, expectedPackage: List<String>) {
        this.epoch = epoch
        this.expectedPackage = expectedPackage
        this.escape = null
        this.boundWindow = null
        this.approvedDocGeneration = null
    }

    /** 전경 이탈 확정 — 같은 epoch 의 추가 UI 명령 0(복귀 유예 0). */
    fun recordEscape(epoch: Long, expected: List<String>, actual: String?, atStep: String): Escape {
        val e = Escape(epoch = epoch, expected = expected.toList(), actual = actual, atStep = atStep)
        escape = e
        return e
    }

    /** 이탈 확정 상태인가(새 session_start·session_end 전까지). */
    fun isAborted(): Boolean = escape != null

    /** 이탈 확정 뒤 차단되는 명령 — UI·관찰 명령 전부. `session_start/end/status·status·stop·hello·stream_state/stop` 은 허용. */
    fun blocksCommand(method: String): Boolean = escape != null && method in UI_COMMAND_METHODS

    /** 세션 종료(정상) — 이탈 차단 해제. 다음 계약은 명시 `session_start` 로만 건다. */
    fun onSessionEnd() {
        escape = null
        boundWindow = null
        approvedDocGeneration = null
        expectedPackage = emptyList()
    }

    /** X21 — 아직 결합 전이면 첫 관찰에서 결합(단일 앱 창일 때만). */
    fun bindWindowIfNeeded(windows: List<V024GuardPolicy.WindowMeta>): Pair<Int, Int>? {
        if (boundWindow == null) boundWindow = V024GuardPolicy.bindWindow(windows)
        return boundWindow
    }

    /** v0.2.7 — 같은 앱 서브 창 전환(바텀시트·다이얼로그)으로 활성 창이 바뀌었을 때 결합을 갱신한다(V027WindowPolicy). */
    fun rebindWindow(ref: Pair<Int, Int>?) {
        if (ref != null) boundWindow = ref
    }

    fun windowVerdict(windows: List<V024GuardPolicy.WindowMeta>): String? =
        V024GuardPolicy.windowBindingVerdict(windows, boundWindow)

    /** v0.2.4 PR-3 — BOOTSTRAP → ACTIVE 전이 뒤 창·문서 결합을 새로 시작한다(런처 관찰로 결합된 값이 없도록 초기화). */
    fun restartBindings() {
        boundWindow = null
        approvedDocGeneration = null
    }

    /** X17 — 세션 첫 웹뷰 관찰에서 문서 세대를 승인·고정한다(이후 값이 달라도 재승인하지 않는다). */
    fun bindDocGenerationIfNeeded(docGeneration: String?): String? {
        if (docGeneration != null && approvedDocGeneration == null) approvedDocGeneration = docGeneration
        return approvedDocGeneration
    }

    fun docWriteVerdict(nodes: List<V024GuardPolicy.DocNode>): String? =
        V024GuardPolicy.webviewWriteVerdict(nodes, approvedDocGeneration)

    companion object {
        /** 세션 UI 명령(관찰 포함) — 이탈 확정 뒤 0개. v0.2.5 — batch·wait_for_text·wait_idle 포함. */
        val UI_COMMAND_METHODS: Set<String> = setOf(
            "tree", "screenshot", "tap", "tap_node", "long_press", "type_text", "swipe", "key", "open_app", "stream_start",
            "batch", "wait_for_text", "wait_idle",
        )

        /** 쓰기 명령(X17 웹뷰 문서 세대 검사 대상). v0.2.5 — batch(내부 단계 포함) 포함. */
        val WRITE_METHODS: Set<String> = setOf("tap", "tap_node", "long_press", "type_text", "swipe", "key", "batch")
    }
}
