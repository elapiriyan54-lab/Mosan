package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DefaultGestureMappings
import com.example.model.GestureType
import com.example.model.MagicOsStep
import com.example.model.SensitivitySettings
import com.example.model.SystemAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.airMotionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "airmotion_preferences"
)

class GesturePreferencesRepository(private val context: Context) {

    private object Keys {
        val HAND_SWIPE_SENSITIVITY = floatPreferencesKey("hand_swipe_sensitivity")
        val HEAD_MOVEMENT_SENSITIVITY = floatPreferencesKey("head_movement_sensitivity")
        val SHOULDER_SENSITIVITY = floatPreferencesKey("shoulder_sensitivity")
        val COOLDOWN_MS = longPreferencesKey("cooldown_ms")
        val DEBOUNCE_FRAMES = intPreferencesKey("debounce_frames")
        val SCROLL_SPEED = floatPreferencesKey("scroll_speed")
        val ENABLE_HAND = booleanPreferencesKey("enable_hand")
        val ENABLE_HEAD = booleanPreferencesKey("enable_head")
        val ENABLE_SHOULDER = booleanPreferencesKey("enable_shoulder")
        val SHOW_FLOATING_PILL = booleanPreferencesKey("show_floating_pill")
        val INVERT_SCROLL = booleanPreferencesKey("invert_scroll")

        fun mappingKey(gesture: GestureType) = stringPreferencesKey("map_${gesture.name}")
        fun magicOsKey(step: MagicOsStep) = booleanPreferencesKey("checklist_${step.key}")
    }

    val sensitivitySettingsFlow: Flow<SensitivitySettings> = context.airMotionDataStore.data.map { prefs ->
        SensitivitySettings(
            handSwipeSensitivity = prefs[Keys.HAND_SWIPE_SENSITIVITY] ?: 0.65f,
            headMovementSensitivity = prefs[Keys.HEAD_MOVEMENT_SENSITIVITY] ?: 0.60f,
            shoulderElevationSensitivity = prefs[Keys.SHOULDER_SENSITIVITY] ?: 0.60f,
            cooldownMs = prefs[Keys.COOLDOWN_MS] ?: 750L,
            debounceFrames = prefs[Keys.DEBOUNCE_FRAMES] ?: 3,
            scrollSpeedMultiplier = prefs[Keys.SCROLL_SPEED] ?: 1.0f,
            enableHandTracking = prefs[Keys.ENABLE_HAND] ?: true,
            enableHeadTracking = prefs[Keys.ENABLE_HEAD] ?: true,
            enableShoulderTracking = prefs[Keys.ENABLE_SHOULDER] ?: true,
            showFloatingPill = prefs[Keys.SHOW_FLOATING_PILL] ?: true,
            invertScrollDirection = prefs[Keys.INVERT_SCROLL] ?: false
        )
    }

    val gestureMappingsFlow: Flow<Map<GestureType, SystemAction>> = context.airMotionDataStore.data.map { prefs ->
        GestureType.entries.associateWith { gesture ->
            val stored = prefs[Keys.mappingKey(gesture)]
            val parsed = stored?.let { runCatching { SystemAction.valueOf(it) }.getOrNull() }
            parsed ?: DefaultGestureMappings.defaults[gesture] ?: SystemAction.NONE
        }
    }

    val magicOsChecklistFlow: Flow<Map<MagicOsStep, Boolean>> = context.airMotionDataStore.data.map { prefs ->
        MagicOsStep.entries.associateWith { step ->
            prefs[Keys.magicOsKey(step)] ?: false
        }
    }

    suspend fun updateSensitivity(transform: (SensitivitySettings) -> SensitivitySettings) {
        context.airMotionDataStore.edit { prefs ->
            val current = SensitivitySettings(
                handSwipeSensitivity = prefs[Keys.HAND_SWIPE_SENSITIVITY] ?: 0.65f,
                headMovementSensitivity = prefs[Keys.HEAD_MOVEMENT_SENSITIVITY] ?: 0.60f,
                shoulderElevationSensitivity = prefs[Keys.SHOULDER_SENSITIVITY] ?: 0.60f,
                cooldownMs = prefs[Keys.COOLDOWN_MS] ?: 750L,
                debounceFrames = prefs[Keys.DEBOUNCE_FRAMES] ?: 3,
                scrollSpeedMultiplier = prefs[Keys.SCROLL_SPEED] ?: 1.0f,
                enableHandTracking = prefs[Keys.ENABLE_HAND] ?: true,
                enableHeadTracking = prefs[Keys.ENABLE_HEAD] ?: true,
                enableShoulderTracking = prefs[Keys.ENABLE_SHOULDER] ?: true,
                showFloatingPill = prefs[Keys.SHOW_FLOATING_PILL] ?: true,
                invertScrollDirection = prefs[Keys.INVERT_SCROLL] ?: false
            )
            val updated = transform(current)
            prefs[Keys.HAND_SWIPE_SENSITIVITY] = updated.handSwipeSensitivity.coerceIn(0.2f, 1.0f)
            prefs[Keys.HEAD_MOVEMENT_SENSITIVITY] = updated.headMovementSensitivity.coerceIn(0.2f, 1.0f)
            prefs[Keys.SHOULDER_SENSITIVITY] = updated.shoulderElevationSensitivity.coerceIn(0.2f, 1.0f)
            prefs[Keys.COOLDOWN_MS] = updated.cooldownMs.coerceIn(250L, 2000L)
            prefs[Keys.DEBOUNCE_FRAMES] = updated.debounceFrames.coerceIn(1, 8)
            prefs[Keys.SCROLL_SPEED] = updated.scrollSpeedMultiplier.coerceIn(0.5f, 2.0f)
            prefs[Keys.ENABLE_HAND] = updated.enableHandTracking
            prefs[Keys.ENABLE_HEAD] = updated.enableHeadTracking
            prefs[Keys.ENABLE_SHOULDER] = updated.enableShoulderTracking
            prefs[Keys.SHOW_FLOATING_PILL] = updated.showFloatingPill
            prefs[Keys.INVERT_SCROLL] = updated.invertScrollDirection
        }
    }

    suspend fun setGestureMapping(gesture: GestureType, action: SystemAction) {
        context.airMotionDataStore.edit { prefs ->
            prefs[Keys.mappingKey(gesture)] = action.name
        }
    }

    suspend fun resetMappingsToDefault() {
        context.airMotionDataStore.edit { prefs ->
            GestureType.entries.forEach { gesture ->
                prefs[Keys.mappingKey(gesture)] =
                    (DefaultGestureMappings.defaults[gesture] ?: SystemAction.NONE).name
            }
        }
    }

    suspend fun setMagicOsStepCompleted(step: MagicOsStep, completed: Boolean) {
        context.airMotionDataStore.edit { prefs ->
            prefs[Keys.magicOsKey(step)] = completed
        }
    }
}
