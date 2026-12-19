package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.R
import com.example.data.GesturePreferencesRepository
import com.example.data.ModelAssetManager
import com.example.data.VisionStateBus
import com.example.model.DefaultGestureMappings
import com.example.model.GestureType
import com.example.model.ModelLoadState
import com.example.model.SensitivitySettings
import com.example.model.SystemAction
import com.example.vision.MediaPipeVisionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground Service keeping front CameraX + MediaPipe Tasks Vision running smoothly
 * across all installed apps on Honor X6c (MagicOS).
 *
 * Hardened against:
 * - Android 14+ SecurityException when starting FGS camera without runtime CAMERA grant
 * - Rapid Start/Stop race conditions via monotonic sessionGeneration token
 * - Screen lock/unlock battery drain & MagicOS kills (BroadcastReceiver unbind/rebind)
 * - Incoming call / Honor Camera contention via CameraState.StateError recovery
 * - Android 8+ background startService(ACTION_STOP) IllegalStateException
 */
class VisionControlForegroundService : LifecycleService() {

    companion object {
        private const val TAG = "VisionControlFgService"
        private const val CHANNEL_ID = "airmotion_vision_channel"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.example.action.START_VISION"
        const val ACTION_STOP = "com.example.action.STOP_VISION"
        const val ACTION_TOGGLE_PAUSE = "com.example.action.TOGGLE_PAUSE"

        fun start(context: Context) {
            val intent = Intent(context, VisionControlForegroundService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                Log.e(TAG, "Unable to start foreground service", err)
                VisionStateBus.setStatusMessage("Unable to start: ${err.localizedMessage}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, VisionControlForegroundService::class.java)
            // stopService() safely triggers onDestroy() without Android 8+ background start exceptions
            runCatching { context.stopService(intent) }
        }

        fun togglePause(context: Context) {
            if (!VisionStateBus.engineState.value.isServiceRunning) return
            val intent = Intent(context, VisionControlForegroundService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE
            }
            runCatching { context.startService(intent) }
        }
    }

    private lateinit var preferencesRepository: GesturePreferencesRepository
    private lateinit var modelAssetManager: ModelAssetManager
    private lateinit var visionExecutor: ExecutorService
    private lateinit var pillController: FloatingStatusPillController

    private var visionManager: MediaPipeVisionManager? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var clearBadgeJob: Job? = null
    private var cameraRetryJob: Job? = null

    private val isPipelineStarting = AtomicBoolean(false)
    private val sessionGeneration = AtomicLong(0L)
    private var isScreenInteractive = true
    private var isReceiverRegistered = false

    private var latestSettings = SensitivitySettings()
    private var latestMappings: Map<GestureType, SystemAction> = DefaultGestureMappings.defaults

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    unbindCameraOnly()
                    updateNotificationAndPill(
                        paused = true,
                        label = "Standby (screen off)"
                    )
                }
                Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                    if (VisionStateBus.engineState.value.isServiceRunning && visionManager != null) {
                        bindFrontCamera(sessionGeneration.get())
                        updateNotificationAndPill(
                            paused = VisionStateBus.engineState.value.isPaused,
                            label = if (VisionStateBus.engineState.value.isPaused) "Paused" else "Active"
                        )
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferencesRepository = GesturePreferencesRepository(applicationContext)
        modelAssetManager = ModelAssetManager(applicationContext)
        visionExecutor = Executors.newSingleThreadExecutor()
        pillController = FloatingStatusPillController(applicationContext) {
            handleTogglePause()
        }

        createNotificationChannel()
        registerScreenStateReceiver()
        observeSettingsAndMappings()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrackingAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                handleTogglePause()
                return START_STICKY
            }
            else -> {
                if (!hasCameraPermission()) {
                    VisionStateBus.setStatusMessage("Camera permission required before starting")
                    stopTrackingAndSelf()
                    return START_NOT_STICKY
                }
                if (!promoteToForegroundSafely()) {
                    stopTrackingAndSelf()
                    return START_NOT_STICKY
                }
                startVisionPipeline()
                return START_STICKY
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pillController.reclampToBounds()
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun promoteToForegroundSafely(): Boolean {
        val notification = buildNotification(
            paused = VisionStateBus.engineState.value.isPaused,
            detailText = "Front camera gesture tracking ready"
        )
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            Log.e(TAG, "startForeground failed (camera FGS restriction)", err)
            VisionStateBus.setStatusMessage("Foreground camera blocked — open AirMotion to start")
        }.isSuccess
    }

    private fun registerScreenStateReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true
        }
    }

    private fun observeSettingsAndMappings() {
        lifecycleScope.launch {
            preferencesRepository.sensitivitySettingsFlow.collectLatest { settings ->
                latestSettings = settings
                visionManager?.updateSettings(settings)
                if (VisionStateBus.engineState.value.isServiceRunning) {
                    if (settings.showFloatingPill) {
                        pillController.showIfPermitted()
                    } else {
                        pillController.hide()
                    }
                }
            }
        }

        lifecycleScope.launch {
            preferencesRepository.gestureMappingsFlow.collectLatest { mappings ->
                latestMappings = mappings
            }
        }

        lifecycleScope.launch {
            VisionStateBus.recalibrateRequests.collect {
                visionManager?.requestRecalibration()
                VisionStateBus.setStatusMessage("Hold neutral posture to calibrate...")
            }
        }
    }

    private fun startVisionPipeline() {
        if (visionManager != null && VisionStateBus.engineState.value.isServiceRunning) {
            return
        }
        if (!isPipelineStarting.compareAndSet(false, true)) {
            return
        }

        val myGen = sessionGeneration.incrementAndGet()
        VisionStateBus.setServiceRunning(true)
        if (latestSettings.showFloatingPill) {
            pillController.showIfPermitted()
        }

        lifecycleScope.launch {
            try {
                if (!modelAssetManager.areAllModelsAvailable()) {
                    val result = modelAssetManager.ensureModelsReady { state ->
                        if (sessionGeneration.get() == myGen) {
                            VisionStateBus.updateModelLoadState(state)
                        }
                    }
                    if (sessionGeneration.get() != myGen) return@launch
                    if (result.isFailure) {
                        VisionStateBus.setStatusMessage("Model download failed — check network")
                        stopTrackingAndSelf()
                        return@launch
                    }
                } else {
                    VisionStateBus.updateModelLoadState(ModelLoadState.Ready)
                }

                if (sessionGeneration.get() != myGen) return@launch

                val manager = MediaPipeVisionManager(
                    context = applicationContext,
                    modelAssetManager = modelAssetManager
                ) { output, fps, handDetected, faceDetected, poseDetected, lowLight ->
                    if (sessionGeneration.get() != myGen) return@MediaPipeVisionManager
                    VisionStateBus.updateTelemetry(
                        fps = fps,
                        handDetected = handDetected,
                        faceDetected = faceDetected,
                        poseDetected = poseDetected,
                        overlayFrame = output.overlayFrame,
                        isCalibrating = output.isCalibratingNeutral,
                        lowLightWarning = lowLight
                    )
                    output.triggeredGesture?.let { gesture ->
                        handleDetectedGesture(gesture)
                    }
                }

                manager.updateSettings(latestSettings)
                val initResult = manager.initialize(preferGpu = false)
                if (sessionGeneration.get() != myGen) {
                    manager.close()
                    return@launch
                }
                if (initResult.isFailure) {
                    Log.e(TAG, "MediaPipe initialization failed", initResult.exceptionOrNull())
                    // Auto-clear corrupt cached models so the user's next retry cleanly re-downloads
                    modelAssetManager.clearAllCachedModels()
                    VisionStateBus.updateModelLoadState(
                        ModelLoadState.Error(
                            initResult.exceptionOrNull()?.localizedMessage
                                ?: "Vision model init failed. Cached files cleared — tap Fetch to retry."
                        )
                    )
                    stopTrackingAndSelf()
                    return@launch
                }

                visionManager = manager
                if (isScreenInteractive) {
                    bindFrontCamera(myGen)
                }
            } finally {
                isPipelineStarting.set(false)
            }
        }
    }

    private fun bindFrontCamera(expectedGen: Long) {
        if (sessionGeneration.get() != expectedGen) return
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            if (sessionGeneration.get() != expectedGen || !isScreenInteractive) return@addListener
            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(visionExecutor) { imageProxy ->
                            visionManager?.processImageProxy(imageProxy) ?: imageProxy.close()
                        }
                    }

                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )

                // Observe camera contention (incoming calls, Honor stock Camera app)
                camera.cameraInfo.cameraState.observe(this) { state ->
                    if (sessionGeneration.get() != expectedGen) return@observe
                    val error = state.error
                    if (error != null) {
                        when (error.code) {
                            CameraState.ERROR_CAMERA_IN_USE,
                            CameraState.ERROR_MAX_CAMERAS_IN_USE,
                            CameraState.ERROR_CAMERA_DISABLED,
                            CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> {
                                VisionStateBus.setStatusMessage("Camera busy — waiting to resume...")
                                updateNotificationAndPill(paused = true, label = "Camera busy")
                                scheduleCameraRetry(expectedGen)
                            }
                            else -> {
                                VisionStateBus.setStatusMessage("Camera error (${error.code}) — tap Start to retry")
                            }
                        }
                    } else if (state.type == CameraState.Type.OPEN) {
                        cameraRetryJob?.cancel()
                        val msg = if (VisionStateBus.engineState.value.isPaused) {
                            "Paused — show Open Palm to resume"
                        } else {
                            "Front camera tracking active"
                        }
                        VisionStateBus.setStatusMessage(msg)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to bind front camera", t)
                VisionStateBus.setStatusMessage("Camera error: ${t.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun scheduleCameraRetry(expectedGen: Long) {
        cameraRetryJob?.cancel()
        cameraRetryJob = lifecycleScope.launch(Dispatchers.Main) {
            delay(3000L)
            if (sessionGeneration.get() == expectedGen &&
                isScreenInteractive &&
                visionManager != null
            ) {
                bindFrontCamera(expectedGen)
            }
        }
    }

    private fun unbindCameraOnly() {
        cameraRetryJob?.cancel()
        runCatching { cameraProvider?.unbindAll() }
    }

    private fun handleDetectedGesture(gesture: GestureType) {
        val mappedAction = latestMappings[gesture] ?: SystemAction.NONE
        val isPaused = VisionStateBus.engineState.value.isPaused

        // Allow Open Palm / TOGGLE_PAUSE even while paused so user can resume hands-free
        if (mappedAction == SystemAction.TOGGLE_PAUSE) {
            val nowPaused = VisionStateBus.togglePaused()
            VisionStateBus.recordGestureTrigger(gesture, mappedAction, executed = true)
            updateNotificationAndPill(nowPaused, gesture.displayName)
            scheduleBadgeClear()
            return
        }

        if (isPaused || mappedAction == SystemAction.NONE) {
            VisionStateBus.recordGestureTrigger(gesture, mappedAction, executed = false)
            return
        }

        val dispatched = VisionStateBus.requestSystemAction(mappedAction)
        VisionStateBus.recordGestureTrigger(gesture, mappedAction, executed = dispatched)
        updateNotificationAndPill(
            paused = false,
            label = if (dispatched) "${gesture.displayName} → ${mappedAction.shortLabel}"
            else "Enable Accessibility"
        )
        scheduleBadgeClear()
    }

    private fun handleTogglePause() {
        val nowPaused = VisionStateBus.togglePaused()
        updateNotificationAndPill(nowPaused, if (nowPaused) "Paused" else "Active")
    }

    private fun scheduleBadgeClear() {
        clearBadgeJob?.cancel()
        clearBadgeJob = lifecycleScope.launch(Dispatchers.Main) {
            delay(1400L)
            VisionStateBus.clearActiveGestureBadge()
        }
    }

    private fun updateNotificationAndPill(paused: Boolean, label: String) {
        runCatching {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(paused, label))
        }
        pillController.updateState(paused, label)
    }

    private fun buildNotification(paused: Boolean, detailText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VisionControlForegroundService::class.java).apply {
                action = ACTION_TOGGLE_PAUSE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, VisionControlForegroundService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (paused) {
            getString(R.string.notification_title_paused)
        } else {
            getString(R.string.notification_title_active)
        }
        val toggleLabel = if (paused) {
            getString(R.string.notification_action_resume)
        } else {
            getString(R.string.notification_action_pause)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(detailText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun stopTrackingAndSelf() {
        sessionGeneration.incrementAndGet()
        isPipelineStarting.set(false)
        cameraRetryJob?.cancel()
        unbindCameraOnly()
        visionManager?.close()
        visionManager = null
        pillController.hide()
        VisionStateBus.setServiceRunning(false)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        sessionGeneration.incrementAndGet()
        isPipelineStarting.set(false)
        clearBadgeJob?.cancel()
        cameraRetryJob?.cancel()
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            isReceiverRegistered = false
        }
        unbindCameraOnly()
        visionManager?.close()
        visionManager = null
        pillController.hide()
        visionExecutor.shutdownNow()
        VisionStateBus.setServiceRunning(false)
        super.onDestroy()
    }
}
