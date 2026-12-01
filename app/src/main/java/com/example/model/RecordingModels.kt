package com.example.model

import android.net.Uri

enum class CaptureMode(val label: String, val usesScreen: Boolean, val usesCamera: Boolean) {
    SCREEN("Tela", usesScreen = true, usesCamera = false),
    CAMERA("Câmera", usesScreen = false, usesCamera = true),
    SCREEN_AND_CAMERA("Tela + Câmera", usesScreen = true, usesCamera = true)
}

enum class CameraLens(val label: String) {
    FRONT("Frontal"),
    BACK("Traseira")
}

enum class VideoOrientation(val label: String, val ratioText: String) {
    HORIZONTAL("Horizontal", "16:9"),
    VERTICAL("Vertical", "9:16")
}

enum class CompositionMode(val label: String, val shortLabel: String) {
    ORIGINAL("Padrão (Original)", "Original"),
    STRETCH("Esticar", "Esticar"),
    CROP("Recortar", "Recortar"),
    PRESERVE("Preservar Proporção", "Preservar"),
    AUTO("Automático", "Auto")
}

enum class CameraFramingMode(val label: String, val shortLabel: String) {
    STRETCH_FILL("Esticar Total", "Esticar"),
    PRESERVE_ASPECT("Preservar Proporção", "Preservar"),
    AUTO("Automático", "Auto")
}

enum class AspectRatioPreset(val label: String, val widthRatio: Int, val heightRatio: Int) {
    ORIGINAL("Padrão (Original)", 0, 0),
    R_16_9("16:9", 16, 9),
    R_9_16("9:16", 9, 16),
    R_4_3("4:3", 4, 3),
    R_3_4("3:4", 3, 4),
    R_1_1("1:1", 1, 1),
    R_3_2("3:2", 3, 2),
    R_2_3("2:3", 2, 3),
    R_4_5("4:5", 4, 5),
    R_21_9("21:9", 21, 9),
    R_9_21("9:21", 9, 21),
    CUSTOM("Personalizado", -1, -1);

    fun targetAspect(): Float = if (widthRatio > 0 && heightRatio > 0) widthRatio.toFloat() / heightRatio.toFloat() else (16f / 9f)
}

enum class CameraMirrorMode(val label: String, val shortLabel: String) {
    AUTO("Automático", "Auto"),
    MIRRORED("Espelhada", "Espelhada"),
    NORMAL("Normal", "Normal")
}

enum class AudioSourceOption(
    val label: String,
    val shortLabel: String,
    val usesMic: Boolean,
    val usesInternal: Boolean
) {
    MICROPHONE("Microfone", "Mic", usesMic = true, usesInternal = false),
    INTERNAL("Áudio Interno", "Interno", usesMic = false, usesInternal = true),
    MIC_AND_INTERNAL("Mic + Áudio Interno", "Mic+Int", usesMic = true, usesInternal = true),
    NONE("Sem Áudio", "Mudo", usesMic = false, usesInternal = false)
}

enum class VideoResolutionPreset(
    val width: Int,
    val height: Int,
    val label: String,
    val defaultBitrateMbps: Int
) {
    P360(640, 360, "360p (640×360)", 2),
    P540(960, 540, "540p (960×540)", 4),
    P720(1280, 720, "720p HD (1280×720)", 6),
    P1080(1920, 1080, "1080p Full HD (1920×1080)", 10),
    P1440(2560, 1440, "1440p QHD (2560×1440)", 16),
    P2160(3840, 2160, "2160p 4K (3840×2160)", 28);

    val aspectRatioText: String get() = "16:9"
    val shortTag: String get() = "${width}×${height}"
}

enum class BitratePreset(val label: String, val mbps: Int?) {
    AUTO("Automático", null),
    MBPS_4("4 Mbps", 4),
    MBPS_8("8 Mbps", 8),
    MBPS_12("12 Mbps", 12),
    MBPS_20("20 Mbps", 20)
}

enum class PipCorner(val label: String) {
    BOTTOM_RIGHT("Inferior Direito"),
    BOTTOM_LEFT("Inferior Esquerdo"),
    TOP_RIGHT("Superior Direito"),
    TOP_LEFT("Superior Esquerdo")
}

enum class RecordingStatus {
    IDLE,
    RECORDING,
    PAUSED,
    STOPPING
}

data class RecordingConfig(
    val captureMode: CaptureMode = CaptureMode.SCREEN,
    val cameraLens: CameraLens = CameraLens.FRONT,
    val orientation: VideoOrientation = VideoOrientation.HORIZONTAL,
    val compositionMode: CompositionMode = CompositionMode.STRETCH,
    val aspectPreset: AspectRatioPreset = AspectRatioPreset.R_16_9,
    val customWidth: Int = 1920,
    val customHeight: Int = 1080,
    val cropOffsetX: Float = 0f,
    val cropOffsetY: Float = 0f,
    val cropZoom: Float = 1f,
    val framingMode: CameraFramingMode = CameraFramingMode.PRESERVE_ASPECT,
    val mirrorMode: CameraMirrorMode = CameraMirrorMode.AUTO,
    val cameraManualRotation: Int = 0,
    val previewMirrorMode: CameraMirrorMode = CameraMirrorMode.AUTO,
    val recordingMirrorMode: CameraMirrorMode = CameraMirrorMode.NORMAL,
    val frontPreviewMirrored: Boolean = true,
    val frontRecordingMirrored: Boolean = false,
    val backPreviewMirrored: Boolean = false,
    val backRecordingMirrored: Boolean = false,
    val autoPipWhenRecording: Boolean = true,
    val audioSource: AudioSourceOption = AudioSourceOption.MICROPHONE,
    val micGain: Float = 1.0f,
    val internalAudioGain: Float = 1.0f,
    val resolution: VideoResolutionPreset = VideoResolutionPreset.P1080,
    val fps: Int = 30,
    val bitratePreset: BitratePreset = BitratePreset.AUTO,
    val pipCorner: PipCorner = PipCorner.BOTTOM_RIGHT,
    val pipSizePercent: Int = 28
) {
    /**
     * System Picture-in-Picture is only safe when MediaProjection screen capture is NOT active;
     * in SCREEN_AND_CAMERA, System PiP would float on top of the OpenGL PiP and capture the camera twice.
     */
    fun shouldAllowSystemPip(): Boolean =
        captureMode == CaptureMode.CAMERA && autoPipWhenRecording

    fun isMirroredFor(lens: CameraLens, isForPreview: Boolean): Boolean {
        return when (lens) {
            CameraLens.FRONT -> if (isForPreview) frontPreviewMirrored else frontRecordingMirrored
            CameraLens.BACK -> if (isForPreview) backPreviewMirrored else backRecordingMirrored
        }
    }

    fun outputWidth(sourceW: Int = 0, sourceH: Int = 0): Int =
        CompositionMath.computeOutputDimensions(this, sourceW, sourceH).first

    fun outputHeight(sourceW: Int = 0, sourceH: Int = 0): Int =
        CompositionMath.computeOutputDimensions(this, sourceW, sourceH).second

    fun outputTag(sourceW: Int = 0, sourceH: Int = 0): String =
        "${outputWidth(sourceW, sourceH)}×${outputHeight(sourceW, sourceH)}"

    fun effectiveRatioLabel(sourceW: Int = 0, sourceH: Int = 0): String =
        CompositionMath.simplifyAspectLabel(outputWidth(sourceW, sourceH), outputHeight(sourceW, sourceH))

    fun effectiveBitrateBps(): Int {
        val mbps = bitratePreset.mbps ?: run {
            val base = resolution.defaultBitrateMbps
            if (fps >= 60) (base * 1.45f).toInt() else base
        }
        return mbps * 1_000_000
    }
}

data class ResolutionSupport(
    val preset: VideoResolutionPreset,
    val isSupported: Boolean,
    val supportedFps: List<Int>,
    val supportsVertical: Boolean = isSupported,
    val verticalSupportedFps: List<Int> = supportedFps
)

data class HardwareCapabilities(
    val encoderName: String,
    val resolutions: List<ResolutionSupport>,
    val hasFrontCamera: Boolean,
    val hasBackCamera: Boolean,
    val supportsInternalAudio: Boolean,
    val maxSupportedWidth: Int,
    val maxSupportedHeight: Int,
    val widthAlignment: Int = 2,
    val heightAlignment: Int = 2
) {
    fun isResolutionSupported(preset: VideoResolutionPreset): Boolean =
        resolutions.firstOrNull { it.preset == preset }?.let { it.isSupported || it.supportsVertical } ?: false

    fun supportedFpsFor(preset: VideoResolutionPreset, vertical: Boolean = false): List<Int> {
        val sup = resolutions.firstOrNull { it.preset == preset } ?: return emptyList()
        return if (vertical) sup.verticalSupportedFps else sup.supportedFps
    }

    fun bestAvailableFallback(preferred: VideoResolutionPreset): VideoResolutionPreset {
        if (isResolutionSupported(preferred)) return preferred
        return resolutions.lastOrNull { it.isSupported || it.supportsVertical }?.preset ?: VideoResolutionPreset.P720
    }
}

data class RecorderState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val elapsedMs: Long = 0L,
    val audioLevel: Float = 0f,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val cameraSourceWidth: Int = 0,
    val cameraSourceHeight: Int = 0,
    val cameraZoomRatio: Float = 1f,
    val cameraMinZoom: Float = 1f,
    val cameraMaxZoom: Float = 1f,
    val hasFlashUnit: Boolean = false,
    val isTorchEnabled: Boolean = false,
    val activeConfig: RecordingConfig = RecordingConfig(),
    val isAppCapturedVisible: Boolean = true,
    val errorMessage: String? = null,
    val statusNote: String? = null,
    val lastSavedUri: Uri? = null
)

data class RecordedVideoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateAddedSec: Long,
    val localFilePath: String? = null
)
