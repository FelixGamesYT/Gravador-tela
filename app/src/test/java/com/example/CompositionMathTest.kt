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
        // Typical Android Y-flipped identity SurfaceTexture matrix (det = -1, NOT HAL-mirrored)
        val normalSt = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1f, 0f, 1f
        )
        assertFalse(CompositionMath.isSurfaceTextureMirrored(normalSt))

        // HAL-mirrored front camera SurfaceTexture (X also flipped -> det = +1)
        val halMirroredSt = floatArrayOf(
            -1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            1f, 1f, 0f, 1f
        )
        assertTrue(CompositionMath.isSurfaceTextureMirrored(halMirroredSt))

        val outPreview = FloatArray(16)
        val outRecording = FloatArray(16)

        // Front camera in portrait display (ROTATION_0, hasCameraTransform=true):
        // Preview wants mirror=true (re-mirrored), Recording wants mirror=false (unmirrored!)
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outPreview,
            stMatrix = halMirroredSt,
            rotationDegrees = 270,
            targetRotationDegrees = 0,
            hasCameraTransform = true,
            manualRotationDegrees = 0,
            wantMirror = true,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.STRETCH_FILL,
            camOrientedWidth = 1080,
            camOrientedHeight = 1920,
            targetWidth = 1080,
            targetHeight = 1920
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
            framingMode = CameraFramingMode.STRETCH_FILL,
            camOrientedWidth = 1080,
            camOrientedHeight = 1920,
            targetWidth = 1080,
            targetHeight = 1920
        )

        // At u=0.2, v=0.5, preview and recording X coordinates must be opposite reflections around 0.5
        val (prevU, prevV) = transformTexCoord(outPreview, 0.2f, 0.5f)
        val (recU, recV) = transformTexCoord(outRecording, 0.2f, 0.5f)
        assertTrue("Preview and recording mirror must reflect X axis", abs((prevU + recU) - 1.0f) < 1e-4f)
        assertEquals(prevV, recV, 1e-4f)

        // When hasCameraTransform=false and rotationDegrees=90, rotation must be applied cleanly (u,v swapped)
        val outNoHalXform = FloatArray(16)
        CompositionMath.computeCameraTexMatrix(
            outMatrix = outNoHalXform,
            stMatrix = normalSt,
            rotationDegrees = 90,
            targetRotationDegrees = 0,
            hasCameraTransform = false,
            manualRotationDegrees = 0,
            wantMirror = false,
            applyFramingCrop = false,
            framingMode = CameraFramingMode.STRETCH_FILL,
            camOrientedWidth = 1080,
            camOrientedHeight = 1920,
            targetWidth = 1080,
            targetHeight = 1920
        )
        val (ru, rv) = transformTexCoord(outNoHalXform, 0.1f, 0.2f)
        assertTrue("90deg rotation must permute corner away from identity", abs(ru - 0.1f) > 0.05f || abs(rv - 0.8f) > 0.05f)
    }
}
