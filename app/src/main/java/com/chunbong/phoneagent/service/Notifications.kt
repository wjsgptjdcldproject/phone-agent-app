package com.chunbong.phoneagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.chunbong.phoneagent.R
import com.chunbong.phoneagent.ui.MainActivity

/**
 * 알림 — **ON 세션 동안만** 존재한다(OFF 전환 시 알림 0).
 * 지속 알림의 STOP 액션과 타일·오버레이 STOP·앱 OFF 는 모두 같은 STOP 하드 킬 경로로 들어간다.
 */
object Notifications {
    const val CHANNEL_SESSION = "session"
    const val NOTIFICATION_ID_SESSION = 2101

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_SESSION) != null) return
        val channel = NotificationChannel(
            CHANNEL_SESSION,
            context.getString(R.string.notif_channel_session),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "에이전트 ON 세션 동안만 표시 · OFF 시 사라짐"
            setShowBadge(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun buildSessionNotification(context: Context, text: String = context.getString(R.string.notif_session_text)): Notification {
        ensureChannel(context)
        val openIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            context, 1,
            Intent(context, AgentForegroundService::class.java).apply { action = AgentForegroundService.ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL_SESSION)
            .setSmallIcon(R.drawable.ic_stop)
            .setContentTitle(context.getString(R.string.notif_session_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_stop),
                    context.getString(R.string.notif_stop_action),
                    stopIntent,
                ).build(),
            )
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    fun update(context: Context, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.notify(NOTIFICATION_ID_SESSION, buildSessionNotification(context, text)) }
    }

    fun cancel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.cancel(NOTIFICATION_ID_SESSION)
    }
}
