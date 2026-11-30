package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AspectRatioPreset
import com.example.model.AudioSourceOption
import com.example.model.BitratePreset
import com.example.model.CameraFramingMode
import com.example.model.CameraMirrorMode
import com.example.model.CaptureMode
import com.example.model.CompositionMode
import com.example.model.HardwareCapabilities
import com.example.model.PipCorner
import com.example.model.RecordingConfig
import com.example.model.RecordingStatus
import com.example.model.VideoOrientation
import com.example.model.VideoResolutionPreset
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TelemetryCyan
import com.example.ui.theme.TelemetryCyanContainer

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    config: RecordingConfig,
    status: RecordingStatus,
    capabilities: HardwareCapabilities,
    onSelectOrientation: (VideoOrientation) -> Unit,
    onSelectFramingMode: (CameraFramingMode) -> Unit,
    onSelectMirrorMode: (CameraMirrorMode) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onSelectResolution: (VideoResolutionPreset) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectBitrate: (BitratePreset) -> Unit,
    onSelectAudioSource: (AudioSourceOption) -> Unit,
    onSelectPipCorner: (PipCorner) -> Unit,
    onSelectPipSizePercent: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isIdle = status == RecordingStatus.IDLE
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column {
                Text(
                    text = "Configurações de Saída",
                    style = MaterialTheme.typography.headlineSmall,
                    color = StudioTextPrimary
                )
                Text(
                    text = "Encoder AVC: ${capabilities.encoderName} • Saída ${config.orientation.label} (${config.orientation.ratioText})",
                    style = MaterialTheme.typography.bodyMedium,
                    color = StudioTextSecondary
                )
            }

            if (!isIdle) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = TelemetryCyanContainer,
                    border = BorderStroke(1.dp, TelemetryCyan.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "Pare a gravação atual para alterar orientação, resolução, FPS, bitrate ou áudio.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = StudioTextPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            SettingsSection(title = "ORIENTAÇÃO DO VÍDEO") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VideoOrientation.entries.forEach { orient ->
                        FilterChip(
                            selected = config.orientation == orient,
                            onClick = { onSelectOrientation(orient) },
                            enabled = isIdle,
                            label = { Text("${orient.label} (${orient.ratioText})") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryCyanContainer,
                                selectedLabelColor = TelemetryCyan
                            )
                        )
                    }
                }
            }

            SettingsSection(title = "CÂMERA: ENQUADRAMENTO E ESPELHAMENTO (AO VIVO)") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CameraFramingMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.framingMode == mode,
                                onClick = { onSelectFramingMode(mode) },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CameraMirrorMode.entries.forEach { mirror ->
                            FilterChip(
                                selected = config.mirrorMode == mirror,
                                onClick = { onSelectMirrorMode(mirror) },
                                label = { Text("Espelhar: ${mirror.label}") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Mini janela automática ao sair do app",
                                style = MaterialTheme.typography.titleSmall,
                                color = StudioTextPrimary
                            )
                            Text(
                                text = "Mostra você na câmera em janela flutuante ao gravar e ir para outro app",
                                style = MaterialTheme.typography.bodyMedium,
                                color = StudioTextSecondary
                            )
                        }
                        Switch(
                            checked = config.autoPipWhenRecording,
                            onCheckedChange = onToggleAutoPip,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = TelemetryCyan,
                                checkedTrackColor = TelemetryCyanContainer
                            )
                        )
                    }
                }
            }

            // 1. Resolução (Hardware-checked)
            SettingsSection(title = "RESOLUÇÃO DE EXPORTAÇÃO (${config.orientation.ratioText})") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    capabilities.resolutions.forEach { support ->
                        val selected = config.resolution == support.preset
                        val rowEnabled = isIdle && support.isSupported
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) StudioSurfaceHighlight else StudioSurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (selected) TelemetryCyan else StudioBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = rowEnabled) { onSelectResolution(support.preset) }
                                .testTag("res_option_${support.preset.name}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = support.preset.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (support.isSupported) StudioTextPrimary else StudioTextMuted,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = if (support.isSupported) {
                                            "FPS suportados: ${support.supportedFps.joinToString(", ")}"
                                        } else {
                                            "Não suportado pelo encoder de hardware"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (support.isSupported) StudioTextSecondary else StudioTextMuted
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selecionado",
                                        tint = TelemetryCyan
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. FPS
            SettingsSection(title = "TAXA DE QUADROS (FPS)") {
                val supportedFps = capabilities.supportedFpsFor(config.resolution)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(24, 30, 60).forEach { fps ->
                        val ok = fps in supportedFps
                        val selected = config.fps == fps
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFps(fps) },
                            enabled = isIdle && ok,
                            label = {
                                Text(
                                    text = if (ok) "$fps FPS" else "$fps FPS (N/D)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryCyanContainer,
                                selectedLabelColor = TelemetryCyan
                            ),
                            modifier = Modifier.testTag("fps_chip_$fps")
                        )
                    }
                }
            }

            // 3. Bitrate
            SettingsSection(title = "QUALIDADE / BITRATE H.264") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BitratePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = config.bitratePreset == preset,
                            onClick = { onSelectBitrate(preset) },
                            enabled = isIdle,
                            label = { Text(preset.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TelemetryCyanContainer,
                                selectedLabelColor = TelemetryCyan
                            ),
                            modifier = Modifier.testTag("bitrate_chip_${preset.name}")
                        )
                    }
                }
            }

            // 4. Audio Source
            SettingsSection(title = "CAPTURA DE ÁUDIO") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioSourceOption.entries.forEach { option ->
                        val internalBlocked = option.usesInternal && !capabilities.supportsInternalAudio
                        val selected = config.audioSource == option
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) StudioSurfaceHighlight else StudioSurfaceElevated,
                            border = BorderStroke(1.dp, if (selected) TelemetryCyan else StudioBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = isIdle && !internalBlocked) {
                                    onSelectAudioSource(option)
                                }
                                .testTag("audio_option_${option.name}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (!internalBlocked) StudioTextPrimary else StudioTextMuted
                                    )
                                    val subtitle = when {
                                        internalBlocked -> "Requer Android 10 ou superior"
                                        option.usesInternal -> "Funciona no Modo Tela / Tela+Câm quando permitido pelo app capturado"
                                        option.usesMic -> "Grava áudio do microfone do dispositivo"
                                        else -> "Gera arquivo MP4 sem trilha de áudio"
                                    }
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = StudioTextSecondary
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selecionado",
                                        tint = TelemetryCyan
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. PiP Position & Size (Tela + Câmera)
            SettingsSection(title = "CÂMERA PiP (MODO TELA + CÂMERA)") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PipCorner.entries.forEach { corner ->
                            FilterChip(
                                selected = config.pipCorner == corner,
                                onClick = { onSelectPipCorner(corner) },
                                label = { Text(corner.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Tamanho da janela PiP 16:9: ${config.pipSizePercent}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextSecondary
                        )
                        Slider(
                            value = config.pipSizePercent.toFloat(),
                            onValueChange = { onSelectPipSizePercent(it.toInt()) },
                            valueRange = 20f..42f,
                            colors = SliderDefaults.colors(
                                thumbColor = BroadcastCrimson,
                                activeTrackColor = BroadcastCrimson
                            )
                        )
                    }
                }
            }

            // 6. Pipeline Summary Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioSurface,
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = TelemetryCyan
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Pipeline Nativo OpenGL ES + MediaCodec",
                            style = MaterialTheme.typography.titleSmall,
                            color = StudioTextPrimary
                        )
                        Text(
                            text = "As texturas OES de VirtualDisplay (MediaProjection) e CameraX são mapeadas em um quad completo [-1..1] no surface H.264 16:9 sem barras pretas e sem corte automático.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = StudioTextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = StudioSurface,
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextMuted
            )
            content()
        }
    }
}
