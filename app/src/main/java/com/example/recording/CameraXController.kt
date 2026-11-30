package com.example.recording

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import androidx.camera.core.CameraSelector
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
    private val onCameraError: (String) -> Unit
) {
    private val tag = "CameraXController"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val lifecycleOwner = ServiceCameraLifecycleOwner()

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var activeLens: CameraLens = CameraLens.FRONT
    private var isBound = false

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
        activeLens = lens
        mainHandler.post {
            lifecycleOwner.moveToResumed()
            runCatching { displayManager?.registerDisplayListener(displayListener, mainHandler) }
            val providerFuture = ProcessCameraProvider.getInstance(context)
            providerFuture.addListener({
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    bindInternal(provider, activeLens)
                } catch (e: Exception) {
                    AppLogger.e(tag, "Falha ao obter ProcessCameraProvider", e)
                    onCameraError("Erro ao inicializar câmera: ${e.localizedMessage ?: "desconhecido"}")
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    fun switchLens(newLens: CameraLens) {
        activeLens = newLens
        mainHandler.post {
            val provider = cameraProvider ?: return@post
            if (isBound) {
                bindInternal(provider, newLens)
            }
        }
    }

    private fun bindInternal(provider: ProcessCameraProvider, lens: CameraLens) {
        try {
            provider.unbindAll()
            glEngine.resetCameraFrameFlag()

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

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .setTargetRotation(currentDisplayRotation())
                .build()

            preview.setSurfaceProvider(cameraExecutor) { request ->
                if (!glEngine.ensureSurfacesReady(2000L)) {
                    AppLogger.w(tag, "Superfície GL da câmera ainda não pronta; recusando SurfaceRequest.")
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
                request.setTransformationInfoListener(cameraExecutor) { info ->
                    glEngine.setCameraTransform(info.rotationDegrees, info.isMirroring)
                    if (info.rotationDegrees == 90 || info.rotationDegrees == 270) {
                        onCameraResolutionChanged(resolution.height, resolution.width)
                    } else {
                        onCameraResolutionChanged(resolution.width, resolution.height)
                    }
                }

                request.provideSurface(cameraSurf, cameraExecutor) { result ->
                    if (result.resultCode != androidx.camera.core.SurfaceRequest.Result.RESULT_SURFACE_USED_SUCCESSFULLY) {
                        AppLogger.w(tag, "CameraX surface result code: ${result.resultCode}")
                    }
                }
            }

            previewUseCase = preview
            provider.bindToLifecycle(lifecycleOwner, selector, preview)
            isBound = true
            AppLogger.i(tag, "Câmera ${lens.label} vinculada com sucesso.")
        } catch (e: Exception) {
            isBound = false
            AppLogger.e(tag, "Erro ao vincular câmera ${lens.label}", e)
            onCameraError("Não foi possível abrir a câmera ${lens.label.lowercase()}: ${e.localizedMessage ?: "hardware ocupado"}")
        }
    }

    fun stopCamera() {
        mainHandler.post {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            runCatching { cameraProvider?.unbindAll() }
            previewUseCase = null
            isBound = false
            glEngine.resetCameraFrameFlag()
            lifecycleOwner.moveToStopped()
        }
    }

    fun release() {
        stopCamera()
        mainHandler.post {
            lifecycleOwner.destroy()
        }
        cameraExecutor.shutdown()
    }

    private fun currentDisplayRotation(): Int {
        return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    }
}
