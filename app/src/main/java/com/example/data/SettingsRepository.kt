package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AspectRatioPreset
import com.example.model.AudioSourceOption
import com.example.model.BitratePreset
import com.example.model.CameraFramingMode
import com.example.model.CameraLens
import com.example.model.CameraMirrorMode
import com.example.model.CaptureMode
import com.example.model.CompositionMode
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
        val COMPOSITION_MODE = stringPreferencesKey("composition_mode")
        val ASPECT_PRESET = stringPreferencesKey("aspect_preset")
        val CUSTOM_WIDTH = intPreferencesKey("custom_width")
        val CUSTOM_HEIGHT = intPreferencesKey("custom_height")
        val CROP_OFFSET_X = floatPreferencesKey("crop_offset_x")
        val CROP_OFFSET_Y = floatPreferencesKey("crop_offset_y")
        val CROP_ZOOM = floatPreferencesKey("crop_zoom")
        val FRAMING_MODE = stringPreferencesKey("camera_framing_mode")
        val MIRROR_MODE = stringPreferencesKey("camera_mirror_mode")
        val CAMERA_MANUAL_ROTATION = intPreferencesKey("camera_manual_rotation")
        val PREVIEW_MIRROR_MODE = stringPreferencesKey("preview_mirror_mode")
        val RECORDING_MIRROR_MODE = stringPreferencesKey("recording_mirror_mode")
        val FRONT_PREVIEW_MIRRORED = booleanPreferencesKey("front_preview_mirrored")
        val FRONT_RECORDING_MIRRORED = booleanPreferencesKey("front_recording_mirrored")
        val BACK_PREVIEW_MIRRORED = booleanPreferencesKey("back_preview_mirrored")
        val BACK_RECORDING_MIRRORED = booleanPreferencesKey("back_recording_mirrored")
        val AUTO_PIP = booleanPreferencesKey("auto_pip_when_recording")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val MIC_GAIN = floatPreferencesKey("mic_gain")
        val INTERNAL_AUDIO_GAIN = floatPreferencesKey("internal_audio_gain")
        val RESOLUTION = stringPreferencesKey("resolution")
        val FPS = intPreferencesKey("fps")
        val BITRATE = stringPreferencesKey("bitrate")
        val PIP_CORNER = stringPreferencesKey("pip_corner")
        val PIP_SIZE_PERCENT = intPreferencesKey("pip_size_percent")
    }

    val configFlow: Flow<RecordingConfig> = context.studioDataStore.data.map { prefs ->
        val legacyMirror = prefs[Keys.MIRROR_MODE]?.let { enumOrDefault(it, CameraMirrorMode.AUTO) } ?: CameraMirrorMode.AUTO
        val legacyPreview = prefs[Keys.PREVIEW_MIRROR_MODE]?.let { enumOrDefault(it, legacyMirror) }
        val legacyRec = prefs[Keys.RECORDING_MIRROR_MODE]?.let { enumOrDefault(it, CameraMirrorMode.NORMAL) }

        val frontPrev = prefs[Keys.FRONT_PREVIEW_MIRRORED] ?: when (legacyPreview ?: legacyMirror) {
            CameraMirrorMode.NORMAL -> false
            else -> true
        }
        val frontRec = prefs[Keys.FRONT_RECORDING_MIRRORED] ?: when (legacyRec) {
            CameraMirrorMode.MIRRORED -> true
            else -> false
        }
        val backPrev = prefs[Keys.BACK_PREVIEW_MIRRORED] ?: when (legacyPreview ?: legacyMirror) {
            CameraMirrorMode.MIRRORED -> true
            else -> false
        }
        val backRec = prefs[Keys.BACK_RECORDING_MIRRORED] ?: when (legacyRec) {
            CameraMirrorMode.MIRRORED -> true
            else -> false
        }

        RecordingConfig(
            captureMode = prefs[Keys.CAPTURE_MODE]?.let { enumOrDefault(it, CaptureMode.SCREEN) } ?: CaptureMode.SCREEN,
            cameraLens = prefs[Keys.CAMERA_LENS]?.let { enumOrDefault(it, CameraLens.FRONT) } ?: CameraLens.FRONT,
            orientation = prefs[Keys.ORIENTATION]?.let { enumOrDefault(it, VideoOrientation.HORIZONTAL) } ?: VideoOrientation.HORIZONTAL,
            compositionMode = prefs[Keys.COMPOSITION_MODE]?.let { enumOrDefault(it, CompositionMode.STRETCH) } ?: CompositionMode.STRETCH,
            aspectPreset = prefs[Keys.ASPECT_PRESET]?.let { enumOrDefault(it, AspectRatioPreset.R_16_9) } ?: AspectRatioPreset.R_16_9,
            customWidth = (prefs[Keys.CUSTOM_WIDTH] ?: 1920).coerceAtLeast(320),
            customHeight = (prefs[Keys.CUSTOM_HEIGHT] ?: 1080).coerceAtLeast(320),
            cropOffsetX = (prefs[Keys.CROP_OFFSET_X] ?: 0f).coerceIn(-1f, 1f),
            cropOffsetY = (prefs[Keys.CROP_OFFSET_Y] ?: 0f).coerceIn(-1f, 1f),
            cropZoom = (prefs[Keys.CROP_ZOOM] ?: 1f).coerceIn(1f, 3f),
            framingMode = prefs[Keys.FRAMING_MODE]?.let { enumOrDefault(it, CameraFramingMode.PRESERVE_ASPECT) } ?: CameraFramingMode.PRESERVE_ASPECT,
            mirrorMode = legacyMirror,
            cameraManualRotation = ((prefs[Keys.CAMERA_MANUAL_ROTATION] ?: 0) % 360 + 360) % 360,
            previewMirrorMode = legacyPreview ?: CameraMirrorMode.AUTO,
            recordingMirrorMode = legacyRec ?: CameraMirrorMode.NORMAL,
            frontPreviewMirrored = frontPrev,
            frontRecordingMirrored = frontRec,
            backPreviewMirrored = backPrev,
            backRecordingMirrored = backRec,
            autoPipWhenRecording = prefs[Keys.AUTO_PIP] ?: true,
            audioSource = prefs[Keys.AUDIO_SOURCE]?.let { enumOrDefault(it, AudioSourceOption.MICROPHONE) } ?: AudioSourceOption.MICROPHONE,
            micGain = (prefs[Keys.MIC_GAIN] ?: 1.0f).coerceIn(0f, 2f),
            internalAudioGain = (prefs[Keys.INTERNAL_AUDIO_GAIN] ?: 1.0f).coerceIn(0f, 2f),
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

    suspend fun updateCompositionMode(mode: CompositionMode) {
        context.studioDataStore.edit { it[Keys.COMPOSITION_MODE] = mode.name }
    }

    suspend fun updateAspectPreset(preset: AspectRatioPreset) {
        context.studioDataStore.edit { it[Keys.ASPECT_PRESET] = preset.name }
    }

    suspend fun updateCustomDimensions(width: Int, height: Int) {
        context.studioDataStore.edit {
            it[Keys.CUSTOM_WIDTH] = width.coerceAtLeast(320)
            it[Keys.CUSTOM_HEIGHT] = height.coerceAtLeast(320)
        }
    }

    suspend fun updateCropOffsets(offsetX: Float, offsetY: Float) {
        context.studioDataStore.edit {
            it[Keys.CROP_OFFSET_X] = offsetX.coerceIn(-1f, 1f)
            it[Keys.CROP_OFFSET_Y] = offsetY.coerceIn(-1f, 1f)
        }
    }

    suspend fun updateCropZoom(zoom: Float) {
        context.studioDataStore.edit {
            it[Keys.CROP_ZOOM] = zoom.coerceIn(1f, 3f)
        }
    }

    suspend fun updateFramingMode(framing: CameraFramingMode) {
        context.studioDataStore.edit { it[Keys.FRAMING_MODE] = framing.name }
    }

    suspend fun updateMirrorMode(mirror: CameraMirrorMode) {
        context.studioDataStore.edit { it[Keys.MIRROR_MODE] = mirror.name }
    }

    suspend fun updateCameraManualRotation(rotation: Int) {
        context.studioDataStore.edit { it[Keys.CAMERA_MANUAL_ROTATION] = ((rotation % 360) + 360) % 360 }
    }

    suspend fun updatePreviewMirrorMode(mirror: CameraMirrorMode) {
        context.studioDataStore.edit { it[Keys.PREVIEW_MIRROR_MODE] = mirror.name }
    }

    suspend fun updateRecordingMirrorMode(mirror: CameraMirrorMode) {
        context.studioDataStore.edit { it[Keys.RECORDING_MIRROR_MODE] = mirror.name }
    }

    suspend fun updateFrontPreviewMirrored(mirrored: Boolean) {
        context.studioDataStore.edit { it[Keys.FRONT_PREVIEW_MIRRORED] = mirrored }
    }

    suspend fun updateFrontRecordingMirrored(mirrored: Boolean) {
        context.studioDataStore.edit { it[Keys.FRONT_RECORDING_MIRRORED] = mirrored }
    }

    suspend fun updateBackPreviewMirrored(mirrored: Boolean) {
        context.studioDataStore.edit { it[Keys.BACK_PREVIEW_MIRRORED] = mirrored }
    }

    suspend fun updateBackRecordingMirrored(mirrored: Boolean) {
        context.studioDataStore.edit { it[Keys.BACK_RECORDING_MIRRORED] = mirrored }
    }

    suspend fun updateAutoPip(enabled: Boolean) {
        context.studioDataStore.edit { it[Keys.AUTO_PIP] = enabled }
    }

    suspend fun updateAudioSource(source: AudioSourceOption) {
        context.studioDataStore.edit { it[Keys.AUDIO_SOURCE] = source.name }
    }

    suspend fun updateMicGain(gain: Float) {
        context.studioDataStore.edit { it[Keys.MIC_GAIN] = gain.coerceIn(0f, 2f) }
    }

    suspend fun updateInternalAudioGain(gain: Float) {
        context.studioDataStore.edit { it[Keys.INTERNAL_AUDIO_GAIN] = gain.coerceIn(0f, 2f) }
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
