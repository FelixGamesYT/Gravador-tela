package com.example.recording

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.logging.AppLogger
import com.example.model.CameraLens
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private class ServiceCameraLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    fun moveToResumed() {
        if (registry.currentState != Lifecycle.State.RESUMED) {
            registry.currentState = Lifecycle.State.RESUMED
        }
    }

    fun moveToStopped() {
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            registry.currentState = Lifecycle.State.CREATED
        }
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

class CameraXController(
    private val context: Context,
    private val glEngine: StretchGlEngine,
    private val onCameraResolutionChanged: (Int, Int) -> Unit,
    private val onCameraFeaturesChanged: (minZoom: Float, maxZoom: Float, hasFlash: Boolean) -> Unit,
    private val onCameraError: (String) -> Unit
) {
    private val tag = "CameraXController"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val lifecycleOwner = ServiceCameraLifecycleOwner()

    private val operationGeneration = AtomicLong(0L)
    private val bindGeneration = AtomicLong(0L)
    private val isReleased = AtomicBoolean(false)

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var activeCamera: Camera? = null

    @Volatile
    private var requestedLens: CameraLens = CameraLens.FRONT
    private var boundLens: CameraLens? = null
    private var isBound = false
    private var isDisplayListenerRegistered = false

    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                previewUseCase?.targetRotation = currentDisplayRotation()
            }
        }
    }

    fun startCamera(lens: CameraLens) {
        if (isReleased.get()) return
        requestedLens = lens
        val opGen = operationGeneration.incrementAndGet()
        mainHandler.post {
            if (isReleased.get() || opGen != operationGeneration.get()) return@post
            if (isBound && boundLens == lens && activeCamera != null) {
                lifecycleOwner.moveToResumed()
                return@post
            }
            lifecycleOwner.moveToResumed()
            if (!isDisplayListenerRegistered) {
                runCatching {
                    displayManager?.registerDisplayListener(displayListener, mainHandler)
                    isDisplayListenerRegistered = true
                }
            }
            val providerFuture = ProcessCameraProvider.getInstance(context)
            providerFuture.addListener({
                if (opGen != operationGeneration.get()) return@addListener
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    if (isBound && boundLens == requestedLens && activeCamera != null) {
                        return@addListener
                    }
                    bindInternal(provider, requestedLens, opGen)
                } catch (e: Exception) {
                    AppLogger.e(tag, "Falha ao obter ProcessCameraProvider", e)
                    onCameraError("Erro ao inicializar câmera: ${e.localizedMessage ?: "desconhecido"}")
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    fun switchLens(newLens: CameraLens) {
        requestedLens = newLens
        val opGen = operationGeneration.incrementAndGet()
        mainHandler.post {
            if (opGen != operationGeneration.get()) return@post
            val provider = cameraProvider
            if (provider == null) {
                startCamera(newLens)
                return@post
            }
            if (isBound && boundLens == newLens && activeCamera != null) return@post
            lifecycleOwner.moveToResumed()
            bindInternal(provider, newLens, opGen)
        }
    }

    fun setZoomRatio(ratio: Float) {
        mainHandler.post {
            val camera = activeCamera ?: return@post
            val zState = camera.cameraInfo.zoomState.value
            val minZ = zState?.minZoomRatio ?: 1f
            val maxZ = zState?.maxZoomRatio ?: 1f
            camera.cameraControl.setZoomRatio(ratio.coerceIn(minZ, maxZ))
        }
    }

    fun setTorchEnabled(enabled: Boolean) {
        mainHandler.post {
            val camera = activeCamera ?: return@post
            if (camera.cameraInfo.hasFlashUnit()) {
                camera.cameraControl.enableTorch(enabled)
            }
        }
    }

    private fun bindInternal(provider: ProcessCameraProvider, lens: CameraLens, opGen: Long) {
        val currentBindGen = bindGeneration.incrementAndGet()
        try {
            provider.unbindAll()
            activeCamera = null
            boundLens = null
            previewUseCase = null
            isBound = false
            glEngine.resetCameraForLensSwitch(lens, currentBindGen)

            if (opGen != operationGeneration.get()) return

            val selector = if (lens == CameraLens.FRONT) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            if (!provider.hasCamera(selector)) {
                val msg = "Câmera ${lens.label.lowercase()} não disponível neste dispositivo."
                AppLogger.w(tag, msg)
                onCameraError(msg)
                return
            }

            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .build()

            val targetRot = currentDisplayRotation()
            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .setTargetRotation(targetRot)
                .setMirrorMode(MirrorMode.MIRROR_MODE_OFF)
                .build()

            preview.setSurfaceProvider(cameraExecutor) { request ->
                if (currentBindGen != bindGeneration.get()) {
                    request.willNotProvideSurface()
                    return@setSurfaceProvider
                }
                if (!glEngine.ensureSurfacesReady(2000L)) {
                    AppLogger.w(tag, "Superfície GL da câmera ainda não pronta; recusando SurfaceRequest.")
                    request.willNotProvideSurface()
                    return@setSurfaceProvider
                }
                if (currentBindGen != bindGeneration.get()) {
                    request.willNotProvideSurface()
                    return@setSurfaceProvider
                }

                val resolution = request.resolution
                val cameraSt = glEngine.cameraSurfaceTexture
                val cameraSurf = glEngine.cameraSurface
                if (cameraSt == null || cameraSurf == null || !cameraSurf.isValid) {
                    request.willNotProvideSurface()
                    return@setSurfaceProvider
                }

                cameraSt.setDefaultBufferSize(resolution.width, resolution.height)
                var loggedFirstInfo = false
                request.setTransformationInfoListener(cameraExecutor) { info ->
                    if (isReleased.get() || currentBindGen != bindGeneration.get()) return@setTransformationInfoListener
                    val activeCrop = info.cropRect
                    val rawW = if (!activeCrop.isEmpty) activeCrop.width() else resolution.width
                    val rawH = if (!activeCrop.isEmpty) activeCrop.height() else resolution.height
                    val isRotated = info.rotationDegrees == 90 || info.rotationDegrees == 270
                    val orientedW = if (isRotated) rawH else rawW
                    val orientedH = if (isRotated) rawW else rawH
                    val targetDeg = surfaceRotationToDegrees(info.targetRotation)

                    if (!loggedFirstInfo) {
                        loggedFirstInfo = true
                        val sensorRot = runCatching { activeCamera?.cameraInfo?.sensorRotationDegrees }.getOrNull()
                        AppLogger.i(
                            tag,
                            "TransformInfo[$lens]: buf=${resolution.width}x${resolution.height}, crop=${rawW}x${rawH}, out=${orientedW}x${orientedH}, rotDeg=${info.rotationDegrees}, targetRot=${targetDeg}°, sensorRot=${sensorRot}°, hasCamXform=${info.hasCameraTransform()}, isMirroring=${info.isMirroring}"
                        )
                    }

                    glEngine.setCameraTransform(
                        generation = currentBindGen,
                        lens = lens,
                        rotationDegrees = info.rotationDegrees,
                        targetRotationDegrees = targetDeg,
                        hasCameraTransform = info.hasCameraTransform(),
                        isMirroring = info.isMirroring,
                        sourceWidth = orientedW,
                        sourceHeight = orientedH
                    )
                    onCameraResolutionChanged(orientedW, orientedH)
                }

                request.provideSurface(cameraSurf, cameraExecutor) { result ->
                    if (result.resultCode != androidx.camera.core.SurfaceRequest.Result.RESULT_SURFACE_USED_SUCCESSFULLY) {
                        AppLogger.w(tag, "CameraX surface result code: ${result.resultCode}")
                    }
                }
            }

            previewUseCase = preview
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview)
            activeCamera = camera
            boundLens = lens
            isBound = true

            val zState = camera.cameraInfo.zoomState.value
            val minZ = zState?.minZoomRatio ?: 1f
            val maxZ = zState?.maxZoomRatio ?: 1f
            val hasFlash = camera.cameraInfo.hasFlashUnit()
            onCameraFeaturesChanged(minZ, maxZ, hasFlash)

            AppLogger.i(tag, "Câmera ${lens.label} vinculada com sucesso (gen=$currentBindGen, zoom ${minZ}x..${maxZ}x, flash=$hasFlash).")
        } catch (e: Exception) {
            isBound = false
            activeCamera = null
            boundLens = null
            AppLogger.e(tag, "Erro ao vincular câmera ${lens.label}", e)
            onCameraError("Não foi possível abrir a câmera ${lens.label.lowercase()}: ${e.localizedMessage ?: "hardware ocupado"}")
        }
    }

    fun stopCamera() {
        operationGeneration.incrementAndGet()
        bindGeneration.incrementAndGet()
        mainHandler.post {
            if (isDisplayListenerRegistered) {
                runCatching { displayManager?.unregisterDisplayListener(displayListener) }
                isDisplayListenerRegistered = false
            }
            runCatching { cameraProvider?.unbindAll() }
            previewUseCase = null
            activeCamera = null
            boundLens = null
            isBound = false
            glEngine.resetCameraFrameFlag()
            lifecycleOwner.moveToStopped()
        }
    }

    fun release() {
        isReleased.set(true)
        operationGeneration.incrementAndGet()
        bindGeneration.incrementAndGet()
        mainHandler.post {
            if (isDisplayListenerRegistered) {
                runCatching { displayManager?.unregisterDisplayListener(displayListener) }
                isDisplayListenerRegistered = false
            }
            runCatching { cameraProvider?.unbindAll() }
            previewUseCase = null
            activeCamera = null
            boundLens = null
            isBound = false
            glEngine.resetCameraFrameFlag()
            lifecycleOwner.destroy()
        }
        cameraExecutor.shutdown()
    }

    private fun currentDisplayRotation(): Int {
        return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    }

    companion object {
        fun surfaceRotationToDegrees(rotation: Int): Int {
            return when (rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        }
    }
}
