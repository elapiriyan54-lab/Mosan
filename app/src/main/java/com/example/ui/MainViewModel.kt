package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GesturePreferencesRepository
import com.example.data.ModelAssetManager
import com.example.data.VisionStateBus
import com.example.model.DefaultGestureMappings
import com.example.model.GestureType
import com.example.model.MagicOsStep
import com.example.model.ModelLoadState
import com.example.model.PermissionStatus
import com.example.model.SensitivitySettings
import com.example.model.SystemAction
import com.example.model.VisionEngineState
import com.example.service.VisionControlForegroundService
import com.example.util.HonorMagicOsHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AirMotionUiState(
    val engineState: VisionEngineState = VisionEngineState(),
    val settings: SensitivitySettings = SensitivitySettings(),
    val mappings: Map<GestureType, SystemAction> = DefaultGestureMappings.defaults,
    val checklist: Map<MagicOsStep, Boolean> = emptyMap(),
    val permissions: PermissionStatus = PermissionStatus(),
    val isHonorDevice: Boolean = HonorMagicOsHelper.isHonorOrHuaweiDevice()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = GesturePreferencesRepository(appContext)
    private val modelAssetManager = ModelAssetManager(appContext)

    private val _permissions = MutableStateFlow(
        HonorMagicOsHelper.checkPermissions(
            appContext,
            VisionStateBus.accessibilityConnected.value
        )
    )
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    val uiState: StateFlow<AirMotionUiState> = combine(
        VisionStateBus.engineState,
        repository.sensitivitySettingsFlow,
        repository.gestureMappingsFlow,
        repository.magicOsChecklistFlow,
        _permissions
    ) { engine, settings, mappings, checklist, perms ->
        AirMotionUiState(
            engineState = engine,
            settings = settings,
            mappings = mappings,
            checklist = checklist,
            permissions = perms,
            isHonorDevice = HonorMagicOsHelper.isHonorOrHuaweiDevice()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = AirMotionUiState()
    )

    init {
        checkInitialModels()
        observeAccessibilityBinding()
    }

    private fun checkInitialModels() {
        val ready = modelAssetManager.areAllModelsAvailable()
        VisionStateBus.updateModelLoadState(
            if (ready) ModelLoadState.Ready else ModelLoadState.NotChecked
        )
    }

    private fun observeAccessibilityBinding() {
        viewModelScope.launch {
            VisionStateBus.accessibilityConnected.collect { connected ->
                refreshPermissions(connected)
            }
        }
    }

    fun refreshPermissions(
        accessibilityConnected: Boolean = VisionStateBus.accessibilityConnected.value
    ) {
        _permissions.value = HonorMagicOsHelper.checkPermissions(appContext, accessibilityConnected)
    }

    fun downloadModels() {
        viewModelScope.launch {
            modelAssetManager.ensureModelsReady { state ->
                VisionStateBus.updateModelLoadState(state)
            }
        }
    }

    fun startVisionService() {
        refreshPermissions()
        VisionControlForegroundService.start(appContext)
    }

    fun stopVisionService() {
        VisionControlForegroundService.stop(appContext)
    }

    fun togglePauseService() {
        VisionControlForegroundService.togglePause(appContext)
    }

    fun requestRecalibration() {
        VisionStateBus.requestRecalibration()
    }

    fun updateSensitivity(transform: (SensitivitySettings) -> SensitivitySettings) {
        viewModelScope.launch {
            repository.updateSensitivity(transform)
        }
    }

    fun setGestureMapping(gesture: GestureType, action: SystemAction) {
        viewModelScope.launch {
            repository.setGestureMapping(gesture, action)
        }
    }

    fun resetMappingsToDefault() {
        viewModelScope.launch {
            repository.resetMappingsToDefault()
        }
    }

    fun setMagicOsStepCompleted(step: MagicOsStep, completed: Boolean) {
        viewModelScope.launch {
            repository.setMagicOsStepCompleted(step, completed)
        }
    }

    fun testSystemAction(action: SystemAction) {
        if (action == SystemAction.TOGGLE_PAUSE) {
            togglePauseService()
            return
        }
        VisionStateBus.requestSystemAction(action)
    }
}
