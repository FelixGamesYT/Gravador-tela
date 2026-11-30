package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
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

    init {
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
        viewModelScope.launch { settingsRepo.updateOrientation(orientation) }
    }

    fun setCompositionMode(mode: CompositionMode) {
        viewModelScope.launch { settingsRepo.updateCompositionMode(mode) }
    }

    fun setAspectPreset(preset: AspectRatioPreset) {
        viewModelScope.launch { settingsRepo.updateAspectPreset(preset) }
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

    fun setMirrorMode(mirror: CameraMirrorMode) {
        viewModelScope.launch { settingsRepo.updateMirrorMode(mirror) }
    }

    fun cycleMirrorMode() {
        val entries = CameraMirrorMode.entries
        val next = entries[(entries.indexOf(_config.value.mirrorMode) + 1) % entries.size]
        setMirrorMode(next)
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
        viewModelScope.launch {
            settingsRepo.updateResolution(preset)
            val supportedFps = caps.supportedFpsFor(preset)
            if (_config.value.fps !in supportedFps) {
                settingsRepo.updateFps(supportedFps.lastOrNull() ?: 30)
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
            AppLogger.i(
                "Diagnóstico",
                "Snapshot gerado | status=${st.status.name}, modo=${cfg.captureMode.name}, orient=${cfg.orientation.name}, res=${cfg.outputTag()}@${cfg.fps}fps, encoder=${caps.encoderName}, max=${caps.maxSupportedWidth}x${caps.maxSupportedHeight}, mic/interno=${cfg.audioSource.name}"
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
        return buildString {
            appendLine("Encoder AVC: ${caps.encoderName}")
            appendLine("Resolução Máx Hardware: ${caps.maxSupportedWidth}x${caps.maxSupportedHeight}")
            appendLine("Câmeras: Frontal=${caps.hasFrontCamera}, Traseira=${caps.hasBackCamera}")
            appendLine("Áudio Interno Suportado: ${caps.supportsInternalAudio}")
            appendLine("Config Ativa: modo=${cfg.captureMode.name}, orient=${cfg.orientation.name}, lente=${cfg.cameraLens.name}, res=${cfg.outputTag()}, fps=${cfg.fps}, audio=${cfg.audioSource.name}")
            append("Status Atual: ${st.status.name}")
        }
    }
}
