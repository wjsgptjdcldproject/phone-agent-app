package com.chunbong.phoneagent.net

import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.LinkEpochTracker
import com.chunbong.phoneagent.core.Protocol
import com.chunbong.phoneagent.core.RpcRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * 아웃바운드 리버스 WSS 클라이언트 — **폰 → 메인 PC 브리지** (ON 세션 동안만).
 * · 폰은 리스닝 소켓이 없다(0개).
 * · 주소는 MagicDNS 호스트명만(`wss://desktop-pn4ejcq.tail829baf.ts.net:PORT/ws`) · IP 직접 접속 금지.
 * · 자체 서명 인증서 **지문(SHA-256) 고정 + DNS SAN 일치** 검증(TOFU 없음). 지문이 다르면 절대 연결하지 않는다.
 * · 첫 프레임 `hello`(버전·caps·토큰). 토큰은 AndroidKeyStore 암호화 저장값을 [tokenProvider] 로 받는다.
 * · heartbeat 30초(OkHttp pingInterval) · 프레임 상한 4MiB · 백오프 1→2→4→8→16→30초.
 * · 끊기면 폰이 다시 부른다(재연결 주도권이 폰에 있다). Doze 로 끊긴 동안 밀린 명령은 재생하지 않는다(명령 큐 없음).
 *
 * v0.1.8 A09 — 소켓 변경을 **단일 actor**(전용 단일 스레드 [scheduler])로 모은다.
 *  · 소켓을 열 때마다 연결 세대([LinkEpochTracker])를 새로 발급하고, 모든 수신 프레임·상태 콜백에 그 세대를 실어 보낸다.
 *  · 응답은 `send(text, expectedEpoch)` — **그 세대의 소켓**으로만 보낸다. 세대가 바뀌었으면 false(전송 안 함).
 *  · 옛 소켓의 콜백은 `ws !== webSocket` 또는 세대 불일치로 전부 버린다.
 */
class ReverseWssClient(
    private val host: String = PcBridgeSpec.HOST,
    private val port: Int = PcBridgeSpec.DEFAULT_PORT,
    private val pinnedSha256: String,
    private val tokenProvider: () -> String?,
    /** 최초 페어링의 1회용 페어 코드(TTL 120초) — 있으면 hello 의 `code` 로 보낸다. */
    private val pairCodeProvider: () -> String? = { null },
    /** 인증된 세대의 수신 프레임(세대, 텍스트) — actor 스레드에서 불린다. */
    private val onFrame: (epoch: Long, text: String) -> Unit,
    /** 상태 변화(상태, 세대) — actor 스레드에서 불린다. */
    private val onState: (state: LinkState, epoch: Long) -> Unit = { _, _ -> },
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "phone-agent-wss").apply { isDaemon = true }
    },
) {
    enum class LinkState { IDLE, CONNECTING, AUTHENTICATED, RECONNECT_WAIT, STOPPED }

    @Volatile
    var state: LinkState = LinkState.IDLE
        private set

    /** v0.1.13 — 마지막 끊김 사유(정직한 구분: `pong_timeout`·`replaced`·`timeout`·`socketexception` …) — 브리지가 보낸 close reason 또는 실패 예외 종류. */
    @Volatile
    var lastDisconnectReason: String? = null
        private set

    /** v0.1.13 — 마지막 끊김 시각(epoch ms · 진단용). */
    @Volatile
    var lastDisconnectAtMs: Long = 0L
        private set

    /** v0.1.13 — 마지막 인증 성공 시각(epoch ms · 진단용, 비밀값 0). */
    @Volatile
    var lastConnectedAtMs: Long = 0L
        private set

    private val epochs = LinkEpochTracker()

    /** 지금 현재 연결 세대(마지막으로 소켓을 연 세대). */
    val currentEpoch: Long get() = epochs.current

    // ---- actor 전용 상태 — 오직 scheduler 단일 스레드에서만 읽고 쓴다 ----
    private var ws: WebSocket? = null
    private var attempt: Int = 0
    private var stopped: Boolean = true
    private var retryTask: ScheduledFuture<*>? = null
    private var authTimeoutTask: ScheduledFuture<*>? = null
    private var awaitingHello: Boolean = false
    /** v0.1.13 — 이번 연결 시도를 시작한 단조 시각(elapsedRealtime) · 마지막 reconnectNow 요청 시각. */
    private var connectStartedAtMs: Long = 0L
    private var lastReconnectRequestAtMs: Long = 0L

    /** send() 용 스냅샷 — (인증된 세대, 그 세대의 소켓) 불변 쌍. actor 가 갱신한다. */
    @Volatile
    private var authedSocket: Pair<Long, WebSocket>? = null

    private val client: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(pinnedSslSocketFactory(host, pinnedSha256), pinnedTrustManager(host, pinnedSha256))
        .hostnameVerifier { hostname, _ -> hostname.equals(host, ignoreCase = true) }
        // v0.1.13 — half-open TCP(NAT·Tailscale 끊김)를 빨리 감지하도록 OkHttp pingInterval 을 30초→15초로 줄였다.
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** 모든 변경을 단일 actor 스레드로 직렬화한다. */
    private fun actor(block: () -> Unit) {
        try {
            scheduler.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    Log.w(TAG, "actor task failed", t)
                }
            }
        } catch (_: RejectedExecutionException) {
            // 이미 shutdown 된 클라이언트 — 할 일 없음.
        }
    }

    fun connect() = actor { doConnect() }

    /** 즉시 재연결(네트워크 복귀·화면 켜짐·잠금 해제) — 백오프 대기를 건너뛰고 새 소켓을 연다. */
    fun reconnectNow() = actor { doReconnectNow() }

    fun disconnect() = actor { doDisconnect() }

    fun shutdown() {
        actor { doDisconnect() }
        scheduler.shutdown()
    }

    /** 지금 재연결 대기 중인가(진단·UI 용). */
    fun isWaitingReconnect(): Boolean = state == LinkState.RECONNECT_WAIT

    /**
     * **요청이 온 세대의 연결**로만 프레임을 보낸다(응답 전용 — 명령 큐 없음).
     * 세대가 바뀌었거나(재연결·OFF) 인증 전이면 false — 다른 연결로 결과가 섞이지 않는다.
     */
    fun send(text: String, expectedEpoch: Long): Boolean {
        if (text.toByteArray(Charsets.UTF_8).size > Guardrails.MAX_FRAME_BYTES) return false
        if (state != LinkState.AUTHENTICATED) return false
        if (!epochs.maySend(expectedEpoch)) return false
        val authed = authedSocket ?: return false
        if (authed.first != expectedEpoch) return false
        return runCatching { authed.second.send(text) }.getOrDefault(false)
    }

    private fun doConnect() {
        if (!PcBridgeSpec.isAllowedHost(host)) {
            stopped = true
            setState(LinkState.STOPPED)
            return
        }
        if (TlsPin.normalizeFingerprint(pinnedSha256) == null) {
            // 지문이 없거나 형식이 틀리면 연결하지 않는다(재페어링 필요).
            stopped = true
            setState(LinkState.STOPPED)
            return
        }
        stopped = false
        attempt = 0
        lastReconnectRequestAtMs = 0L
        cancelRetry()
        cancelAuthTimeout()
        awaitingHello = false
        // 이전 소켓이 남아 있으면 정리한 뒤 새로 연다(중복 소켓 0).
        val previous = ws
        ws = null
        authedSocket = null
        runCatching { previous?.cancel() }
        openSocket()
    }

    /**
     * 즉시 재연결(네트워크 복귀·화면 켜짐·잠금 해제) — 백오프 대기를 건너뛰고 새 소켓을 연다.
     * v0.1.13: 연속 콜백(available→caps→link) 동안 두 번 새 소켓을 열지 않지만,
     *  CONNECTING 이 [CONNECT_STALE_MS] 넘게 끝나지 않으면(옛 망에 반쯤 열린 소켓) 그 시도를 버리고 새로 연다.
     */
    private fun doReconnectNow() {
        if (stopped) return
        val now = SystemClock.elapsedRealtime()
        // 콜백 폭주 — 방금 새 소켓을 열었으면 건너뛴다.
        if (lastReconnectRequestAtMs != 0L && now - lastReconnectRequestAtMs in 0 until RECONNECT_REQUEST_DEDUPE_MS) return
        if (ws != null && state == LinkState.CONNECTING && now - connectStartedAtMs < CONNECT_STALE_MS) {
            // 이미 새 소켓을 여는 중(짧음) — 중복 재연결 요청으로 취급.
            cancelRetry()
            lastReconnectRequestAtMs = now
            return
        }
        lastReconnectRequestAtMs = now
        cancelRetry()
        cancelAuthTimeout()
        awaitingHello = false
        attempt = 0
        val previous = ws
        val prevState = state
        ws = null
        authedSocket = null
        runCatching { previous?.cancel() }
        Log.i(TAG, "reconnectNow — 새 소켓(직전 상태=$prevState · 시도 경과 ${if (connectStartedAtMs == 0L) -1 else now - connectStartedAtMs}ms)")
        openSocket()
    }

    private fun doDisconnect() {
        stopped = true
        cancelRetry()
        cancelAuthTimeout()
        awaitingHello = false
        authedSocket = null
        val previous = ws
        ws = null
        runCatching { previous?.close(NORMAL_CLOSE, "off") }
        epochs.markClosed(epochs.current)
        if (state != LinkState.STOPPED) {
            lastDisconnectReason = REASON_LOCAL_DISCONNECT
            lastDisconnectAtMs = System.currentTimeMillis()
        }
        setState(LinkState.STOPPED)
    }

    private fun openSocket() {
        if (stopped) return
        // 새 연결 세대 — 이전 세대의 인증·응답 전송 권한은 즉시 무효가 된다(A09).
        val epoch = epochs.openNew()
        authedSocket = null
        connectStartedAtMs = SystemClock.elapsedRealtime()
        setState(LinkState.CONNECTING, epoch)
        val request = Request.Builder().url(PcBridgeSpec.wsUrl(port)).build()
        ws = client.newWebSocket(request, SocketListener(epoch))
    }

    private fun cancelRetry() {
        retryTask?.cancel(false)
        retryTask = null
    }

    private fun cancelAuthTimeout() {
        authTimeoutTask?.cancel(false)
        authTimeoutTask = null
    }

    /**
     * hello 응답 대기 상한(v0.1.4 · A09 세대 확인) — 브리지에 TCP가 붙어도 hello 응답이 안 오면
     * 상태가 CONNECTING 에서 영원히 머물렀다. 10초 안에 응답이 없으면 그 세대의 소켓만 끊는다.
     */
    private fun armAuthTimeout(webSocket: WebSocket, epoch: Long) {
        cancelAuthTimeout()
        authTimeoutTask = scheduler.schedule({
            actor {
                if (awaitingHello && ws === webSocket && epochs.current == epoch) {
                    awaitingHello = false
                    runCatching { webSocket.cancel() }
                }
            }
        }, AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun handleText(webSocket: WebSocket, epoch: Long, text: String) {
        if (ws !== webSocket || epochs.current != epoch) return
        if (text.toByteArray(Charsets.UTF_8).size > Guardrails.MAX_FRAME_BYTES) {
            runCatching { webSocket.close(1009, "frame_too_large") }
            return
        }
        if (awaitingHello) {
            // 인증 전에는 hello 응답만 처리한다 — JSON 파싱으로 판별(v0.1.4).
            when (val ack = HelloAck.classify(text, HELLO_ID)) {
                is HelloAckResult.Ack -> {
                    awaitingHello = false
                    cancelAuthTimeout()
                    attempt = 0
                    if (epochs.markAuthed(epoch)) {
                        authedSocket = epoch to webSocket
                        lastConnectedAtMs = System.currentTimeMillis()
                        setState(LinkState.AUTHENTICATED, epoch)
                    }
                }

                is HelloAckResult.AuthError -> {
                    awaitingHello = false
                    cancelAuthTimeout()
                    runCatching { webSocket.close(4001, "auth_failed") }
                }

                HelloAckResult.NotHello -> Unit // 인증 전 다른 프레임은 버린다
            }
            return
        }
        if (state != LinkState.AUTHENTICATED || !epochs.isAuthed(epoch)) return
        onFrame(epoch, text)
    }

    /**
     * 소켓 종료 — v0.1.13: 끊김 사유를 [lastDisconnectReason] 에 남긴다(close reason 우선 · 없으면 실패 예외 종류).
     *  사유는 비밀값 없는 짧은 키만 쓴다(`pong_timeout`·`replaced`·`timeout`·`socketexception` …).
     */
    private fun handleSocketEnd(
        webSocket: WebSocket,
        epoch: Long,
        cause: Throwable? = null,
        closeCode: Int? = null,
        closeReason: String? = null,
    ) {
        if (ws !== webSocket || epochs.current != epoch) return
        ws = null
        awaitingHello = false
        cancelAuthTimeout()
        epochs.markClosed(epoch)
        authedSocket = null
        lastDisconnectReason = reasonOf(cause, closeCode, closeReason)
        lastDisconnectAtMs = System.currentTimeMillis()
        Log.i(TAG, "socket ended epoch=$epoch reason=${lastDisconnectReason} code=$closeCode cause=${cause?.javaClass?.simpleName ?: "-"} attempt=$attempt")
        scheduleReconnect(epoch)
    }

    private fun reasonOf(cause: Throwable?, closeCode: Int?, closeReason: String?): String = when {
        !closeReason.isNullOrBlank() -> closeReason.trim().lowercase().take(32)
        closeCode == NORMAL_CLOSE -> REASON_CLIENT_CLOSED
        cause != null -> when (cause) {
            is java.net.SocketTimeoutException -> "timeout"
            is java.net.UnknownHostException -> "unknownhostexception"
            is java.net.ConnectException -> "connectexception"
            is java.io.EOFException -> "eofexception"
            else -> cause.javaClass.simpleName.lowercase().ifEmpty { "connection_lost" }
        }
        else -> "connection_lost"
    }

    private inner class SocketListener(private val epoch: Long) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            actor {
                if (ws !== webSocket || epochs.current != epoch) return@actor
                val token = tokenProvider()
                if (token.isNullOrEmpty()) {
                    runCatching { webSocket.close(4001, "no_token") }
                    return@actor
                }
                val params = HelloPayload.params(
                    token = token,
                    device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    caps = "tap,long_press,swipe,type_text,key,open_app,screenshot,tree",
                    pairCode = pairCodeProvider(),
                )
                val hello = RpcRequest(id = HELLO_ID, method = "hello", params = params)
                awaitingHello = true
                armAuthTimeout(webSocket, epoch)
                webSocket.send(Protocol.encodeRequest(hello))
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            actor { handleText(webSocket, epoch, text) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            actor {
                if (ws !== webSocket || epochs.current != epoch) return@actor
                if (bytes.size > Guardrails.MAX_FRAME_BYTES) {
                    runCatching { webSocket.close(1009, "frame_too_large") }
                    return@actor
                }
                handleText(webSocket, epoch, bytes.utf8())
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = actor {
            if (ws !== webSocket || epochs.current != epoch) return@actor
            runCatching { webSocket.close(NORMAL_CLOSE, null) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = actor {
            handleSocketEnd(webSocket, epoch, closeCode = code, closeReason = reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = actor {
            handleSocketEnd(webSocket, epoch, cause = t)
        }
    }

    private fun scheduleReconnect(epoch: Long) {
        if (stopped) return
        val waitSeconds = Guardrails.nextBackoffSeconds(attempt)
        attempt++
        Log.i(TAG, "reconnect scheduled in ${waitSeconds}s (attempt=$attempt · reason=$lastDisconnectReason)")
        setState(LinkState.RECONNECT_WAIT, epoch)
        retryTask = scheduler.schedule({ actor { openSocket() } }, waitSeconds.toLong(), TimeUnit.SECONDS)
    }

    private fun setState(newState: LinkState, epoch: Long = epochs.current) {
        state = newState
        Log.i(TAG, "link state → ${newState.name} (epoch=$epoch)")
        onState(newState, epoch)
    }

    companion object {
        private const val TAG = "ReverseWssClient"
        const val HELLO_ID = "hello-1"
        const val NORMAL_CLOSE = 1000
        /** hello 응답 대기 상한(초) — 넘으면 소켓을 끊고 백오프 재연결. */
        const val AUTH_TIMEOUT_SECONDS = 10L
        /** v0.1.13 — OkHttp pingInterval(초). half-open 소켓을 30초→15초 간격으로 빨리 감지한다. */
        const val PING_INTERVAL_SECONDS = 15L
        /** v0.1.13 — 연속 네트워크 콜백 폭주 동안 새 소켓을 두 번 열지 않는 간격(ms). */
        const val RECONNECT_REQUEST_DEDUPE_MS = 750L
        /** v0.1.13 — CONNECTING 시도가 이보다 오래 끌면 half-open 으로 보고 새 소켓으로 교체(ms). */
        const val CONNECT_STALE_MS = 3_000L
        const val REASON_LOCAL_DISCONNECT = "local_disconnect"
        const val REASON_CLIENT_CLOSED = "client_closed"

        fun pinnedTrustManager(host: String, pinnedSha256: String): X509TrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("client certificates are not accepted")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("empty certificate chain")
                if (!TlsPin.verify(leaf, host, pinnedSha256)) {
                    throw CertificateException("certificate pin or DNS SAN mismatch")
                }
                leaf.checkValidity()
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        fun pinnedSslSocketFactory(host: String, pinnedSha256: String): SSLSocketFactory {
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf(pinnedTrustManager(host, pinnedSha256)), null)
            return context.socketFactory
        }
    }
}
