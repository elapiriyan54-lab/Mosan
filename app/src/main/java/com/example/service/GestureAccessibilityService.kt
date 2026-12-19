package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.example.data.GesturePreferencesRepository
import com.example.data.VisionStateBus
import com.example.model.SensitivitySettings
import com.example.model.SystemAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * System-wide AccessibilityService receiving gesture actions from VisionControlForegroundService
 * and executing global navigation or injected touch paths across any foreground app
 * (Chrome, YouTube, Gallery, WhatsApp, Settings, etc.).
 *
 * Hardened against:
 * - Overlapping dispatchGesture cancellations via in-flight tracking + watchdog timeout
 * - Honor X6c gesture-navigation edge collisions via clamped safe-zone coordinates
 * - Zero-sized window metrics during lock/split-screen transitions
 * - Binder DeadObjectException / IllegalStateException during toggle/unbind races
 */
class GestureAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "GestureAccessibilitySvc"
        private const val GESTURE_WATCHDOG_MS = 650L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepository: GesturePreferencesRepository
    private var latestSettings = SensitivitySettings()

    private val isGestureInFlight = AtomicBoolean(false)
    private val gestureStartedAtMs = AtomicLong(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        preferencesRepository = GesturePreferencesRepository(applicationContext)
        isGestureInFlight.set(false)
        VisionStateBus.setAccessibilityConnected(true)

        serviceScope.launch {
            preferencesRepository.sensitivitySettingsFlow.collectLatest { settings ->
                latestSettings = settings
            }
        }

        serviceScope.launch {
            VisionStateBus.actionRequests.collect { action ->
                executeSystemAction(action)
            }
        }
        Log.i(TAG, "GestureAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Least-privilege: no window content scraping; gestures are triggered via VisionStateBus.
    }

    override fun onInterrupt() {
        isGestureInFlight.set(false)
        Log.w(TAG, "GestureAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isGestureInFlight.set(false)
        VisionStateBus.setAccessibilityConnected(false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isGestureInFlight.set(false)
        VisionStateBus.setAccessibilityConnected(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun executeSystemAction(action: SystemAction) {
        when (action) {
            SystemAction.NONE,
            SystemAction.TOGGLE_PAUSE -> Unit

            SystemAction.GLOBAL_BACK -> safeGlobalAction(GLOBAL_ACTION_BACK)
            SystemAction.GLOBAL_HOME -> safeGlobalAction(GLOBAL_ACTION_HOME)
            SystemAction.GLOBAL_RECENTS -> safeGlobalAction(GLOBAL_ACTION_RECENTS)
            SystemAction.OPEN_NOTIFICATIONS -> safeGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

            SystemAction.SCROLL_UP -> {
                if (latestSettings.invertScrollDirection) performScrollDown() else performScrollUp()
            }
            SystemAction.SCROLL_DOWN -> {
                if (latestSettings.invertScrollDirection) performScrollUp() else performScrollDown()
            }
            // SCROLL_LEFT pulls content from left (finger drags left -> right)
            SystemAction.SCROLL_LEFT -> performHorizontalDrag(leftToRight = true, longSwipe = false)
            // SCROLL_RIGHT pulls content from right (finger drags right -> left)
            SystemAction.SCROLL_RIGHT -> performHorizontalDrag(leftToRight = false, longSwipe = false)
            // SWIPE_NEXT advances to next photo/reel/page (finger drags right -> left)
            SystemAction.SWIPE_NEXT -> performHorizontalDrag(leftToRight = false, longSwipe = true)
            // SWIPE_PREVIOUS returns to previous photo/reel/page (finger drags left -> right)
            SystemAction.SWIPE_PREVIOUS -> performHorizontalDrag(leftToRight = true, longSwipe = true)
            SystemAction.TAP_CENTER -> performCenterTap()
        }
    }

    private fun safeGlobalAction(globalActionId: Int) {
        runCatching {
            performGlobalAction(globalActionId)
        }.onFailure { err ->
            Log.e(TAG, "performGlobalAction($globalActionId) failed", err)
        }
    }

    private fun screenDimensions(): Pair<Float, Float> {
        return runCatching {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                bounds.width().toFloat().coerceAtLeast(100f) to bounds.height().toFloat().coerceAtLeast(100f)
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(metrics)
                metrics.widthPixels.toFloat().coerceAtLeast(100f) to metrics.heightPixels.toFloat().coerceAtLeast(100f)
            }
        }.getOrDefault(720f to 1600f) // Safe Honor X6c nominal fallback
    }

    /** Scroll content UP (finger drags downward safely inside vertical viewport margins). */
    private fun performScrollUp() {
        val (w, h) = screenDimensions()
        val span = (0.28f * latestSettings.scrollSpeedMultiplier).coerceIn(0.16f, 0.45f)
        val startY = (h * (0.50f - span * 0.5f)).coerceIn(h * 0.16f, h * 0.80f)
        val endY = (h * (0.50f + span * 0.5f)).coerceIn(h * 0.16f, h * 0.80f)
        dispatchStroke(w * 0.5f, startY, w * 0.5f, endY, durationMs = 240L)
    }

    /** Scroll content DOWN (finger drags upward safely inside vertical viewport margins). */
    private fun performScrollDown() {
        val (w, h) = screenDimensions()
        val span = (0.28f * latestSettings.scrollSpeedMultiplier).coerceIn(0.16f, 0.45f)
        val startY = (h * (0.50f + span * 0.5f)).coerceIn(h * 0.16f, h * 0.80f)
        val endY = (h * (0.50f - span * 0.5f)).coerceIn(h * 0.16f, h * 0.80f)
        dispatchStroke(w * 0.5f, startY, w * 0.5f, endY, durationMs = 240L)
    }

    /** Horizontal drag clamped inside [0.12w..0.88w] to avoid triggering MagicOS edge-back gesture. */
    private fun performHorizontalDrag(leftToRight: Boolean, longSwipe: Boolean) {
        val (w, h) = screenDimensions()
        val span = if (longSwipe) 0.64f else (0.36f * latestSettings.scrollSpeedMultiplier).coerceIn(0.22f, 0.62f)
        val leftX = (w * (0.50f - span * 0.5f)).coerceIn(w * 0.12f, w * 0.88f)
        val rightX = (w * (0.50f + span * 0.5f)).coerceIn(w * 0.12f, w * 0.88f)
        val startX = if (leftToRight) leftX else rightX
        val endX = if (leftToRight) rightX else leftX
        dispatchStroke(startX, h * 0.52f, endX, h * 0.52f, durationMs = 230L)
    }

    private fun performCenterTap() {
        val (w, h) = screenDimensions()
        val path = Path().apply { moveTo(w * 0.5f, h * 0.5f) }
        dispatchSafe(path, durationMs = 45L)
    }

    private fun dispatchStroke(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        dispatchSafe(path, durationMs)
    }

    private fun dispatchSafe(path: Path, durationMs: Long) {
        val now = SystemClock.uptimeMillis()
        if (isGestureInFlight.get() && now - gestureStartedAtMs.get() < GESTURE_WATCHDOG_MS) {
            return
        }
        if (!isGestureInFlight.compareAndSet(false, true)) {
            if (now - gestureStartedAtMs.get() >= GESTURE_WATCHDOG_MS) {
                isGestureInFlight.set(true)
            } else {
                return
            }
        }
        gestureStartedAtMs.set(now)

        runCatching {
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        isGestureInFlight.set(false)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        isGestureInFlight.set(false)
                        Log.w(TAG, "Injected gesture cancelled by foreground app/system")
                    }
                },
                null
            )
            if (!accepted) {
                isGestureInFlight.set(false)
            }
        }.onFailure { err ->
            isGestureInFlight.set(false)
            Log.e(TAG, "dispatchGesture failed", err)
        }
    }
}
