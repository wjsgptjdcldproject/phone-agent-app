package com.chunbong.phoneagent.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.chunbong.phoneagent.PhoneAgentApp

/**
 * ON 세션 동안만 도는 전경 서비스(`specialUse`) — 지속 알림(STOP 액션 포함).
 * OFF 전환 시 `stopSelf` → FGS 0 · 알림 0. wake lock 은 쓰지 않는다(상시·세션 중 모두 0).
 *
 * v0.1.8 A16 — 시작 접수([start] 반환값)와 **승격([startForeground]) 결과**를 숨기지 않는다.
 *  · 접수 실패 → 컨트롤러가 즉시 ON 롤백.
 *  · 승격 성공 → `onForegroundServiceStarted()` 뒤에만 컨트롤러가 WSS 를 연다.
 *  · 승격 실패(예외) → `onForegroundServiceFailed()` + `stopSelf()`.
 */
class AgentForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                PhoneAgentApp.from(this).controller.stopFromNotification()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP_SERVICE -> {
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                val notification = Notifications.buildSessionNotification(this)
                val promoted = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(Notifications.NOTIFICATION_ID_SESSION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                    } else {
                        startForeground(Notifications.NOTIFICATION_ID_SESSION, notification)
                    }
                }
                if (promoted.isSuccess) {
                    // v0.1.8 A16 — 승격 성공 이벤트. 컨트롤러는 이 뒤에만 연결을 연다.
                    PhoneAgentApp.from(this).controller.onForegroundServiceStarted()
                } else {
                    // v0.1.8 A16 — 승격 실패를 숨기지 않는다: 서비스 종료 + ON 롤백.
                    PhoneAgentApp.from(this).controller.onForegroundServiceFailed(
                        promoted.exceptionOrNull()?.javaClass?.simpleName ?: "startForeground_failed"
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Notifications.cancel(this)
        super.onDestroy()
    }

    /**
     * v0.1.9 ⑥ — 최근 앱에서 밀어 닫아도(One UI) 세션은 유지한다(접근성 서비스가 붙어 있는 한 프로세스는 남는다).
     * STOP 은 알림·타일·오버레이·원격 stop 으로만 — 다시 켜는 것은 언제나 폰 ON 스위치. START_NOT_STICKY 유지.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved — 세션 유지(STOP 은 알림·타일·오버레이·원격)")
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val TAG = "AgentForegroundService"
        const val ACTION_STOP = "com.chunbong.phoneagent.action.STOP"
        const val ACTION_STOP_SERVICE = "com.chunbong.phoneagent.action.STOP_SERVICE"

        /** v0.1.8 A16 — `startForegroundService()` 접수 결과. 예외(권한·백그라운드 시작 금지 등)를 버리지 않는다. */
        fun start(context: Context): Boolean = runCatching {
            val intent = Intent(context, AgentForegroundService::class.java)
            context.startForegroundService(intent)
            true
        }.getOrDefault(false)

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AgentForegroundService::class.java)) }
            Notifications.cancel(context)
        }
    }
}
