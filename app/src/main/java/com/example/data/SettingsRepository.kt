package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AudioSourceOption
import com.example.model.BitratePreset
import com.example.model.CameraLens
import com.example.model.CaptureMode
import com.example.model.PipCorner
import com.example.model.RecordingConfig
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "stretchcast_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val CAPTURE_MODE = stringPreferencesKey("capture_mode")
        val CAMERA_LENS = stringPreferencesKey("camera_lens")
        val ORIENTATION = stringPreferencesKey("video_orientation")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val RESOLUTION = stringPreferencesKey("resolution")
        val FPS = intPreferencesKey("fps")
        val BITRATE = stringPreferencesKey("bitrate")
        val PIP_CORNER = stringPreferencesKey("pip_corner")
        val PIP_SIZE_PERCENT = intPreferencesKey("pip_size_percent")
    }

    val configFlow: Flow<RecordingConfig> = context.studioDataStore.data.map { prefs ->
        RecordingConfig(
            captureMode = prefs[Keys.CAPTURE_MODE]?.let { enumOrDefault(it, CaptureMode.SCREEN) } ?: CaptureMode.SCREEN,
            cameraLens = prefs[Keys.CAMERA_LENS]?.let { enumOrDefault(it, CameraLens.FRONT) } ?: CameraLens.FRONT,
            orientation = prefs[Keys.ORIENTATION]?.let { enumOrDefault(it, VideoOrientation.HORIZONTAL) } ?: VideoOrientation.HORIZONTAL,
            audioSource = prefs[Keys.AUDIO_SOURCE]?.let { enumOrDefault(it, AudioSourceOption.MICROPHONE) } ?: AudioSourceOption.MICROPHONE,
            resolution = prefs[Keys.RESOLUTION]?.let { enumOrDefault(it, VideoResolutionPreset.P1080) } ?: VideoResolutionPreset.P1080,
            fps = prefs[Keys.FPS] ?: 30,
            bitratePreset = prefs[Keys.BITRATE]?.let { enumOrDefault(it, BitratePreset.AUTO) } ?: BitratePreset.AUTO,
            pipCorner = prefs[Keys.PIP_CORNER]?.let { enumOrDefault(it, PipCorner.BOTTOM_RIGHT) } ?: PipCorner.BOTTOM_RIGHT,
            pipSizePercent = (prefs[Keys.PIP_SIZE_PERCENT] ?: 28).coerceIn(20, 42)
        )
    }

    suspend fun updateCaptureMode(mode: CaptureMode) {
        context.studioDataStore.edit { it[Keys.CAPTURE_MODE] = mode.name }
    }

    suspend fun updateCameraLens(lens: CameraLens) {
        context.studioDataStore.edit { it[Keys.CAMERA_LENS] = lens.name }
    }

    suspend fun updateOrientation(orientation: VideoOrientation) {
        context.studioDataStore.edit { it[Keys.ORIENTATION] = orientation.name }
    }

    suspend fun updateAudioSource(source: AudioSourceOption) {
        context.studioDataStore.edit { it[Keys.AUDIO_SOURCE] = source.name }
    }

    suspend fun updateResolution(preset: VideoResolutionPreset) {
        context.studioDataStore.edit { it[Keys.RESOLUTION] = preset.name }
    }

    suspend fun updateFps(fps: Int) {
        context.studioDataStore.edit { it[Keys.FPS] = fps }
    }

    suspend fun updateBitrate(bitrate: BitratePreset) {
        context.studioDataStore.edit { it[Keys.BITRATE] = bitrate.name }
    }

    suspend fun updatePipCorner(corner: PipCorner) {
        context.studioDataStore.edit { it[Keys.PIP_CORNER] = corner.name }
    }

    suspend fun updatePipSizePercent(percent: Int) {
        context.studioDataStore.edit { it[Keys.PIP_SIZE_PERCENT] = percent.coerceIn(20, 42) }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(value: String, default: T): T {
        return runCatching { enumValueOf<T>(value) }.getOrDefault(default)
    }
}
