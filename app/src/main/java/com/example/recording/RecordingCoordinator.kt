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
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.example.data.HardwareCapabilitiesInspector
import com.example.data.OutputMediaTarget
import com.example.data.VideoStorageRepository
import com.example.model.AudioSourceOption
import com.example.model.CameraLens
import com.example.model.CaptureMode
import com.example.model.HardwareCapabilities
import com.example.model.RecorderState
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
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

/**
 * Central coordinator shared between the UI ViewModel and RecordingForegroundService.
 * Manages preview rendering, camera lifecycle, MediaProjection virtual display,
 * MediaCodec H.264 + AAC encoding, and MediaMuxer MP4 output.
 */
class RecordingCoordinator private constructor(private val appContext: Context) {

    private val tag = "RecordingCoordinator"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    val storageRepository = VideoStorageRepository(appContext)
    val hardwareCapabilities: HardwareCapabilities = HardwareCapabilitiesInspector.inspect(appContext)

    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    val glEngine = StretchGlEngine().apply { start() }

    private val cameraController = CameraXController(
        context = appContext,
        glEngine = glEngine,
        onCameraResolutionChanged = { w, h ->
            _state.update { it.copy(cameraSourceWidth = w, cameraSourceHeight = h) }
        },
        onCameraError = { msg ->
            _state.update { it.copy(errorMessage = msg) }
        }
    )

    private var isPreviewVisible = false
    private var currentConfig = RecordingConfig()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var videoEncoder: VideoEncoderSession? = null
    private var audioMixer: AudioCaptureMixer? = null
    private var muxerCoordinator: MediaMuxerCoordinator? = null
    private var outputTarget: OutputMediaTarget? = null

    private var timerJob: Job? = null
    private var accumulatedActiveMs: Long = 0L
    private var activeSegmentStartMs: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(tag, "MediaProjection encerrada pelo sistema")
            if (_state.value.status == RecordingStatus.RECORDING || _state.value.status == RecordingStatus.PAUSED) {
                stopRecordingFromServiceOrSystem()
            }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) {
                glEngine.configureScreenInputSize(width, height)
                virtualDisplay?.resize(width, height, getScreenDensityDpi())
                _state.update { it.copy(sourceWidth = width, sourceHeight = height) }
            }
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            _state.update { it.copy(isAppCapturedVisible = isVisible) }
        }
    }

    fun applyConfig(config: RecordingConfig) {
        val safeResolution = hardwareCapabilities.bestAvailableFallback(config.resolution)
        val supportedFpsList = hardwareCapabilities.supportedFpsFor(safeResolution)
        val safeFps = if (config.fps in supportedFpsList) config.fps else (supportedFpsList.lastOrNull() ?: 30)

        val resolvedConfig = config.copy(resolution = safeResolution, fps = safeFps)
        val previousMode = currentConfig.captureMode
        val previousLens = currentConfig.cameraLens
        currentConfig = resolvedConfig

        glEngine.setMode(resolvedConfig.captureMode)
        glEngine.setPipConfig(resolvedConfig.pipCorner, resolvedConfig.pipSizePercent)

        val (screenW, screenH) = getCurrentScreenMetrics()
        _state.update {
            it.copy(
                activeConfig = resolvedConfig,
                sourceWidth = if (resolvedConfig.captureMode.usesScreen) screenW else it.sourceWidth,
                sourceHeight = if (resolvedConfig.captureMode.usesScreen) screenH else it.sourceHeight
            )
        }

        // Sync camera preview if idle or live switching lens during recording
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
        } else if (resolvedConfig.captureMode.usesCamera && previousLens != resolvedConfig.cameraLens && hasCameraPermission()) {
            cameraController.switchLens(resolvedConfig.cameraLens)
        }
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

    fun onPreviewDetached() {
        isPreviewVisible = false
        glEngine.attachPreviewSurface(null, 0, 0)
        if (_state.value.status == RecordingStatus.IDLE) {
            cameraController.stopCamera()
        }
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
        appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
            this.action = action
        })
    }

    fun requestStopRecording() {
        if (_state.value.status == RecordingStatus.IDLE || _state.value.status == RecordingStatus.STOPPING) return
        appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
            action = RecordingForegroundService.ACTION_STOP
        })
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null, statusNote = null) }
    }

    internal fun startRecordingInternal(
        projectionResultCode: Int?,
        projectionData: Intent?,
        onStarted: () -> Unit,
        onFailed: () -> Unit
    ) {
        if (_state.value.status != RecordingStatus.IDLE) {
            onFailed()
            return
        }

        val config = currentConfig
        val (screenW, screenH) = getCurrentScreenMetrics()

        // Step 1: Obtain MediaProjection if Screen mode is enabled (must happen after startForeground)
        if (config.captureMode.usesScreen) {
            if (projectionResultCode == null || projectionData == null) {
                _state.update { it.copy(errorMessage = "Permissão de captura de tela não concedida.") }
                onFailed()
                return
            }
            val mpManager = appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = runCatching {
                mpManager.getMediaProjection(projectionResultCode, projectionData)
            }.getOrNull()
            if (projection == null) {
                _state.update { it.copy(errorMessage = "Não foi possível iniciar MediaProjection.") }
                onFailed()
                return
            }
            projection.registerCallback(projectionCallback, mainHandler)
            mediaProjection = projection
        }

        // Step 2: Create output target in MediaStore / local Movies/StretchCast
        val outWidth = config.resolution.width
        val outHeight = config.resolution.height
        val target = storageRepository.createOutputTarget(outWidth, outHeight)
        if (target == null) {
            cleanupFailedStart()
            _state.update { it.copy(errorMessage = "Não foi possível criar o arquivo MP4 de saída.") }
            onFailed()
            return
        }
        outputTarget = target

        // Step 3: Determine effective audio option
        val effectiveAudio = resolveEffectiveAudioOption(config)
        val hasAudio = effectiveAudio != AudioSourceOption.NONE

        try {
            val muxer = MediaMuxerCoordinator(target, hasAudioTrack = hasAudio)
            muxerCoordinator = muxer

            val encoder = VideoEncoderSession(
                width = outWidth,
                height = outHeight,
                fps = config.fps,
                bitrateBps = config.effectiveBitrateBps(),
                muxerCoordinator = muxer,
                onEncoderError = { err ->
                    _state.update { it.copy(errorMessage = err) }
                    stopRecordingFromServiceOrSystem()
                }
            )
            encoder.start()
            videoEncoder = encoder

            val inputSurface = encoder.inputSurface
                ?: throw IllegalStateException("Superfície de entrada do encoder nula")

            // Step 4: Start audio capture & AAC encoder if enabled
            var audioStarted = false
            if (hasAudio) {
                val mixer = AudioCaptureMixer(
                    audioOption = effectiveAudio,
                    mediaProjection = mediaProjection,
                    muxerCoordinator = muxer,
                    onAudioLevel = { level ->
                        _state.update { it.copy(audioLevel = level) }
                    },
                    onWarning = { warn ->
                        _state.update { it.copy(statusNote = warn) }
                    }
                )
                audioStarted = mixer.start()
                if (audioStarted) {
                    audioMixer = mixer
                } else {
                    // Fallback: recreate muxer without audio if audio hardware refused to init
                    muxer.stopAndRelease()
                    val videoOnlyMuxer = MediaMuxerCoordinator(target, hasAudioTrack = false)
                    muxerCoordinator = videoOnlyMuxer
                    encoder.stopAndRelease()
                    val retryEncoder = VideoEncoderSession(
                        width = outWidth,
                        height = outHeight,
                        fps = config.fps,
                        bitrateBps = config.effectiveBitrateBps(),
                        muxerCoordinator = videoOnlyMuxer,
                        onEncoderError = { err ->
                            _state.update { it.copy(errorMessage = err) }
                            stopRecordingFromServiceOrSystem()
                        }
                    )
                    retryEncoder.start()
                    videoEncoder = retryEncoder
                }
            }

            val finalEncoderSurface = videoEncoder?.inputSurface
                ?: throw IllegalStateException("Superfície final do encoder nula")

            // Step 5: Connect GL engine to encoder surface
            glEngine.setMode(config.captureMode)
            glEngine.setPipConfig(config.pipCorner, config.pipSizePercent)
            glEngine.startEncoderSurface(finalEncoderSurface, outWidth, outHeight, config.fps)

            // Step 6: Start VirtualDisplay for Screen capture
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

            // Step 7: Start CameraX if mode uses Camera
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
            onStarted()
        } catch (e: Exception) {
            Log.e(tag, "Falha ao iniciar sessão de gravação", e)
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
        glEngine.setPaused(true)
        audioMixer?.setPaused(true)
        _state.update {
            it.copy(
                status = RecordingStatus.PAUSED,
                elapsedMs = accumulatedActiveMs,
                audioLevel = 0f
            )
        }
    }

    internal fun resumeRecordingInternal() {
        if (_state.value.status != RecordingStatus.PAUSED) return
        activeSegmentStartMs = System.currentTimeMillis()
        glEngine.setPaused(false)
        audioMixer?.setPaused(false)
        _state.update { it.copy(status = RecordingStatus.RECORDING) }
    }

    internal fun stopRecordingInternal(onStopped: () -> Unit) {
        val currentStatus = _state.value.status
        if (currentStatus == RecordingStatus.IDLE || currentStatus == RecordingStatus.STOPPING) {
            onStopped()
            return
        }

        _state.update { it.copy(status = RecordingStatus.STOPPING) }
        stopTimerLoop()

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

            _state.update {
                it.copy(
                    status = RecordingStatus.IDLE,
                    elapsedMs = 0L,
                    audioLevel = 0f,
                    lastSavedUri = if (wroteData) target?.uri else it.lastSavedUri,
                    statusNote = if (wroteData) "Vídeo 16:9 salvo em Movies/StretchCast" else "Gravação vazia descartada"
                )
            }
            onStopped()
        }
    }

    private fun stopRecordingFromServiceOrSystem() {
        appContext.startService(Intent(appContext, RecordingForegroundService::class.java).apply {
            action = RecordingForegroundService.ACTION_STOP
        })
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
                _state.update { it.copy(statusNote = "Áudio interno disponível apenas no Modo Tela; gravando Microfone.") }
                AudioSourceOption.MICROPHONE
            } else {
                _state.update { it.copy(statusNote = "Áudio interno exige Modo Tela no Android 10+.") }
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
                delay(100L)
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
