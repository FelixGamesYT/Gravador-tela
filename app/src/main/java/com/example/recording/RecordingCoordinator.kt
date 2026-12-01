package com.example.recording

import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.example.data.HardwareCapabilitiesInspector
import com.example.data.OutputMediaTarget
import com.example.data.VideoStorageRepository
import com.example.logging.AppLogger
import com.example.model.AudioSourceOption
import com.example.model.CameraLens
import com.example.model.CaptureMode
import com.example.model.CompositionMath
import com.example.model.HardwareCapabilities
import com.example.model.RecorderState
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
import com.example.model.ResolutionSupport
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class RecordingCoordinator private constructor(private val appContext: Context) {

    private val tag = "RecordingCoordinator"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    val storageRepository = VideoStorageRepository(appContext)

    private val defaultCapabilities = HardwareCapabilities(
        encoderName = "Detectando hardware...",
        resolutions = VideoResolutionPreset.entries.map {
            ResolutionSupport(it, it.width <= 1920, listOf(24, 30))
        },
        hasFrontCamera = true,
        hasBackCamera = true,
        supportsInternalAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
        maxSupportedWidth = 1920,
        maxSupportedHeight = 1080
    )

    private val _hardwareCapabilities = MutableStateFlow(defaultCapabilities)
    val hardwareCapabilities: StateFlow<HardwareCapabilities> = _hardwareCapabilities.asStateFlow()

    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    val glEngine = StretchGlEngine().apply { start() }

    private val cameraController = CameraXController(
        context = appContext,
        glEngine = glEngine,
        onCameraResolutionChanged = { w, h ->
            _state.update { it.copy(cameraSourceWidth = w, cameraSourceHeight = h) }
        },
        onCameraFeaturesChanged = { minZoom, maxZoom, hasFlash ->
            _state.update {
                it.copy(
                    cameraMinZoom = minZoom,
                    cameraMaxZoom = maxZoom,
                    cameraZoomRatio = 1f.coerceIn(minZoom, maxZoom),
                    hasFlashUnit = hasFlash,
                    isTorchEnabled = false
                )
            }
        },
        onCameraError = { msg ->
            AppLogger.e(tag, "Erro de câmera: $msg")
            _state.update { it.copy(errorMessage = msg) }
        }
    )

    private val isStartingOrStopping = AtomicBoolean(false)
    private var isPreviewVisible = false
    private var activePreviewToken: SurfaceTexture? = null
    @Volatile
    private var currentConfig = RecordingConfig()

    private var sessionClock = RecordingSessionClock()
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoEncoder: VideoEncoderSession? = null
    private var audioMixer: AudioCaptureMixer? = null
    private var muxerCoordinator: MediaMuxerCoordinator? = null
    private var outputTarget: OutputMediaTarget? = null

    private var timerJob: Job? = null
    private var accumulatedActiveMs: Long = 0L
    private var activeSegmentStartMs: Long = 0L

    init {
        scope.launch(Dispatchers.Default) {
            val inspected = runCatching { HardwareCapabilitiesInspector.inspect(appContext) }
                .onFailure { AppLogger.e(tag, "Falha ao inspecionar capacidades de hardware", it) }
                .getOrNull()
            if (inspected != null) {
                _hardwareCapabilities.value = inspected
                AppLogger.i(
                    tag,
                    "Hardware inspecionado: encoder=${inspected.encoderName}, max=${inspected.maxSupportedWidth}x${inspected.maxSupportedHeight}, front=${inspected.hasFrontCamera}, back=${inspected.hasBackCamera}"
                )
                applyConfig(currentConfig)
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            AppLogger.i(tag, "MediaProjection encerrada pelo sistema (onStop)")
            if (_state.value.status == RecordingStatus.RECORDING || _state.value.status == RecordingStatus.PAUSED) {
                stopRecordingFromServiceOrSystem()
            }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) {
                glEngine.configureScreenInputSize(width, height)
                runCatching { virtualDisplay?.resize(width, height, getScreenDensityDpi()) }
                _state.update { it.copy(sourceWidth = width, sourceHeight = height) }
                AppLogger.i(tag, "Resolução capturada alterada: ${width}x${height} -> saída ${currentConfig.effectiveRatioLabel(width, height)}")
            }
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            glEngine.setAppCapturedVisible(isVisible)
            _state.update { it.copy(isAppCapturedVisible = isVisible) }
        }
    }

    fun applyConfig(config: RecordingConfig) {
        val caps = _hardwareCapabilities.value
        val isVertical = config.orientation == VideoOrientation.VERTICAL
        val safeResolution = caps.bestAvailableFallback(config.resolution)
        val supportedFpsList = caps.supportedFpsFor(safeResolution, vertical = isVertical)
            .ifEmpty { caps.supportedFpsFor(safeResolution, vertical = false) }
        val safeFps = when {
            config.fps in supportedFpsList -> config.fps
            supportedFpsList.isNotEmpty() -> supportedFpsList.last()
            else -> config.fps
        }

        val resolvedConfig = config.copy(resolution = safeResolution, fps = safeFps)
        val previousMode = currentConfig.captureMode
        val previousLens = currentConfig.cameraLens
        currentConfig = resolvedConfig

        glEngine.setMode(resolvedConfig.captureMode)
        glEngine.setPipConfig(resolvedConfig.pipCorner, resolvedConfig.pipSizePercent)
        glEngine.setCameraFramingMode(resolvedConfig.framingMode)
        glEngine.setCameraMirrorSettings(
            frontPreview = resolvedConfig.frontPreviewMirrored,
            frontRecording = resolvedConfig.frontRecordingMirrored,
            backPreview = resolvedConfig.backPreviewMirrored,
            backRecording = resolvedConfig.backRecordingMirrored,
            manualRotation = resolvedConfig.cameraManualRotation
        )
        glEngine.setCompositionConfig(
            resolvedConfig.compositionMode,
            resolvedConfig.aspectPreset,
            resolvedConfig.customWidth,
            resolvedConfig.customHeight,
            resolvedConfig.cropOffsetX,
            resolvedConfig.cropOffsetY,
            resolvedConfig.cropZoom
        )
        audioMixer?.updateGains(resolvedConfig.micGain, resolvedConfig.internalAudioGain)

        val (screenW, screenH) = getCurrentScreenMetrics()
        _state.update {
            it.copy(
                activeConfig = resolvedConfig,
                sourceWidth = if (resolvedConfig.captureMode.usesScreen) screenW else it.sourceWidth,
                sourceHeight = if (resolvedConfig.captureMode.usesScreen) screenH else it.sourceHeight
            )
        }

        if (_state.value.status == RecordingStatus.IDLE) {
            if (isPreviewVisible && resolvedConfig.captureMode.usesCamera && hasCameraPermission()) {
                if (!previousMode.usesCamera) {
                    cameraController.startCamera(resolvedConfig.cameraLens)
                } else if (previousLens != resolvedConfig.cameraLens) {
                    cameraController.switchLens(resolvedConfig.cameraLens)
                }
            } else if (!resolvedConfig.captureMode.usesCamera) {
                cameraController.stopCamera()
            }
        } else {
            if (resolvedConfig.captureMode.usesCamera && previousLens != resolvedConfig.cameraLens && hasCameraPermission()) {
                cameraController.switchLens(resolvedConfig.cameraLens)
            }
            refreshServiceNotification()
        }
    }

    fun setCameraZoom(ratio: Float) {
        val st = _state.value
        val clamped = ratio.coerceIn(st.cameraMinZoom, st.cameraMaxZoom)
        cameraController.setZoomRatio(clamped)
        _state.update { it.copy(cameraZoomRatio = clamped) }
    }

    fun toggleTorch() {
        val st = _state.value
        if (!st.hasFlashUnit) return
        val next = !st.isTorchEnabled
        cameraController.setTorchEnabled(next)
        _state.update { it.copy(isTorchEnabled = next) }
    }

    fun setSelfViewPipWindow(isPipWindow: Boolean) {
        glEngine.setSelfViewPipWindow(isPipWindow)
    }

    private fun refreshServiceNotification() {
        runCatching {
            appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_REFRESH_NOTIFICATION
            })
        }
    }

    fun switchCameraLensLive(): CameraLens {
        val nextLens = if (currentConfig.cameraLens == CameraLens.FRONT) {
            CameraLens.BACK
        } else {
            CameraLens.FRONT
        }
        applyConfig(currentConfig.copy(cameraLens = nextLens))
        return nextLens
    }

    fun notifyCameraPermissionGranted() {
        if (isPreviewVisible && currentConfig.captureMode.usesCamera && hasCameraPermission()) {
            cameraController.startCamera(currentConfig.cameraLens)
        }
    }

    fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun onPreviewAttached(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        activePreviewToken = surfaceTexture
        isPreviewVisible = true
        glEngine.attachPreviewSurface(surfaceTexture, width, height)
        if (_state.value.status == RecordingStatus.IDLE &&
            currentConfig.captureMode.usesCamera &&
            hasCameraPermission()
        ) {
            cameraController.startCamera(currentConfig.cameraLens)
        }
    }

    fun onPreviewSizeChanged(width: Int, height: Int) {
        glEngine.updatePreviewSize(width, height)
    }

    fun onPreviewDetached(surfaceTextureToRelease: SurfaceTexture? = null) {
        if (surfaceTextureToRelease == null || surfaceTextureToRelease === activePreviewToken) {
            activePreviewToken = null
            isPreviewVisible = false
            if (_state.value.status == RecordingStatus.IDLE) {
                cameraController.stopCamera()
            }
        }
        glEngine.detachPreviewSurface(surfaceTextureToRelease)
    }

    fun requestStartRecording(projectionResultCode: Int?, projectionData: Intent?) {
        if (_state.value.status != RecordingStatus.IDLE) return

        val intent = Intent(appContext, RecordingForegroundService::class.java).apply {
            action = RecordingForegroundService.ACTION_START
            if (projectionResultCode != null && projectionData != null) {
                putExtra(RecordingForegroundService.EXTRA_RESULT_CODE, projectionResultCode)
                putExtra(RecordingForegroundService.EXTRA_RESULT_DATA, projectionData)
            }
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    fun requestPauseOrResume() {
        val action = when (_state.value.status) {
            RecordingStatus.RECORDING -> RecordingForegroundService.ACTION_PAUSE
            RecordingStatus.PAUSED -> RecordingForegroundService.ACTION_RESUME
            else -> return
        }
        runCatching {
            appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
                this.action = action
            })
        }.onFailure { AppLogger.e(tag, "Erro ao enviar comando $action ao serviço", it) }
    }

    fun requestStopRecording() {
        if (_state.value.status == RecordingStatus.IDLE || _state.value.status == RecordingStatus.STOPPING) return
        runCatching {
            appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_STOP
            })
        }.onFailure { AppLogger.e(tag, "Erro ao enviar ACTION_STOP ao serviço", it) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null, statusNote = null) }
    }

    internal fun startRecordingAsync(
        projectionResultCode: Int?,
        projectionData: Intent?,
        onStarted: () -> Unit,
        onFailed: () -> Unit
    ) {
        if (_state.value.status != RecordingStatus.IDLE || !isStartingOrStopping.compareAndSet(false, true)) {
            onFailed()
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                startRecordingWork(projectionResultCode, projectionData, onStarted, onFailed)
            } finally {
                isStartingOrStopping.set(false)
            }
        }
    }

    private fun startRecordingWork(
        projectionResultCode: Int?,
        projectionData: Intent?,
        onStarted: () -> Unit,
        onFailed: () -> Unit
    ) {
        val config = currentConfig
        val caps = _hardwareCapabilities.value
        val (screenW, screenH) = getCurrentScreenMetrics()
        val camW = _state.value.cameraSourceWidth.takeIf { it > 0 } ?: screenW
        val camH = _state.value.cameraSourceHeight.takeIf { it > 0 } ?: screenH
        val (srcW, srcH) = when (config.captureMode) {
            CaptureMode.CAMERA -> camW to camH
            else -> screenW to screenH
        }
        val (outWidth, outHeight) = CompositionMath.computeOutputDimensions(
            config = config,
            sourceW = srcW,
            sourceH = srcH,
            maxSupportedWidth = caps.maxSupportedWidth,
            maxSupportedHeight = caps.maxSupportedHeight,
            widthAlign = caps.widthAlignment,
            heightAlign = caps.heightAlignment
        )
        val ratioLabel = CompositionMath.simplifyAspectLabel(outWidth, outHeight)

        AppLogger.i(
            tag,
            "Iniciando gravação: modo=${config.captureMode.name}, comp=${config.compositionMode.name}, ratio=$ratioLabel, res=${outWidth}x${outHeight}, fps=${config.fps}, audio=${config.audioSource.name}"
        )

        if (!glEngine.ensureSurfacesReady(3000L)) {
            val msg = "Motor OpenGL não respondeu a tempo."
            AppLogger.e(tag, msg)
            _state.update { it.copy(errorMessage = msg) }
            onFailed()
            return
        }

        if (config.captureMode.usesScreen) {
            if (projectionResultCode == null || projectionData == null) {
                val msg = "Permissão de captura de tela não concedida."
                AppLogger.w(tag, msg)
                _state.update { it.copy(errorMessage = msg) }
                onFailed()
                return
            }
            val mpManager = appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = runCatching {
                mpManager.getMediaProjection(projectionResultCode, projectionData)
            }.onFailure {
                AppLogger.e(tag, "Exceção em getMediaProjection", it)
            }.getOrNull()

            if (projection == null) {
                val msg = "Não foi possível iniciar MediaProjection."
                AppLogger.e(tag, msg)
                _state.update { it.copy(errorMessage = msg) }
                onFailed()
                return
            }
            projection.registerCallback(projectionCallback, mainHandler)
            mediaProjection = projection
        }

        val target = storageRepository.createOutputTarget(outWidth, outHeight)
        if (target == null) {
            cleanupFailedStart()
            val msg = "Não foi possível criar o arquivo MP4 de saída."
            AppLogger.e(tag, msg)
            _state.update { it.copy(errorMessage = msg) }
            onFailed()
            return
        }
        outputTarget = target

        val effectiveAudio = resolveEffectiveAudioOption(config)
        val wantAudio = effectiveAudio != AudioSourceOption.NONE

        try {
            val clock = RecordingSessionClock()
            sessionClock = clock

            // Prepare audio hardware & AAC encoder BEFORE opening MediaMuxer so we never recreate muxer on the same FD
            var preparedAudioMixer: AudioCaptureMixer? = null
            var hasAudioTrack = false
            if (wantAudio) {
                val mixer = AudioCaptureMixer(
                    context = appContext,
                    audioOption = effectiveAudio,
                    mediaProjection = mediaProjection,
                    initialMuxerCoordinator = null,
                    sessionClock = clock,
                    initialMicGain = config.micGain,
                    initialInternalGain = config.internalAudioGain,
                    onAudioLevel = { level ->
                        _state.update { it.copy(audioLevel = level) }
                    },
                    onWarning = { warn ->
                        _state.update { it.copy(statusNote = warn) }
                    }
                )
                if (mixer.prepare()) {
                    preparedAudioMixer = mixer
                    audioMixer = mixer
                    hasAudioTrack = true
                }
            }

            val muxer = MediaMuxerCoordinator(target, hasAudioTrack = hasAudioTrack)
            muxerCoordinator = muxer
            preparedAudioMixer?.attachMuxer(muxer)

            val encoder = VideoEncoderSession(
                width = outWidth,
                height = outHeight,
                requestedFps = config.fps,
                bitrateBps = config.effectiveBitrateBps(),
                muxerCoordinator = muxer,
                onEncoderError = { err ->
                    AppLogger.e(tag, "Erro assíncrono do encoder: $err")
                    _state.update { it.copy(errorMessage = err) }
                    stopRecordingFromServiceOrSystem()
                }
            )
            encoder.start()
            videoEncoder = encoder

            val finalEncoderSurface = encoder.inputSurface
                ?: throw IllegalStateException("Superfície final do encoder nula")

            // Start shared monotonic clock right as audio & video encoders begin feeding frames
            clock.start()
            preparedAudioMixer?.startLoops()

            glEngine.setMode(config.captureMode)
            glEngine.setPipConfig(config.pipCorner, config.pipSizePercent)
            glEngine.setCameraFramingMode(config.framingMode)
            glEngine.setCameraMirrorSettings(
                frontPreview = config.frontPreviewMirrored,
                frontRecording = config.frontRecordingMirrored,
                backPreview = config.backPreviewMirrored,
                backRecording = config.backRecordingMirrored,
                manualRotation = config.cameraManualRotation
            )
            glEngine.setCompositionConfig(
                config.compositionMode,
                config.aspectPreset,
                config.customWidth,
                config.customHeight,
                config.cropOffsetX,
                config.cropOffsetY,
                config.cropZoom
            )
            glEngine.startEncoderSurface(finalEncoderSurface, outWidth, outHeight, encoder.actualFps, clock)

            if (config.captureMode.usesScreen) {
                glEngine.resetScreenFrameFlag()
                glEngine.configureScreenInputSize(screenW, screenH)
                val screenSurface = glEngine.screenSurface
                    ?: throw IllegalStateException("Surface de tela GL nula")
                virtualDisplay = mediaProjection?.createVirtualDisplay(
                    "StretchCastDisplay",
                    screenW,
                    screenH,
                    getScreenDensityDpi(),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    screenSurface,
                    null,
                    mainHandler
                )
            }

            if (config.captureMode.usesCamera && hasCameraPermission()) {
                cameraController.startCamera(config.cameraLens)
            }

            accumulatedActiveMs = 0L
            activeSegmentStartMs = System.currentTimeMillis()
            startTimerLoop()

            _state.update {
                it.copy(
                    status = RecordingStatus.RECORDING,
                    elapsedMs = 0L,
                    sourceWidth = if (config.captureMode.usesScreen) screenW else it.cameraSourceWidth,
                    sourceHeight = if (config.captureMode.usesScreen) screenH else it.cameraSourceHeight,
                    errorMessage = null
                )
            }
            AppLogger.i(tag, "Gravação ativa em ${outWidth}x${outHeight} ($ratioLabel @ ${encoder.actualFps}fps).")
            onStarted()
        } catch (e: Throwable) {
            AppLogger.e(tag, "Falha ao iniciar sessão de gravação", e)
            cleanupFailedStart()
            _state.update {
                it.copy(
                    status = RecordingStatus.IDLE,
                    errorMessage = "Erro ao iniciar gravação: ${e.localizedMessage ?: "falha de hardware"}"
                )
            }
            onFailed()
        }
    }

    internal fun pauseRecordingInternal() {
        if (_state.value.status != RecordingStatus.RECORDING) return
        accumulatedActiveMs += (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
        sessionClock.setPaused(true)
        glEngine.setPaused(true)
        audioMixer?.setPaused(true)
        _state.update {
            it.copy(
                status = RecordingStatus.PAUSED,
                elapsedMs = accumulatedActiveMs,
                audioLevel = 0f
            )
        }
        AppLogger.i(tag, "Gravação pausada em ${accumulatedActiveMs}ms.")
    }

    internal fun resumeRecordingInternal() {
        if (_state.value.status != RecordingStatus.PAUSED) return
        activeSegmentStartMs = System.currentTimeMillis()
        sessionClock.setPaused(false)
        glEngine.setPaused(false)
        audioMixer?.setPaused(false)
        _state.update { it.copy(status = RecordingStatus.RECORDING) }
        AppLogger.i(tag, "Gravação retomada.")
    }

    internal fun stopRecordingInternal(onStopped: () -> Unit) {
        val currentStatus = _state.value.status
        if (currentStatus == RecordingStatus.IDLE || currentStatus == RecordingStatus.STOPPING) {
            onStopped()
            return
        }

        _state.update { it.copy(status = RecordingStatus.STOPPING) }
        stopTimerLoop()
        AppLogger.i(tag, "Parando gravação e finalizando MP4...")

        scope.launch(Dispatchers.IO) {
            glEngine.stopEncoderSurface()

            runCatching { virtualDisplay?.release() }
            virtualDisplay = null

            runCatching {
                mediaProjection?.unregisterCallback(projectionCallback)
                mediaProjection?.stop()
            }
            mediaProjection = null

            if (!isPreviewVisible || !currentConfig.captureMode.usesCamera) {
                cameraController.stopCamera()
            }

            runCatching { audioMixer?.stop() }
            audioMixer = null

            runCatching { videoEncoder?.stopAndRelease() }
            videoEncoder = null

            val wroteData = muxerCoordinator?.stopAndRelease() ?: false
            muxerCoordinator = null

            val target = outputTarget
            outputTarget = null
            if (target != null) {
                storageRepository.finalizeOutputTarget(target, discard = !wroteData)
            }

            AppLogger.i(
                tag,
                if (wroteData) "Gravação salva com sucesso: ${target?.displayName}" else "Gravação vazia descartada."
            )

            val stSnapshot = _state.value
            val (srcW, srcH) = if (currentConfig.captureMode == CaptureMode.CAMERA) {
                stSnapshot.cameraSourceWidth to stSnapshot.cameraSourceHeight
            } else {
                stSnapshot.sourceWidth to stSnapshot.sourceHeight
            }
            val savedRatio = currentConfig.effectiveRatioLabel(srcW, srcH)

            _state.update {
                it.copy(
                    status = RecordingStatus.IDLE,
                    elapsedMs = 0L,
                    audioLevel = 0f,
                    lastSavedUri = if (wroteData) target?.uri else it.lastSavedUri,
                    statusNote = if (wroteData) "Vídeo $savedRatio salvo em Movies/StretchCast" else "Gravação vazia descartada"
                )
            }
            onStopped()
        }
    }

    private fun stopRecordingFromServiceOrSystem() {
        runCatching {
            appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
                action = RecordingForegroundService.ACTION_STOP
            })
        }.onFailure { AppLogger.e(tag, "Falha ao parar serviço após callback do sistema", it) }
    }

    private fun cleanupFailedStart() {
        stopTimerLoop()
        glEngine.stopEncoderSurface()
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        runCatching { audioMixer?.stop() }
        audioMixer = null
        runCatching { videoEncoder?.stopAndRelease() }
        videoEncoder = null
        runCatching { muxerCoordinator?.stopAndRelease() }
        muxerCoordinator = null
        outputTarget?.let { storageRepository.finalizeOutputTarget(it, discard = true) }
        outputTarget = null
    }

    private fun resolveEffectiveAudioOption(config: RecordingConfig): AudioSourceOption {
        val option = config.audioSource
        if (!option.usesInternal) return option
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !config.captureMode.usesScreen) {
            return if (option.usesMic) {
                val msg = "Áudio interno disponível apenas no Modo Tela; gravando Microfone."
                AppLogger.w(tag, msg)
                _state.update { it.copy(statusNote = msg) }
                AudioSourceOption.MICROPHONE
            } else {
                val msg = "Áudio interno exige Modo Tela no Android 10+."
                AppLogger.w(tag, msg)
                _state.update { it.copy(statusNote = msg) }
                AudioSourceOption.NONE
            }
        }
        return option
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                val st = _state.value.status
                if (st == RecordingStatus.RECORDING) {
                    val elapsed = accumulatedActiveMs + (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
                    _state.update { it.copy(elapsedMs = elapsed) }
                }
                delay(150L)
            }
        }
    }

    private fun stopTimerLoop() {
        timerJob?.cancel()
        timerJob = null
    }

    fun getCurrentScreenMetrics(): Pair<Int, Int> {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(360) to bounds.height().coerceAtLeast(360)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(360) to dm.heightPixels.coerceAtLeast(360)
        }
    }

    private fun getScreenDensityDpi(): Int {
        return appContext.resources.displayMetrics.densityDpi
    }

    companion object {
        @Volatile
        private var instance: RecordingCoordinator? = null

        fun getInstance(context: Context): RecordingCoordinator {
            return instance ?: synchronized(this) {
                instance ?: RecordingCoordinator(context.applicationContext).also { instance = it }
            }
        }
    }
}
