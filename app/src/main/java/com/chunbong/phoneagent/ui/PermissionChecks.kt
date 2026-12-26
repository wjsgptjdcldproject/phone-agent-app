package com.chunbong.phoneagent.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.chunbong.phoneagent.core.PermissionSnapshot
import com.chunbong.phoneagent.service.AgentAccessibilityService

/**
 * v0.1.3 — 온보딩 4단계의 실제 승인 상태를 읽어 [PermissionSnapshot] 으로 만든다.
 * · 알림: API 33+ `POST_NOTIFICATIONS` 런타임 권한 / API 30~32 `areNotificationsEnabled()`
 * · 카메라: `CAMERA` 런타임 권한(QR 페어링 스캔)
 * · 배터리 최적화 예외: `PowerManager.isIgnoringBatteryOptimizations`
 * · 접근성 서비스: `AgentAccessibilityService` 연결됨 또는 시스템 설정(`ENABLED_ACCESSIBILITY_SERVICES`·`AccessibilityManager`)에 등록됨
 * `SYSTEM_ALERT_WINDOW` 는 검사하지도, 요청하지도 않는다(오버레이는 TYPE_ACCESSIBILITY_OVERLAY).
 */
object PermissionChecks {

    fun snapshot(context: Context): PermissionSnapshot = PermissionSnapshot(
        notifications = isNotificationGranted(context),
        camera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        batteryExemption = isIgnoringBatteryOptimizations(context),
        accessibility = isAccessibilityServiceEnabled(context),
        backgroundRestricted = isBackgroundRestricted(context),
    )

    /** v0.1.9 ⑥ — 삼성 「백그라운드 사용 제한」(ActivityManager.isBackgroundRestricted). 배터리 예외를 받아도 이게 걸려 있으면 절전 제한이 살아 있다. */
    fun isBackgroundRestricted(context: Context): Boolean {
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return false
        return runCatching { am.isBackgroundRestricted }.getOrDefault(false)
    }

    fun isNotificationGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (AgentAccessibilityService.isConnected()) return true
        val serviceClass = AgentAccessibilityService::class.java.name
        val full = "${context.packageName}/$serviceClass"
        val short = "${context.packageName}/.service.AgentAccessibilityService"
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        if (raw.split(':').any { it.trim().equals(full, ignoreCase = true) || it.trim().equals(short, ignoreCase = true) }) {
            return true
        }
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return false
        val enabled = runCatching { am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK) }.getOrNull().orEmpty()
        return enabled.any { info ->
            val si = info.resolveInfo?.serviceInfo
            si != null && si.packageName == context.packageName && si.name == serviceClass
        }
    }
}
