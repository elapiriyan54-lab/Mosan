package com.example.vision

import com.example.model.GestureType
import com.example.model.LandmarkOverlayFrame
import com.example.model.NormalizedPoint
import com.example.model.SensitivitySettings
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Thread-safe, deterministic gesture classification & signal-processing engine.
 *
 * Hardened features:
 * - Strict NaN/Infinity landmark sanitization & EMA NaN-poisoning immunity
 * - Independent face & pose neutral calibration counters (never completes empty)
 * - Swipe linearity ratio + opposite-swipe bounce lockout (prevents return-swing triggers)
 * - Bilateral torso-tilt guard for shoulder shrugs
 * - Consecutive-frame debouncing, clamped settings, and backward clock-jump recovery
 */
class GestureClassifier {

    data class ClassificationOutput(
        val triggeredGesture: GestureType?,
        val overlayFrame: LandmarkOverlayFrame,
        val isCalibratingNeutral: Boolean
    )

    private data class TimedPoint(val x: Float, val y: Float, val timestampMs: Long)

    // Sliding wrist history for swipe velocity & linearity detection
    private val wristHistory = ArrayDeque<TimedPoint>()

    // EMA smoothed head & shoulder measurements
    private var smoothedHeadRollDeg: Float? = null
    private var smoothedHeadPitchNorm: Float? = null
    private var smoothedLeftShoulderY: Float? = null
    private var smoothedRightShoulderY: Float? = null

    // Neutral calibration baselines (independent counters so missing pose never zeroes face cal)
    private var neutralHeadRollDeg: Float = 0f
    private var neutralHeadPitchNorm: Float? = null
    private var neutralLeftShoulderY: Float? = null
    private var neutralRightShoulderY: Float? = null
    private var faceCalRemaining: Int = 12
    private var poseCalRemaining: Int = 12
    private var calRollSum = 0f
    private var calPitchSum = 0f
    private var calPitchCount = 0
    private var calLeftShoulderSum = 0f
    private var calRightShoulderSum = 0f
    private var calShoulderCount = 0

    // Debouncing & Cooldown state
    private var pendingGesture: GestureType? = null
    private var pendingCount: Int = 0
    private val lastTriggerTimeByGesture = mutableMapOf<GestureType, Long>()
    private var lastGlobalTriggerMs: Long = 0L
    private var lastSwipeTriggerMs: Long = 0L
    private var lastTimestampMs: Long = Long.MIN_VALUE

    @Synchronized
    fun requestNeutralRecalibration(sampleFrames: Int = 15) {
        val safeSamples = sampleFrames.coerceIn(1, 60)
        faceCalRemaining = safeSamples
        poseCalRemaining = safeSamples
        calRollSum = 0f
        calPitchSum = 0f
        calPitchCount = 0
        calLeftShoulderSum = 0f
        calRightShoulderSum = 0f
        calShoulderCount = 0
        neutralHeadPitchNorm = null
        neutralLeftShoulderY = null
        neutralRightShoulderY = null
        wristHistory.clear()
        pendingGesture = null
        pendingCount = 0
    }

    @Synchronized
    fun resetState() {
        wristHistory.clear()
        smoothedHeadRollDeg = null
        smoothedHeadPitchNorm = null
        smoothedLeftShoulderY = null
        smoothedRightShoulderY = null
        pendingGesture = null
        pendingCount = 0
        lastTriggerTimeByGesture.clear()
        lastGlobalTriggerMs = 0L
        lastSwipeTriggerMs = 0L
        lastTimestampMs = Long.MIN_VALUE
        requestNeutralRecalibration(12)
    }

    @Synchronized
    fun evaluate(
        handLandmarks: List<NormalizedPoint>?,
        faceLandmarks: List<NormalizedPoint>?,
        poseLandmarks: List<NormalizedPoint>?,
        settings: SensitivitySettings,
        timestampMs: Long
    ): ClassificationOutput {
        val safeSettings = sanitizeSettings(settings)

        // Recover gracefully if system clock jumps backward
        if (lastTimestampMs != Long.MIN_VALUE && timestampMs < lastTimestampMs) {
            wristHistory.clear()
            lastTriggerTimeByGesture.clear()
            lastGlobalTriggerMs = 0L
            lastSwipeTriggerMs = 0L
        }
        lastTimestampMs = timestampMs

        val cleanHand = handLandmarks?.takeIf { it.size >= 21 && it.all(::isValidPoint) }
        val cleanFace = faceLandmarks?.takeIf {
            it.size >= 300 &&
                isValidPoint(it[33]) && isValidPoint(it[263]) &&
                isValidPoint(it[1]) && isValidPoint(it[10]) && isValidPoint(it[152])
        }
        val cleanPose = poseLandmarks?.takeIf {
            it.size >= 13 && isValidPoint(it[11]) && isValidPoint(it[12])
        }

        val handCandidate = if (safeSettings.enableHandTracking && cleanHand != null) {
            detectHandGesture(cleanHand, safeSettings, timestampMs)
        } else {
            wristHistory.clear()
            null
        }

        var headRollDelta = 0f
        var headPitchDelta = 0f
        var faceKeyPoints = emptyList<NormalizedPoint>()
        var headCandidate: GestureType? = null

        if (safeSettings.enableHeadTracking && cleanFace != null) {
            val leftEye = cleanFace[33]
            val rightEye = cleanFace[263]
            val noseTip = cleanFace[1]
            val forehead = cleanFace[10]
            val chin = cleanFace[152]
            faceKeyPoints = listOf(leftEye, rightEye, noseTip, forehead, chin)

            val eyeSpan = dist(leftEye, rightEye).coerceAtLeast(0.04f)
            val rawRollDeg = Math.toDegrees(
                atan2((rightEye.y - leftEye.y).toDouble(), (rightEye.x - leftEye.x).toDouble())
            ).toFloat()
            val eyeMidY = (leftEye.y + rightEye.y) * 0.5f
            val rawPitchNorm = (noseTip.y - eyeMidY) / eyeSpan

            if (rawRollDeg.isFinite() && rawPitchNorm.isFinite()) {
                val roll = ema(smoothedHeadRollDeg, rawRollDeg, 0.35f).also { smoothedHeadRollDeg = it }
                val pitch = ema(smoothedHeadPitchNorm, rawPitchNorm, 0.35f).also { smoothedHeadPitchNorm = it }

                if (faceCalRemaining > 0) {
                    calRollSum += roll
                    calPitchSum += pitch
                    calPitchCount++
                    neutralHeadRollDeg = calRollSum / calPitchCount
                    neutralHeadPitchNorm = calPitchSum / calPitchCount
                    faceCalRemaining--
                }

                val basePitch = neutralHeadPitchNorm ?: pitch.also { neutralHeadPitchNorm = it }
                headRollDelta = roll - neutralHeadRollDeg
                headPitchDelta = pitch - basePitch

                if (faceCalRemaining <= 0) {
                    headCandidate = classifyHeadMovement(headRollDelta, headPitchDelta, safeSettings)
                }
            }
        }

        var leftShoulderPt: NormalizedPoint? = null
        var rightShoulderPt: NormalizedPoint? = null
        var leftLift = 0f
        var rightLift = 0f
        var shoulderCandidate: GestureType? = null

        if (safeSettings.enableShoulderTracking && cleanPose != null) {
            val rawLeft = cleanPose[11]
            val rawRight = cleanPose[12]
            leftShoulderPt = rawLeft
            rightShoulderPt = rawRight

            val shoulderSpan = dist(rawLeft, rawRight)
            // Ignore degenerate sideways pose where shoulder width collapses
            if (shoulderSpan >= 0.08f) {
                val leftY = ema(smoothedLeftShoulderY, rawLeft.y, 0.30f).also { smoothedLeftShoulderY = it }
                val rightY = ema(smoothedRightShoulderY, rawRight.y, 0.30f).also { smoothedRightShoulderY = it }

                if (poseCalRemaining > 0) {
                    calLeftShoulderSum += leftY
                    calRightShoulderSum += rightY
                    calShoulderCount++
                    neutralLeftShoulderY = calLeftShoulderSum / calShoulderCount
                    neutralRightShoulderY = calRightShoulderSum / calShoulderCount
                    poseCalRemaining--
                } else {
                    val baseLeft = neutralLeftShoulderY ?: leftY.also { neutralLeftShoulderY = it }
                    val baseRight = neutralRightShoulderY ?: rightY.also { neutralRightShoulderY = it }

                    // Positive lift means shoulder moved upward (smaller normalized Y)
                    leftLift = (baseLeft - leftY) / shoulderSpan
                    rightLift = (baseRight - rightY) / shoulderSpan

                    // Slowly adapt baseline only when shoulders are relaxed near neutral
                    if (abs(leftLift) < 0.04f && abs(rightLift) < 0.04f) {
                        neutralLeftShoulderY = baseLeft * 0.985f + leftY * 0.015f
                        neutralRightShoulderY = baseRight * 0.985f + rightY * 0.015f
                    }

                    shoulderCandidate = classifyShoulderMovement(leftLift, rightLift, safeSettings)
                }
            }
        }

        // Only mark calibrating if an enabled modality is still gathering samples
        val isCalibrating = (safeSettings.enableHeadTracking && faceCalRemaining > 0 && cleanFace != null) ||
            (safeSettings.enableShoulderTracking && poseCalRemaining > 0 && cleanPose != null)

        // Priority: explicit hand gesture > shoulder shrug > head tilt/nod
        val rawCandidate = handCandidate ?: shoulderCandidate ?: headCandidate
        val triggered = applyDebounceAndCooldown(rawCandidate, safeSettings, timestampMs)

        val overlay = LandmarkOverlayFrame(
            handPoints = cleanHand ?: emptyList(),
            faceKeyPoints = faceKeyPoints,
            leftShoulder = leftShoulderPt,
            rightShoulder = rightShoulderPt,
            headRollDeg = headRollDelta.takeIf { it.isFinite() } ?: 0f,
            headPitchDelta = headPitchDelta.takeIf { it.isFinite() } ?: 0f,
            leftShoulderLift = leftLift.takeIf { it.isFinite() } ?: 0f,
            rightShoulderLift = rightLift.takeIf { it.isFinite() } ?: 0f
        )

        return ClassificationOutput(
            triggeredGesture = triggered,
            overlayFrame = overlay,
            isCalibratingNeutral = isCalibrating
        )
    }

    private fun detectHandGesture(
        lm: List<NormalizedPoint>,
        settings: SensitivitySettings,
        timestampMs: Long
    ): GestureType? {
        val wrist = lm[0]
        val middleMcp = lm[9]
        val handScale = dist(wrist, middleMcp).coerceAtLeast(0.04f)

        val indexExtended = isFingerExtended(wrist, lm[6], lm[8])
        val middleExtended = isFingerExtended(wrist, lm[10], lm[12])
        val ringExtended = isFingerExtended(wrist, lm[14], lm[16])
        val pinkyExtended = isFingerExtended(wrist, lm[18], lm[20])

        val indexCurled = isFingerCurled(wrist, lm[6], lm[8])
        val middleCurled = isFingerCurled(wrist, lm[10], lm[12])
        val ringCurled = isFingerCurled(wrist, lm[14], lm[16])
        val pinkyCurled = isFingerCurled(wrist, lm[18], lm[20])

        // 1. Dynamic horizontal swipe detection using wrist sliding window + linearity check
        wristHistory.addLast(TimedPoint(wrist.x, wrist.y, timestampMs))
        while (wristHistory.isNotEmpty() && timestampMs - wristHistory.first().timestampMs > 340L) {
            wristHistory.removeFirst()
        }

        val extendedCount = listOf(indexExtended, middleExtended, ringExtended, pinkyExtended).count { it }
        if (wristHistory.size >= 3 && extendedCount >= 2 && timestampMs - lastSwipeTriggerMs >= 500L) {
            val oldest = wristHistory.first()
            val dt = timestampMs - oldest.timestampMs
            if (dt in 80L..340L) {
                val dx = wrist.x - oldest.x
                val dy = wrist.y - oldest.y
                var totalPath = 0f
                for (i in 1 until wristHistory.size) {
                    val a = wristHistory[i - 1]
                    val b = wristHistory[i]
                    totalPath += hypot(b.x - a.x, b.y - a.y)
                }
                val linearity = if (totalPath > 0.001f) abs(dx) / totalPath else 0f
                // Higher sensitivity -> smaller required displacement (0.13 to 0.24)
                val swipeDistanceThreshold = 0.27f - (settings.handSwipeSensitivity * 0.14f)
                if (abs(dx) > swipeDistanceThreshold && abs(dx) > abs(dy) * 1.75f && linearity >= 0.70f) {
                    wristHistory.clear()
                    return if (dx < 0f) GestureType.SWIPE_LEFT else GestureType.SWIPE_RIGHT
                }
            }
        }

        // 2. Static hand poses only evaluate when wrist is steady (prevents Open Palm firing mid-swipe)
        val isWristSteady = if (wristHistory.size >= 2) {
            val prev = wristHistory[wristHistory.size - 2]
            hypot(wrist.x - prev.x, wrist.y - prev.y) < 0.06f
        } else {
            true
        }
        if (!isWristSteady) {
            return null
        }

        // 3. Thumb-Index Pinch (thumb tip 4 close to index tip 8, while middle or ring extended)
        val pinchDist = dist(lm[4], lm[8]) / handScale
        val pinchThreshold = 0.28f + (settings.handSwipeSensitivity * 0.12f)
        if (pinchDist < pinchThreshold && (middleExtended || ringExtended)) {
            return GestureType.PINCH
        }

        // 4. Open Palm (all 4 fingers extended + thumb separated from index base)
        val thumbSpread = dist(lm[4], lm[5]) / handScale
        if (indexExtended && middleExtended && ringExtended && pinkyExtended && thumbSpread > 0.42f) {
            return GestureType.OPEN_PALM
        }

        // 5. Closed Fist (all 4 fingers curled)
        if (indexCurled && middleCurled && ringCurled && pinkyCurled) {
            return GestureType.CLOSED_FIST
        }

        // 6. Index Point (only index extended and not pinched against thumb)
        if (indexExtended && middleCurled && ringCurled && pinkyCurled && pinchDist >= pinchThreshold) {
            return GestureType.INDEX_POINT
        }

        return null
    }

    private fun classifyHeadMovement(
        rollDeltaDeg: Float,
        pitchDeltaNorm: Float,
        settings: SensitivitySettings
    ): GestureType? {
        // Higher sensitivity -> smaller threshold angle (11 deg to 20 deg)
        val rollThresholdDeg = (23f - (settings.headMovementSensitivity * 12f)).coerceAtLeast(8f)
        val pitchThreshold = (0.25f - (settings.headMovementSensitivity * 0.13f)).coerceAtLeast(0.08f)

        val rollRatio = abs(rollDeltaDeg) / rollThresholdDeg
        val pitchRatio = abs(pitchDeltaNorm) / pitchThreshold

        return when {
            rollRatio >= 1.0f && rollRatio >= pitchRatio -> {
                if (rollDeltaDeg < 0f) GestureType.HEAD_TILT_LEFT else GestureType.HEAD_TILT_RIGHT
            }
            pitchRatio >= 1.0f -> {
                if (pitchDeltaNorm < 0f) GestureType.HEAD_NOD_UP else GestureType.HEAD_NOD_DOWN
            }
            else -> null
        }
    }

    private fun classifyShoulderMovement(
        leftLift: Float,
        rightLift: Float,
        settings: SensitivitySettings
    ): GestureType? {
        // Higher sensitivity -> smaller shrug threshold (0.10 to 0.19 of shoulder span)
        val shrugThreshold = (0.22f - (settings.shoulderElevationSensitivity * 0.12f)).coerceAtLeast(0.08f)
        val leftActive = leftLift > shrugThreshold
        val rightActive = rightLift > shrugThreshold

        // Bilateral torso-tilt guard: if one shoulder rises while the opposite drops strongly,
        // the user is leaning sideways rather than shrugging.
        val oppositeDropLimit = -shrugThreshold * 0.65f
        val leftIsolated = leftActive && rightLift > oppositeDropLimit
        val rightIsolated = rightActive && leftLift > oppositeDropLimit

        return when {
            leftIsolated && !rightIsolated -> GestureType.LEFT_SHOULDER_SHRUG
            rightIsolated && !leftIsolated -> GestureType.RIGHT_SHOULDER_SHRUG
            leftIsolated && rightIsolated -> {
                if (leftLift > rightLift + 0.03f) GestureType.LEFT_SHOULDER_SHRUG
                else if (rightLift > leftLift + 0.03f) GestureType.RIGHT_SHOULDER_SHRUG
                else null
            }
            else -> null
        }
    }

    private fun applyDebounceAndCooldown(
        candidate: GestureType?,
        settings: SensitivitySettings,
        timestampMs: Long
    ): GestureType? {
        if (candidate == null) {
            pendingGesture = null
            pendingCount = 0
            return null
        }

        val isSwipe = candidate == GestureType.SWIPE_LEFT || candidate == GestureType.SWIPE_RIGHT
        val requiredFrames = if (isSwipe) 1 else settings.debounceFrames

        if (candidate == pendingGesture) {
            pendingCount++
        } else {
            pendingGesture = candidate
            pendingCount = 1
        }

        if (pendingCount < requiredFrames) {
            return null
        }

        val effectiveCooldown = if (candidate.isContinuousScroll) {
            (settings.cooldownMs * 0.65f).toLong().coerceAtLeast(220L)
        } else {
            settings.cooldownMs
        }

        val lastForGesture = lastTriggerTimeByGesture[candidate] ?: 0L
        val globalGap = if (candidate.isContinuousScroll) 180L else 320L

        if (timestampMs - lastForGesture < effectiveCooldown) return null
        if (timestampMs - lastGlobalTriggerMs < globalGap) return null

        lastTriggerTimeByGesture[candidate] = timestampMs
        lastGlobalTriggerMs = timestampMs
        if (isSwipe) {
            lastSwipeTriggerMs = timestampMs
        }
        if (!candidate.isContinuousScroll) {
            pendingCount = 0
        }
        return candidate
    }

    private fun sanitizeSettings(s: SensitivitySettings): SensitivitySettings {
        fun safeFloat(v: Float, fallback: Float, min: Float, max: Float): Float {
            return if (v.isFinite()) v.coerceIn(min, max) else fallback
        }
        return s.copy(
            handSwipeSensitivity = safeFloat(s.handSwipeSensitivity, 0.65f, 0.2f, 1.0f),
            headMovementSensitivity = safeFloat(s.headMovementSensitivity, 0.60f, 0.2f, 1.0f),
            shoulderElevationSensitivity = safeFloat(s.shoulderElevationSensitivity, 0.60f, 0.2f, 1.0f),
            cooldownMs = s.cooldownMs.coerceIn(250L, 2500L),
            debounceFrames = s.debounceFrames.coerceIn(1, 10),
            scrollSpeedMultiplier = safeFloat(s.scrollSpeedMultiplier, 1.0f, 0.5f, 2.0f)
        )
    }

    private fun isValidPoint(p: NormalizedPoint): Boolean {
        return p.x.isFinite() && p.y.isFinite()
    }

    private fun isFingerExtended(
        wrist: NormalizedPoint,
        pip: NormalizedPoint,
        tip: NormalizedPoint
    ): Boolean {
        return dist(wrist, tip) > dist(wrist, pip) * 1.15f
    }

    private fun isFingerCurled(
        wrist: NormalizedPoint,
        pip: NormalizedPoint,
        tip: NormalizedPoint
    ): Boolean {
        return dist(wrist, tip) < dist(wrist, pip) * 1.03f
    }

    private fun dist(a: NormalizedPoint, b: NormalizedPoint): Float {
        return hypot(a.x - b.x, a.y - b.y)
    }

    private fun ema(previous: Float?, current: Float, alpha: Float): Float {
        return if (previous == null || !previous.isFinite()) current
        else previous * (1f - alpha) + current * alpha
    }
}
