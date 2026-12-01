package com.example.ui.components

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.AspectRatioPreset
import com.example.model.CaptureMode
import com.example.model.CompositionMath
import com.example.model.CompositionMode
import com.example.model.RecorderState
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
import com.example.model.VideoOrientation
import com.example.recording.RecordingCoordinator
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TelemetryCyan
import java.util.Locale

@Composable
fun StretchPreviewViewport(
    coordinator: RecordingCoordinator,
    config: RecordingConfig,
    recorderState: RecorderState,
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    isPipWindowMode: Boolean = false,
    onUpdateCropOffsets: ((Float, Float) -> Unit)? = null,
    onResetCrop: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "previewPulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    LaunchedEffect(isPipWindowMode) {
        coordinator.setSelfViewPipWindow(isPipWindowMode)
    }

    val isCameraActive = config.captureMode.usesCamera && hasCameraPermission
    val (srcW, srcH) = when (config.captureMode) {
        CaptureMode.CAMERA -> recorderState.cameraSourceWidth to recorderState.cameraSourceHeight
        else -> recorderState.sourceWidth to recorderState.sourceHeight
    }
    val previewAspect = CompositionMath.targetAspect(config, srcW, srcH)
    val isWide = previewAspect >= 1f

    val dragModifier = if (!isPipWindowMode &&
        (config.compositionMode == CompositionMode.CROP || config.compositionMode == CompositionMode.AUTO) &&
        onUpdateCropOffsets != null
    ) {
        Modifier.pointerInput(config.compositionMode, config.cropZoom) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                val sensitivity = 320f * config.cropZoom
                val newX = (config.cropOffsetX + dragAmount.x / sensitivity).coerceIn(-1f, 1f)
                val newY = (config.cropOffsetY - dragAmount.y / sensitivity).coerceIn(-1f, 1f)
                onUpdateCropOffsets(newX, newY)
            }
        }
    } else Modifier

    val containerModifier = if (isPipWindowMode) {
        modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        modifier
            .then(
                if (isWide) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.heightIn(max = 340.dp)
                }
            )
            .aspectRatio(previewAspect.coerceIn(0.4f, 2.5f), matchHeightConstraintsFirst = !isWide)
            .clip(RoundedCornerShape(16.dp))
            .background(StudioSurface)
            .border(
                width = 1.dp,
                color = when (recorderState.status) {
                    RecordingStatus.RECORDING -> BroadcastCrimson.copy(alpha = pulseAlpha)
                    RecordingStatus.PAUSED -> Color(0xFFF59E0B).copy(alpha = 0.7f)
                    else -> StudioBorder
                },
                shape = RoundedCornerShape(16.dp)
            )
            .then(dragModifier)
            .testTag("preview_viewport")
    }

    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        if (isCameraActive) {
            val attachedSurfaceRef = remember { arrayOfNulls<SurfaceTexture>(1) }
            val surfaceListener = remember(coordinator) {
                object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surface: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        attachedSurfaceRef[0] = surface
                        coordinator.onPreviewAttached(surface, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surface: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        coordinator.onPreviewSizeChanged(width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        if (attachedSurfaceRef[0] === surface) {
                            attachedSurfaceRef[0] = null
                        }
                        coordinator.onPreviewDetached(surface)
                        return false
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                }
            }

            DisposableEffect(coordinator) {
                onDispose {
                    val staleSurface = attachedSurfaceRef[0]
                    if (staleSurface != null) {
                        attachedSurfaceRef[0] = null
                        coordinator.onPreviewDetached(staleSurface)
                    }
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = true
                        surfaceTextureListener = surfaceListener
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else if (config.captureMode.usesCamera && !hasCameraPermission) {
            CameraPermissionOverlay(
                onRequestCameraPermission = onRequestCameraPermission,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ScreenModeMonitorCanvas(
                config = config,
                recorderState = recorderState,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!isPipWindowMode && config.compositionMode == CompositionMode.CROP) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                drawLine(Color.White.copy(alpha = 0.22f), Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1f, pathEffect = dash)
                drawLine(Color.White.copy(alpha = 0.22f), Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1f, pathEffect = dash)
                drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1f, pathEffect = dash)
                drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1f, pathEffect = dash)
            }
        }

        if (!isPipWindowMode) {
            val outTag = config.outputTag(srcW, srcH)
            val ratioTag = config.effectiveRatioLabel(srcW, srcH)

            if (isWide) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AspectRatio,
                        contentDescription = null,
                        tint = TelemetryCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "$ratioTag • $outTag • ${config.fps} FPS",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextPrimary
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (recorderState.status == RecordingStatus.RECORDING) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(BroadcastCrimson.copy(alpha = pulseAlpha))
                        )
                    }
                    Text(
                        text = when (config.captureMode) {
                            CaptureMode.SCREEN -> "TELA"
                            CaptureMode.CAMERA -> "CÂMERA ${config.cameraLens.label.uppercase()}"
                            CaptureMode.SCREEN_AND_CAMERA -> "TELA + CÂMERA"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (recorderState.status == RecordingStatus.RECORDING) BroadcastCrimson else StudioTextSecondary
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (recorderState.status == RecordingStatus.RECORDING) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(BroadcastCrimson.copy(alpha = pulseAlpha))
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.AspectRatio,
                        contentDescription = null,
                        tint = TelemetryCyan,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "$ratioTag • $outTag • ${config.fps} FPS",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextPrimary
                    )
                }
            }

            if (srcW > 0 && srcH > 0) {
                val srcAspect = srcW.toFloat() / srcH.toFloat()
                val stretch = previewAspect / srcAspect
                val stretchLabel = if (kotlin.math.abs(stretch - 1f) < 0.06f) {
                    String.format(Locale.US, "%d×%d → %s (1:1)", srcW, srcH, ratioTag)
                } else {
                    String.format(Locale.US, "%d×%d → %s (%.2f×)", srcW, srcH, ratioTag, stretch)
                }

                val infoBadgeText = when (config.compositionMode) {
                    CompositionMode.ORIGINAL -> "$srcW×$srcH → $outTag • PADRÃO"
                    CompositionMode.STRETCH -> "$stretchLabel • ESTICAR"
                    CompositionMode.CROP -> "$srcW×$srcH → $outTag • RECORTAR (${String.format(Locale.US, "%.1f", config.cropZoom)}×)"
                    CompositionMode.PRESERVE -> "$srcW×$srcH → $outTag • PRESERVAR"
                    CompositionMode.AUTO -> "$srcW×$srcH → $outTag • AUTO"
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = infoBadgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = TelemetryCyan
                    )
                }
            }

            if ((config.compositionMode == CompositionMode.CROP || config.compositionMode == CompositionMode.AUTO) &&
                onResetCrop != null
            ) {
                IconButton(
                    onClick = onResetCrop,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.75f))
                ) {
                    Icon(
                        imageVector = Icons.Default.CenterFocusStrong,
                        contentDescription = "Centralizar Recorte",
                        tint = TelemetryCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenModeMonitorCanvas(
    config: RecordingConfig,
    recorderState: RecorderState,
    modifier: Modifier = Modifier
) {
    val srcW = recorderState.sourceWidth.takeIf { it > 0 } ?: 1080
    val srcH = recorderState.sourceHeight.takeIf { it > 0 } ?: 2400
    val outW = config.outputWidth(srcW, srcH)
    val outH = config.outputHeight(srcW, srcH)
    val xform = CompositionMath.computeTransform(
        mode = config.compositionMode,
        srcW = srcW,
        srcH = srcH,
        targetW = outW,
        targetH = outH,
        cropOffsetX = config.cropOffsetX,
        cropOffsetY = config.cropOffsetY,
        cropZoom = config.cropZoom
    )

    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val quadW = w * xform.scaleX
            val quadH = h * xform.scaleY
            val left = (w - quadW) / 2f + (xform.translateX * w * 0.5f)
            val top = (h - quadH) / 2f - (xform.translateY * h * 0.5f)

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(StudioSurfaceElevated, StudioSurface)
                ),
                topLeft = Offset(left, top),
                size = Size(quadW, quadH)
            )

            val stepX = quadW / 6f
            val stepY = quadH / 4f
            for (i in 1..5) {
                drawLine(
                    color = StudioBorder.copy(alpha = 0.45f),
                    start = Offset(left + stepX * i, top),
                    end = Offset(left + stepX * i, top + quadH),
                    strokeWidth = 1f
                )
            }
            for (j in 1..3) {
                drawLine(
                    color = StudioBorder.copy(alpha = 0.45f),
                    start = Offset(left, top + stepY * j),
                    end = Offset(left + quadW, top + stepY * j),
                    strokeWidth = 1f
                )
            }

            drawRoundRect(
                color = TelemetryCyan.copy(alpha = 0.55f),
                topLeft = Offset(left + 4f, top + 4f),
                size = Size((quadW - 8f).coerceAtLeast(4f), (quadH - 8f).coerceAtLeast(4f)),
                cornerRadius = CornerRadius(10f, 10f),
                style = Stroke(width = 2.5f)
            )

            drawRoundRect(
                color = BroadcastCrimson.copy(alpha = 0.55f),
                topLeft = Offset(8f, 8f),
                size = Size((w - 16f).coerceAtLeast(4f), (h - 16f).coerceAtLeast(4f)),
                cornerRadius = CornerRadius(14f, 14f),
                style = Stroke(
                    width = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ScreenShare,
                contentDescription = null,
                tint = if (recorderState.status == RecordingStatus.RECORDING) BroadcastCrimson else TelemetryCyan,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (recorderState.status == RecordingStatus.RECORDING) {
                    "Capturando Tela (${config.effectiveRatioLabel(srcW, srcH)})"
                } else {
                    "Modo Tela • ${config.effectiveRatioLabel(srcW, srcH)}"
                },
                style = MaterialTheme.typography.titleSmall,
                color = StudioTextPrimary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            val summaryText = when (xform.effectiveMode) {
                CompositionMode.STRETCH -> "${srcW}×${srcH} esticado para ${outW}×${outH} sem barras pretas"
                CompositionMode.CROP -> "${srcW}×${srcH} recortado para ${outW}×${outH} (zoom ${String.format(Locale.US, "%.1f", config.cropZoom)}×)"
                CompositionMode.PRESERVE, CompositionMode.ORIGINAL -> "${srcW}×${srcH} preservado em ${outW}×${outH}"
                CompositionMode.AUTO -> "${srcW}×${srcH} ajustado automaticamente para ${outW}×${outH}"
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodyMedium,
                color = StudioTextSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun CameraPermissionOverlay(
    onRequestCameraPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(StudioSurfaceElevated)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.CameraAlt,
            contentDescription = null,
            tint = TelemetryCyan,
            modifier = Modifier.size(34.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Permissão de Câmera Necessária",
            style = MaterialTheme.typography.titleSmall,
            color = StudioTextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Autorize o uso da câmera para visualizar e gravar.",
            style = MaterialTheme.typography.bodyMedium,
            color = StudioTextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        FilledTonalButton(
            onClick = onRequestCameraPermission,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = TelemetryCyan.copy(alpha = 0.18f),
                contentColor = TelemetryCyan
            ),
            modifier = Modifier.testTag("grant_camera_button")
        ) {
            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Autorizar Câmera")
        }
    }
}
