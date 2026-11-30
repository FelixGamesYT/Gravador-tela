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
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.CaptureMode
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

    val isCameraActive = config.captureMode.usesCamera && hasCameraPermission
    val isHorizontal = config.orientation == VideoOrientation.HORIZONTAL
    val previewAspect = if (isHorizontal) 16f / 9f else 9f / 16f

    val containerModifier = if (isPipWindowMode) {
        modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        modifier
            .then(
                if (isHorizontal) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier.heightIn(max = 320.dp)
                }
            )
            .aspectRatio(previewAspect, matchHeightConstraintsFirst = !isHorizontal)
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
            .testTag("preview_16_9_viewport")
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

        if (!isPipWindowMode) {
            if (isHorizontal) {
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
                        text = "${config.orientation.ratioText} • ${config.outputTag()} • ${config.fps} FPS",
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
                        text = "${config.orientation.ratioText} • ${config.outputTag()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextPrimary
                    )
                }
            }

            val (srcW, srcH) = when (config.captureMode) {
                CaptureMode.CAMERA -> recorderState.cameraSourceWidth to recorderState.cameraSourceHeight
                else -> recorderState.sourceWidth to recorderState.sourceHeight
            }
            if (srcW > 0 && srcH > 0) {
                val srcAspect = srcW.toFloat() / srcH.toFloat()
                val targetAspect = if (isHorizontal) 16f / 9f else 9f / 16f
                val stretch = targetAspect / srcAspect
                val stretchLabel = if (kotlin.math.abs(stretch - 1f) < 0.06f) {
                    String.format(
                        Locale.US,
                        "%d×%d → %s (1:1)",
                        srcW,
                        srcH,
                        config.orientation.ratioText
                    )
                } else {
                    String.format(
                        Locale.US,
                        "%d×%d → %s (%.2f×)",
                        srcW,
                        srcH,
                        config.orientation.ratioText,
                        stretch
                    )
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
                        text = stretchLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = TelemetryCyan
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
    val srcW = recorderState.sourceWidth.coerceAtLeast(1080)
    val srcH = recorderState.sourceHeight.coerceAtLeast(2400)

    Box(
        modifier = modifier.background(
            Brush.radialGradient(
                colors = listOf(StudioSurfaceElevated, StudioSurface)
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val stepX = w / 6f
            val stepY = h / 4f
            for (i in 1..5) {
                drawLine(
                    color = StudioBorder.copy(alpha = 0.4f),
                    start = Offset(stepX * i, 0f),
                    end = Offset(stepX * i, h),
                    strokeWidth = 1f
                )
            }
            for (j in 1..3) {
                drawLine(
                    color = StudioBorder.copy(alpha = 0.4f),
                    start = Offset(0f, stepY * j),
                    end = Offset(w, stepY * j),
                    strokeWidth = 1f
                )
            }

            val innerW = (w * 0.42f).coerceAtMost(h * 0.45f)
            val innerH = h * 0.72f
            val innerLeft = (w - innerW) / 2f
            val innerTop = (h - innerH) / 2f
            drawRoundRect(
                color = TelemetryCyan.copy(alpha = 0.45f),
                topLeft = Offset(innerLeft, innerTop),
                size = Size(innerW, innerH),
                cornerRadius = CornerRadius(12f, 12f),
                style = Stroke(
                    width = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            )

            drawRoundRect(
                color = BroadcastCrimson.copy(alpha = 0.55f),
                topLeft = Offset(12f, 12f),
                size = Size(w - 24f, h - 24f),
                cornerRadius = CornerRadius(14f, 14f),
                style = Stroke(width = 2.5f)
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
                    "Capturando Tela (${config.orientation.label})"
                } else {
                    "Modo Tela • ${config.orientation.label} ${config.orientation.ratioText}"
                },
                style = MaterialTheme.typography.titleSmall,
                color = StudioTextPrimary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${srcW}×${srcH} esticado para ${config.outputTag()} sem barras pretas",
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
