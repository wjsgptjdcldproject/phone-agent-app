package com.chunbong.phoneagent.net

import android.os.Build
import com.chunbong.phoneagent.core.Guardrails
import com.chunbong.phoneagent.core.Protocol
import com.chunbong.phoneagent.core.RpcRequest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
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
    private var stopped: Boolean = true
    private var retryTask: ScheduledFuture<*>? = null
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
        openSocket()
    }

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

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val token = tokenProvider()
            if (token.isNullOrEmpty()) {
                webSocket.close(4001, "no_token")
                return
            }
            val params = buildJsonObject {
                put("version", JsonPrimitive(PcBridgeSpec.PROTOCOL_VERSION))
                put("token", JsonPrimitive(token))
                put("device", JsonPrimitive("${Build.MANUFACTURER} ${Build.MODEL}".trim()))
                put("caps", JsonPrimitive("tap,long_press,swipe,type_text,key,open_app,screenshot,tree"))
            }
            val hello = RpcRequest(id = HELLO_ID, method = "hello", params = params)
            authSentAt = System.currentTimeMillis()
            webSocket.send(Protocol.encodeRequest(hello))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.toByteArray(Charsets.UTF_8).size > Guardrails.MAX_FRAME_BYTES) {
                webSocket.close(1009, "frame_too_large")
                return
            }
            if (text.contains("\"id\":\"$HELLO_ID\"")) {
                if (text.contains("\"error\"")) {
                    webSocket.close(4001, "auth_failed")
                } else {
                    attempt = 0
                    setState(LinkState.AUTHENTICATED)
                }
                return
            }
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
            if (ws === webSocket) ws = null
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (ws === webSocket) ws = null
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
