package com.example.data

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.example.model.HardwareCapabilities
import com.example.model.ResolutionSupport
import com.example.model.VideoResolutionPreset

object HardwareCapabilitiesInspector {

    private val candidateFps = listOf(24, 30, 60)

    fun inspect(context: Context): HardwareCapabilities {
        val avcEncoder = findBestAvcEncoder()
        val videoCaps = avcEncoder?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities

        val resolutionSupports = VideoResolutionPreset.entries.map { preset ->
            if (videoCaps == null) {
                ResolutionSupport(
                    preset = preset,
                    isSupported = preset.width <= 1920,
                    supportedFps = listOf(24, 30)
                )
            } else {
                val sizeOk = isAlignedSizeSupported(videoCaps, preset.width, preset.height)
                val fpsList = if (sizeOk) {
                    candidateFps.filter { fps ->
                        runCatching {
                            videoCaps.areSizeAndRateSupported(preset.width, preset.height, fps.toDouble())
                        }.getOrDefault(fps <= 30)
                    }.ifEmpty { listOf(30) }
                } else {
                    emptyList()
                }
                ResolutionSupport(
                    preset = preset,
                    isSupported = sizeOk,
                    supportedFps = fpsList
                )
            }
        }

        val (hasFront, hasBack) = inspectCameras(context)

        val maxW = videoCaps?.supportedWidths?.upper ?: 1920
        val maxH = videoCaps?.supportedHeights?.upper ?: 1080

        return HardwareCapabilities(
            encoderName = avcEncoder?.name ?: "OMX/MediaCodec AVC",
            resolutions = resolutionSupports,
            hasFrontCamera = hasFront,
            hasBackCamera = hasBack,
            supportsInternalAudio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            maxSupportedWidth = maxW,
            maxSupportedHeight = maxH
        )
    }

    private fun isAlignedSizeSupported(
        caps: MediaCodecInfo.VideoCapabilities,
        width: Int,
        height: Int
    ): Boolean {
        return runCatching {
            if (caps.isSizeSupported(width, height)) return true
            // Check width/height alignment tolerance in case encoder aligns height (e.g., 1088)
            val wAlign = caps.widthAlignment.coerceAtLeast(1)
            val hAlign = caps.heightAlignment.coerceAtLeast(1)
            val alignedW = ((width + wAlign - 1) / wAlign) * wAlign
            val alignedH = ((height + hAlign - 1) / hAlign) * hAlign
            caps.isSizeSupported(alignedW, alignedH)
        }.getOrDefault(width <= 1920 && height <= 1080)
    }

    private fun findBestAvcEncoder(): MediaCodecInfo? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val encoders = list.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
        }
        // Prefer hardware-accelerated encoders over software (c2.android / OMX.google)
        return encoders.firstOrNull { info ->
            val name = info.name.lowercase()
            !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
        } ?: encoders.firstOrNull()
    }

    private fun inspectCameras(context: Context): Pair<Boolean, Boolean> {
        return runCatching {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return false to false
            var front = false
            var back = false
            for (id in manager.cameraIdList) {
                val chars = manager.getCameraCharacteristics(id)
                when (chars.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_FRONT -> front = true
                    CameraCharacteristics.LENS_FACING_BACK -> back = true
                }
            }
            front to back
        }.getOrDefault(false to false)
    }
}
