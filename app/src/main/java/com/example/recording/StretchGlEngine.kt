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
import com.example.model.CameraLens
import com.example.model.CaptureMode
import com.example.model.CompositionMath
import com.example.model.CompositionMode
import com.example.model.PipCorner
import com.example.model.PipRectLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Non-blocking OpenGL ES 2.0 + EGL14 engine.
 * Preserves StretchCast's classic full-frame STRETCH mode while supporting ORIGINAL,
 * CROP (with pan/zoom), PRESERVE (black bars), and AUTO across preview and H.264 export.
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

    private var solidProgram = 0
    private var sPositionLoc = -1
    private var sPosMatrixLoc = -1
    private var sColorLoc = -1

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
    private var isSelfViewPipWindow: Boolean = false
    @Volatile
    private var isAppCapturedVisible: Boolean = true
    @Volatile
    private var pipCorner: PipCorner = PipCorner.BOTTOM_RIGHT
    @Volatile
    private var pipSizePercent: Int = 28

    @Volatile
    private var activeCameraLens: CameraLens = CameraLens.FRONT
    @Volatile
    private var cameraGeneration: Long = 0L
    @Volatile
    private var cameraTransformGeneration: Long = -1L
    @Volatile
    private var cameraRotationDegrees: Int = 0
    @Volatile
    private var cameraTargetRotationDegrees: Int = 0
    @Volatile
    private var cameraHasTransform: Boolean = true
    @Volatile
    private var cameraHalMirroring: Boolean = false
    @Volatile
    private var cameraManualRotation: Int = 0
    @Volatile
    private var cameraSourceWidth: Int = 0
    @Volatile
    private var cameraSourceHeight: Int = 0
    @Volatile
    private var cameraFramingMode: CameraFramingMode = CameraFramingMode.PRESERVE_ASPECT
    private var loggedCameraMatrixGen: Long = -1L

    @Volatile
    private var frontPreviewMirrored: Boolean = true
    @Volatile
    private var frontRecordingMirrored: Boolean = false
    @Volatile
    private var backPreviewMirrored: Boolean = false
    @Volatile
    private var backRecordingMirrored: Boolean = false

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

    @Volatile
    private var sessionClock: RecordingSessionClock = RecordingSessionClock()
    private var targetFps: Int = 30
    private var lastEncodedPtsNs: Long = -1L
    private var lastWallEncodeNs: Long = 0L

    private val screenStMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val cameraStMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val workPosMatrix = FloatArray(16)
    private val workBorderMatrix = FloatArray(16)
    private val workTexMatrix = FloatArray(16)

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

    fun setSelfViewPipWindow(isPipWindow: Boolean) {
        if (isSelfViewPipWindow != isPipWindow) {
            isSelfViewPipWindow = isPipWindow
            glHandler?.post { renderPreviewOnly() }
        }
    }

    fun setPipConfig(corner: PipCorner, sizePercent: Int) {
        pipCorner = corner
        pipSizePercent = sizePercent.coerceIn(20, 42)
        glHandler?.post { renderPreviewOnly() }
    }

    fun setAppCapturedVisible(visible: Boolean) {
        isAppCapturedVisible = visible
    }

    fun resetCameraForLensSwitch(newLens: CameraLens, generation: Long) {
        activeCameraLens = newLens
        cameraGeneration = generation
        hasCameraFrame = false
        glHandler?.post { renderPreviewOnly() }
    }

    fun setCameraTransform(
        generation: Long,
        lens: CameraLens,
        rotationDegrees: Int,
        targetRotationDegrees: Int,
        hasCameraTransform: Boolean,
        isMirroring: Boolean,
        sourceWidth: Int,
        sourceHeight: Int
    ) {
        if (generation < cameraGeneration) return
        activeCameraLens = lens
        cameraTransformGeneration = generation
        cameraRotationDegrees = rotationDegrees
        cameraTargetRotationDegrees = targetRotationDegrees
        cameraHasTransform = hasCameraTransform
        cameraHalMirroring = isMirroring
        cameraSourceWidth = sourceWidth
        cameraSourceHeight = sourceHeight
        glHandler?.post { renderPreviewOnly() }
    }

    fun setCameraFramingMode(mode: CameraFramingMode) {
        cameraFramingMode = mode
        glHandler?.post { renderPreviewOnly() }
    }

    fun setCameraMirrorSettings(
        frontPreview: Boolean,
        frontRecording: Boolean,
        backPreview: Boolean,
        backRecording: Boolean,
        manualRotation: Int
    ) {
        frontPreviewMirrored = frontPreview
        frontRecordingMirrored = frontRecording
        backPreviewMirrored = backPreview
        backRecordingMirrored = backRecording
        cameraManualRotation = CompositionMath.normalizeDegrees(manualRotation)
        glHandler?.post { renderPreviewOnly() }
    }

    fun configureScreenInputSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        screenSourceWidth = width
        screenSourceHeight = height
        glHandler?.post {
            runCatching { screenSurfaceTexture?.setDefaultBufferSize(width, height) }
            renderPreviewOnly()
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
        cropOffsetX = offsetX.coerceIn(-1f, 1f)
        cropOffsetY = offsetY.coerceIn(-1f, 1f)
        cropZoom = zoom.coerceIn(1f, 3f)
        glHandler?.post { renderPreviewOnly() }
    }

    private fun buildCompositionMatrix(
        outMatrix: FloatArray,
        srcW: Int,
        srcH: Int,
        targetW: Int,
        targetH: Int,
        modeOverride: CompositionMode? = null
    ) {
        Matrix.setIdentityM(outMatrix, 0)
        val xform = CompositionMath.computeTransform(
            mode = modeOverride ?: compositionMode,
            srcW = srcW,
            srcH = srcH,
            targetW = targetW,
            targetH = targetH,
            cropOffsetX = cropOffsetX,
            cropOffsetY = cropOffsetY,
            cropZoom = cropZoom
        )
        Matrix.translateM(outMatrix, 0, xform.translateX, xform.translateY, 0f)
        Matrix.scaleM(outMatrix, 0, xform.scaleX, xform.scaleY, 1f)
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

    fun startEncoderSurface(
        encoderInputSurface: Surface,
        width: Int,
        height: Int,
        fps: Int,
        clock: RecordingSessionClock
    ) {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            try {
                destroyEncoderEglSurface()
                encoderWidth = width
                encoderHeight = height
                targetFps = fps.coerceIn(15, 60)
                sessionClock = clock
                isRecordingActive = true
                isPaused = false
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
            if (solidProgram != 0) {
                GLES20.glDeleteProgram(solidProgram)
                solidProgram = 0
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
        val stallThresholdNs = intervalMs * 1_250_000L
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
        val primaryAttribs = intArrayOf(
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
        var ok = EGL14.eglChooseConfig(eglDisplay, primaryAttribs, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0
        if (!ok) {
            val fallbackAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
            ok = EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0
        }
        if (!ok || configs[0] == null) {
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

        val solidVsCode = """
            uniform mat4 uPosMatrix;
            attribute vec4 aPosition;
            void main() {
                gl_Position = uPosMatrix * aPosition;
            }
        """.trimIndent()
        val solidFsCode = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """.trimIndent()
        val sVs = compileShader(GLES20.GL_VERTEX_SHADER, solidVsCode)
        val sFs = compileShader(GLES20.GL_FRAGMENT_SHADER, solidFsCode)
        solidProgram = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, sVs)
            GLES20.glAttachShader(prog, sFs)
            GLES20.glLinkProgram(prog)
        }
        GLES20.glDeleteShader(sVs)
        GLES20.glDeleteShader(sFs)
        sPositionLoc = GLES20.glGetAttribLocation(solidProgram, "aPosition")
        sPosMatrixLoc = GLES20.glGetUniformLocation(solidProgram, "uPosMatrix")
        sColorLoc = GLES20.glGetUniformLocation(solidProgram, "uColor")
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
                    // Wait until TransformationInfo for the current camera bind generation has arrived
                    if (cameraTransformGeneration >= cameraGeneration) {
                        hasCameraFrame = true
                    }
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

        var ptsNs = sessionClock.mediaTimeNs(nowNs)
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

        val manualSwaps = cameraManualRotation == 90 || cameraManualRotation == 270
        val effCamW = if (manualSwaps) cameraSourceHeight else cameraSourceWidth
        val effCamH = if (manualSwaps) cameraSourceWidth else cameraSourceHeight

        when (currentMode) {
            CaptureMode.SCREEN -> {
                if (!isForPreview && hasScreenFrame) {
                    buildCompositionMatrix(workPosMatrix, screenSourceWidth, screenSourceHeight, viewportWidth, viewportHeight)
                    drawTexturedQuad(screenTexId, workPosMatrix, screenStMatrix)
                } else if (isForPreview) {
                    drawSafeScreenCanvas(viewportWidth, viewportHeight)
                }
            }
            CaptureMode.CAMERA -> {
                if (hasCameraFrame) {
                    buildCompositionMatrix(workPosMatrix, effCamW, effCamH, viewportWidth, viewportHeight)
                    buildCameraTexMatrix(
                        outMatrix = workTexMatrix,
                        targetWidth = viewportWidth,
                        targetHeight = viewportHeight,
                        isForPreview = isForPreview,
                        applyFramingCrop = false
                    )
                    drawTexturedQuad(cameraTexId, workPosMatrix, workTexMatrix)
                }
            }
            CaptureMode.SCREEN_AND_CAMERA -> {
                if (isForPreview && isSelfViewPipWindow) {
                    // Floating mini self-view PiP window keeps proportional framing cleanly
                    if (hasCameraFrame) {
                        buildCompositionMatrix(
                            workPosMatrix,
                            effCamW,
                            effCamH,
                            viewportWidth,
                            viewportHeight,
                            modeOverride = CompositionMode.PRESERVE
                        )
                        buildCameraTexMatrix(
                            outMatrix = workTexMatrix,
                            targetWidth = viewportWidth,
                            targetHeight = viewportHeight,
                            isForPreview = true,
                            applyFramingCrop = false
                        )
                        drawTexturedQuad(cameraTexId, workPosMatrix, workTexMatrix)
                    }
                } else {
                    if (isForPreview) {
                        // Safe non-recursive Screen + PiP Camera preview matching exact export geometry
                        drawSafeScreenCanvas(viewportWidth, viewportHeight)
                    } else if (hasScreenFrame) {
                        buildCompositionMatrix(workPosMatrix, screenSourceWidth, screenSourceHeight, viewportWidth, viewportHeight)
                        drawTexturedQuad(screenTexId, workPosMatrix, screenStMatrix)
                    }
                    if (hasCameraFrame) {
                        val pipLayout = CompositionMath.computePipLayout(
                            vpWidth = viewportWidth,
                            vpHeight = viewportHeight,
                            camWidth = effCamW,
                            camHeight = effCamH,
                            corner = pipCorner,
                            sizePercent = pipSizePercent,
                            framingMode = cameraFramingMode
                        )
                        buildCameraTexMatrix(
                            outMatrix = workTexMatrix,
                            targetWidth = pipLayout.pxWidth,
                            targetHeight = pipLayout.pxHeight,
                            isForPreview = isForPreview,
                            applyFramingCrop = true
                        )
                        drawPipQuad(cameraTexId, workTexMatrix, viewportWidth, viewportHeight, pipLayout)
                    }
                }
            }
        }
    }

    /**
     * Renders a non-recursive safe studio screen representation in GL preview using the exact
     * same CompositionMath transform as the encoded screen surface, so black bars, crop, or stretch
     * match the exported MP4 1:1 without capturing the app's own TextureView in a feedback loop.
     */
    private fun drawSafeScreenCanvas(viewportWidth: Int, viewportHeight: Int) {
        buildCompositionMatrix(workPosMatrix, screenSourceWidth, screenSourceHeight, viewportWidth, viewportHeight)
        // Hairline studio frame border
        Matrix.scaleM(workBorderMatrix, 0, workPosMatrix, 0, 1.0f, 1.0f, 1f)
        drawSolidQuad(workBorderMatrix, 0.09f, 0.16f, 0.24f, 1.0f)

        // Deep studio monitor canvas
        Matrix.scaleM(workBorderMatrix, 0, workPosMatrix, 0, 0.992f, 0.986f, 1f)
        drawSolidQuad(workBorderMatrix, 0.055f, 0.070f, 0.105f, 1.0f)

        // Subtle broadcast rule-of-thirds guide lines inside screen canvas
        val lineThicknessX = (2.0f / viewportWidth.coerceAtLeast(64)).coerceIn(0.002f, 0.01f)
        val lineThicknessY = (2.0f / viewportHeight.coerceAtLeast(64)).coerceIn(0.002f, 0.01f)
        val thirds = floatArrayOf(-0.333f, 0.333f)
        for (pos in thirds) {
            // Vertical guide
            Matrix.translateM(workBorderMatrix, 0, workPosMatrix, 0, pos, 0f, 0f)
            Matrix.scaleM(workBorderMatrix, 0, lineThicknessX, 0.986f, 1f)
            drawSolidQuad(workBorderMatrix, 0.11f, 0.16f, 0.23f, 1.0f)

            // Horizontal guide
            Matrix.translateM(workBorderMatrix, 0, workPosMatrix, 0, 0f, pos, 0f)
            Matrix.scaleM(workBorderMatrix, 0, 0.992f, lineThicknessY, 1f)
            drawSolidQuad(workBorderMatrix, 0.11f, 0.16f, 0.23f, 1.0f)
        }
    }

    private fun drawPipQuad(
        texId: Int,
        texMatrix: FloatArray,
        vpWidth: Int,
        vpHeight: Int,
        layout: PipRectLayout
    ) {
        val pxLeft = (((layout.centerX - layout.halfW + 1f) * 0.5f) * vpWidth).toInt()
        val pxBottom = (((layout.centerY - layout.halfH + 1f) * 0.5f) * vpHeight).toInt()
        val pxW = (layout.halfW * vpWidth).toInt()
        val pxH = (layout.halfH * vpHeight).toInt()
        val border = (vpHeight / 260).coerceIn(2, 4)

        val sLeft = (pxLeft - border).coerceIn(0, vpWidth)
        val sBottom = (pxBottom - border).coerceIn(0, vpHeight)
        val sWidth = (pxW + border * 2).coerceIn(0, vpWidth - sLeft)
        val sHeight = (pxH + border * 2).coerceIn(0, vpHeight - sBottom)

        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(sLeft, sBottom, sWidth, sHeight)
        GLES20.glClearColor(0.95f, 0.22f, 0.30f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)

        Matrix.setIdentityM(workPosMatrix, 0)
        Matrix.translateM(workPosMatrix, 0, layout.centerX, layout.centerY, 0f)
        Matrix.scaleM(workPosMatrix, 0, layout.halfW, layout.halfH, 1f)

        drawTexturedQuad(texId, workPosMatrix, texMatrix)
    }

    private fun drawSolidQuad(posMatrix: FloatArray, r: Float, g: Float, b: Float, a: Float) {
        GLES20.glUseProgram(solidProgram)
        GLES20.glUniformMatrix4fv(sPosMatrixLoc, 1, false, posMatrix, 0)
        GLES20.glUniform4f(sColorLoc, r, g, b, a)
        quadVertices.position(0)
        GLES20.glVertexAttribPointer(sPositionLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(sPositionLoc)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(sPositionLoc)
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

    private fun buildCameraTexMatrix(
        outMatrix: FloatArray,
        targetWidth: Int,
        targetHeight: Int,
        isForPreview: Boolean,
        applyFramingCrop: Boolean
    ) {
        val wantMirror = when (activeCameraLens) {
            CameraLens.FRONT -> if (isForPreview) frontPreviewMirrored else frontRecordingMirrored
            CameraLens.BACK -> if (isForPreview) backPreviewMirrored else backRecordingMirrored
        }
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outMatrix,
            stMatrix = cameraStMatrix,
            rotationDegrees = cameraRotationDegrees,
            targetRotationDegrees = cameraTargetRotationDegrees,
            hasCameraTransform = cameraHasTransform,
            manualRotationDegrees = cameraManualRotation,
            wantMirror = wantMirror,
            applyFramingCrop = applyFramingCrop,
            framingMode = cameraFramingMode,
            camOrientedWidth = cameraSourceWidth,
            camOrientedHeight = cameraSourceHeight,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            isMirroring = cameraHalMirroring
        )
        if (loggedCameraMatrixGen != cameraTransformGeneration && hasCameraFrame) {
            loggedCameraMatrixGen = cameraTransformGeneration
            AppLogger.i(
                tag,
                "GL Matrix[$activeCameraLens gen=$cameraTransformGeneration]: st=[${cameraStMatrix[0]},${cameraStMatrix[4]}; ${cameraStMatrix[1]},${cameraStMatrix[5]}] -> tex=[${outMatrix[0]},${outMatrix[4]}; ${outMatrix[1]},${outMatrix[5]}], rot=$cameraRotationDegrees+$cameraManualRotation, mirror=$wantMirror"
            )
        }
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
