package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CameraFront
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.ModelLoadState
import com.example.ui.AirMotionUiState
import com.example.ui.components.HeroEngineBanner
import com.example.ui.components.ModalityPill
import com.example.ui.components.PermissionCheckRow
import com.example.ui.theme.EmeraldLight
import com.example.util.HonorMagicOsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    state: AirMotionUiState,
    onStartService: () -> Unit,
    onTogglePause: () -> Unit,
    onStopService: () -> Unit,
    onDownloadModels: () -> Unit,
    onPermissionsUpdated: () -> Unit,
    onToggleHand: (Boolean) -> Unit,
    onToggleHead: (Boolean) -> Unit,
    onToggleShoulder: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionsUpdated()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionsUpdated()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            HeroEngineBanner(
                engineState = state.engineState,
                coreReady = state.permissions.coreReady,
                onStart = onStartService,
                onTogglePause = onTogglePause,
                onStop = onStopService
            )
        }

        // Modality quick toggles & live detection indicators
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "ACTIVE SENSOR MODALITIES",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ModalityPill(
                        label = "Hand",
                        detected = state.engineState.handDetected,
                        enabled = state.settings.enableHandTracking,
                        onClick = { onToggleHand(!state.settings.enableHandTracking) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("toggle_hand_modality")
                    )
                    ModalityPill(
                        label = "Head",
                        detected = state.engineState.faceDetected,
                        enabled = state.settings.enableHeadTracking,
                        onClick = { onToggleHead(!state.settings.enableHeadTracking) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("toggle_head_modality")
                    )
                    ModalityPill(
                        label = "Shoulders",
                        detected = state.engineState.poseDetected,
                        enabled = state.settings.enableShoulderTracking,
                        onClick = { onToggleShoulder(!state.settings.enableShoulderTracking) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("toggle_shoulder_modality")
                    )
                }
            }
        }

        // Vision Models card
        item {
            ModelReadinessCard(
                modelLoadState = state.engineState.modelLoadState,
                onDownload = onDownloadModels
            )
        }

        // Runtime Permission Flow
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "System Permissions",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Enable front camera tracking and system-wide Accessibility dispatch to control all apps.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    PermissionCheckRow(
                        icon = Icons.Rounded.CameraFront,
                        title = "Front Selfie Camera",
                        subtitle = "Required for MediaPipe hand, face & pose detection",
                        granted = state.permissions.cameraGranted,
                        actionLabel = "Grant",
                        testTag = "grant_camera_button",
                        onAction = { cameraLauncher.launch(Manifest.permission.CAMERA) }
                    )

                    PermissionCheckRow(
                        icon = Icons.Rounded.AccessibilityNew,
                        title = "Accessibility Gesture Service",
                        subtitle = "Enables Back, Home, Recents & smooth scrolling in any app",
                        granted = state.permissions.accessibilityEnabled,
                        actionLabel = "Enable",
                        testTag = "enable_accessibility_button",
                        onAction = { HonorMagicOsHelper.openAccessibilitySettings(context) }
                    )

                    PermissionCheckRow(
                        icon = Icons.Rounded.Layers,
                        title = "Floating Status Pill",
                        subtitle = "Optional live indicator pill over other apps",
                        granted = state.permissions.overlayGranted,
                        actionLabel = "Allow",
                        testTag = "grant_overlay_button",
                        onAction = { HonorMagicOsHelper.openOverlaySettings(context) }
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        PermissionCheckRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = "Foreground Service Notification",
                            subtitle = "Keeps camera control visible with quick Pause/Stop actions",
                            granted = state.permissions.notificationsGranted,
                            actionLabel = "Allow",
                            testTag = "grant_notifications_button",
                            onAction = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                        )
                    }
                }
            }
        }

        // Recent Trigger Feed
        item {
            Text(
                text = "RECENT GESTURE TRIGGERS",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (state.engineState.recentEvents.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sensors,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Start Global Control and perform a hand swipe, head nod, or shoulder shrug to view live dispatch logs.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(state.engineState.recentEvents, key = { it.id }) { event ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${event.gesture.displayName} → ${event.action.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = formatTime(event.timestampMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (event.executed) EmeraldLight.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = if (event.executed) "SENT" else "IGNORED",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (event.executed) EmeraldLight else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ModelReadinessCard(
    modelLoadState: ModelLoadState,
    onDownload: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = null,
                        tint = if (modelLoadState is ModelLoadState.Ready) EmeraldLight
                        else MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "MediaPipe Vision Models",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when (modelLoadState) {
                                ModelLoadState.Ready -> "Hand, Face & Pose .task bundles ready on-device"
                                ModelLoadState.Checking -> "Checking local model cache..."
                                is ModelLoadState.Downloading -> "Downloading ${modelLoadState.currentModel}..."
                                is ModelLoadState.Error -> modelLoadState.message
                                ModelLoadState.NotChecked -> "Download ~17 MB official MediaPipe bundles once"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (modelLoadState is ModelLoadState.Error) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (modelLoadState !is ModelLoadState.Ready && modelLoadState !is ModelLoadState.Downloading) {
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onDownload,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("download_models_button")
                    ) {
                        Text("Fetch")
                    }
                }
            }

            if (modelLoadState is ModelLoadState.Downloading) {
                LinearProgressIndicator(
                    progress = { modelLoadState.progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatTime(timestampMs: Long): String {
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMs))
}
