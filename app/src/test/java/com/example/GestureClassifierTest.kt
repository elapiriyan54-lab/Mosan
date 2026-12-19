package com.example

import com.example.model.GestureType
import com.example.model.NormalizedPoint
import com.example.model.SensitivitySettings
import com.example.vision.GestureClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureClassifierTest {

    private val settings = SensitivitySettings(
        handSwipeSensitivity = 0.7f,
        headMovementSensitivity = 0.7f,
        shoulderElevationSensitivity = 0.7f,
        cooldownMs = 700L,
        debounceFrames = 2
    )

    private fun neutralFace(): MutableList<NormalizedPoint> {
        val pts = MutableList(478) { NormalizedPoint(0.5f, 0.5f) }
        pts[33] = NormalizedPoint(0.40f, 0.40f)  // left eye
        pts[263] = NormalizedPoint(0.60f, 0.40f) // right eye
        pts[1] = NormalizedPoint(0.50f, 0.46f)   // nose tip
        pts[10] = NormalizedPoint(0.50f, 0.25f)  // forehead
        pts[152] = NormalizedPoint(0.50f, 0.65f) // chin
        return pts
    }

    private fun neutralPose(): MutableList<NormalizedPoint> {
        val pts = MutableList(33) { NormalizedPoint(0.5f, 0.5f) }
        pts[11] = NormalizedPoint(0.35f, 0.80f) // left shoulder
        pts[12] = NormalizedPoint(0.65f, 0.80f) // right shoulder
        return pts
    }

    private fun openPalmHand(wristX: Float = 0.5f, wristY: Float = 0.8f): List<NormalizedPoint> {
        val pts = MutableList(21) { NormalizedPoint(wristX, wristY) }
        pts[0] = NormalizedPoint(wristX, wristY)
        pts[4] = NormalizedPoint(wristX + 0.14f, wristY - 0.12f) // thumb tip spread
        pts[5] = NormalizedPoint(wristX + 0.04f, wristY - 0.16f)
        pts[6] = NormalizedPoint(wristX + 0.04f, wristY - 0.22f)
        pts[8] = NormalizedPoint(wristX + 0.04f, wristY - 0.32f) // index tip
        pts[9] = NormalizedPoint(wristX, wristY - 0.18f)
        pts[10] = NormalizedPoint(wristX, wristY - 0.24f)
        pts[12] = NormalizedPoint(wristX, wristY - 0.35f) // middle tip
        pts[13] = NormalizedPoint(wristX - 0.04f, wristY - 0.16f)
        pts[14] = NormalizedPoint(wristX - 0.04f, wristY - 0.22f)
        pts[16] = NormalizedPoint(wristX - 0.04f, wristY - 0.32f) // ring tip
        pts[17] = NormalizedPoint(wristX - 0.08f, wristY - 0.14f)
        pts[18] = NormalizedPoint(wristX - 0.08f, wristY - 0.20f)
        pts[20] = NormalizedPoint(wristX - 0.08f, wristY - 0.29f) // pinky tip
        return pts
    }

    private fun closedFistHand(): List<NormalizedPoint> {
        val pts = MutableList(21) { NormalizedPoint(0.5f, 0.8f) }
        pts[0] = NormalizedPoint(0.5f, 0.8f)
        pts[9] = NormalizedPoint(0.5f, 0.65f)
        pts[6] = NormalizedPoint(0.53f, 0.60f)
        pts[8] = NormalizedPoint(0.53f, 0.72f)
        pts[10] = NormalizedPoint(0.50f, 0.59f)
        pts[12] = NormalizedPoint(0.50f, 0.72f)
        pts[14] = NormalizedPoint(0.47f, 0.60f)
        pts[16] = NormalizedPoint(0.47f, 0.72f)
        pts[18] = NormalizedPoint(0.44f, 0.62f)
        pts[20] = NormalizedPoint(0.44f, 0.73f)
        return pts
    }

    private fun calibrateNeutral(classifier: GestureClassifier): Long {
        var t = 1000L
        val face = neutralFace()
        val pose = neutralPose()
        repeat(15) {
            classifier.evaluate(null, face, pose, settings, t)
            t += 50L
        }
        return t
    }

    @Test
    fun `open palm triggers after debounce and respects cooldown`() {
        val classifier = GestureClassifier()
        val t0 = calibrateNeutral(classifier)
        val palm = openPalmHand()

        // Frame 1: debouncing (debounceFrames = 2)
        val out1 = classifier.evaluate(palm, neutralFace(), neutralPose(), settings, t0 + 50L)
        assertNull(out1.triggeredGesture)

        // Frame 2: triggers OPEN_PALM
        val out2 = classifier.evaluate(palm, neutralFace(), neutralPose(), settings, t0 + 100L)
        assertEquals(GestureType.OPEN_PALM, out2.triggeredGesture)

        // Immediate repeat inside cooldown window should be suppressed
        val out3 = classifier.evaluate(palm, neutralFace(), neutralPose(), settings, t0 + 250L)
        val out4 = classifier.evaluate(palm, neutralFace(), neutralPose(), settings, t0 + 300L)
        assertNull(out3.triggeredGesture)
        assertNull(out4.triggeredGesture)
    }

    @Test
    fun `closed fist and horizontal swipe left detect accurately`() {
        val classifier = GestureClassifier()
        var t = calibrateNeutral(classifier)

        // Closed fist
        classifier.evaluate(closedFistHand(), neutralFace(), neutralPose(), settings, t + 50L)
        val fistOut = classifier.evaluate(closedFistHand(), neutralFace(), neutralPose(), settings, t + 100L)
        assertEquals(GestureType.CLOSED_FIST, fistOut.triggeredGesture)

        t += 1000L
        // Swipe left across frames
        classifier.evaluate(openPalmHand(wristX = 0.72f), neutralFace(), neutralPose(), settings, t)
        classifier.evaluate(openPalmHand(wristX = 0.58f), neutralFace(), neutralPose(), settings, t + 80L)
        val swipeOut = classifier.evaluate(openPalmHand(wristX = 0.40f), neutralFace(), neutralPose(), settings, t + 160L)
        assertEquals(GestureType.SWIPE_LEFT, swipeOut.triggeredGesture)
    }

    @Test
    fun `head nod down detects after neutral calibration`() {
        val classifier = GestureClassifier()
        val t = calibrateNeutral(classifier)

        // Head pitch down (nose moves downward)
        val nodFace = neutralFace().apply {
            this[1] = NormalizedPoint(0.50f, 0.53f)
        }
        classifier.evaluate(null, nodFace, neutralPose(), settings, t + 50L)
        classifier.evaluate(null, nodFace, neutralPose(), settings, t + 100L)
        val nodOut = classifier.evaluate(null, nodFace, neutralPose(), settings, t + 150L)
        assertEquals(GestureType.HEAD_NOD_DOWN, nodOut.triggeredGesture)
    }

    @Test
    fun `left shoulder shrug detects after neutral calibration`() {
        val classifier = GestureClassifier()
        val t = calibrateNeutral(classifier)

        // Left shoulder shrug (Y decreases significantly)
        val shrugPose = neutralPose().apply {
            this[11] = NormalizedPoint(0.35f, 0.70f)
        }
        classifier.evaluate(null, neutralFace(), shrugPose, settings, t + 50L)
        classifier.evaluate(null, neutralFace(), shrugPose, settings, t + 100L)
        val shrugOut = classifier.evaluate(null, neutralFace(), shrugPose, settings, t + 150L)
        assertEquals(GestureType.LEFT_SHOULDER_SHRUG, shrugOut.triggeredGesture)
    }
}
