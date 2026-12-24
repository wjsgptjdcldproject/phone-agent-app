package com.chunbong.phoneagent.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * v1 단독 구현체 — 접근성 서비스(`dispatchGesture` · `ACTION_SET_TEXT` · `performGlobalAction` · `openApp` · `takeScreenshot`).
 * Shizuku·셸·루트는 없다. 입력 내용은 로그에 남기지 않는다.
 */
class AccessibilityBackend(private val service: AccessibilityService) : ActionBackend {

    private val screenshotter = Screenshotter(service)

    override suspend fun tap(x: Int, y: Int): ActionResult {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
        return dispatch(listOf(stroke))
    }

    override suspend fun longPress(x: Int, y: Int, ms: Long): ActionResult {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, ms.coerceIn(300L, MAX_GESTURE_MS))
        return dispatch(listOf(stroke))
    }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): ActionResult {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, ms.coerceIn(50L, MAX_GESTURE_MS))
        return dispatch(listOf(stroke))
    }

    override suspend fun typeText(text: String): ActionResult {
        val root = service.rootInActiveWindow ?: return ActionResult(false, error = "no_root_window")
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return ActionResult(false, error = "no_focused_input")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) ActionResult(true, evidence = "action_set_text") else ActionResult(false, error = "set_text_failed")
    }

    override suspend fun pressKey(key: Key): ActionResult {
        val action = when (key) {
            Key.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            Key.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            Key.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
        }
        val ok = service.performGlobalAction(action)
        return if (ok) ActionResult(true, evidence = "global_action") else ActionResult(false, error = "global_action_failed")
    }

    override suspend fun openApp(packageName: String): ActionResult {
        val intent = service.packageManager.getLaunchIntentForPackage(packageName)
            ?: return ActionResult(false, error = "no_launcher_activity")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            service.startActivity(intent)
            ActionResult(true, evidence = "launch_intent")
        }.getOrElse { ActionResult(false, error = "start_activity_failed") }
    }

    override suspend fun screenshot(): Result<Bitmap> {
        val bmp = screenshotter.captureOnce()
        return if (bmp != null) Result.success(bmp) else Result.failure(IllegalStateException("capture_failed"))
    }

    private suspend fun dispatch(strokes: List<GestureDescription.StrokeDescription>): ActionResult =
        suspendCancellableCoroutine { cont ->
            val builder = GestureDescription.Builder()
            strokes.forEach { builder.addStroke(it) }
            val gesture = builder.build()
            val accepted = service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(ActionResult(true, evidence = "gesture_completed"))
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(ActionResult(false, error = "gesture_cancelled"))
                    }
                },
                null,
            )
            if (!accepted && cont.isActive) cont.resume(ActionResult(false, error = "dispatch_rejected"))
        }

    companion object {
        const val TAP_DURATION_MS = 40L
        const val MAX_GESTURE_MS = 59_000L
    }
}
