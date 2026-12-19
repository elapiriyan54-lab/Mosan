package com.example.data

import com.example.model.GestureEventRecord
import com.example.model.GestureType
import com.example.model.LandmarkOverlayFrame
import com.example.model.ModelLoadState
import com.example.model.SystemAction
import com.example.model.VisionEngineState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe reactive bus connecting CameraX/MediaPipe foreground service,
 * GestureAccessibilityService, and Jetpack Compose UI.
 */
object VisionStateBus {
    private val _engineState = MutableStateFlow(VisionEngineState())
    val engineState: StateFlow<VisionEngineState> = _engineState.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    private val _actionRequests = MutableSharedFlow<SystemAction>(extraBufferCapacity = 32)
    val actionRequests: SharedFlow<SystemAction> = _actionRequests.asSharedFlow()

    private val _recalibrateRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val recalibrateRequests: SharedFlow<Unit> = _recalibrateRequests.asSharedFlow()

    private val eventIdCounter = AtomicLong(1L)

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun setServiceRunning(running: Boolean) {
        _engineState.update {
            it.copy(
                isServiceRunning = running,
                isPaused = if (!running) false else it.isPaused,
                activeGesture = if (!running) null else it.activeGesture,
                handDetected = if (!running) false else it.handDetected,
                faceDetected = if (!running) false else it.faceDetected,
                poseDetected = if (!running) false else it.poseDetected,
                inferenceFps = if (!running) 0 else it.inferenceFps,
                lowLightWarning = if (!running) false else it.lowLightWarning,
                overlayFrame = if (!running) LandmarkOverlayFrame() else it.overlayFrame,
                statusMessage = if (running) "Front camera tracking active" else "Standby — ready to track"
            )
        }
    }

    fun setPaused(paused: Boolean) {
        _engineState.update {
            it.copy(
                isPaused = paused,
                activeGesture = if (paused) null else it.activeGesture,
                statusMessage = if (paused) "Paused — show Open Palm to resume" else "Front camera tracking active"
            )
        }
    }

    fun togglePaused(): Boolean {
        var next = false
        _engineState.update { current ->
            next = !current.isPaused
            current.copy(
                isPaused = next,
                activeGesture = if (next) null else current.activeGesture,
                statusMessage = if (next) "Paused — show Open Palm to resume" else "Front camera tracking active"
            )
        }
        return next
    }

    fun updateModelLoadState(state: ModelLoadState) {
        _engineState.update { it.copy(modelLoadState = state) }
    }

    fun updateTelemetry(
        fps: Int,
        handDetected: Boolean,
        faceDetected: Boolean,
        poseDetected: Boolean,
        overlayFrame: LandmarkOverlayFrame,
        isCalibrating: Boolean = false,
        lowLightWarning: Boolean = false
    ) {
        _engineState.update {
            it.copy(
                inferenceFps = fps,
                handDetected = handDetected,
                faceDetected = faceDetected,
                poseDetected = poseDetected,
                overlayFrame = overlayFrame,
                isCalibratingNeutral = isCalibrating,
                lowLightWarning = lowLightWarning
            )
        }
    }

    fun recordGestureTrigger(gesture: GestureType, action: SystemAction, executed: Boolean) {
        val now = System.currentTimeMillis()
        val record = GestureEventRecord(
            id = eventIdCounter.getAndIncrement(),
            gesture = gesture,
            action = action,
            timestampMs = now,
            executed = executed
        )
        _engineState.update { current ->
            val updatedEvents = (listOf(record) + current.recentEvents).take(15)
            current.copy(
                activeGesture = gesture,
                lastExecutedAction = if (executed) action else current.lastExecutedAction,
                lastTriggerTimestampMs = now,
                recentEvents = updatedEvents
            )
        }
    }

    fun clearActiveGestureBadge() {
        _engineState.update { it.copy(activeGesture = null) }
    }

    /**
     * Emits a system action only if GestureAccessibilityService is currently bound.
     * Returns false honestly if Accessibility is disconnected or buffer is full.
     */
    fun requestSystemAction(action: SystemAction): Boolean {
        if (action == SystemAction.NONE) return false
        if (!_accessibilityConnected.value) return false
        return _actionRequests.tryEmit(action)
    }

    fun requestRecalibration() {
        _recalibrateRequests.tryEmit(Unit)
    }

    fun setStatusMessage(message: String) {
        _engineState.update { it.copy(statusMessage = message) }
    }
}
