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
                    // Landscape or square aspect: anchor long dimension within preset bounds
                    val w = longEdge
                    val h = (longEdge / aspect).roundToInt()
                    w to h
                } else {
                    // Portrait aspect: anchor vertical height to preset's long edge when narrow,
                    // keeping total pixel count comparable to the preset.
                    val h = longEdge
                    val w = (longEdge * aspect).roundToInt().coerceAtLeast(shortEdge.coerceAtMost(320))
                    w to h
                }
            }
        }

        // Clamp down proportionally if encoder max width/height limits are smaller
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
                    // Never stretch involuntarily and never crop opposite orientations automatically.
                    CompositionMode.PRESERVE
                }
            }
        }
    }

    /**
     * Computes OpenGL NDC scale & translation for drawing a source quad (srcW x srcH)
     * into a target frame (targetW x targetH) using the selected CompositionMode.
     *
     * - STRETCH: preserves original StretchCast full-frame independent X/Y deformation (scale=1,1, translate=0,0).
     * - PRESERVE / ORIGINAL: scales down smaller axis so 100% of content is visible, centered with black bars if needed.
     * - CROP: scales UP overflowing axis (>= 1.0) * cropZoom so viewport is 100% filled with no distortion,
     *   and clamps pan offsets within the overflow bounds so black bars never leak into the frame.
     */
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
                    // Source is wider than viewport: fit height (=1), expand width (>1) to crop left/right
                    scaleX = srcAspect / vpAspect
                } else if (srcAspect < vpAspect) {
                    // Source is taller than viewport: fit width (=1), expand height (>1) to crop top/bottom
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
     * Ensures sensor rotation is applied strictly ONCE (respecting hasCameraTransform),
     * neutralizes any HAL-injected mirror via determinant check, and applies independent
     * preview/recording mirroring and optional PiP aspect-preserving crop.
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
        targetHeight: Int
    ) {
        val halMirrored = isSurfaceTextureMirrored(stMatrix)
        val rawRot = if (hasCameraTransform) {
            // SurfaceTexture.getTransformMatrix already rotated sensor -> natural ROTATION_0.
            // Only apply post-natural display rotation + user manual CW rotation.
            -targetRotationDegrees + manualRotationDegrees
        } else {
            // Producer did not transform the buffer; rotationDegrees maps sensor -> targetRotation.
            rotationDegrees + manualRotationDegrees
        }
        val texRotateDeg = normalizeDegrees(rawRot)

        // Effective oriented camera dimensions accounting for manual rotation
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

        // Compose linear 2D affine transforms around (0.5, 0.5):
        // p_nat = M_undoHalMirror * M_rotate(texRotateDeg) * M_userMirror * M_crop * aTexCoord
        val mCrop = matCropCentered(scaleU, scaleV)
        val mUserMirror = if (wantMirror) matFlipXCentered() else matIdentity()
        val mRot = matRotateCentered(texRotateDeg)
        val mUndoHal = if (halMirrored) matFlipXCentered() else matIdentity()

        val t1 = matMul(mUserMirror, mCrop)
        val t2 = matMul(mRot, t1)
        val t3 = matMul(mUndoHal, t2)
        val combined = matMul(stMatrix, t3)
        System.arraycopy(combined, 0, outMatrix, 0, 16)
    }

    private fun matIdentity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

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

    private fun matFlipXCentered(): FloatArray = floatArrayOf(
        -1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        1f, 0f, 0f, 1f
    )

    private fun matRotateCentered(deg: Int): FloatArray {
        val norm = normalizeDegrees(deg)
        val (cosA, sinA) = when (norm) {
            90 -> 0f to 1f
            180 -> -1f to 0f
            270 -> 0f to -1f
            else -> 1f to 0f
        }
        // T(0.5, 0.5) * R(deg) * T(-0.5, -0.5)
        val tx = 0.5f - 0.5f * cosA + 0.5f * sinA
        val ty = 0.5f - 0.5f * sinA - 0.5f * cosA
        return floatArrayOf(
            cosA, sinA, 0f, 0f,
            -sinA, cosA, 0f, 0f,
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
