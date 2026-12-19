package com.example.model

/**
 * Supported hands-free gestures detected from the Honor X6c front camera.
 */
enum class GestureType(
    val displayName: String,
    val modality: TrackingModality,
    val description: String,
    val isContinuousScroll: Boolean = false
) {
    SWIPE_LEFT(
        displayName = "Hand Swipe Left",
        modality = TrackingModality.HAND,
        description = "Sweep open hand from right to left across frame"
    ),
    SWIPE_RIGHT(
        displayName = "Hand Swipe Right",
        modality = TrackingModality.HAND,
        description = "Sweep open hand from left to right across frame"
    ),
    OPEN_PALM(
        displayName = "Open Palm Hold",
        modality = TrackingModality.HAND,
        description = "Show all five fingers spread open steadily"
    ),
    CLOSED_FIST(
        displayName = "Closed Fist",
        modality = TrackingModality.HAND,
        description = "Curl all fingers into a steady fist"
    ),
    PINCH(
        displayName = "Thumb-Index Pinch",
        modality = TrackingModality.HAND,
        description = "Touch thumb tip and index fingertip together"
    ),
    INDEX_POINT(
        displayName = "Index Point Hold",
        modality = TrackingModality.HAND,
        description = "Extend only index finger upward to trigger action",
        isContinuousScroll = true
    ),
    HEAD_TILT_LEFT(
        displayName = "Head Tilt Left",
        modality = TrackingModality.HEAD,
        description = "Tilt head toward your left shoulder"
    ),
    HEAD_TILT_RIGHT(
        displayName = "Head Tilt Right",
        modality = TrackingModality.HEAD,
        description = "Tilt head toward your right shoulder"
    ),
    HEAD_NOD_UP(
        displayName = "Head Pitch Up",
        modality = TrackingModality.HEAD,
        description = "Raise chin slightly upward from neutral pose",
        isContinuousScroll = true
    ),
    HEAD_NOD_DOWN(
        displayName = "Head Pitch Down",
        modality = TrackingModality.HEAD,
        description = "Lower chin slightly downward from neutral pose",
        isContinuousScroll = true
    ),
    LEFT_SHOULDER_SHRUG(
        displayName = "Left Shoulder Shrug",
        modality = TrackingModality.SHOULDER,
        description = "Elevate left shoulder cleanly above baseline"
    ),
    RIGHT_SHOULDER_SHRUG(
        displayName = "Right Shoulder Shrug",
        modality = TrackingModality.SHOULDER,
        description = "Elevate right shoulder cleanly above baseline"
    )
}

enum class TrackingModality(val label: String) {
    HAND("Hand"),
    HEAD("Head & Face"),
    SHOULDER("Shoulders")
}

/**
 * System-wide actions executed via GestureAccessibilityService.
 */
enum class SystemAction(val displayName: String, val shortLabel: String) {
    NONE("Disabled", "Off"),
    GLOBAL_BACK("Navigate Back", "Back"),
    GLOBAL_HOME("Go Home", "Home"),
    GLOBAL_RECENTS("App Switcher (Recents)", "Recents"),
    OPEN_NOTIFICATIONS("Notification Shade", "Notifs"),
    SCROLL_UP("Scroll Up", "Scroll ↑"),
    SCROLL_DOWN("Scroll Down", "Scroll ↓"),
    SCROLL_LEFT("Scroll Left", "Scroll ←"),
    SCROLL_RIGHT("Scroll Right", "Scroll →"),
    SWIPE_NEXT("Swipe Next Page", "Swipe →"),
    SWIPE_PREVIOUS("Swipe Previous Page", "Swipe ←"),
    TAP_CENTER("Tap Screen Center", "Tap"),
    TOGGLE_PAUSE("Pause / Resume Control", "Pause/Play")
}

data class SensitivitySettings(
    val handSwipeSensitivity: Float = 0.65f,
    val headMovementSensitivity: Float = 0.60f,
    val shoulderElevationSensitivity: Float = 0.60f,
    val cooldownMs: Long = 750L,
    val debounceFrames: Int = 3,
    val scrollSpeedMultiplier: Float = 1.0f,
    val enableHandTracking: Boolean = true,
    val enableHeadTracking: Boolean = true,
    val enableShoulderTracking: Boolean = true,
    val showFloatingPill: Boolean = true,
    val invertScrollDirection: Boolean = false
)

object DefaultGestureMappings {
    val defaults: Map<GestureType, SystemAction> = mapOf(
        GestureType.SWIPE_LEFT to SystemAction.GLOBAL_BACK,
        GestureType.SWIPE_RIGHT to SystemAction.SWIPE_NEXT,
        GestureType.OPEN_PALM to SystemAction.TOGGLE_PAUSE,
        GestureType.CLOSED_FIST to SystemAction.GLOBAL_HOME,
        GestureType.PINCH to SystemAction.TAP_CENTER,
        GestureType.INDEX_POINT to SystemAction.SCROLL_DOWN,
        GestureType.HEAD_TILT_LEFT to SystemAction.SCROLL_LEFT,
        GestureType.HEAD_TILT_RIGHT to SystemAction.SCROLL_RIGHT,
        GestureType.HEAD_NOD_UP to SystemAction.SCROLL_UP,
        GestureType.HEAD_NOD_DOWN to SystemAction.SCROLL_DOWN,
        GestureType.LEFT_SHOULDER_SHRUG to SystemAction.GLOBAL_RECENTS,
        GestureType.RIGHT_SHOULDER_SHRUG to SystemAction.OPEN_NOTIFICATIONS
    )
}

data class NormalizedPoint(val x: Float, val y: Float)

data class LandmarkOverlayFrame(
    val handPoints: List<NormalizedPoint> = emptyList(),
    val faceKeyPoints: List<NormalizedPoint> = emptyList(),
    val leftShoulder: NormalizedPoint? = null,
    val rightShoulder: NormalizedPoint? = null,
    val headRollDeg: Float = 0f,
    val headPitchDelta: Float = 0f,
    val leftShoulderLift: Float = 0f,
    val rightShoulderLift: Float = 0f
)

data class GestureEventRecord(
    val id: Long,
    val gesture: GestureType,
    val action: SystemAction,
    val timestampMs: Long,
    val executed: Boolean
)

sealed interface ModelLoadState {
    data object NotChecked : ModelLoadState
    data object Checking : ModelLoadState
    data class Downloading(val currentModel: String, val progress: Float) : ModelLoadState
    data object Ready : ModelLoadState
    data class Error(val message: String) : ModelLoadState
}

data class VisionEngineState(
    val isServiceRunning: Boolean = false,
    val isPaused: Boolean = false,
    val modelLoadState: ModelLoadState = ModelLoadState.NotChecked,
    val activeGesture: GestureType? = null,
    val lastExecutedAction: SystemAction? = null,
    val lastTriggerTimestampMs: Long = 0L,
    val inferenceFps: Int = 0,
    val handDetected: Boolean = false,
    val faceDetected: Boolean = false,
    val poseDetected: Boolean = false,
    val isCalibratingNeutral: Boolean = false,
    val lowLightWarning: Boolean = false,
    val statusMessage: String = "Standby — ready to track",
    val overlayFrame: LandmarkOverlayFrame = LandmarkOverlayFrame(),
    val recentEvents: List<GestureEventRecord> = emptyList()
)

data class PermissionStatus(
    val cameraGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val batteryOptimizationIgnored: Boolean = false
) {
    val coreReady: Boolean
        get() = cameraGranted && accessibilityEnabled
}

enum class MagicOsStep(val key: String, val title: String, val subtitle: String) {
    BATTERY_UNRESTRICTED(
        key = "magicos_battery",
        title = "Set Battery Optimization to Unrestricted",
        subtitle = "Settings > Apps > AirMotion > Battery > Allow background activity / Don't optimize"
    ),
    APP_LAUNCH_MANUAL(
        key = "magicos_app_launch",
        title = "Honor App Launch: Manage Manually",
        subtitle = "Settings > Battery > App launch > Toggle AirMotion to Manual and enable Auto-launch, Secondary launch & Run in background"
    ),
    LOCK_IN_RECENTS(
        key = "magicos_lock_recents",
        title = "Lock AirMotion in Recent Apps",
        subtitle = "Open Recents (3-button or swipe up & hold), then swipe down or tap the Lock icon on AirMotion's card"
    ),
    DISABLE_UNUSED_PAUSE(
        key = "magicos_unused_pause",
        title = "Disable 'Pause App Activity if Unused'",
        subtitle = "Settings > Apps > AirMotion > Permissions > Turn off 'Remove permissions & free up space' / 'Pause app activity'"
    )
}
