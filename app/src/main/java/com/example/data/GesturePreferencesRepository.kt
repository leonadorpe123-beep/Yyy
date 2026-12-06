package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AnalysisFpsMode
import com.example.model.CalibrationSettings
import com.example.model.DeviceAction
import com.example.model.GestureMappingConfig
import com.example.model.GestureType
import com.example.model.WandPointerMode
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private val Context.gestureDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "gestocam_preferences"
)

class GesturePreferencesRepository(private val context: Context) {

  private object Keys {
    val SENSITIVITY = floatPreferencesKey("sensitivity")
    val COOLDOWN_MS = intPreferencesKey("cooldown_ms")
    val HOLD_DURATION_MS = intPreferencesKey("hold_duration_ms")
    val MIRROR_HORIZONTAL = booleanPreferencesKey("mirror_horizontal")
    val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
    val FPS_MODE = stringPreferencesKey("fps_mode")
    val ENABLE_KALMAN_ROI = booleanPreferencesKey("enable_kalman_roi")
    val IMU_COMPENSATION = booleanPreferencesKey("imu_compensation")
    val WAND_POINTER_MODE = stringPreferencesKey("wand_pointer_mode")
    val ADAPTIVE_LOW_LIGHT = booleanPreferencesKey("adaptive_low_light")
  }

  companion object {
    fun defaultActionFor(gesture: GestureType): DeviceAction =
      when (gesture) {
        GestureType.SWIPE_RIGHT -> DeviceAction.TOUCH_SWIPE_LEFT
        GestureType.SWIPE_LEFT -> DeviceAction.GLOBAL_BACK
        GestureType.PEACE_V -> DeviceAction.GLOBAL_HOME
        GestureType.THREE_FINGERS -> DeviceAction.GLOBAL_RECENTS
        GestureType.FIST_GRAB -> DeviceAction.MEDIA_PLAY_PAUSE
        else -> DeviceAction.NONE
      }

    fun defaultEnabledFor(gesture: GestureType): Boolean =
      gesture in GestureType.MINIMALIST_ACTIVE

    fun minimalistMappings(): List<GestureMappingConfig> =
      GestureType.MINIMALIST_ACTIVE.map { gesture ->
        GestureMappingConfig(
          gesture = gesture,
          action = defaultActionFor(gesture),
          enabled = true,
        )
      }
  }

  val calibrationFlow: Flow<CalibrationSettings> =
    context.gestureDataStore.data
      .catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
      }
      .map { prefs -> readCalibration(prefs) }

  val mappingsFlow: Flow<List<GestureMappingConfig>> = flowOf(minimalistMappings())

  suspend fun updateCalibration(transform: (CalibrationSettings) -> CalibrationSettings) {
    context.gestureDataStore.edit { prefs ->
      val current = readCalibration(prefs)
      val next = sanitizeCalibration(transform(current))
      prefs[Keys.SENSITIVITY] = next.sensitivity
      prefs[Keys.COOLDOWN_MS] = next.cooldownMs
      prefs[Keys.HOLD_DURATION_MS] = next.holdDurationMs
      prefs[Keys.MIRROR_HORIZONTAL] = next.mirrorHorizontal
      prefs[Keys.HAPTIC_FEEDBACK] = next.hapticFeedback
      prefs[Keys.FPS_MODE] = next.fpsMode.name
      prefs[Keys.ENABLE_KALMAN_ROI] = next.enableKalmanRoi
      prefs[Keys.IMU_COMPENSATION] = next.imuCompensationEnabled
      prefs[Keys.WAND_POINTER_MODE] = next.wandPointerMode.name
      prefs[Keys.ADAPTIVE_LOW_LIGHT] = next.adaptiveLowLightEnabled
    }
  }

  suspend fun setWandPointerMode(mode: WandPointerMode) {
    context.gestureDataStore.edit { prefs ->
      prefs[Keys.WAND_POINTER_MODE] = mode.name
    }
  }

  suspend fun resetDefaults() {
    context.gestureDataStore.edit { prefs -> prefs.clear() }
  }

  private fun readCalibration(prefs: Preferences): CalibrationSettings {
    val defaults = CalibrationSettings.minimalistDefaults()
    return sanitizeCalibration(
      defaults.copy(
        sensitivity = prefs[Keys.SENSITIVITY] ?: defaults.sensitivity,
        cooldownMs = prefs[Keys.COOLDOWN_MS] ?: defaults.cooldownMs,
        holdDurationMs = prefs[Keys.HOLD_DURATION_MS] ?: defaults.holdDurationMs,
        mirrorHorizontal = prefs[Keys.MIRROR_HORIZONTAL] ?: defaults.mirrorHorizontal,
        hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: defaults.hapticFeedback,
        fpsMode =
          prefs[Keys.FPS_MODE]?.let { runCatching { AnalysisFpsMode.valueOf(it) }.getOrNull() }
            ?: defaults.fpsMode,
        enableKalmanRoi = prefs[Keys.ENABLE_KALMAN_ROI] ?: defaults.enableKalmanRoi,
        imuCompensationEnabled = prefs[Keys.IMU_COMPENSATION] ?: defaults.imuCompensationEnabled,
        wandPointerMode =
          prefs[Keys.WAND_POINTER_MODE]?.let {
            runCatching { WandPointerMode.valueOf(it) }.getOrNull()
          } ?: defaults.wandPointerMode,
        adaptiveLowLightEnabled =
          prefs[Keys.ADAPTIVE_LOW_LIGHT] ?: defaults.adaptiveLowLightEnabled,
      )
    )
  }

  private fun sanitizeCalibration(settings: CalibrationSettings): CalibrationSettings =
    CalibrationSettings.minimalistDefaults().copy(
      sensitivity = settings.sensitivity.coerceIn(0.15f, 1.0f),
      cooldownMs = settings.cooldownMs.coerceIn(350, 2000),
      holdDurationMs = settings.holdDurationMs.coerceIn(220, 1500),
      mirrorHorizontal = settings.mirrorHorizontal,
      hapticFeedback = settings.hapticFeedback,
      fpsMode = settings.fpsMode,
      enableKalmanRoi = settings.enableKalmanRoi,
      imuCompensationEnabled = settings.imuCompensationEnabled,
      wandPointerMode = settings.wandPointerMode,
      adaptiveLowLightEnabled = settings.adaptiveLowLightEnabled,
    )
}
