package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.CalibrationScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.HonorGuideScreen
import com.example.ui.screens.MappingsScreen

private enum class AirMotionTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    CONTROL("Control", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_tab_control"),
    CALIBRATE("Calibrate", Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_tab_calibrate"),
    MAPPINGS("Mappings", Icons.Rounded.Gesture, Icons.Outlined.Gesture, "nav_tab_mappings"),
    GUIDE("MagicOS", Icons.Rounded.PhoneAndroid, Icons.Outlined.PhoneAndroid, "nav_tab_guide")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AirMotionApp(
    viewModel: MainViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(AirMotionTab.CONTROL) }

    // Refresh permissions whenever returning from Android Accessibility/Overlay/Battery settings
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Ensure system Back returns to primary Control tab from secondary screens
    BackHandler(enabled = selectedTab != AirMotionTab.CONTROL) {
        selectedTab = AirMotionTab.CONTROL
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = "AirMotion",
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        AirMotionTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        AirMotionTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val contentModifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)

                    when (selectedTab) {
                        AirMotionTab.CONTROL -> DashboardScreen(
                            state = uiState,
                            onStartService = viewModel::startVisionService,
                            onTogglePause = viewModel::togglePauseService,
                            onStopService = viewModel::stopVisionService,
                            onDownloadModels = viewModel::downloadModels,
                            onPermissionsUpdated = { viewModel.refreshPermissions() },
                            onToggleHand = { enabled ->
                                viewModel.updateSensitivity { it.copy(enableHandTracking = enabled) }
                            },
                            onToggleHead = { enabled ->
                                viewModel.updateSensitivity { it.copy(enableHeadTracking = enabled) }
                            },
                            onToggleShoulder = { enabled ->
                                viewModel.updateSensitivity { it.copy(enableShoulderTracking = enabled) }
                            },
                            modifier = contentModifier
                        )

                        AirMotionTab.CALIBRATE -> CalibrationScreen(
                            state = uiState,
                            onRecalibrateNeutral = viewModel::requestRecalibration,
                            onUpdateSensitivity = viewModel::updateSensitivity,
                            modifier = contentModifier
                        )

                        AirMotionTab.MAPPINGS -> MappingsScreen(
                            state = uiState,
                            onMapGesture = viewModel::setGestureMapping,
                            onResetDefaults = viewModel::resetMappingsToDefault,
                            onTestAction = viewModel::testSystemAction,
                            modifier = contentModifier
                        )

                        AirMotionTab.GUIDE -> HonorGuideScreen(
                            state = uiState,
                            onToggleStep = viewModel::setMagicOsStepCompleted,
                            modifier = contentModifier
                        )
                    }
                }
            }
        }
    }
}
