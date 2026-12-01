package com.example.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of computing quad vertex scale and translation in OpenGL NDC [-1, 1] space.
 */
data class CompositionTransform(
    val scaleX: Float,
    val scaleY: Float,
    val translateX: Float,
    val translateY: Float,
    val effectiveMode: CompositionMode
)

/**
 * Result of computing a PiP overlay box in OpenGL NDC [-1, 1] space and viewport pixel space.
 */
data class PipRectLayout(
    val centerX: Float,
    val centerY: Float,
    val halfW: Float,
    val halfH: Float,
    val pxWidth: Int,
    val pxHeight: Int
)

/**
 * Pure, deterministic composition, crop, aspect ratio, and matrix inspection math
 * shared across preview UI, OpenGL composition, and MediaCodec dimension selection.
 */
object CompositionMath {

    fun targetAspect(config: RecordingConfig, sourceW: Int = 0, sourceH: Int = 0): Float {
        if (config.compositionMode == CompositionMode.ORIGINAL || config.aspectPreset == AspectRatioPreset.ORIGINAL) {
            return if (sourceW > 0 && sourceH > 0) {
                sourceW.toFloat() / sourceH.toFloat()
            } else {
                if (config.orientation == VideoOrientation.HORIZONTAL) 16f / 9f else 9f / 16f
            }
        }
        return when (config.aspectPreset) {
            AspectRatioPreset.CUSTOM -> {
                if (config.customHeight > 0 && config.customWidth > 0) {
                    config.customWidth.toFloat() / config.customHeight.toFloat()
                } else {
                    16f / 9f
                }
            }
            AspectRatioPreset.ORIGINAL -> {
                if (sourceW > 0 && sourceH > 0) sourceW.toFloat() / sourceH.toFloat() else (16f / 9f)
            }
            else -> config.aspectPreset.targetAspect()
        }
    }

    fun computeOutputDimensions(
        config: RecordingConfig,
        sourceW: Int = 0,
        sourceH: Int = 0,
        maxSupportedWidth: Int = Int.MAX_VALUE,
        maxSupportedHeight: Int = Int.MAX_VALUE,
        widthAlign: Int = 2,
        heightAlign: Int = 2
    ): Pair<Int, Int> {
        val wAlign = widthAlign.coerceAtLeast(2)
        val hAlign = heightAlign.coerceAtLeast(2)

        val (rawW, rawH) = when {
            config.aspectPreset == AspectRatioPreset.CUSTOM -> {
                config.customWidth.coerceAtLeast(320) to config.customHeight.coerceAtLeast(320)
            }
            (config.compositionMode == CompositionMode.ORIGINAL || config.aspectPreset == AspectRatioPreset.ORIGINAL) &&
                sourceW > 0 && sourceH > 0 -> {
                val maxDim = config.resolution.width
                val longer = max(sourceW, sourceH)
                val scale = if (longer > maxDim) maxDim.toFloat() / longer.toFloat() else 1f
                (sourceW * scale).roundToInt() to (sourceH * scale).roundToInt()
            }
            else -> {
                val preset = config.aspectPreset
                val aspect = if (preset == AspectRatioPreset.ORIGINAL) {
                    if (config.orientation == VideoOrientation.HORIZONTAL) 16f / 9f else 9f / 16f
                } else {
                    preset.targetAspect()
                }
                val longEdge = config.resolution.width
                val shortEdge = config.resolution.height
                if (aspect >= 1f) {
                    val w = longEdge
                    val h = (longEdge / aspect).roundToInt()
                    w to h
                } else {
                    val h = longEdge
                    val w = (longEdge * aspect).roundToInt().coerceAtLeast(shortEdge.coerceAtMost(320))
                    w to h
                }
            }
        }

        val capW = maxSupportedWidth.coerceAtLeast(320)
        val capH = maxSupportedHeight.coerceAtLeast(320)
        val clampScale = min(
            if (rawW > capW) capW.toFloat() / rawW.toFloat() else 1f,
            if (rawH > capH) capH.toFloat() / rawH.toFloat() else 1f
        )
        val scaledW = (rawW * clampScale).roundToInt().coerceAtLeast(320)
        val scaledH = (rawH * clampScale).roundToInt().coerceAtLeast(320)

        val alignedW = alignDownEven(scaledW, wAlign, capW)
        val alignedH = alignDownEven(scaledH, hAlign, capH)
        return alignedW to alignedH
    }

    private fun alignDownEven(value: Int, align: Int, maxVal: Int): Int {
        val step = if (align % 2 == 0) align else align * 2
        val clamped = value.coerceIn(320, maxVal)
        val aligned = (clamped / step) * step
        return aligned.coerceAtLeast(320)
    }

    fun resolveEffectiveCompositionMode(
        mode: CompositionMode,
        srcAspect: Float,
        targetAspect: Float,
        cropZoom: Float,
        cropOffsetX: Float,
        cropOffsetY: Float
    ): CompositionMode {
        return when (mode) {
            CompositionMode.STRETCH -> CompositionMode.STRETCH
            CompositionMode.CROP -> CompositionMode.CROP
            CompositionMode.PRESERVE -> CompositionMode.PRESERVE
            CompositionMode.ORIGINAL -> CompositionMode.PRESERVE
            CompositionMode.AUTO -> {
                val hasManualCrop = cropZoom > 1.01f || abs(cropOffsetX) > 0.01f || abs(cropOffsetY) > 0.01f
                if (hasManualCrop) {
                    CompositionMode.CROP
                } else {
                    CompositionMode.PRESERVE
                }
            }
        }
    }

    fun computeTransform(
        mode: CompositionMode,
        srcW: Int,
        srcH: Int,
        targetW: Int,
        targetH: Int,
        cropOffsetX: Float = 0f,
        cropOffsetY: Float = 0f,
        cropZoom: Float = 1f
    ): CompositionTransform {
        if (mode == CompositionMode.STRETCH) {
            return CompositionTransform(
                scaleX = 1f,
                scaleY = 1f,
                translateX = 0f,
                translateY = 0f,
                effectiveMode = CompositionMode.STRETCH
            )
        }
        if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) {
            return CompositionTransform(1f, 1f, 0f, 0f, mode)
        }

        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val vpAspect = targetW.toFloat() / targetH.toFloat()
        val zoom = cropZoom.coerceIn(1f, 3f)
        val effective = resolveEffectiveCompositionMode(mode, srcAspect, vpAspect, zoom, cropOffsetX, cropOffsetY)

        return when (effective) {
            CompositionMode.STRETCH -> CompositionTransform(1f, 1f, 0f, 0f, CompositionMode.STRETCH)
            CompositionMode.PRESERVE, CompositionMode.ORIGINAL -> {
                var scaleX = 1f
                var scaleY = 1f
                if (srcAspect > vpAspect * 1.005f) {
                    scaleY = (vpAspect / srcAspect).coerceIn(0.05f, 1f)
                } else if (srcAspect < vpAspect * 0.995f) {
                    scaleX = (srcAspect / vpAspect).coerceIn(0.05f, 1f)
                }
                CompositionTransform(scaleX, scaleY, 0f, 0f, CompositionMode.PRESERVE)
            }
            CompositionMode.CROP -> {
                var scaleX = 1f
                var scaleY = 1f
                if (srcAspect > vpAspect) {
                    scaleX = srcAspect / vpAspect
                } else if (srcAspect < vpAspect) {
                    scaleY = vpAspect / srcAspect
                }
                scaleX *= zoom
                scaleY *= zoom
                val maxShiftX = (scaleX - 1f).coerceAtLeast(0f)
                val maxShiftY = (scaleY - 1f).coerceAtLeast(0f)
                val tx = cropOffsetX.coerceIn(-1f, 1f) * maxShiftX
                val ty = cropOffsetY.coerceIn(-1f, 1f) * maxShiftY
                CompositionTransform(scaleX, scaleY, tx, ty, CompositionMode.CROP)
            }
            CompositionMode.AUTO -> CompositionTransform(1f, 1f, 0f, 0f, CompositionMode.PRESERVE)
        }
    }

    /**
     * Computes PiP box placement and pixel dimensions inside [vpWidth] x [vpHeight].
     * When [framingMode] is PRESERVE_ASPECT or AUTO, the PiP quad matches [camWidth] / [camHeight]
     * in pixel space so faces inside the PiP never distort even when the background screen stretches.
     */
    fun computePipLayout(
        vpWidth: Int,
        vpHeight: Int,
        camWidth: Int,
        camHeight: Int,
        corner: PipCorner,
        sizePercent: Int,
        framingMode: CameraFramingMode
    ): PipRectLayout {
        val safeVpW = vpWidth.coerceAtLeast(16)
        val safeVpH = vpHeight.coerceAtLeast(16)
        val scale = sizePercent.coerceIn(20, 42) / 100f
        val marginX = 0.045f
        val marginY = 0.06f

        val (halfW, halfH) = if (framingMode == CameraFramingMode.STRETCH_FILL || camWidth <= 0 || camHeight <= 0) {
            scale to scale
        } else {
            val camAspect = (camWidth.toFloat() / camHeight.toFloat()).coerceIn(0.25f, 4.0f)
            val refLongPx = min(safeVpW, safeVpH).toFloat() * scale * 1.45f
            val (rawPxW, rawPxH) = if (camAspect >= 1f) {
                refLongPx to (refLongPx / camAspect)
            } else {
                (refLongPx * camAspect) to refLongPx
            }
            val fit = min(
                1f,
                min((safeVpW * 0.42f) / rawPxW, (safeVpH * 0.48f) / rawPxH)
            )
            val clampedPxW = (rawPxW * fit).coerceAtLeast(16f)
            val clampedPxH = (rawPxH * fit).coerceAtLeast(16f)
            (clampedPxW / safeVpW.toFloat()) to (clampedPxH / safeVpH.toFloat())
        }

        val centerX = when (corner) {
            PipCorner.BOTTOM_RIGHT, PipCorner.TOP_RIGHT -> 1f - marginX - halfW
            PipCorner.BOTTOM_LEFT, PipCorner.TOP_LEFT -> -1f + marginX + halfW
        }
        val centerY = when (corner) {
            PipCorner.BOTTOM_RIGHT, PipCorner.BOTTOM_LEFT -> -1f + marginY + halfH
            PipCorner.TOP_RIGHT, PipCorner.TOP_LEFT -> 1f - marginY - halfH
        }

        return PipRectLayout(
            centerX = centerX,
            centerY = centerY,
            halfW = halfW,
            halfH = halfH,
            pxWidth = (halfW * safeVpW).roundToInt().coerceAtLeast(16),
            pxHeight = (halfH * safeVpH).roundToInt().coerceAtLeast(16)
        )
    }

    /**
     * Checks the 2D linear determinant of a 4x4 column-major OpenGL SurfaceTexture matrix.
     * Standard Y-flipped un-mirrored textures have det < 0; HAL-mirrored textures have det > 0.
     */
    fun isSurfaceTextureMirrored(stMatrix: FloatArray): Boolean {
        if (stMatrix.size < 6) return false
        val det = stMatrix[0] * stMatrix[5] - stMatrix[1] * stMatrix[4]
        return det > 0f
    }

    fun normalizeDegrees(deg: Int): Int = ((deg % 360) + 360) % 360

    /**
     * Builds the 4x4 column-major OpenGL texture matrix for CameraX SurfaceTexture frames.
     *
     * Snaps [stMatrix]'s 2D linear transform to its nearest D4 signed-permutation matrix R_st
     * and cancels it via stMatrix * inv(R_st), leaving only buffer stride/crop offsets intact.
     * Then applies the exact desired inverse CW rotation ([rotationDegrees] + [manualRotationDegrees]),
     * independent display-space horizontal mirror ([wantMirror]), and optional aspect-preserving crop.
     *
     * This eliminates upside-down front cameras, 90/270 HAL transform discrepancies, and rotation/mirror
     * non-commutativity bugs across all 4 display orientations.
     */
    fun computeCameraTexMatrix(
        outMatrix: FloatArray,
        stMatrix: FloatArray,
        rotationDegrees: Int,
        targetRotationDegrees: Int,
        hasCameraTransform: Boolean,
        manualRotationDegrees: Int,
        wantMirror: Boolean,
        applyFramingCrop: Boolean,
        framingMode: CameraFramingMode,
        camOrientedWidth: Int,
        camOrientedHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
        isMirroring: Boolean = false
    ) {
        val totalCwRot = normalizeDegrees(rotationDegrees + manualRotationDegrees)
        val manualSwaps = normalizeDegrees(manualRotationDegrees) == 90 || normalizeDegrees(manualRotationDegrees) == 270
        val effCamW = if (manualSwaps) camOrientedHeight else camOrientedWidth
        val effCamH = if (manualSwaps) camOrientedWidth else camOrientedHeight

        var scaleU = 1f
        var scaleV = 1f
        if (applyFramingCrop &&
            framingMode == CameraFramingMode.PRESERVE_ASPECT &&
            effCamW > 0 && effCamH > 0 &&
            targetWidth > 0 && targetHeight > 0
        ) {
            val camAspect = effCamW.toFloat() / effCamH.toFloat()
            val vpAspect = targetWidth.toFloat() / targetHeight.toFloat()
            if (vpAspect > camAspect * 1.01f) {
                scaleV = (camAspect / vpAspect).coerceIn(0.1f, 1f)
            } else if (camAspect > vpAspect * 1.01f) {
                scaleU = (vpAspect / camAspect).coerceIn(0.1f, 1f)
            }
        }

        // Preserve buffer crop/stride in stMatrix while neutralizing any HAL D4 orientation/flip:
        // stMatrix = C_buf * R_st  =>  stMatrix * inv(R_st) = C_buf
        val (rSt, invRSt) = decomposeD4AndInverse(stMatrix)
        val cBuf = matMul(stMatrix, invRSt)

        // Display coordinates: (x_d, y_d) = (wantMirror ? 1-u : u, 1-v)
        val mDisp = if (wantMirror) {
            matLinear2x2Centered(-1f, 0f, 0f, -1f)
        } else {
            matLinear2x2Centered(1f, 0f, 0f, -1f)
        }

        // Map display (x_d, y_d) -> unrotated top-down buffer (x_buf, y_buf) for CW rotation totalCwRot
        val mInvRot = when (totalCwRot) {
            90 -> matLinear2x2Centered(0f, 1f, -1f, 0f)   // (x_d, y_d) -> (y_d, 1 - x_d)
            180 -> matLinear2x2Centered(-1f, 0f, 0f, -1f) // (x_d, y_d) -> (1 - x_d, 1 - y_d)
            270 -> matLinear2x2Centered(0f, -1f, 1f, 0f)  // (x_d, y_d) -> (1 - y_d, x_d)
            else -> matIdentity()                         // 0°: (x_d, y_d) -> (x_d, y_d)
        }

        val mCrop = matCropCentered(scaleU, scaleV)
        // Order: mCrop -> mDisp -> mInvRot -> cBuf
        val desiredBuffer = matMul(mInvRot, matMul(mDisp, mCrop))
        val combined = matMul(cBuf, desiredBuffer)
        System.arraycopy(combined, 0, outMatrix, 0, 16)
    }

    private fun decomposeD4AndInverse(stMatrix: FloatArray): Pair<FloatArray, FloatArray> {
        if (stMatrix.size < 6) return matIdentity() to matIdentity()
        val a = stMatrix[0]
        val b = stMatrix[4]
        val c = stMatrix[1]
        val d = stMatrix[5]

        val diagMag = abs(a) + abs(d)
        val antiMag = abs(b) + abs(c)
        if (diagMag < 1e-4f && antiMag < 1e-4f) {
            return matIdentity() to matIdentity()
        }

        val (m00, m01, m10, m11) = if (diagMag >= antiMag) {
            Quad(
                if (a >= 0f) 1f else -1f,
                0f,
                0f,
                if (d >= 0f) 1f else -1f
            )
        } else {
            Quad(
                0f,
                if (b >= 0f) 1f else -1f,
                if (c >= 0f) 1f else -1f,
                0f
            )
        }
        val rSt = matLinear2x2Centered(m00, m01, m10, m11)
        // Orthogonal signed permutation inverse == transpose
        val invRSt = matLinear2x2Centered(m00, m10, m01, m11)
        return rSt to invRSt
    }

    private data class Quad(val m00: Float, val m01: Float, val m10: Float, val m11: Float)

    private fun matIdentity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

    private fun matLinear2x2Centered(m00: Float, m01: Float, m10: Float, m11: Float): FloatArray {
        val tx = 0.5f - 0.5f * (m00 + m01)
        val ty = 0.5f - 0.5f * (m10 + m11)
        return floatArrayOf(
            m00, m10, 0f, 0f,
            m01, m11, 0f, 0f,
            0f, 0f, 1f, 0f,
            tx, ty, 0f, 1f
        )
    }

    private fun matCropCentered(su: Float, sv: Float): FloatArray {
        val tx = 0.5f * (1f - su)
        val ty = 0.5f * (1f - sv)
        return floatArrayOf(
            su, 0f, 0f, 0f,
            0f, sv, 0f, 0f,
            0f, 0f, 1f, 0f,
            tx, ty, 0f, 1f
        )
    }

    private fun matMul(lhs: FloatArray, rhs: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) {
            val c4 = col * 4
            for (row in 0 until 4) {
                out[c4 + row] =
                    lhs[row] * rhs[c4] +
                    lhs[4 + row] * rhs[c4 + 1] +
                    lhs[8 + row] * rhs[c4 + 2] +
                    lhs[12 + row] * rhs[c4 + 3]
            }
        }
        return out
    }

    /**
     * Computes simplified aspect ratio label such as "16:9", "9:16", "4:3", "1:1", or reduced W:H.
     */
    fun simplifyAspectLabel(width: Int, height: Int): String {
        if (width <= 0 || height <= 0) return "16:9"
        val ratio = width.toFloat() / height.toFloat()
        val known = listOf(
            "16:9" to (16f / 9f),
            "9:16" to (9f / 16f),
            "4:3" to (4f / 3f),
            "3:4" to (3f / 4f),
            "1:1" to 1f,
            "3:2" to 1.5f,
            "2:3" to (2f / 3f),
            "4:5" to 0.8f,
            "21:9" to (21f / 9f),
            "9:21" to (9f / 21f)
        )
        known.firstOrNull { (_, r) -> abs(ratio - r) < 0.03f }?.let { return it.first }
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val g = gcd(width, height).coerceAtLeast(1)
        return "${width / g}:${height / g}"
    }
}
