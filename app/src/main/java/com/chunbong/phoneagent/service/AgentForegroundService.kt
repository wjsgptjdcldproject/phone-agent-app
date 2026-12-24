package com.chunbong.phoneagent.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.chunbong.phoneagent.PhoneAgentApp

/**
 * ON 세션 동안만 도는 전경 서비스(`specialUse`) — 지속 알림(STOP 액션 포함).
 * OFF 전환 시 `stopSelf` → FGS 0 · 알림 0. wake lock 은 쓰지 않는다(상시·세션 중 모두 0).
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(Notifications.NOTIFICATION_ID_SESSION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(Notifications.NOTIFICATION_ID_SESSION, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Notifications.cancel(this)
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.chunbong.phoneagent.action.STOP"
        const val ACTION_STOP_SERVICE = "com.chunbong.phoneagent.action.STOP_SERVICE"

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, AgentForegroundService::class.java)
                context.startForegroundService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, AgentForegroundService::class.java)) }
            Notifications.cancel(context)
        }
    }
}
