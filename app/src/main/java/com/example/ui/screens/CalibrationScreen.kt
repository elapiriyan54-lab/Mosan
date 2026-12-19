package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.SensitivitySettings
import com.example.ui.AirMotionUiState
import com.example.ui.components.LandmarkWireframeHud
import kotlin.math.roundToInt

@Composable
fun CalibrationScreen(
    state: AirMotionUiState,
    onRecalibrateNeutral: () -> Unit,
    onUpdateSensitivity: ((SensitivitySettings) -> SensitivitySettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val settings = state.settings

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Live Pose & Sensitivity",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Fine-tune thresholds & debounce to eliminate micro-movement false positives.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                LandmarkWireframeHud(
                    frame = state.engineState.overlayFrame,
                    isServiceRunning = state.engineState.isServiceRunning,
                    isCalibrating = state.engineState.isCalibratingNeutral
                )

                FilledTonalButton(
                    onClick = onRecalibrateNeutral,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("recalibrate_button")
                ) {
                    Icon(Icons.Rounded.CenterFocusStrong, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Recalibrate Neutral Head & Shoulders")
                }
            }
        }

        // Modality Sensitivity Sliders
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Detection Thresholds",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    LabeledSlider(
                        title = "Hand Swipe & Pinch Sensitivity",
                        valueText = "${(settings.handSwipeSensitivity * 100).roundToInt()}%",
                        value = settings.handSwipeSensitivity,
                        valueRange = 0.25f..1.0f,
                        onValueChange = { v ->
                            onUpdateSensitivity { it.copy(handSwipeSensitivity = v) }
                        }
                    )

                    LabeledSlider(
                        title = "Head Tilt & Nod Sensitivity",
                        valueText = "${(settings.headMovementSensitivity * 100).roundToInt()}%",
                        value = settings.headMovementSensitivity,
                        valueRange = 0.25f..1.0f,
                        onValueChange = { v ->
                            onUpdateSensitivity { it.copy(headMovementSensitivity = v) }
                        }
                    )

                    LabeledSlider(
                        title = "Shoulder Elevation Sensitivity",
                        valueText = "${(settings.shoulderElevationSensitivity * 100).roundToInt()}%",
                        value = settings.shoulderElevationSensitivity,
                        valueRange = 0.25f..1.0f,
                        onValueChange = { v ->
                            onUpdateSensitivity { it.copy(shoulderElevationSensitivity = v) }
                        }
                    )
                }
            }
        }

        // Debouncing, Cooldown, & Scroll Tuning
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Anti-Jitter & Timing",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    LabeledSlider(
                        title = "Action Cooldown Timer",
                        valueText = "${settings.cooldownMs} ms",
                        value = settings.cooldownMs.toFloat(),
                        valueRange = 300f..1800f,
                        onValueChange = { v ->
                            val rounded = ((v / 50f).roundToInt() * 50L).coerceIn(300L, 1800L)
                            onUpdateSensitivity { it.copy(cooldownMs = rounded) }
                        }
                    )

                    LabeledSlider(
                        title = "Debounce Hold Frames",
                        valueText = "${settings.debounceFrames} frames",
                        value = settings.debounceFrames.toFloat(),
                        valueRange = 1f..7f,
                        steps = 5,
                        onValueChange = { v ->
                            onUpdateSensitivity { it.copy(debounceFrames = v.roundToInt().coerceIn(1, 7)) }
                        }
                    )

                    LabeledSlider(
                        title = "Scroll Stroke Distance",
                        valueText = "${"%.1f".format(settings.scrollSpeedMultiplier)}x",
                        value = settings.scrollSpeedMultiplier,
                        valueRange = 0.5f..1.8f,
                        onValueChange = { v ->
                            onUpdateSensitivity { it.copy(scrollSpeedMultiplier = v) }
                        }
                    )

                    SwitchRow(
                        title = "Floating Status Pill Overlay",
                        subtitle = "Show draggable status indicator across apps",
                        checked = settings.showFloatingPill,
                        onCheckedChange = { checked ->
                            onUpdateSensitivity { it.copy(showFloatingPill = checked) }
                        }
                    )

                    SwitchRow(
                        title = "Invert Vertical Scroll Direction",
                        subtitle = "Flip head nod up/down scroll stroke direction",
                        checked = settings.invertScrollDirection,
                        onCheckedChange = { checked ->
                            onUpdateSensitivity { it.copy(invertScrollDirection = checked) }
                        }
                    )
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun LabeledSlider(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
