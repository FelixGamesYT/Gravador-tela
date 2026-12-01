package com.example.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.CropLandscape
import androidx.compose.material.icons.filled.CropPortrait
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AspectRatioPreset
import com.example.model.AudioSourceOption
import com.example.model.CameraFramingMode
import com.example.model.CameraLens
import com.example.model.CaptureMode
import com.example.model.CompositionMode
import com.example.model.HardwareCapabilities
import com.example.model.PipCorner
import com.example.model.RecorderState
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
import com.example.model.VideoOrientation
import com.example.recording.RecordingCoordinator
import com.example.ui.components.StretchPreviewViewport
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.BroadcastCrimsonContainer
import com.example.ui.theme.BroadcastCrimsonDark
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioAmberContainer
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioEmerald
import com.example.ui.theme.StudioEmeraldContainer
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TelemetryCyan
import com.example.ui.theme.TelemetryCyanContainer
import java.util.Locale

@Composable
fun StudioHomeScreen(
    coordinator: RecordingCoordinator,
    config: RecordingConfig,
    recorderState: RecorderState,
    capabilities: HardwareCapabilities,
    hasCameraPermission: Boolean,
    recordingsCount: Int,
    onSelectMode: (CaptureMode) -> Unit,
    onSelectOrientation: (VideoOrientation) -> Unit,
    onSelectCompositionMode: (CompositionMode) -> Unit,
    onSelectAspectPreset: (AspectRatioPreset) -> Unit,
    onUpdateCropOffsets: (Float, Float) -> Unit,
    onUpdateCropZoom: (Float) -> Unit,
    onResetCrop: () -> Unit,
    onToggleCameraLens: () -> Unit,
    onCycleAudioSource: () -> Unit,
    onSelectFramingMode: (CameraFramingMode) -> Unit,
    onTogglePreviewMirror: () -> Unit,
    onToggleRecordingMirror: () -> Unit,
    onRotateCamera90: () -> Unit,
    onCameraZoomChange: (Float) -> Unit,
    onToggleTorch: () -> Unit,
    onSelectPipCorner: (PipCorner) -> Unit,
    onEnterCameraPipWindow: () -> Unit,
    onStartRecording: () -> Unit,
    onPauseOrResume: () -> Unit,
    onStopRecording: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onNavigateGallery: () -> Unit,
    onNavigateSettings: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isIdle = recorderState.status == RecordingStatus.IDLE
    val isRecording = recorderState.status == RecordingStatus.RECORDING
    val isPaused = recorderState.status == RecordingStatus.PAUSED
    val isStopping = recorderState.status == RecordingStatus.STOPPING

    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 680.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StudioTopHeader(
                status = recorderState.status,
                recordingsCount = recordingsCount,
                onNavigateGallery = onNavigateGallery,
                onNavigateSettings = onNavigateSettings
            )

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                StretchPreviewViewport(
                    coordinator = coordinator,
                    config = config,
                    recorderState = recorderState,
                    hasCameraPermission = hasCameraPermission,
                    onRequestCameraPermission = onRequestCameraPermission,
                    onUpdateCropOffsets = onUpdateCropOffsets,
                    onResetCrop = onResetCrop
                )
            }

            AnimatedVisibility(
                visible = recorderState.errorMessage != null || recorderState.statusNote != null
            ) {
                val isError = recorderState.errorMessage != null
                val msg = recorderState.errorMessage ?: recorderState.statusNote.orEmpty()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isError) BroadcastCrimsonContainer else TelemetryCyanContainer,
                    border = BorderStroke(
                        1.dp,
                        if (isError) BroadcastCrimson.copy(alpha = 0.5f) else TelemetryCyan.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onDismissMessage() }
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = StudioTextPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            ChronometerDeck(
                status = recorderState.status,
                elapsedMs = recorderState.elapsedMs,
                audioLevel = recorderState.audioLevel,
                audioOption = config.audioSource
            )

            CaptureModeSelector(
                selectedMode = config.captureMode,
                enabled = isIdle,
                hasAnyCamera = capabilities.hasFrontCamera || capabilities.hasBackCamera,
                onSelectMode = onSelectMode
            )

            CompositionModeSelector(
                selectedMode = config.compositionMode,
                enabled = isIdle,
                onSelectMode = onSelectCompositionMode
            )

            if (config.compositionMode == CompositionMode.CROP || config.compositionMode == CompositionMode.AUTO) {
                LiveCropControlsDeck(
                    config = config,
                    enabled = !isStopping,
                    onUpdateCropOffsets = onUpdateCropOffsets,
                    onUpdateCropZoom = onUpdateCropZoom,
                    onResetCrop = onResetCrop
                )
            }

            OrientationSelector(
                selectedOrientation = config.orientation,
                selectedAspectPreset = config.aspectPreset,
                enabled = isIdle,
                onSelectOrientation = onSelectOrientation,
                onSelectAspectPreset = onSelectAspectPreset
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val cameraEnabled = config.captureMode.usesCamera &&
                    (capabilities.hasFrontCamera || capabilities.hasBackCamera)

                FilledTonalButton(
                    onClick = onToggleCameraLens,
                    enabled = cameraEnabled && !isStopping,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = StudioTextPrimary,
                        disabledContainerColor = StudioSurface,
                        disabledContentColor = StudioTextMuted
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("switch_camera_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = stringResource(R.string.cd_switch_camera),
                        tint = if (cameraEnabled) TelemetryCyan else StudioTextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (config.cameraLens == CameraLens.FRONT) "Câmera: Frontal" else "Câmera: Traseira",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onCycleAudioSource,
                    enabled = isIdle,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = StudioTextPrimary,
                        disabledContainerColor = StudioSurface,
                        disabledContentColor = StudioTextMuted
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("audio_cycle_button")
                ) {
                    Icon(
                        imageVector = when (config.audioSource) {
                            AudioSourceOption.NONE -> Icons.Default.MicOff
                            AudioSourceOption.INTERNAL -> Icons.Default.VolumeUp
                            else -> Icons.Default.Mic
                        },
                        contentDescription = null,
                        tint = if (config.audioSource == AudioSourceOption.NONE) StudioTextMuted else StudioEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Áudio: ${config.audioSource.shortLabel}",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (config.captureMode.usesCamera && hasCameraPermission) {
                LiveCameraControlsDeck(
                    config = config,
                    recorderState = recorderState,
                    enabled = !isStopping,
                    onSelectFramingMode = onSelectFramingMode,
                    onTogglePreviewMirror = onTogglePreviewMirror,
                    onToggleRecordingMirror = onToggleRecordingMirror,
                    onRotateCamera90 = onRotateCamera90,
                    onCameraZoomChange = onCameraZoomChange,
                    onToggleTorch = onToggleTorch,
                    onSelectPipCorner = onSelectPipCorner
                )
            }

            if (config.captureMode == CaptureMode.CAMERA && hasCameraPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                FilledTonalButton(
                    onClick = onEnterCameraPipWindow,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = TelemetryCyanContainer,
                        contentColor = TelemetryCyan
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("camera_pip_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Ver Você na Câmera (Mini Janela Flutuante)",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            val (srcW, srcH) = if (config.captureMode == CaptureMode.CAMERA) {
                recorderState.cameraSourceWidth to recorderState.cameraSourceHeight
            } else {
                recorderState.sourceWidth to recorderState.sourceHeight
            }
            TransportControlsBar(
                isIdle = isIdle,
                isRecording = isRecording,
                isPaused = isPaused,
                isStopping = isStopping,
                orientationLabel = config.effectiveRatioLabel(srcW, srcH),
                onStartRecording = onStartRecording,
                onPauseOrResume = onPauseOrResume,
                onStopRecording = onStopRecording
            )
        }
    }
}

@Composable
private fun StudioTopHeader(
    status: RecordingStatus,
    recordingsCount: Int,
    onNavigateGallery: () -> Unit,
    onNavigateSettings: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "recDot")
    val dotAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "StretchCast",
                style = MaterialTheme.typography.headlineSmall,
                color = StudioTextPrimary
            )

            val (bg, fg, label) = when (status) {
                RecordingStatus.IDLE -> Triple(StudioEmeraldContainer, StudioEmerald, "PRONTO")
                RecordingStatus.RECORDING -> Triple(BroadcastCrimsonContainer, BroadcastCrimson, "REC")
                RecordingStatus.PAUSED -> Triple(StudioAmberContainer, StudioAmber, "PAUSADO")
                RecordingStatus.STOPPING -> Triple(StudioSurfaceHighlight, StudioTextSecondary, "SALVANDO")
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(bg)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("recording_status_indicator"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (status == RecordingStatus.RECORDING) fg.copy(alpha = dotAlpha) else fg)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = fg,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onNavigateGallery,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("header_gallery_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = stringResource(R.string.cd_gallery),
                    tint = if (recordingsCount > 0) TelemetryCyan else StudioTextSecondary
                )
            }
            IconButton(
                onClick = onNavigateSettings,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("header_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = stringResource(R.string.cd_settings),
                    tint = StudioTextSecondary
                )
            }
        }
    }
}

@Composable
private fun ChronometerDeck(
    status: RecordingStatus,
    elapsedMs: Long,
    audioLevel: Float,
    audioOption: AudioSourceOption
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "CRONÔMETRO",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioTextMuted
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = formatChronometer(elapsedMs),
                    style = MaterialTheme.typography.displaySmall,
                    color = when (status) {
                        RecordingStatus.RECORDING -> BroadcastCrimson
                        RecordingStatus.PAUSED -> StudioAmber
                        else -> StudioTextPrimary
                    },
                    modifier = Modifier.testTag("chronometer_text")
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.width(120.dp)
            ) {
                Text(
                    text = if (audioOption == AudioSourceOption.NONE) "ÁUDIO MUDO" else "NÍVEL ÁUDIO",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioTextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (audioOption == AudioSourceOption.NONE) 0f else audioLevel.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (audioLevel > 0.85f) BroadcastCrimson else StudioEmerald,
                    trackColor = StudioSurfaceHighlight
                )
            }
        }
    }
}

@Composable
private fun CaptureModeSelector(
    selectedMode: CaptureMode,
    enabled: Boolean,
    hasAnyCamera: Boolean,
    onSelectMode: (CaptureMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "MODO DE CAPTURA",
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextMuted
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(StudioSurface)
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ModeTabButton(
                label = "Tela",
                icon = Icons.Default.ScreenShare,
                selected = selectedMode == CaptureMode.SCREEN,
                enabled = enabled,
                testTag = "mode_screen_button",
                onClick = { onSelectMode(CaptureMode.SCREEN) },
                modifier = Modifier.weight(1f)
            )
            ModeTabButton(
                label = "Câmera",
                icon = Icons.Default.Videocam,
                selected = selectedMode == CaptureMode.CAMERA,
                enabled = enabled && hasAnyCamera,
                testTag = "mode_camera_button",
                onClick = { onSelectMode(CaptureMode.CAMERA) },
                modifier = Modifier.weight(1f)
            )
            ModeTabButton(
                label = "Tela+Câm",
                icon = Icons.Default.PictureInPictureAlt,
                selected = selectedMode == CaptureMode.SCREEN_AND_CAMERA,
                enabled = enabled && hasAnyCamera,
                testTag = "mode_screen_camera_button",
                onClick = { onSelectMode(CaptureMode.SCREEN_AND_CAMERA) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CompositionModeSelector(
    selectedMode: CompositionMode,
    enabled: Boolean,
    onSelectMode: (CompositionMode) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "MODO DE COMPOSIÇÃO",
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextMuted
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(StudioSurface)
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeTabButton(
                    label = "Original",
                    icon = Icons.Default.AspectRatio,
                    selected = selectedMode == CompositionMode.ORIGINAL,
                    enabled = enabled,
                    testTag = "comp_original_button",
                    onClick = { onSelectMode(CompositionMode.ORIGINAL) },
                    modifier = Modifier.weight(1f)
                )
                ModeTabButton(
                    label = "Esticar",
                    icon = Icons.Default.Fullscreen,
                    selected = selectedMode == CompositionMode.STRETCH,
                    enabled = enabled,
                    testTag = "comp_stretch_button",
                    onClick = { onSelectMode(CompositionMode.STRETCH) },
                    modifier = Modifier.weight(1f)
                )
                ModeTabButton(
                    label = "Recortar",
                    icon = Icons.Default.Crop,
                    selected = selectedMode == CompositionMode.CROP,
                    enabled = enabled,
                    testTag = "comp_crop_button",
                    onClick = { onSelectMode(CompositionMode.CROP) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeTabButton(
                    label = "Preservar",
                    icon = Icons.Default.FitScreen,
                    selected = selectedMode == CompositionMode.PRESERVE,
                    enabled = enabled,
                    testTag = "comp_preserve_button",
                    onClick = { onSelectMode(CompositionMode.PRESERVE) },
                    modifier = Modifier.weight(1f)
                )
                ModeTabButton(
                    label = "Auto",
                    icon = Icons.Default.AutoAwesome,
                    selected = selectedMode == CompositionMode.AUTO,
                    enabled = enabled,
                    testTag = "comp_auto_button",
                    onClick = { onSelectMode(CompositionMode.AUTO) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LiveCropControlsDeck(
    config: RecordingConfig,
    enabled: Boolean,
    onUpdateCropOffsets: (Float, Float) -> Unit,
    onUpdateCropZoom: (Float) -> Unit,
    onResetCrop: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "RECORTE (CROP / ARRASTE O PREVIEW)",
                    style = MaterialTheme.typography.labelSmall,
                    color = TelemetryCyan,
                    fontWeight = FontWeight.Bold
                )
                Button(
                    onClick = onResetCrop,
                    enabled = enabled,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TelemetryCyanContainer,
                        contentColor = TelemetryCyan
                    ),
                    modifier = Modifier.height(30.dp)
                ) {
                    Icon(Icons.Default.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Centralizar", style = MaterialTheme.typography.labelSmall)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Pan X", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted, modifier = Modifier.width(36.dp))
                Slider(
                    value = config.cropOffsetX,
                    onValueChange = { onUpdateCropOffsets(it, config.cropOffsetY) },
                    enabled = enabled,
                    valueRange = -1f..1f,
                    colors = SliderDefaults.colors(thumbColor = TelemetryCyan, activeTrackColor = TelemetryCyan),
                    modifier = Modifier.weight(1f)
                )
                Text("Pan Y", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted, modifier = Modifier.width(36.dp))
                Slider(
                    value = config.cropOffsetY,
                    onValueChange = { onUpdateCropOffsets(config.cropOffsetX, it) },
                    enabled = enabled,
                    valueRange = -1f..1f,
                    colors = SliderDefaults.colors(thumbColor = TelemetryCyan, activeTrackColor = TelemetryCyan),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Zoom", style = MaterialTheme.typography.labelSmall, color = StudioTextMuted, modifier = Modifier.width(36.dp))
                Slider(
                    value = config.cropZoom,
                    onValueChange = onUpdateCropZoom,
                    enabled = enabled,
                    valueRange = 1f..3f,
                    colors = SliderDefaults.colors(thumbColor = TelemetryCyan, activeTrackColor = TelemetryCyan),
                    modifier = Modifier.weight(1f)
                )
                Text(String.format(Locale.US, "%.1f×", config.cropZoom), style = MaterialTheme.typography.labelSmall, color = StudioTextPrimary)
            }
        }
    }
}

@Composable
private fun OrientationSelector(
    selectedOrientation: VideoOrientation,
    selectedAspectPreset: AspectRatioPreset,
    enabled: Boolean,
    onSelectOrientation: (VideoOrientation) -> Unit,
    onSelectAspectPreset: (AspectRatioPreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "PROPORÇÃO E ORIENTAÇÃO DO VÍDEO",
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextMuted
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(StudioSurface)
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ModeTabButton(
                label = "Horizontal 16:9",
                icon = Icons.Default.CropLandscape,
                selected = selectedOrientation == VideoOrientation.HORIZONTAL && selectedAspectPreset == AspectRatioPreset.R_16_9,
                enabled = enabled,
                testTag = "orientation_horizontal_button",
                onClick = {
                    onSelectOrientation(VideoOrientation.HORIZONTAL)
                    onSelectAspectPreset(AspectRatioPreset.R_16_9)
                },
                modifier = Modifier.weight(1f)
            )
            ModeTabButton(
                label = "Vertical 9:16",
                icon = Icons.Default.CropPortrait,
                selected = selectedOrientation == VideoOrientation.VERTICAL && selectedAspectPreset == AspectRatioPreset.R_9_16,
                enabled = enabled,
                testTag = "orientation_vertical_button",
                onClick = {
                    onSelectOrientation(VideoOrientation.VERTICAL)
                    onSelectAspectPreset(AspectRatioPreset.R_9_16)
                },
                modifier = Modifier.weight(1f)
            )
            ModeTabButton(
                label = "Padrão (Orig.)",
                icon = Icons.Default.AspectRatio,
                selected = selectedAspectPreset == AspectRatioPreset.ORIGINAL,
                enabled = enabled,
                testTag = "aspect_original_button",
                onClick = { onSelectAspectPreset(AspectRatioPreset.ORIGINAL) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ModeTabButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) StudioSurfaceHighlight else Color.Transparent
    val contentColor = when {
        !enabled -> StudioTextMuted
        selected -> TelemetryCyan
        else -> StudioTextSecondary
    }

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(
                if (selected) Modifier.border(1.dp, TelemetryCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) StudioTextPrimary else contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TransportControlsBar(
    isIdle: Boolean,
    isRecording: Boolean,
    isPaused: Boolean,
    isStopping: Boolean,
    orientationLabel: String,
    onStartRecording: () -> Unit,
    onPauseOrResume: () -> Unit,
    onStopRecording: () -> Unit
) {
    if (isIdle) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(BroadcastCrimson, BroadcastCrimsonDark)
                    )
                )
                .clickable(onClick = onStartRecording)
                .testTag("record_button"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FiberManualRecord,
                    contentDescription = stringResource(R.string.cd_record_button),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "INICIAR GRAVAÇÃO $orientationLabel",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onPauseOrResume,
                enabled = !isStopping && (isRecording || isPaused),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isPaused) StudioEmerald else StudioSurfaceHighlight,
                    contentColor = if (isPaused) Color.Black else StudioTextPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp)
                    .testTag("pause_resume_button")
            ) {
                Icon(
                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = stringResource(
                        if (isPaused) R.string.cd_resume_button else R.string.cd_pause_button
                    ),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isPaused) "CONTINUAR" else "PAUSAR",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Button(
                onClick = onStopRecording,
                enabled = !isStopping,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BroadcastCrimson,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp)
                    .testTag("stop_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = stringResource(R.string.cd_stop_button),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isStopping) "SALVANDO..." else "PARAR",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun LiveCameraControlsDeck(
    config: RecordingConfig,
    recorderState: RecorderState,
    enabled: Boolean,
    onSelectFramingMode: (CameraFramingMode) -> Unit,
    onTogglePreviewMirror: () -> Unit,
    onToggleRecordingMirror: () -> Unit,
    onRotateCamera90: () -> Unit,
    onCameraZoomChange: (Float) -> Unit,
    onToggleTorch: () -> Unit,
    onSelectPipCorner: (PipCorner) -> Unit
) {
    val activePreviewMirrored = config.isMirroredFor(config.cameraLens, isForPreview = true)
    val activeRecMirrored = config.isMirroredFor(config.cameraLens, isForPreview = false)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "AJUSTES DA CÂMERA ${config.cameraLens.label.uppercase()} (AO VIVO)",
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val nextFraming = when (config.framingMode) {
                    CameraFramingMode.AUTO -> CameraFramingMode.STRETCH_FILL
                    CameraFramingMode.STRETCH_FILL -> CameraFramingMode.PRESERVE_ASPECT
                    CameraFramingMode.PRESERVE_ASPECT -> CameraFramingMode.AUTO
                }
                FilledTonalButton(
                    onClick = { onSelectFramingMode(nextFraming) },
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = StudioTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("camera_framing_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AspectRatio,
                        contentDescription = null,
                        tint = TelemetryCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = config.framingMode.shortLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onRotateCamera90,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = StudioTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("camera_rotate_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.RotateRight,
                        contentDescription = "Girar câmera 90 graus",
                        tint = TelemetryCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Girar ${config.cameraManualRotation}°",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (recorderState.hasFlashUnit) {
                    IconButton(
                        onClick = onToggleTorch,
                        enabled = enabled,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (recorderState.isTorchEnabled) TelemetryCyanContainer else StudioSurfaceElevated
                            )
                            .testTag("camera_torch_button")
                    ) {
                        Icon(
                            imageVector = if (recorderState.isTorchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "Alternar lanterna",
                            tint = if (recorderState.isTorchEnabled) TelemetryCyan else StudioTextSecondary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onTogglePreviewMirror,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (activePreviewMirrored) TelemetryCyanContainer else StudioSurfaceElevated,
                        contentColor = if (activePreviewMirrored) TelemetryCyan else StudioTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("camera_preview_mirror_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Flip,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (activePreviewMirrored) "Preview: Espelh." else "Preview: Normal",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onToggleRecordingMirror,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (activeRecMirrored) TelemetryCyanContainer else StudioSurfaceElevated,
                        contentColor = if (activeRecMirrored) TelemetryCyan else StudioTextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("camera_recording_mirror_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Flip,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (activeRecMirrored) "Vídeo: Espelh." else "Vídeo: Normal",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (recorderState.cameraMaxZoom > recorderState.cameraMinZoom + 0.05f) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ZoomIn,
                        contentDescription = null,
                        tint = TelemetryCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f×", recorderState.cameraZoomRatio),
                        style = MaterialTheme.typography.labelLarge,
                        color = StudioTextPrimary,
                        modifier = Modifier.width(42.dp)
                    )
                    Slider(
                        value = recorderState.cameraZoomRatio.coerceIn(
                            recorderState.cameraMinZoom,
                            recorderState.cameraMaxZoom
                        ),
                        onValueChange = onCameraZoomChange,
                        enabled = enabled,
                        valueRange = recorderState.cameraMinZoom..recorderState.cameraMaxZoom,
                        colors = SliderDefaults.colors(
                            thumbColor = TelemetryCyan,
                            activeTrackColor = TelemetryCyan
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("camera_zoom_slider")
                    )
                }
            }

            if (config.captureMode == CaptureMode.SCREEN_AND_CAMERA) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PipCorner.entries.forEach { corner ->
                        val shortName = when (corner) {
                            PipCorner.TOP_LEFT -> "Sup.E"
                            PipCorner.TOP_RIGHT -> "Sup.D"
                            PipCorner.BOTTOM_LEFT -> "Inf.E"
                            PipCorner.BOTTOM_RIGHT -> "Inf.D"
                        }
                        FilterChip(
                            selected = config.pipCorner == corner,
                            onClick = { onSelectPipCorner(corner) },
                            enabled = enabled,
                            label = { Text(shortName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryCyanContainer,
                                selectedLabelColor = TelemetryCyan
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

fun formatChronometer(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}
