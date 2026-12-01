package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SettingsRepository
import com.example.logging.AppLogger
import com.example.logging.LogEntry
import com.example.model.AspectRatioPreset
import com.example.model.AudioSourceOption
import com.example.model.BitratePreset
import com.example.model.CameraFramingMode
import com.example.model.CameraLens
import com.example.model.CameraMirrorMode
import com.example.model.CaptureMode
import com.example.model.CompositionMode
import com.example.model.HardwareCapabilities
import com.example.model.PipCorner
import com.example.model.RecordedVideoItem
import com.example.model.RecorderState
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import com.example.recording.RecordingCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    val coordinator = RecordingCoordinator.getInstance(application)
    private val settingsRepo = SettingsRepository(application)

    val hardwareCapabilities: StateFlow<HardwareCapabilities> = coordinator.hardwareCapabilities
    val recorderState: StateFlow<RecorderState> = coordinator.state
    val logs: StateFlow<List<LogEntry>> = AppLogger.logs

    private val _config = MutableStateFlow(RecordingConfig())
    val config: StateFlow<RecordingConfig> = _config.asStateFlow()

    private val _recordings = MutableStateFlow<List<RecordedVideoItem>>(emptyList())
    val recordings: StateFlow<List<RecordedVideoItem>> = _recordings.asStateFlow()

    private val _thumbnails = MutableStateFlow<Map<Long, Bitmap?>>(emptyMap())
    val thumbnails: StateFlow<Map<Long, Bitmap?>> = _thumbnails.asStateFlow()

    private val _isGalleryLoading = MutableStateFlow(false)
    val isGalleryLoading: StateFlow<Boolean> = _isGalleryLoading.asStateFlow()

    private val _isBatteryOptimizationIgnored = MutableStateFlow(true)
    val isBatteryOptimizationIgnored: StateFlow<Boolean> = _isBatteryOptimizationIgnored.asStateFlow()

    init {
        checkBatteryOptimization()
        viewModelScope.launch {
            settingsRepo.configFlow.collectLatest { saved ->
                _config.value = saved
                coordinator.applyConfig(saved)
            }
        }
        viewModelScope.launch {
            var previousStatus = RecordingStatus.IDLE
            coordinator.state.collectLatest { state ->
                if (previousStatus != RecordingStatus.IDLE && state.status == RecordingStatus.IDLE) {
                    refreshGallery()
                }
                previousStatus = state.status
            }
        }
        refreshGallery()
    }

    fun checkBatteryOptimization() {
        val app = getApplication<Application>()
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        _isBatteryOptimizationIgnored.value = pm?.isIgnoringBatteryOptimizations(app.packageName) ?: true
    }

    fun requestDisableBatteryOptimization(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun setCameraManualRotation(rotation: Int) {
        viewModelScope.launch { settingsRepo.updateCameraManualRotation(rotation) }
    }

    fun rotateCamera90Degrees() {
        val next = (_config.value.cameraManualRotation + 90) % 360
        viewModelScope.launch { settingsRepo.updateCameraManualRotation(next) }
    }

    fun setFrontPreviewMirrored(mirrored: Boolean) {
        viewModelScope.launch { settingsRepo.updateFrontPreviewMirrored(mirrored) }
    }

    fun setFrontRecordingMirrored(mirrored: Boolean) {
        viewModelScope.launch { settingsRepo.updateFrontRecordingMirrored(mirrored) }
    }

    fun setBackPreviewMirrored(mirrored: Boolean) {
        viewModelScope.launch { settingsRepo.updateBackPreviewMirrored(mirrored) }
    }

    fun setBackRecordingMirrored(mirrored: Boolean) {
        viewModelScope.launch { settingsRepo.updateBackRecordingMirrored(mirrored) }
    }

    fun toggleActiveLensPreviewMirror() {
        val cfg = _config.value
        if (cfg.cameraLens == CameraLens.FRONT) {
            setFrontPreviewMirrored(!cfg.frontPreviewMirrored)
        } else {
            setBackPreviewMirrored(!cfg.backPreviewMirrored)
        }
    }

    fun toggleActiveLensRecordingMirror() {
        val cfg = _config.value
        if (cfg.cameraLens == CameraLens.FRONT) {
            setFrontRecordingMirrored(!cfg.frontRecordingMirrored)
        } else {
            setBackRecordingMirrored(!cfg.backRecordingMirrored)
        }
    }

    fun setMicGain(gain: Float) {
        viewModelScope.launch { settingsRepo.updateMicGain(gain) }
    }

    fun setInternalAudioGain(gain: Float) {
        viewModelScope.launch { settingsRepo.updateInternalAudioGain(gain) }
    }

    fun setCaptureMode(mode: CaptureMode) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch { settingsRepo.updateCaptureMode(mode) }
    }

    fun toggleCameraLens() {
        val next = if (_config.value.cameraLens == CameraLens.FRONT) {
            CameraLens.BACK
        } else {
            CameraLens.FRONT
        }
        viewModelScope.launch { settingsRepo.updateCameraLens(next) }
    }

    fun setOrientation(orientation: VideoOrientation) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        val cfg = _config.value
        val caps = hardwareCapabilities.value
        val pairedAspect = when (orientation) {
            VideoOrientation.HORIZONTAL -> when (cfg.aspectPreset) {
                AspectRatioPreset.R_9_16 -> AspectRatioPreset.R_16_9
                AspectRatioPreset.R_3_4 -> AspectRatioPreset.R_4_3
                AspectRatioPreset.R_2_3 -> AspectRatioPreset.R_3_2
                AspectRatioPreset.R_9_21 -> AspectRatioPreset.R_21_9
                else -> cfg.aspectPreset
            }
            VideoOrientation.VERTICAL -> when (cfg.aspectPreset) {
                AspectRatioPreset.R_16_9 -> AspectRatioPreset.R_9_16
                AspectRatioPreset.R_4_3 -> AspectRatioPreset.R_3_4
                AspectRatioPreset.R_3_2 -> AspectRatioPreset.R_2_3
                AspectRatioPreset.R_21_9 -> AspectRatioPreset.R_9_21
                else -> cfg.aspectPreset
            }
        }
        viewModelScope.launch {
            settingsRepo.updateOrientation(orientation)
            if (pairedAspect != cfg.aspectPreset) {
                settingsRepo.updateAspectPreset(pairedAspect)
            }
            val supportedFps = caps.supportedFpsFor(cfg.resolution, vertical = orientation == VideoOrientation.VERTICAL)
            if (supportedFps.isNotEmpty() && cfg.fps !in supportedFps) {
                settingsRepo.updateFps(supportedFps.last())
            }
        }
    }

    fun setCompositionMode(mode: CompositionMode) {
        viewModelScope.launch { settingsRepo.updateCompositionMode(mode) }
    }

    fun setAspectPreset(preset: AspectRatioPreset) {
        viewModelScope.launch {
            settingsRepo.updateAspectPreset(preset)
            val inferredOrient = when (preset) {
                AspectRatioPreset.R_9_16,
                AspectRatioPreset.R_3_4,
                AspectRatioPreset.R_2_3,
                AspectRatioPreset.R_4_5,
                AspectRatioPreset.R_9_21 -> VideoOrientation.VERTICAL
                AspectRatioPreset.R_16_9,
                AspectRatioPreset.R_4_3,
                AspectRatioPreset.R_3_2,
                AspectRatioPreset.R_21_9 -> VideoOrientation.HORIZONTAL
                else -> null
            }
            if (inferredOrient != null && recorderState.value.status == RecordingStatus.IDLE) {
                settingsRepo.updateOrientation(inferredOrient)
            }
        }
    }

    fun setCustomDimensions(width: Int, height: Int) {
        viewModelScope.launch { settingsRepo.updateCustomDimensions(width, height) }
    }

    fun setCropOffsets(offsetX: Float, offsetY: Float) {
        viewModelScope.launch { settingsRepo.updateCropOffsets(offsetX, offsetY) }
    }

    fun setCropZoom(zoom: Float) {
        viewModelScope.launch { settingsRepo.updateCropZoom(zoom) }
    }

    fun resetCrop() {
        viewModelScope.launch {
            settingsRepo.updateCropOffsets(0f, 0f)
            settingsRepo.updateCropZoom(1f)
        }
    }

    fun setFramingMode(framing: CameraFramingMode) {
        viewModelScope.launch { settingsRepo.updateFramingMode(framing) }
    }

    fun setAutoPipWhenRecording(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateAutoPip(enabled) }
    }

    fun setCameraZoom(ratio: Float) {
        coordinator.setCameraZoom(ratio)
    }

    fun toggleTorch() {
        coordinator.toggleTorch()
    }

    fun setAudioSource(source: AudioSourceOption) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch { settingsRepo.updateAudioSource(source) }
    }

    fun cycleAudioSource() {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        val caps = hardwareCapabilities.value
        val options = AudioSourceOption.entries.filter { option ->
            !option.usesInternal || (caps.supportsInternalAudio && _config.value.captureMode.usesScreen)
        }
        val currentIdx = options.indexOf(_config.value.audioSource)
        val next = options[(currentIdx + 1) % options.size]
        setAudioSource(next)
    }

    fun setResolution(preset: VideoResolutionPreset) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        val caps = hardwareCapabilities.value
        if (!caps.isResolutionSupported(preset)) return
        val isVertical = _config.value.orientation == VideoOrientation.VERTICAL
        viewModelScope.launch {
            settingsRepo.updateResolution(preset)
            val supportedFps = caps.supportedFpsFor(preset, vertical = isVertical)
                .ifEmpty { caps.supportedFpsFor(preset, vertical = false) }
            if (supportedFps.isNotEmpty() && _config.value.fps !in supportedFps) {
                settingsRepo.updateFps(supportedFps.last())
            }
        }
    }

    fun setFps(fps: Int) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch { settingsRepo.updateFps(fps) }
    }

    fun setBitrate(bitrate: BitratePreset) {
        if (recorderState.value.status != RecordingStatus.IDLE) return
        viewModelScope.launch { settingsRepo.updateBitrate(bitrate) }
    }

    fun setPipCorner(corner: PipCorner) {
        viewModelScope.launch { settingsRepo.updatePipCorner(corner) }
    }

    fun setPipSizePercent(percent: Int) {
        viewModelScope.launch { settingsRepo.updatePipSizePercent(percent) }
    }

    fun startRecordingWithProjection(resultCode: Int, data: Intent) {
        coordinator.requestStartRecording(resultCode, data)
    }

    fun startCameraOnlyRecording() {
        coordinator.requestStartRecording(null, null)
    }

    fun pauseOrResumeRecording() {
        coordinator.requestPauseOrResume()
    }

    fun stopRecording() {
        coordinator.requestStopRecording()
    }

    fun notifyCameraPermissionGranted() {
        coordinator.notifyCameraPermissionGranted()
    }

    fun clearMessage() {
        coordinator.clearError()
    }

    fun refreshGallery() {
        viewModelScope.launch {
            _isGalleryLoading.value = true
            val list = coordinator.storageRepository.listRecordings()
            _recordings.value = list
            _isGalleryLoading.value = false

            list.forEach { item ->
                if (!_thumbnails.value.containsKey(item.id)) {
                    val bmp = coordinator.storageRepository.loadThumbnail(item.uri)
                    _thumbnails.update { current -> current + (item.id to bmp) }
                }
            }
        }
    }

    fun deleteRecording(item: RecordedVideoItem) {
        viewModelScope.launch {
            if (coordinator.storageRepository.deleteRecording(item)) {
                _thumbnails.update { it - item.id }
                refreshGallery()
            }
        }
    }

    fun renameRecording(item: RecordedVideoItem, newName: String) {
        viewModelScope.launch {
            if (coordinator.storageRepository.renameRecording(item, newName)) {
                refreshGallery()
            }
        }
    }

    fun buildShareIntent(item: RecordedVideoItem): Intent {
        return coordinator.storageRepository.buildShareIntent(item)
    }

    fun runDiagnosticSnapshot() {
        viewModelScope.launch(Dispatchers.Default) {
            val caps = hardwareCapabilities.value
            val cfg = _config.value
            val st = recorderState.value
            val (srcW, srcH) = if (cfg.captureMode == CaptureMode.CAMERA) st.cameraSourceWidth to st.cameraSourceHeight else st.sourceWidth to st.sourceHeight
            AppLogger.i(
                "Diagnóstico",
                "Snapshot gerado | status=${st.status.name}, modo=${cfg.captureMode.name}, comp=${cfg.compositionMode.name}, ratio=${cfg.effectiveRatioLabel(srcW, srcH)}, res=${cfg.outputTag(srcW, srcH)}@${cfg.fps}fps, encoder=${caps.encoderName}, max=${caps.maxSupportedWidth}x${caps.maxSupportedHeight}, audio=${cfg.audioSource.name} (mic=${cfg.micGain}, int=${cfg.internalAudioGain}), espelho[F_prev=${cfg.frontPreviewMirrored},F_rec=${cfg.frontRecordingMirrored},B_prev=${cfg.backPreviewMirrored},B_rec=${cfg.backRecordingMirrored}]"
            )
        }
    }

    fun clearLogs() {
        AppLogger.clearLogs()
    }

    fun buildLogShareIntent(): Intent? {
        return AppLogger.buildShareReportIntent(getApplication(), buildDiagnosticHeader())
    }

    fun buildLogClipboardText(): String {
        return AppLogger.buildPlainTextSummary(buildDiagnosticHeader())
    }

    private fun buildDiagnosticHeader(): String {
        val caps = hardwareCapabilities.value
        val cfg = _config.value
        val st = recorderState.value
        val (srcW, srcH) = if (cfg.captureMode == CaptureMode.CAMERA) st.cameraSourceWidth to st.cameraSourceHeight else st.sourceWidth to st.sourceHeight
        return buildString {
            appendLine("Encoder AVC: ${caps.encoderName}")
            appendLine("Resolução Máx Hardware: ${caps.maxSupportedWidth}x${caps.maxSupportedHeight}")
            appendLine("Câmeras: Frontal=${caps.hasFrontCamera}, Traseira=${caps.hasBackCamera}")
            appendLine("Áudio Interno Suportado: ${caps.supportsInternalAudio}")
            appendLine("Config Ativa: modo=${cfg.captureMode.name}, comp=${cfg.compositionMode.name}, orient=${cfg.orientation.name}, lente=${cfg.cameraLens.name}, res=${cfg.outputTag(srcW, srcH)} (${cfg.effectiveRatioLabel(srcW, srcH)}), fps=${cfg.fps}, audio=${cfg.audioSource.name}")
            appendLine("Espelhamento: Frontal(prev=${cfg.frontPreviewMirrored}, rec=${cfg.frontRecordingMirrored}), Traseira(prev=${cfg.backPreviewMirrored}, rec=${cfg.backRecordingMirrored}), RotManual=${cfg.cameraManualRotation}°")
            append("Status Atual: ${st.status.name}")
        }
    }
}
