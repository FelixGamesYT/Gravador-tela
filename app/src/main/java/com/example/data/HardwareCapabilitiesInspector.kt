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

        val wAlign = (videoCaps?.widthAlignment ?: 2).coerceAtLeast(2)
        val hAlign = (videoCaps?.heightAlignment ?: 2).coerceAtLeast(2)

        val resolutionSupports = VideoResolutionPreset.entries.map { preset ->
            if (videoCaps == null) {
                // Unknown codec capabilities (e.g., fallback unit test environment without MediaCodecList):
                // Do not fabricate 60 FPS; inspect conservatively.
                ResolutionSupport(
                    preset = preset,
                    isSupported = false,
                    supportedFps = emptyList(),
                    supportsVertical = false,
                    verticalSupportedFps = emptyList()
                )
            } else {
                val (hSizeOk, hFpsList) = inspectOrientation(videoCaps, preset.width, preset.height)
                val (vSizeOk, vFpsList) = inspectOrientation(videoCaps, preset.height, preset.width)
                ResolutionSupport(
                    preset = preset,
                    isSupported = hSizeOk,
                    supportedFps = hFpsList,
                    supportsVertical = vSizeOk,
                    verticalSupportedFps = vFpsList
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
            maxSupportedHeight = maxH,
            widthAlignment = wAlign,
            heightAlignment = hAlign
        )
    }

    private fun inspectOrientation(
        videoCaps: MediaCodecInfo.VideoCapabilities,
        width: Int,
        height: Int
    ): Pair<Boolean, List<Int>> {
        val aligned = alignSizeIfSupported(videoCaps, width, height) ?: return false to emptyList()
        val (aw, ah) = aligned
        val fpsList = querySupportedFps(
            candidates = candidateFps,
            isRateSupported = { fps ->
                runCatching {
                    videoCaps.areSizeAndRateSupported(aw, ah, fps.toDouble())
                }.getOrDefault(false)
            }
        )
        return (fpsList.isNotEmpty()) to fpsList
    }

    /**
     * Pure filtering helper (no fake fallback FPS when hardware reports none supported).
     */
    internal fun querySupportedFps(
        candidates: List<Int>,
        isRateSupported: (Int) -> Boolean
    ): List<Int> {
        return candidates.filter { isRateSupported(it) }
    }

    private fun alignSizeIfSupported(
        caps: MediaCodecInfo.VideoCapabilities,
        width: Int,
        height: Int
    ): Pair<Int, Int>? {
        return runCatching {
            if (caps.isSizeSupported(width, height)) return@runCatching width to height
            val wAlign = caps.widthAlignment.coerceAtLeast(1)
            val hAlign = caps.heightAlignment.coerceAtLeast(1)
            val alignedW = ((width + wAlign - 1) / wAlign) * wAlign
            val alignedH = ((height + hAlign - 1) / hAlign) * hAlign
            if (caps.isSizeSupported(alignedW, alignedH)) alignedW to alignedH else null
        }.getOrNull()
    }

    private fun findBestAvcEncoder(): MediaCodecInfo? {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            val encoders = list.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
            }
            encoders.firstOrNull { info ->
                val name = info.name.lowercase()
                !name.startsWith("omx.google.") && !name.startsWith("c2.android.")
            } ?: encoders.firstOrNull()
        }.getOrNull()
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
