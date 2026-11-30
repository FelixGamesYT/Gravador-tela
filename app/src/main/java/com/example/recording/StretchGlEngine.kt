package com.example.recording

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.example.logging.AppLogger
import com.example.model.AspectRatioPreset
import com.example.model.CameraFramingMode
import com.example.model.CameraMirrorMode
import com.example.model.CaptureMode
import com.example.model.CompositionMode
import com.example.model.PipCorner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Non-blocking OpenGL ES 2.0 + EGL14 engine.
 * Intentionally stretches ANY source aspect ratio (vertical phone screen, vertical camera,
 * 4:3, split-screen, etc.) directly into a full 16:9 frame with ZERO letterboxing and ZERO cropping.
 */
class StretchGlEngine {

    private val tag = "StretchGlEngine"

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var dummySurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var currentPreviewSurfaceTexture: SurfaceTexture? = null
    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var previewWidth = 1280
    private var previewHeight = 720
    private var encoderWidth = 1920
    private var encoderHeight = 1080

    private var oesProgram = 0
    private var aPositionLoc = -1
    private var aTexCoordLoc = -1
    private var uPosMatrixLoc = -1
    private var uTexMatrixLoc = -1
    private var uTextureLoc = -1

    private var screenTexId = 0
    private var cameraTexId = 0

    @Volatile
    var screenSurfaceTexture: SurfaceTexture? = null
        private set
    @Volatile
    var screenSurface: Surface? = null
        private set

    @Volatile
    var cameraSurfaceTexture: SurfaceTexture? = null
        private set
    @Volatile
    var cameraSurface: Surface? = null
        private set

    @Volatile
    private var currentMode: CaptureMode = CaptureMode.SCREEN
    @Volatile
    private var isRecordingActive: Boolean = false
    @Volatile
    private var isPaused: Boolean = false
    @Volatile
    private var isAppCapturedVisible: Boolean = true
    @Volatile
    private var pipCorner: PipCorner = PipCorner.BOTTOM_RIGHT
    @Volatile
    private var pipSizePercent: Int = 28

    @Volatile
    private var cameraRotationDegrees: Int = 0
    @Volatile
    private var cameraMirroring: Boolean = false
    @Volatile
    private var cameraSourceWidth: Int = 0
    @Volatile
    private var cameraSourceHeight: Int = 0
    @Volatile
    private var cameraFramingMode: CameraFramingMode = CameraFramingMode.STRETCH_FILL
    @Volatile
    private var cameraMirrorMode: CameraMirrorMode = CameraMirrorMode.AUTO

    @Volatile
    private var compositionMode: CompositionMode = CompositionMode.STRETCH
    @Volatile
    private var aspectPreset: AspectRatioPreset = AspectRatioPreset.R_16_9
    @Volatile
    private var customWidth: Int = 1920
    @Volatile
    private var customHeight: Int = 1080
    @Volatile
    private var cropOffsetX: Float = 0f
    @Volatile
    private var cropOffsetY: Float = 0f
    @Volatile
    private var cropZoom: Float = 1f

    @Volatile
    private var hasScreenFrame: Boolean = false
    @Volatile
    private var hasCameraFrame: Boolean = false
    @Volatile
    private var screenSourceWidth: Int = 1920
    @Volatile
    private var screenSourceHeight: Int = 1080

    private var recordingStartNs: Long = 0L
    private var totalPausedNs: Long = 0L
    private var pauseStartNs: Long = 0L
    private var targetFps: Int = 30
    private var lastEncodedPtsNs: Long = -1L
    private var lastWallEncodeNs: Long = 0L

    private val screenStMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val cameraStMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val workPosMatrix = FloatArray(16)
    private val workTexMatrix = FloatArray(16)
    private val workUserMatrix = FloatArray(16)
    private val workCropMatrix = FloatArray(16)
    private val workCombinedMatrix = FloatArray(16)

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 0f,
                     1f, -1f, 1f, 0f,
                    -1f,  1f, 0f, 1f,
                     1f,  1f, 1f, 1f
                )
            )
            position(0)
        }

    private var heartbeatRunnable: Runnable? = null

    /**
     * Starts the GL thread without blocking the calling thread (zero ANR risk).
     * Subsequent operations posted to glHandler execute strictly in FIFO order after init.
     */
    fun start() {
        if (glThread != null) return
        val thread = HandlerThread("StretchGlThread").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            try {
                initEgl()
                initShaders()
                initExternalTextures()
                AppLogger.i(tag, "Pipeline OpenGL ES / EGL14 inicializado.")
            } catch (e: Throwable) {
                AppLogger.e(tag, "Falha ao inicializar OpenGL ES / EGL14", e)
            }
        }
    }

    fun ensureSurfacesReady(timeoutMs: Long = 2500L): Boolean {
        val handler = glHandler ?: return false
        if (screenSurface != null && cameraSurface != null) return true
        val latch = CountDownLatch(1)
        handler.post { latch.countDown() }
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS) &&
            screenSurface != null && cameraSurface != null
    }

    fun setMode(mode: CaptureMode) {
        currentMode = mode
        glHandler?.post { renderPreviewOnly() }
    }

    fun setPipConfig(corner: PipCorner, sizePercent: Int) {
        pipCorner = corner
        pipSizePercent = sizePercent.coerceIn(20, 42)
        glHandler?.post { renderPreviewOnly() }
    }

    fun setAppCapturedVisible(visible: Boolean) {
        isAppCapturedVisible = visible
    }

    fun setCameraTransform(rotationDegrees: Int, isMirroring: Boolean, sourceWidth: Int, sourceHeight: Int) {
        cameraRotationDegrees = rotationDegrees
        cameraMirroring = isMirroring
        cameraSourceWidth = sourceWidth
        cameraSourceHeight = sourceHeight
        glHandler?.post { renderPreviewOnly() }
    }

    fun setCameraFramingMode(mode: CameraFramingMode) {
        cameraFramingMode = mode
        glHandler?.post { renderPreviewOnly() }
    }

    fun setCameraMirrorMode(mode: CameraMirrorMode) {
        cameraMirrorMode = mode
        glHandler?.post { renderPreviewOnly() }
    }

    fun configureScreenInputSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        screenSourceWidth = width
        screenSourceHeight = height
        glHandler?.post {
            runCatching { screenSurfaceTexture?.setDefaultBufferSize(width, height) }
        }
    }

    fun setCompositionConfig(
        mode: CompositionMode,
        preset: AspectRatioPreset,
        custW: Int,
        custH: Int,
        offsetX: Float,
        offsetY: Float,
        zoom: Float
    ) {
        compositionMode = mode
        aspectPreset = preset
        customWidth = custW
        customHeight = custH
        cropOffsetX = offsetX
        cropOffsetY = offsetY
        cropZoom = zoom.coerceIn(1f, 3f)
        glHandler?.post { renderPreviewOnly() }
    }

    private fun buildCompositionMatrix(outMatrix: FloatArray, srcW: Int, srcH: Int, targetW: Int, targetH: Int) {
        Matrix.setIdentityM(outMatrix, 0)
        if (compositionMode == CompositionMode.STRETCH) {
            return
        }

        val targetAspect = when (aspectPreset) {
            AspectRatioPreset.ORIGINAL -> if (srcH > 0) srcW.toFloat() / srcH.toFloat() else (16f / 9f)
            AspectRatioPreset.CUSTOM -> if (customHeight > 0) customWidth.toFloat() / customHeight.toFloat() else (16f / 9f)
            else -> aspectPreset.targetAspect()
        }

        val srcAspect = if (srcH > 0) srcW.toFloat() / srcH.toFloat() else (16f / 9f)
        val effectiveMode = if (compositionMode == CompositionMode.AUTO) {
            if (kotlin.math.abs(srcAspect - targetAspect) > 0.08f) CompositionMode.CROP else CompositionMode.STRETCH
        } else {
            compositionMode
        }

        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) return

        when (effectiveMode) {
            CompositionMode.PRESERVE -> {
                var scaleX = 1f
                var scaleY = 1f
                val vpAspect = targetW.toFloat() / targetH.toFloat()
                if (srcAspect > vpAspect * 1.01f) {
                    scaleY = vpAspect / srcAspect
                } else if (srcAspect < vpAspect * 0.99f) {
                    scaleX = srcAspect / vpAspect
                }
                Matrix.scaleM(outMatrix, 0, scaleX, scaleY, 1f)
            }
            CompositionMode.CROP -> {
                val vpAspect = targetW.toFloat() / targetH.toFloat()
                var scaleX = 1f
                var scaleY = 1f
                if (srcAspect > vpAspect) {
                    scaleX = vpAspect / srcAspect
                } else {
                    scaleY = srcAspect / vpAspect
                }
                scaleX *= cropZoom
                scaleY *= cropZoom
                Matrix.translateM(outMatrix, 0, cropOffsetX, cropOffsetY, 0f)
                Matrix.scaleM(outMatrix, 0, scaleX, scaleY, 1f)
            }
            else -> {}
        }
    }

    fun attachPreviewSurface(surfaceTexture: SurfaceTexture?, width: Int, height: Int) {
        glHandler?.post {
            destroyPreviewEglSurface()
            currentPreviewSurfaceTexture = surfaceTexture
            if (surfaceTexture != null && eglDisplay != EGL14.EGL_NO_DISPLAY && eglConfig != null) {
                previewWidth = width.coerceAtLeast(16)
                previewHeight = height.coerceAtLeast(16)
                val attrs = intArrayOf(EGL14.EGL_NONE)
                previewEglSurface = runCatching {
                    EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surfaceTexture, attrs, 0)
                }.getOrDefault(EGL14.EGL_NO_SURFACE)
                renderPreviewOnly()
            }
        }
    }

    /**
     * Releases preview EGLSurface first and then releases the TextureView's SurfaceTexture
     * on the GL thread to prevent SurfaceFlinger/BufferQueue stalls on the Main Thread.
     */
    fun detachPreviewSurface(surfaceTextureToRelease: SurfaceTexture?) {
        glHandler?.post {
            if (surfaceTextureToRelease == null || surfaceTextureToRelease === currentPreviewSurfaceTexture) {
                destroyPreviewEglSurface()
                currentPreviewSurfaceTexture = null
            }
            runCatching { surfaceTextureToRelease?.release() }
        }
    }

    fun updatePreviewSize(width: Int, height: Int) {
        glHandler?.post {
            previewWidth = width.coerceAtLeast(16)
            previewHeight = height.coerceAtLeast(16)
            renderPreviewOnly()
        }
    }

    fun startEncoderSurface(encoderInputSurface: Surface, width: Int, height: Int, fps: Int) {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            try {
                destroyEncoderEglSurface()
                encoderWidth = width
                encoderHeight = height
                targetFps = fps.coerceIn(15, 60)
                isRecordingActive = true
                isPaused = false
                recordingStartNs = System.nanoTime()
                totalPausedNs = 0L
                pauseStartNs = 0L
                lastEncodedPtsNs = -1L
                lastWallEncodeNs = 0L

                val attrs = intArrayOf(EGL14.EGL_NONE)
                encoderEglSurface = EGL14.eglCreateWindowSurface(
                    eglDisplay,
                    eglConfig,
                    encoderInputSurface,
                    attrs,
                    0
                )
                scheduleHeartbeat()
                renderAllOutputs(allowEncoderThrottle = false)
            } catch (e: Throwable) {
                AppLogger.e(tag, "Erro ao conectar superfície do encoder no EGL", e)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    fun setPaused(paused: Boolean) {
        glHandler?.post {
            if (isPaused == paused) return@post
            val now = System.nanoTime()
            if (paused) {
                pauseStartNs = now
            } else if (pauseStartNs > 0L) {
                totalPausedNs += (now - pauseStartNs)
                pauseStartNs = 0L
            }
            isPaused = paused
        }
    }

    fun stopEncoderSurface() {
        val handler = glHandler ?: return
        isRecordingActive = false
        isPaused = false
        val latch = CountDownLatch(1)
        handler.post {
            heartbeatRunnable?.let { handler.removeCallbacks(it) }
            heartbeatRunnable = null
            destroyEncoderEglSurface()
            latch.countDown()
        }
        latch.await(1200, TimeUnit.MILLISECONDS)
    }

    fun resetScreenFrameFlag() {
        hasScreenFrame = false
    }

    fun resetCameraFrameFlag() {
        hasCameraFrame = false
    }

    fun release() {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            isRecordingActive = false
            heartbeatRunnable?.let { handler.removeCallbacks(it) }
            heartbeatRunnable = null
            destroyPreviewEglSurface()
            destroyEncoderEglSurface()
            runCatching { screenSurface?.release() }
            runCatching { screenSurfaceTexture?.release() }
            runCatching { cameraSurface?.release() }
            runCatching { cameraSurfaceTexture?.release() }
            screenSurface = null
            screenSurfaceTexture = null
            cameraSurface = null
            cameraSurfaceTexture = null
            if (oesProgram != 0) {
                GLES20.glDeleteProgram(oesProgram)
                oesProgram = 0
            }
            if (screenTexId != 0 || cameraTexId != 0) {
                GLES20.glDeleteTextures(2, intArrayOf(screenTexId, cameraTexId), 0)
                screenTexId = 0
                cameraTexId = 0
            }
            destroyEgl()
            latch.countDown()
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
        glThread?.quitSafely()
        glThread = null
        glHandler = null
    }

    private fun scheduleHeartbeat() {
        val handler = glHandler ?: return
        heartbeatRunnable?.let { handler.removeCallbacks(it) }
        val intervalMs = (1000L / targetFps.coerceAtLeast(15)).coerceAtLeast(16L)
        val stallThresholdNs = intervalMs * 1_300_000L
        val runnable = object : Runnable {
            override fun run() {
                if (!isRecordingActive) return
                if (!isPaused) {
                    val now = System.nanoTime()
                    if (now - lastWallEncodeNs >= stallThresholdNs) {
                        renderEncoderOnly(allowThrottle = false)
                    }
                }
                handler.postDelayed(this, intervalMs)
            }
        }
        heartbeatRunnable = runnable
        handler.postDelayed(runnable, intervalMs)
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            throw RuntimeException("Falha ao inicializar EGL14")
        }

        val eglRecordableAndroid = 0x3142
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            eglRecordableAndroid, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            throw RuntimeException("Nenhuma configuração EGL14 compatível encontrada")
        }
        eglConfig = configs[0]

        val ctxAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            throw RuntimeException("Falha ao criar EGLContext")
        }

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        dummySurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufferAttribs, 0)
        EGL14.eglMakeCurrent(eglDisplay, dummySurface, dummySurface, eglContext)
    }

    private fun initShaders() {
        val vsCode = """
            uniform mat4 uPosMatrix;
            uniform mat4 uTexMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uPosMatrix * aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """.trimIndent()

        val fsCode = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """.trimIndent()

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsCode)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsCode)
        oesProgram = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        aPositionLoc = GLES20.glGetAttribLocation(oesProgram, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(oesProgram, "aTexCoord")
        uPosMatrixLoc = GLES20.glGetUniformLocation(oesProgram, "uPosMatrix")
        uTexMatrixLoc = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix")
        uTextureLoc = GLES20.glGetUniformLocation(oesProgram, "sTexture")
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Erro ao compilar shader GL: $log")
        }
        return shader
    }

    private fun initExternalTextures() {
        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        screenTexId = textures[0]
        cameraTexId = textures[1]

        for (texId in textures) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        val handler = glHandler
        screenSurfaceTexture = SurfaceTexture(screenTexId).apply {
            setOnFrameAvailableListener({ st ->
                runCatching {
                    st.updateTexImage()
                    st.getTransformMatrix(screenStMatrix)
                    hasScreenFrame = true
                    renderAllOutputs(allowEncoderThrottle = true)
                }
            }, handler)
        }
        screenSurface = Surface(screenSurfaceTexture)

        cameraSurfaceTexture = SurfaceTexture(cameraTexId).apply {
            setOnFrameAvailableListener({ st ->
                runCatching {
                    st.updateTexImage()
                    st.getTransformMatrix(cameraStMatrix)
                    hasCameraFrame = true
                    renderAllOutputs(allowEncoderThrottle = true)
                }
            }, handler)
        }
        cameraSurface = Surface(cameraSurfaceTexture)
    }

    private fun renderAllOutputs(allowEncoderThrottle: Boolean) {
        renderPreviewOnly()
        if (isRecordingActive && !isPaused) {
            renderEncoderOnly(allowThrottle = allowEncoderThrottle)
        }
    }

    private fun renderPreviewOnly() {
        if (previewEglSurface == EGL14.EGL_NO_SURFACE || eglDisplay == EGL14.EGL_NO_DISPLAY) return
        if (!EGL14.eglMakeCurrent(eglDisplay, previewEglSurface, previewEglSurface, eglContext)) return
        drawScene(previewWidth, previewHeight, isForPreview = true)
        EGL14.eglSwapBuffers(eglDisplay, previewEglSurface)
        makeDummyCurrent()
    }

    private fun renderEncoderOnly(allowThrottle: Boolean) {
        if (!isRecordingActive || isPaused || encoderEglSurface == EGL14.EGL_NO_SURFACE) return

        val nowNs = System.nanoTime()
        if (allowThrottle && lastWallEncodeNs > 0L) {
            val minStepNs = (850_000_000L / targetFps.coerceAtLeast(15))
            if (nowNs - lastWallEncodeNs < minStepNs) return
        }

        if (!EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)) return

        var ptsNs = (nowNs - recordingStartNs - totalPausedNs).coerceAtLeast(0L)
        if (ptsNs <= lastEncodedPtsNs) {
            ptsNs = lastEncodedPtsNs + 1_000_000L
        }
        lastEncodedPtsNs = ptsNs
        lastWallEncodeNs = nowNs

        drawScene(encoderWidth, encoderHeight, isForPreview = false)
        EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderEglSurface, ptsNs)
        EGL14.eglSwapBuffers(eglDisplay, encoderEglSurface)
        makeDummyCurrent()
    }

    private fun drawScene(viewportWidth: Int, viewportHeight: Int, isForPreview: Boolean) {
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        when (currentMode) {
            CaptureMode.SCREEN -> {
                if (hasScreenFrame && !isForPreview) {
                    buildCompositionMatrix(workPosMatrix, screenSourceWidth, screenSourceHeight, viewportWidth, viewportHeight)
                    drawTexturedQuad(screenTexId, workPosMatrix, screenStMatrix)
                }
            }
            CaptureMode.CAMERA -> {
                if (hasCameraFrame) {
                    buildCompositionMatrix(workPosMatrix, cameraSourceWidth, cameraSourceHeight, viewportWidth, viewportHeight)
                    buildCameraTexMatrix(workTexMatrix, viewportWidth, viewportHeight)
                    drawTexturedQuad(cameraTexId, workPosMatrix, workTexMatrix)
                }
            }
            CaptureMode.SCREEN_AND_CAMERA -> {
                // Avoid VirtualDisplay -> TextureView infinite feedback loop in preview while app is visible
                if (isForPreview) {
                    if (hasCameraFrame) {
                        buildCompositionMatrix(workPosMatrix, cameraSourceWidth, cameraSourceHeight, viewportWidth, viewportHeight)
                        buildCameraTexMatrix(workTexMatrix, viewportWidth, viewportHeight)
                        drawTexturedQuad(cameraTexId, workPosMatrix, workTexMatrix)
                    }
                } else {
                    if (hasScreenFrame) {
                        buildCompositionMatrix(workPosMatrix, screenSourceWidth, screenSourceHeight, viewportWidth, viewportHeight)
                        drawTexturedQuad(screenTexId, workPosMatrix, screenStMatrix)
                    }
                    if (hasCameraFrame) {
                        val pipW = ((pipSizePercent / 100f) * viewportWidth).toInt().coerceAtLeast(16)
                        val pipH = ((pipSizePercent / 100f) * viewportHeight).toInt().coerceAtLeast(16)
                        buildCameraTexMatrix(workTexMatrix, pipW, pipH)
                        drawPipQuad(cameraTexId, workTexMatrix, viewportWidth, viewportHeight)
                    }
                }
            }
        }
    }

    private fun drawFullQuad(texId: Int, texMatrix: FloatArray) {
        drawTexturedQuad(texId, identityMatrix, texMatrix)
    }

    private fun drawPipQuad(texId: Int, texMatrix: FloatArray, vpWidth: Int, vpHeight: Int) {
        val scale = pipSizePercent / 100f
        val marginX = 0.045f
        val marginY = 0.06f

        val halfW = scale
        val halfH = scale

        val centerX = when (pipCorner) {
            PipCorner.BOTTOM_RIGHT, PipCorner.TOP_RIGHT -> 1f - marginX - halfW
            PipCorner.BOTTOM_LEFT, PipCorner.TOP_LEFT -> -1f + marginX + halfW
        }
        val centerY = when (pipCorner) {
            PipCorner.BOTTOM_RIGHT, PipCorner.BOTTOM_LEFT -> -1f + marginY + halfH
            PipCorner.TOP_RIGHT, PipCorner.TOP_LEFT -> 1f - marginY - halfH
        }

        val pxLeft = (((centerX - halfW + 1f) * 0.5f) * vpWidth).toInt()
        val pxBottom = (((centerY - halfH + 1f) * 0.5f) * vpHeight).toInt()
        val pxW = (halfW * vpWidth).toInt()
        val pxH = (halfH * vpHeight).toInt()
        val border = (vpHeight / 240).coerceIn(2, 5)

        val sLeft = (pxLeft - border).coerceIn(0, vpWidth)
        val sBottom = (pxBottom - border).coerceIn(0, vpHeight)
        val sWidth = (pxW + border * 2).coerceIn(0, vpWidth - sLeft)
        val sHeight = (pxH + border * 2).coerceIn(0, vpHeight - sBottom)

        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(sLeft, sBottom, sWidth, sHeight)
        GLES20.glClearColor(1.0f, 0.23f, 0.305f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)

        Matrix.setIdentityM(workPosMatrix, 0)
        Matrix.translateM(workPosMatrix, 0, centerX, centerY, 0f)
        Matrix.scaleM(workPosMatrix, 0, halfW, halfH, 1f)

        drawTexturedQuad(texId, workPosMatrix, texMatrix)
    }

    private fun drawTexturedQuad(texId: Int, posMatrix: FloatArray, texMatrix: FloatArray) {
        GLES20.glUseProgram(oesProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniform1i(uTextureLoc, 0)

        GLES20.glUniformMatrix4fv(uPosMatrixLoc, 1, false, posMatrix, 0)
        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)

        quadVertices.position(0)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(aPositionLoc)

        quadVertices.position(2)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTexCoordLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun buildCameraTexMatrix(outMatrix: FloatArray, targetWidth: Int, targetHeight: Int) {
        val effectiveMirror = when (cameraMirrorMode) {
            CameraMirrorMode.AUTO -> cameraMirroring
            CameraMirrorMode.MIRRORED -> true
            CameraMirrorMode.NORMAL -> false
        }

        Matrix.setIdentityM(workCropMatrix, 0)
        if (cameraFramingMode == CameraFramingMode.PRESERVE_ASPECT &&
            cameraSourceWidth > 0 && cameraSourceHeight > 0 &&
            targetWidth > 0 && targetHeight > 0
        ) {
            val camAspect = cameraSourceWidth.toFloat() / cameraSourceHeight.toFloat()
            val vpAspect = targetWidth.toFloat() / targetHeight.toFloat()
            if (vpAspect > camAspect * 1.01f) {
                val scaleV = (camAspect / vpAspect).coerceIn(0.1f, 1f)
                Matrix.translateM(workCropMatrix, 0, 0f, 0.5f * (1f - scaleV), 0f)
                Matrix.scaleM(workCropMatrix, 0, 1f, scaleV, 1f)
            } else if (camAspect > vpAspect * 1.01f) {
                val scaleU = (vpAspect / camAspect).coerceIn(0.1f, 1f)
                Matrix.translateM(workCropMatrix, 0, 0.5f * (1f - scaleU), 0f, 0f)
                Matrix.scaleM(workCropMatrix, 0, scaleU, 1f, 1f)
            }
        }

        Matrix.setIdentityM(workUserMatrix, 0)
        Matrix.translateM(workUserMatrix, 0, 0.5f, 0.5f, 0f)
        if (cameraRotationDegrees != 0) {
            Matrix.rotateM(workUserMatrix, 0, cameraRotationDegrees.toFloat(), 0f, 0f, 1f)
        }
        if (effectiveMirror) {
            Matrix.scaleM(workUserMatrix, 0, -1f, 1f, 1f)
        }
        Matrix.translateM(workUserMatrix, 0, -0.5f, -0.5f, 0f)

        Matrix.multiplyMM(workCombinedMatrix, 0, workUserMatrix, 0, workCropMatrix, 0)
        Matrix.multiplyMM(outMatrix, 0, cameraStMatrix, 0, workCombinedMatrix, 0)
    }

    private fun makeDummyCurrent() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && dummySurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, dummySurface, dummySurface, eglContext)
        }
    }

    private fun destroyPreviewEglSurface() {
        if (previewEglSurface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            makeDummyCurrent()
            EGL14.eglDestroySurface(eglDisplay, previewEglSurface)
            previewEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun destroyEncoderEglSurface() {
        if (encoderEglSurface != EGL14.EGL_NO_SURFACE && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            makeDummyCurrent()
            EGL14.eglDestroySurface(eglDisplay, encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun destroyEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (dummySurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, dummySurface)
                dummySurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }
}
