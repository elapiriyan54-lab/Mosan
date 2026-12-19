package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LandmarkOverlayFrame
import com.example.model.VisionEngineState
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.CyanElectric
import com.example.ui.theme.EmeraldLight

@Composable
fun HeroEngineBanner(
    engineState: VisionEngineState,
    coreReady: Boolean,
    onStart: () -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColor by animateColorAsState(
        targetValue = when {
            !engineState.isServiceRunning -> MaterialTheme.colorScheme.onSurfaceVariant
            engineState.isPaused -> AmberSignal
            else -> EmeraldLight
        },
        animationSpec = tween(250),
        label = "statusColor"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (engineState.isServiceRunning) statusColor.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_gesture_hero_1797526849704),
                contentDescription = "AirMotion gesture tracking visualization",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .clip(MaterialTheme.shapes.large),
                alpha = 0.28f
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = statusColor.copy(alpha = 0.16f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Text(
                                text = when {
                                    !engineState.isServiceRunning -> "ENGINE STANDBY"
                                    engineState.isPaused -> "PAUSED (OPEN PALM TO RESUME)"
                                    else -> "LIVE TRACKING"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = statusColor
                            )
                        }
                    }

                    if (engineState.isServiceRunning) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = "${engineState.inferenceFps} FPS",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = engineState.activeGesture?.displayName
                            ?: engineState.lastExecutedAction?.let { "Last: ${it.displayName}" }
                            ?: "Honor X6c Motion Control",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (engineState.isServiceRunning && engineState.lowLightWarning) {
                            "${engineState.statusMessage} • Low lighting detected"
                        } else {
                            engineState.statusMessage
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (engineState.isServiceRunning && engineState.lowLightWarning) {
                            AmberSignal
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!engineState.isServiceRunning) {
                        Button(
                            onClick = onStart,
                            enabled = coreReady,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("start_engine_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (coreReady) "Start Global Control" else "Complete Setup Below",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onTogglePause,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("pause_engine_button")
                        ) {
                            Icon(
                                imageVector = if (engineState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (engineState.isPaused) "Resume" else "Pause")
                        }

                        OutlinedButton(
                            onClick = onStop,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("stop_engine_button"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop tracking",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Stop", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionCheckRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            1.dp,
            if (granted) EmeraldLight.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (granted) EmeraldLight else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "$title enabled",
                    tint = EmeraldLight,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag(testTag)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun ModalityPill(
    label: String,
    detected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        detected -> EmeraldLight
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (enabled) activeColor.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, activeColor.copy(alpha = if (enabled) 0.5f else 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (enabled) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = activeColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Live wireframe telemetry canvas rendering MediaPipe Hand (21-pt skeleton),
 * Face key points, and Shoulder elevation bars without conflicting with CameraX service ownership.
 */
@Composable
fun LandmarkWireframeHud(
    frame: LandmarkOverlayFrame,
    isServiceRunning: Boolean,
    isCalibrating: Boolean,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val handEdgeColor = CyanElectric
    val faceNodeColor = AmberSignal
    val shoulderColor = EmeraldLight

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp),
        shape = MaterialTheme.shapes.large,
        color = Color(0xFF070D17),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Precision grid lines
                val stepX = w / 6f
                val stepY = h / 4f
                for (i in 1..5) {
                    drawLine(
                        color = gridColor,
                        start = Offset(stepX * i, 0f),
                        end = Offset(stepX * i, h),
                        strokeWidth = 1f
                    )
                }
                for (j in 1..3) {
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, stepY * j),
                        end = Offset(w, stepY * j),
                        strokeWidth = 1f
                    )
                }

                // Center calibration crosshair
                drawLine(
                    color = gridColor.copy(alpha = 0.55f),
                    start = Offset(w / 2f, h * 0.15f),
                    end = Offset(w / 2f, h * 0.85f),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                    strokeWidth = 1.5f
                )

                // Shoulder segment
                val leftS = frame.leftShoulder
                val rightS = frame.rightShoulder
                if (leftS != null && rightS != null) {
                    val p1 = Offset(leftS.x * w, leftS.y * h)
                    val p2 = Offset(rightS.x * w, rightS.y * h)
                    drawLine(
                        color = shoulderColor,
                        start = p1,
                        end = p2,
                        strokeWidth = 5f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(shoulderColor, radius = 9f, center = p1)
                    drawCircle(shoulderColor, radius = 9f, center = p2)
                }

                // Face key landmarks
                frame.faceKeyPoints.forEach { pt ->
                    drawCircle(
                        color = faceNodeColor,
                        radius = 6f,
                        center = Offset(pt.x * w, pt.y * h)
                    )
                }
                if (frame.faceKeyPoints.size >= 2) {
                    val lEye = frame.faceKeyPoints[0]
                    val rEye = frame.faceKeyPoints[1]
                    drawLine(
                        color = faceNodeColor.copy(alpha = 0.8f),
                        start = Offset(lEye.x * w, lEye.y * h),
                        end = Offset(rEye.x * w, rEye.y * h),
                        strokeWidth = 3f
                    )
                }

                // 21-point Hand skeleton connections
                if (frame.handPoints.size >= 21) {
                    val connections = listOf(
                        0 to 1, 1 to 2, 2 to 3, 3 to 4,
                        0 to 5, 5 to 6, 6 to 7, 7 to 8,
                        0 to 9, 9 to 10, 10 to 11, 11 to 12,
                        0 to 13, 13 to 14, 14 to 15, 15 to 16,
                        0 to 17, 17 to 18, 18 to 19, 19 to 20,
                        5 to 9, 9 to 13, 13 to 17
                    )
                    connections.forEach { (a, b) ->
                        val pa = frame.handPoints[a]
                        val pb = frame.handPoints[b]
                        drawLine(
                            color = handEdgeColor,
                            start = Offset(pa.x * w, pa.y * h),
                            end = Offset(pb.x * w, pb.y * h),
                            strokeWidth = 3.5f,
                            cap = StrokeCap.Round
                        )
                    }
                    frame.handPoints.forEachIndexed { index, pt ->
                        val isTip = index in listOf(4, 8, 12, 16, 20)
                        drawCircle(
                            color = if (isTip) Color.White else handEdgeColor,
                            radius = if (isTip) 6.5f else 4.5f,
                            center = Offset(pt.x * w, pt.y * h)
                        )
                    }
                }
            }

            // Live telemetry readouts in corners
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (!isServiceRunning) "CAMERA IDLE"
                    else if (isCalibrating) "CALIBRATING NEUTRAL..."
                    else "ROLL ${"%.1f".format(frame.headRollDeg)}°  PITCH ${"%.2f".format(frame.headPitchDelta)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanElectric
                )
                Text(
                    text = "L:${"%.2f".format(frame.leftShoulderLift)} R:${"%.2f".format(frame.rightShoulderLift)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = EmeraldLight
                )
            }
        }
    }
}
