package com.example.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.example.data.ModelAssetManager
import com.example.model.NormalizedPoint
import com.example.model.SensitivitySettings
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates MediaPipe HandLandmarker, FaceLandmarker, and PoseLandmarker in LIVE_STREAM mode
 * over CameraX front-camera frames, tuned for Honor X6c (MagicOS) thermals & memory:
 * - Correct rotation + mirroring matrix without pre-rotation pivot distortion
 * - Per-landmarker in-flight guards prevent backpressure pile-ups
 * - Automatic GPU -> CPU delegate fallback & partial-init leak cleanup
 * - Stale landmark expiry (650ms) and fast sparse luminance check for low light
 */
class MediaPipeVisionManager(
    private val context: Context,
    private val modelAssetManager: ModelAssetManager,
    private val classifier: GestureClassifier = GestureClassifier(),
    private val onClassification: (GestureClassifier.ClassificationOutput, Int, Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    companion object {
        private const val TAG = "MediaPipeVisionManager"
        private const val MIN_FRAME_INTERVAL_MS = 65L // ~15 FPS thermal sweet spot for Honor X6c
        private const val IN_FLIGHT_WATCHDOG_MS = 1800L
        private const val STALE_LANDMARK_MS = 650L
        private const val LOW_LIGHT_LUMA_THRESHOLD = 42
    }

    private var handLandmarker: HandLandmarker? = null
    private var faceLandmarker: FaceLandmarker? = null
    private var poseLandmarker: PoseLandmarker? = null

    private val isInitialized = AtomicBoolean(false)
    private val isClosed = AtomicBoolean(false)
    private val currentSettings = AtomicReference(SensitivitySettings())

    // Per-landmarker in-flight locks + dispatch timestamps to prevent queue overflow
    private val handInFlight = AtomicBoolean(false)
    private val faceInFlight = AtomicBoolean(false)
    private val poseInFlight = AtomicBoolean(false)
    private val handDispatchMs = AtomicLong(0L)
    private val faceDispatchMs = AtomicLong(0L)
    private val poseDispatchMs = AtomicLong(0L)

    // Latest landmarks paired with update timestamps for stale expiry
    private val latestHandLandmarks = AtomicReference<List<NormalizedPoint>?>(null)
    private val latestFaceLandmarks = AtomicReference<List<NormalizedPoint>?>(null)
    private val latestPoseLandmarks = AtomicReference<List<NormalizedPoint>?>(null)
    private val lastHandSeenMs = AtomicLong(0L)
    private val lastFaceSeenMs = AtomicLong(0L)
    private val lastPoseSeenMs = AtomicLong(0L)

    private var lastFrameTimestampMs = 0L
    private var lastEmitTimestampMs = 0L
    private var fpsFrameCount = 0
    private var fpsWindowStartMs = SystemClock.uptimeMillis()
    private var currentFps = 0
    @Volatile
    private var lowLightDetected = false

    fun updateSettings(settings: SensitivitySettings) {
        currentSettings.set(settings)
        if (!settings.enableHandTracking) {
            latestHandLandmarks.set(null)
            handInFlight.set(false)
        }
        if (!settings.enableHeadTracking) {
            latestFaceLandmarks.set(null)
            faceInFlight.set(false)
        }
        if (!settings.enableShoulderTracking) {
            latestPoseLandmarks.set(null)
            poseInFlight.set(false)
        }
    }

    fun requestRecalibration() {
        classifier.requestNeutralRecalibration()
    }

    /**
     * Initializes all three landmarkers with automatic CPU fallback and guaranteed cleanup
     * of any already-created landmarkers if a later model fails.
     */
    fun initialize(preferGpu: Boolean = false): Result<Unit> = runCatching {
        if (isInitialized.get()) return@runCatching
        isClosed.set(false)

        try {
            handLandmarker = createWithDelegateFallback(preferGpu) { delegate ->
                createHandLandmarker(delegate)
            }
            faceLandmarker = createWithDelegateFallback(preferGpu) { delegate ->
                createFaceLandmarker(delegate)
            }
            poseLandmarker = createWithDelegateFallback(preferGpu) { delegate ->
                createPoseLandmarker(delegate)
            }
            classifier.resetState()
            isInitialized.set(true)
        } catch (t: Throwable) {
            // Release any partially initialized native resources before surfacing failure
            releaseLandmarkersOnly()
            throw t
        }
    }

    private fun <T> createWithDelegateFallback(
        preferGpu: Boolean,
        factory: (Delegate) -> T
    ): T {
        if (preferGpu) {
            val gpuResult = runCatching { factory(Delegate.GPU) }
            if (gpuResult.isSuccess) return gpuResult.getOrThrow()
            Log.w(TAG, "GPU delegate unavailable, falling back to CPU", gpuResult.exceptionOrNull())
        }
        return factory(Delegate.CPU)
    }

    private fun createHandLandmarker(delegate: Delegate): HandLandmarker {
        val buffer = modelAssetManager.loadModelByteBuffer(ModelAssetManager.ModelSpec.HAND)
        val baseOptions = BaseOptions.builder()
            .setModelAssetBuffer(buffer)
            .setDelegate(delegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.55f)
            .setMinHandPresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.55f)
            .setResultListener { result, _ -> onHandResult(result) }
            .setErrorListener { err ->
                handInFlight.set(false)
                Log.e(TAG, "HandLandmarker error: ${err.message}")
            }
            .build()
        return HandLandmarker.createFromOptions(context, options)
    }

    private fun createFaceLandmarker(delegate: Delegate): FaceLandmarker {
        val buffer = modelAssetManager.loadModelByteBuffer(ModelAssetManager.ModelSpec.FACE)
        val baseOptions = BaseOptions.builder()
            .setModelAssetBuffer(buffer)
            .setDelegate(delegate)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.55f)
            .setMinFacePresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.55f)
            .setResultListener { result, _ -> onFaceResult(result) }
            .setErrorListener { err ->
                faceInFlight.set(false)
                Log.e(TAG, "FaceLandmarker error: ${err.message}")
            }
            .build()
        return FaceLandmarker.createFromOptions(context, options)
    }

    private fun createPoseLandmarker(delegate: Delegate): PoseLandmarker {
        val buffer = modelAssetManager.loadModelByteBuffer(ModelAssetManager.ModelSpec.POSE)
        val baseOptions = BaseOptions.builder()
            .setModelAssetBuffer(buffer)
            .setDelegate(delegate)
            .build()
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.55f)
            .setMinPosePresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.55f)
            .setResultListener { result, _ -> onPoseResult(result) }
            .setErrorListener { err ->
                poseInFlight.set(false)
                Log.e(TAG, "PoseLandmarker error: ${err.message}")
            }
            .build()
        return PoseLandmarker.createFromOptions(context, options)
    }

    fun processImageProxy(imageProxy: ImageProxy) {
        if (!isInitialized.get() || isClosed.get()) {
            imageProxy.close()
            return
        }

        val now = SystemClock.uptimeMillis()
        if (now - lastFrameTimestampMs < MIN_FRAME_INTERVAL_MS) {
            imageProxy.close()
            return
        }

        val settings = currentSettings.get()
        // Reset stuck in-flight flags if a native callback was dropped by OS throttling
        if (handInFlight.get() && now - handDispatchMs.get() > IN_FLIGHT_WATCHDOG_MS) {
            handInFlight.set(false)
        }
        if (faceInFlight.get() && now - faceDispatchMs.get() > IN_FLIGHT_WATCHDOG_MS) {
            faceInFlight.set(false)
        }
        if (poseInFlight.get() && now - poseDispatchMs.get() > IN_FLIGHT_WATCHDOG_MS) {
            poseInFlight.set(false)
        }

        val wantHand = settings.enableHandTracking && !handInFlight.get()
        val wantFace = settings.enableHeadTracking && !faceInFlight.get()
        val wantPose = settings.enableShoulderTracking && !poseInFlight.get()
        if (!wantHand && !wantFace && !wantPose) {
            imageProxy.close()
            return
        }

        val frameTime = maxOf(now, lastFrameTimestampMs + 1L)
        lastFrameTimestampMs = frameTime
        updateFpsCounter(now)

        var rawBitmap: Bitmap? = null
        var uprightMirrored: Bitmap? = null
        try {
            rawBitmap = imageProxy.toBitmap()
            uprightMirrored = rotateAndMirrorFrontCamera(
                bitmap = rawBitmap,
                rotationDegrees = imageProxy.imageInfo.rotationDegrees
            )
            if (uprightMirrored !== rawBitmap) {
                rawBitmap.recycle()
                rawBitmap = null
            }

            // Sparse luminance check (~64 pixels) for low-light guidance
            if (fpsFrameCount % 8 == 0) {
                lowLightDetected = isLowLightFrame(uprightMirrored)
            }

            val handRef = handLandmarker
            if (wantHand && handRef != null && handInFlight.compareAndSet(false, true)) {
                handDispatchMs.set(frameTime)
                runCatching {
                    val handMpImage = BitmapImageBuilder(uprightMirrored).build()
                    handRef.detectAsync(handMpImage, frameTime)
                }.onFailure {
                    handInFlight.set(false)
                }
            }

            val faceRef = faceLandmarker
            if (wantFace && faceRef != null && faceInFlight.compareAndSet(false, true)) {
                faceDispatchMs.set(frameTime)
                runCatching {
                    val faceMpImage = BitmapImageBuilder(uprightMirrored).build()
                    faceRef.detectAsync(faceMpImage, frameTime)
                }.onFailure {
                    faceInFlight.set(false)
                }
            }

            val poseRef = poseLandmarker
            if (wantPose && poseRef != null && poseInFlight.compareAndSet(false, true)) {
                poseDispatchMs.set(frameTime)
                runCatching {
                    val poseMpImage = BitmapImageBuilder(uprightMirrored).build()
                    poseRef.detectAsync(poseMpImage, frameTime)
                }.onFailure {
                    poseInFlight.set(false)
                }
            }
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during frame processing — skipping frame", oom)
            handInFlight.set(false)
            faceInFlight.set(false)
            poseInFlight.set(false)
        } catch (t: Throwable) {
            Log.e(TAG, "Frame analysis failure", t)
        } finally {
            rawBitmap?.let { if (!it.isRecycled) it.recycle() }
            imageProxy.close()
        }
    }

    private fun onHandResult(result: HandLandmarkerResult) {
        handInFlight.set(false)
        val pts = result.landmarks().firstOrNull()?.map { NormalizedPoint(it.x(), it.y()) }
        latestHandLandmarks.set(pts)
        if (pts != null) lastHandSeenMs.set(SystemClock.uptimeMillis())
        emitCombinedClassification()
    }

    private fun onFaceResult(result: FaceLandmarkerResult) {
        faceInFlight.set(false)
        val pts = result.faceLandmarks().firstOrNull()?.map { NormalizedPoint(it.x(), it.y()) }
        latestFaceLandmarks.set(pts)
        if (pts != null) lastFaceSeenMs.set(SystemClock.uptimeMillis())
        emitCombinedClassification()
    }

    private fun onPoseResult(result: PoseLandmarkerResult) {
        poseInFlight.set(false)
        val pts = result.landmarks().firstOrNull()?.map { NormalizedPoint(it.x(), it.y()) }
        latestPoseLandmarks.set(pts)
        if (pts != null) lastPoseSeenMs.set(SystemClock.uptimeMillis())
        emitCombinedClassification()
    }

    @Synchronized
    private fun emitCombinedClassification() {
        if (isClosed.get()) return
        val now = SystemClock.uptimeMillis()
        // Prevent 3 simultaneous callbacks from emitting redundant classifications < 30ms apart
        if (now - lastEmitTimestampMs < 30L) return
        lastEmitTimestampMs = now

        val hand = latestHandLandmarks.get()?.takeIf { now - lastHandSeenMs.get() <= STALE_LANDMARK_MS }
        val face = latestFaceLandmarks.get()?.takeIf { now - lastFaceSeenMs.get() <= STALE_LANDMARK_MS }
        val pose = latestPoseLandmarks.get()?.takeIf { now - lastPoseSeenMs.get() <= STALE_LANDMARK_MS }

        val output = classifier.evaluate(
            handLandmarks = hand,
            faceLandmarks = face,
            poseLandmarks = pose,
            settings = currentSettings.get(),
            timestampMs = now
        )
        onClassification(
            output,
            currentFps,
            hand != null,
            face != null,
            pose != null,
            lowLightDetected
        )
    }

    private fun isLowLightFrame(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 8).coerceAtLeast(1)
        val stepY = (bitmap.height / 8).coerceAtLeast(1)
        var sum = 0L
        var count = 0
        var y = stepY / 2
        while (y < bitmap.height) {
            var x = stepX / 2
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                sum += (r * 3 + g * 6 + b) / 10
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count == 0) false else (sum / count) < LOW_LIGHT_LUMA_THRESHOLD
    }

    private fun updateFpsCounter(nowMs: Long) {
        fpsFrameCount++
        val elapsed = nowMs - fpsWindowStartMs
        if (elapsed >= 1000L) {
            currentFps = ((fpsFrameCount * 1000f) / elapsed).toInt()
            fpsFrameCount = 0
            fpsWindowStartMs = nowMs
        }
    }

    /**
     * Rotates frame upright and mirrors horizontally for natural front-camera ergonomics.
     * Using postScale(-1f, 1f) without a pre-rotation pivot keeps portrait (90/270 deg) exact.
     */
    private fun rotateAndMirrorFrontCamera(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        val matrix = Matrix().apply {
            if (rotationDegrees != 0) {
                postRotate(rotationDegrees.toFloat())
            }
            postScale(-1f, 1f)
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun releaseLandmarkersOnly() {
        runCatching { handLandmarker?.close() }
        runCatching { faceLandmarker?.close() }
        runCatching { poseLandmarker?.close() }
        handLandmarker = null
        faceLandmarker = null
        poseLandmarker = null
        handInFlight.set(false)
        faceInFlight.set(false)
        poseInFlight.set(false)
    }

    fun close() {
        if (isClosed.getAndSet(true)) return
        isInitialized.set(false)
        releaseLandmarkersOnly()
    }
}
