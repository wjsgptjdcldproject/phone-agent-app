package com.chunbong.phoneagent.net

import android.os.Build
import com.chunbong.phoneagent.core.Guardrails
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
 */
class ReverseWssClient(
    private val host: String = PcBridgeSpec.HOST,
    private val port: Int = PcBridgeSpec.DEFAULT_PORT,
    private val pinnedSha256: String,
    private val tokenProvider: () -> String?,
    /** 최초 페어링의 1회용 페어 코드(TTL 120초) — 있으면 hello 의 `code` 로 보낸다. */
    private val pairCodeProvider: () -> String? = { null },
    private val onFrame: (String) -> Unit,
    private val onState: (LinkState) -> Unit = {},
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "phone-agent-wss").apply { isDaemon = true }
    },
) {
    enum class LinkState { IDLE, CONNECTING, AUTHENTICATED, RECONNECT_WAIT, STOPPED }

    @Volatile
    var state: LinkState = LinkState.IDLE
        private set

    private var ws: WebSocket? = null
    private var attempt: Int = 0
    @Volatile
    private var stopped: Boolean = true
    private var retryTask: ScheduledFuture<*>? = null
    private var authTimeoutTask: ScheduledFuture<*>? = null
    @Volatile
    private var awaitingHello: Boolean = false
    private var authSentAt: Long = 0L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(pinnedSslSocketFactory(host, pinnedSha256), pinnedTrustManager(host, pinnedSha256))
        .hostnameVerifier { hostname, _ -> hostname.equals(host, ignoreCase = true) }
        .pingInterval(Guardrails.HEARTBEAT_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    fun connect() {
        if (!PcBridgeSpec.isAllowedHost(host)) {
            setState(LinkState.STOPPED)
            return
        }
        if (TlsPin.normalizeFingerprint(pinnedSha256) == null) {
            // 지문이 없거나 형식이 틀리면 연결하지 않는다(재페어링 필요).
            setState(LinkState.STOPPED)
            return
        }
        stopped = false
        attempt = 0
        retryTask?.cancel(false)
        retryTask = null
        cancelAuthTimeout()
        awaitingHello = false
        // 이전 소켓이 남아 있으면 정리한 뒤 새로 연다(중복 소켓 0).
        val previous = ws
        ws = null
        runCatching { previous?.cancel() }
        openSocket()
    }

    /**
     * 즉시 재연결(네트워크 복귀·화면 켜짐·잠금 해제) — 백오프 대기를 건너뛰고 새 소켓을 연다.
     * Doze 로 끊긴 세션을 화면이 켜지는 순간 되살리는 용도. stopped(OFF)면 아무것도 하지 않는다.
     */
    fun reconnectNow() {
        if (stopped) return
        retryTask?.cancel(false)
        retryTask = null
        cancelAuthTimeout()
        awaitingHello = false
        attempt = 0
        val previous = ws
        ws = null
        runCatching { previous?.cancel() }
        openSocket()
    }

    /** 지금 재연결 대기 중인가(진단·UI 용). */
    fun isWaitingReconnect(): Boolean = state == LinkState.RECONNECT_WAIT

    /** 인증된 연결로 프레임을 보낸다(응답 전용 — 명령 큐 없음). */
    fun send(text: String): Boolean {
        if (state != LinkState.AUTHENTICATED) return false
        val socket = ws ?: return false
        if (text.toByteArray(Charsets.UTF_8).size > Guardrails.MAX_FRAME_BYTES) return false
        return socket.send(text)
    }

    fun disconnect() {
        stopped = true
        retryTask?.cancel(false)
        retryTask = null
        cancelAuthTimeout()
        awaitingHello = false
        runCatching { ws?.close(NORMAL_CLOSE, "off") }
        ws = null
        setState(LinkState.STOPPED)
    }

    fun shutdown() {
        disconnect()
        scheduler.shutdownNow()
    }

    private fun openSocket() {
        if (stopped) return
        setState(LinkState.CONNECTING)
        val request = Request.Builder().url(PcBridgeSpec.wsUrl(port)).build()
        ws = client.newWebSocket(request, listener)
    }

    /**
     * hello 응답 대기 상한(v0.1.4) — 브리지에 TCP가 붙어도 hello 응답이 안 오면
     * 상태가 CONNECTING 에서 영원히 머물렀다(`authSentAt` 만 기록되고 쓰이지 않음).
     * 10초 안에 응답이 없으면 소켓을 끊고 백오프 재연결로 넘긴다.
     */
    private fun armAuthTimeout(webSocket: WebSocket) {
        cancelAuthTimeout()
        authTimeoutTask = scheduler.schedule({
            if (awaitingHello && ws === webSocket) {
                awaitingHello = false
                runCatching { webSocket.cancel() }
            }
        }, AUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun cancelAuthTimeout() {
        authTimeoutTask?.cancel(false)
        authTimeoutTask = null
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (ws !== webSocket) return
            val token = tokenProvider()
            if (token.isNullOrEmpty()) {
                webSocket.close(4001, "no_token")
                return
            }
            val params = HelloPayload.params(
                token = token,
                device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                caps = "tap,long_press,swipe,type_text,key,open_app,screenshot,tree",
                pairCode = pairCodeProvider(),
            )
            val hello = RpcRequest(id = HELLO_ID, method = "hello", params = params)
            authSentAt = System.currentTimeMillis()
            awaitingHello = true
            armAuthTimeout(webSocket)
            webSocket.send(Protocol.encodeRequest(hello))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (ws !== webSocket) return // 교체·정리된 옛 소켓의 프레임은 무시
            if (text.toByteArray(Charsets.UTF_8).size > Guardrails.MAX_FRAME_BYTES) {
                webSocket.close(1009, "frame_too_large")
                return
            }
            if (awaitingHello) {
                // 인증 전에는 hello 응답만 처리한다 — JSON 파싱으로 판별(v0.1.4).
                when (val ack = HelloAck.classify(text, HELLO_ID)) {
                    is HelloAckResult.Ack -> {
                        awaitingHello = false
                        cancelAuthTimeout()
                        attempt = 0
                        setState(LinkState.AUTHENTICATED)
                    }

                    is HelloAckResult.AuthError -> {
                        awaitingHello = false
                        cancelAuthTimeout()
                        webSocket.close(4001, "auth_failed")
                    }

                    HelloAckResult.NotHello -> Unit // 인증 전 다른 프레임은 버린다
                }
                return
            }
            if (state != LinkState.AUTHENTICATED) return
            onFrame(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > Guardrails.MAX_FRAME_BYTES) {
                webSocket.close(1009, "frame_too_large")
                return
            }
            onMessage(webSocket, bytes.utf8())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (ws !== webSocket) return // 이미 교체·정리된 옛 소켓의 콜백은 무시
            ws = null
            awaitingHello = false
            cancelAuthTimeout()
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (ws !== webSocket) return
            ws = null
            awaitingHello = false
            cancelAuthTimeout()
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (stopped) return
        val waitSeconds = Guardrails.nextBackoffSeconds(attempt)
        attempt++
        setState(LinkState.RECONNECT_WAIT)
        retryTask = scheduler.schedule({ openSocket() }, waitSeconds.toLong(), TimeUnit.SECONDS)
    }

    private fun setState(newState: LinkState) {
        state = newState
        onState(newState)
    }

    companion object {
        const val HELLO_ID = "hello-1"
        const val NORMAL_CLOSE = 1000
        /** hello 응답 대기 상한(초) — 넘으면 소켓을 끊고 백오프 재연결. */
        const val AUTH_TIMEOUT_SECONDS = 10L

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
