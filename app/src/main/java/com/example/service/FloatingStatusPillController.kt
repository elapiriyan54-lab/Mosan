package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Lightweight, draggable floating status pill rendered over other apps when
 * SYSTEM_ALERT_WINDOW is granted.
 *
 * Hardened against:
 * - Dragging off-screen or under Honor X6c status/navigation bars (strict bounds clamping)
 * - Calling addView/updateViewLayout/removeView from background threads (mainHandler marshalling)
 * - Mid-session overlay permission revocation / WindowManager.BadTokenException
 */
class FloatingStatusPillController(
    private val context: Context,
    private val onPillTapped: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var statusDot: View? = null
    private var labelView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isPausedState = false
    private var lastGestureText = "Tracking"

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun screenBoundsPx(): Pair<Int, Int> {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                bounds.width().coerceAtLeast(320) to bounds.height().coerceAtLeast(480)
            } else {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(metrics)
                metrics.widthPixels.coerceAtLeast(320) to metrics.heightPixels.coerceAtLeast(480)
            }
        }.getOrDefault(720 to 1600)
    }

    private fun clampCoordinates(view: View, params: WindowManager.LayoutParams) {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = screenBoundsPx()
        val marginX = (8 * density).toInt()
        val safeTop = (36 * density).toInt()
        val safeBottom = (56 * density).toInt()
        val viewW = view.width.takeIf { it > 0 } ?: (160 * density).toInt()
        val viewH = view.height.takeIf { it > 0 } ?: (38 * density).toInt()

        val maxX = (screenW - viewW - marginX).coerceAtLeast(marginX)
        val maxY = (screenH - viewH - safeBottom).coerceAtLeast(safeTop)
        params.x = params.x.coerceIn(marginX, maxX)
        params.y = params.y.coerceIn(safeTop, maxY)
    }

    fun showIfPermitted() = runOnMain {
        if (!Settings.canDrawOverlays(context)) {
            hideInternal()
            return@runOnMain
        }
        if (rootView != null) {
            reclampInternal()
            return@runOnMain
        }

        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(0xE60E1726.toInt())
                setStroke(dp(1), 0xFF22D3EE.toInt())
            }
            elevation = dp(6).toFloat()
        }

        val dot = View(context).apply {
            val size = dp(9)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF10B981.toInt())
            }
        }

        val label = TextView(context).apply {
            setTextColor(0xFFF1F5F9.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            text = "AirMotion • Active"
            maxLines = 1
        }

        container.addView(dot)
        container.addView(label)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        clampCoordinates(container, params)
        attachDragAndTapListener(container, params)

        runCatching {
            windowManager.addView(container, params)
            rootView = container
            statusDot = dot
            labelView = label
            layoutParams = params
            refreshVisualState()
        }.onFailure {
            rootView = null
            statusDot = null
            labelView = null
            layoutParams = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapListener(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        clampCoordinates(view, params)
                        if (view.isAttachedToWindow) {
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onPillTapped()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun reclampToBounds() = runOnMain {
        reclampInternal()
    }

    private fun reclampInternal() {
        val view = rootView ?: return
        val params = layoutParams ?: return
        if (!Settings.canDrawOverlays(context)) {
            hideInternal()
            return
        }
        clampCoordinates(view, params)
        if (view.isAttachedToWindow) {
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    fun updateState(paused: Boolean, statusLabel: String?) = runOnMain {
        isPausedState = paused
        if (!statusLabel.isNullOrBlank()) {
            lastGestureText = statusLabel
        }
        refreshVisualState()
    }

    private fun refreshVisualState() {
        val container = rootView ?: return
        val dot = statusDot ?: return
        val label = labelView ?: return

        val dotColor = if (isPausedState) 0xFFF59E0B.toInt() else 0xFF10B981.toInt()
        val borderColor = if (isPausedState) 0xFFF59E0B.toInt() else 0xFF22D3EE.toInt()

        (dot.background as? GradientDrawable)?.setColor(dotColor)
        (container.background as? GradientDrawable)?.setStroke(
            (1 * context.resources.displayMetrics.density).toInt(),
            borderColor
        )

        label.text = if (isPausedState) {
            "Paused • Tap or Palm"
        } else {
            "AirMotion • $lastGestureText"
        }
    }

    fun hide() = runOnMain {
        hideInternal()
    }

    private fun hideInternal() {
        val view = rootView ?: return
        if (view.isAttachedToWindow) {
            runCatching { windowManager.removeView(view) }
        }
        rootView = null
        statusDot = null
        labelView = null
        layoutParams = null
    }
}
