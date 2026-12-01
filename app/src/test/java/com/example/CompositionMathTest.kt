package com.example

import com.example.model.AspectRatioPreset
import com.example.model.CameraFramingMode
import com.example.model.CompositionMath
import com.example.model.CompositionMode
import com.example.model.RecordingConfig
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CompositionMathTest {

    private fun transformTexCoord(m: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val outU = m[0] * u + m[4] * v + m[12]
        val outV = m[1] * u + m[5] * v + m[13]
        return outU to outV
    }

    @Test
    fun stretchModeStrictlyPreservesFullFrameNdcDeformation() {
        // Vertical 1080x2400 screen stretched into horizontal 1920x1080 -> must keep scale (1,1), translate (0,0)
        val xf = CompositionMath.computeTransform(
            mode = CompositionMode.STRETCH,
            srcW = 1080,
            srcH = 2400,
            targetW = 1920,
            targetH = 1080
        )
        assertEquals(1f, xf.scaleX, 1e-4f)
        assertEquals(1f, xf.scaleY, 1e-4f)
        assertEquals(0f, xf.translateX, 1e-4f)
        assertEquals(0f, xf.translateY, 1e-4f)
        assertEquals(CompositionMode.STRETCH, xf.effectiveMode)
    }

    @Test
    fun preserveModeFitsOppositeOrientationsWithBarsAndNoDistortion() {
        // Portrait 720x1280 inside landscape 1920x1080 -> scaleY=1, scaleX = (720/1280)/(1920/1080) = 0.3164
        val pToL = CompositionMath.computeTransform(
            mode = CompositionMode.PRESERVE,
            srcW = 720,
            srcH = 1280,
            targetW = 1920,
            targetH = 1080
        )
        assertEquals(1f, pToL.scaleY, 1e-4f)
        assertTrue(pToL.scaleX in 0.31f..0.32f)

        // Landscape 1920x1080 inside portrait 1080x1920 -> scaleX=1, scaleY = (1080/1920)/(1920/1080) = 0.3164
        val lToP = CompositionMath.computeTransform(
            mode = CompositionMode.PRESERVE,
            srcW = 1920,
            srcH = 1080,
            targetW = 1080,
            targetH = 1920
        )
        assertEquals(1f, lToP.scaleX, 1e-4f)
        assertTrue(lToP.scaleY in 0.31f..0.32f)
    }

    @Test
    fun cropModeScalesUpAndClampsPanOffsetsInsideBounds() {
        // Portrait 1080x2400 inside landscape 1920x1080: width fills 1.0, height overflows > 1.0
        val xf = CompositionMath.computeTransform(
            mode = CompositionMode.CROP,
            srcW = 1080,
            srcH = 2400,
            targetW = 1920,
            targetH = 1080,
            cropOffsetX = 1.0f,
            cropOffsetY = 1.0f,
            cropZoom = 1.5f
        )
        assertTrue("CROP scaleX must be >= 1", xf.scaleX >= 1.5f)
        assertTrue("CROP scaleY must be > scaleX for tall content in wide frame", xf.scaleY > xf.scaleX)
        // Left/bottom/top/right quad edges must always cover [-1, +1] so black bars never leak!
        assertTrue(xf.translateX - xf.scaleX <= -1.0f + 1e-4f)
        assertTrue(xf.translateX + xf.scaleX >= 1.0f - 1e-4f)
        assertTrue(xf.translateY - xf.scaleY <= -1.0f + 1e-4f)
        assertTrue(xf.translateY + xf.scaleY >= 1.0f - 1e-4f)
    }

    @Test
    fun autoModeAvoidsInvoluntaryStretchAndRespectsManualCrop() {
        val noManual = CompositionMath.computeTransform(
            mode = CompositionMode.AUTO,
            srcW = 1080,
            srcH = 2400,
            targetW = 1920,
            targetH = 1080
        )
        assertEquals(CompositionMode.PRESERVE, noManual.effectiveMode)

        val withManualZoom = CompositionMath.computeTransform(
            mode = CompositionMode.AUTO,
            srcW = 1080,
            srcH = 2400,
            targetW = 1920,
            targetH = 1080,
            cropZoom = 1.4f
        )
        assertEquals(CompositionMode.CROP, withManualZoom.effectiveMode)
    }

    @Test
    fun outputDimensionsCoverAllAspectPresetsAndClampToHardwareCaps() {
        val base = RecordingConfig(resolution = VideoResolutionPreset.P1080)
        for (preset in AspectRatioPreset.entries) {
            val cfg = base.copy(
                aspectPreset = preset,
                customWidth = 1440,
                customHeight = 1440
            )
            val (w, h) = CompositionMath.computeOutputDimensions(
                config = cfg,
                sourceW = 1080,
                sourceH = 2400,
                maxSupportedWidth = 1920,
                maxSupportedHeight = 1080,
                widthAlign = 16,
                heightAlign = 16
            )
            assertTrue("Width must respect encoder cap ($preset -> $w)", w <= 1920)
            assertTrue("Height must respect encoder cap ($preset -> $h)", h <= 1080)
            assertEquals("Width must be 16-aligned", 0, w % 16)
            assertEquals("Height must be 16-aligned", 0, h % 16)
        }
    }

    @Test
    fun cameraMatrixHandlesRotationOnceMirrorIndependenceAndHalDeterminant() {
        // Verify D4 self-healing across normal, HAL-mirrored, and broken 0x05 SurfaceTexture matrices
        val normalSt = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )
        assertFalse(CompositionMath.isSurfaceTextureMirrored(normalSt))

        val halMirroredSt = floatArrayOf(
            -1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 1f, 0f, 1f
        )
        assertTrue(CompositionMath.isSurfaceTextureMirrored(halMirroredSt))

        // Broken OEM HAL matrix with transposed/flipped orientation (det = +1)
        val broken05St = floatArrayOf(
            0f, -1f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )

        val outPreview = FloatArray(16)
        val outRecording = FloatArray(16)
        val outBrokenRec = FloatArray(16)

        // Front camera in portrait display (ROTATION_0 => rotationDegrees = 270)
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outPreview,
            stMatrix = halMirroredSt,
            rotationDegrees = 270,
            targetRotationDegrees = 0,
            hasCameraTransform = true,
            manualRotationDegrees = 0,
            wantMirror = true,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.PRESERVE_ASPECT,
            camOrientedWidth = 720,
            camOrientedHeight = 1280,
            targetWidth = 720,
            targetHeight = 1280
        )
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outRecording,
            stMatrix = halMirroredSt,
            rotationDegrees = 270,
            targetRotationDegrees = 0,
            hasCameraTransform = true,
            manualRotationDegrees = 0,
            wantMirror = false,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.PRESERVE_ASPECT,
            camOrientedWidth = 720,
            camOrientedHeight = 1280,
            targetWidth = 720,
            targetHeight = 1280
        )
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outBrokenRec,
            stMatrix = broken05St,
            rotationDegrees = 270,
            targetRotationDegrees = 0,
            hasCameraTransform = true,
            manualRotationDegrees = 0,
            wantMirror = false,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.PRESERVE_ASPECT,
            camOrientedWidth = 720,
            camOrientedHeight = 1280,
            targetWidth = 720,
            targetHeight = 1280
        )

        // Unmirrored Portrait Front Top-Left (u=0, v=1) -> Buffer Top-Right (1, 0) regardless of HAL stMatrix
        val (recTlU, recTlV) = transformTexCoord(outRecording, 0f, 1f)
        assertEquals(1f, recTlU, 1e-4f)
        assertEquals(0f, recTlV, 1e-4f)

        val (brkTlU, brkTlV) = transformTexCoord(outBrokenRec, 0f, 1f)
        assertEquals(1f, brkTlU, 1e-4f)
        assertEquals(0f, brkTlV, 1e-4f)

        // Mirrored Portrait Front Top-Left (u=0, v=1) reflects display X (buffer V) -> (1, 1), keeping head on top (u=1)
        val (prevTlU, prevTlV) = transformTexCoord(outPreview, 0f, 1f)
        assertEquals(1f, prevTlU, 1e-4f)
        assertEquals(1f, prevTlV, 1e-4f)

        // Back camera in portrait (rotationDegrees=90): Top-Left (0, 1) -> Buffer Bottom-Left (0, 1), Top-Right (1, 1) -> (0, 0)
        val outBackPortrait = FloatArray(16)
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outBackPortrait,
            stMatrix = normalSt,
            rotationDegrees = 90,
            targetRotationDegrees = 0,
            hasCameraTransform = true,
            manualRotationDegrees = 0,
            wantMirror = false,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.PRESERVE_ASPECT,
            camOrientedWidth = 720,
            camOrientedHeight = 1280,
            targetWidth = 720,
            targetHeight = 1280
        )
        val (bTlU, bTlV) = transformTexCoord(outBackPortrait, 0f, 1f)
        val (bTrU, bTrV) = transformTexCoord(outBackPortrait, 1f, 1f)
        assertEquals(0f, bTlU, 1e-4f)
        assertEquals(1f, bTlV, 1e-4f)
        assertEquals(0f, bTrU, 1e-4f)
        assertEquals(0f, bTrV, 1e-4f)
    }

    @Test
    fun pipLayoutPreservesCameraAspectRatioWhileScreenStretches() {
        val pip = CompositionMath.computePipLayout(
            vpWidth = 1920,
            vpHeight = 1080,
            camWidth = 720,
            camHeight = 1280,
            corner = com.example.model.PipCorner.BOTTOM_RIGHT,
            sizePercent = 28,
            framingMode = CameraFramingMode.PRESERVE_ASPECT
        )
        val pipAspect = pip.pxWidth.toFloat() / pip.pxHeight.toFloat()
        assertEquals(9f / 16f, pipAspect, 0.02f)
        assertTrue(pip.centerX > 0f)
        assertTrue(pip.centerY < 0f)

        val stretchPip = CompositionMath.computePipLayout(
            vpWidth = 1920,
            vpHeight = 1080,
            camWidth = 720,
            camHeight = 1280,
            corner = com.example.model.PipCorner.TOP_LEFT,
            sizePercent = 28,
            framingMode = CameraFramingMode.STRETCH_FILL
        )
        assertEquals(stretchPip.halfW, stretchPip.halfH, 1e-4f)
        assertTrue(stretchPip.centerX < 0f)
        assertTrue(stretchPip.centerY > 0f)
    }
}
