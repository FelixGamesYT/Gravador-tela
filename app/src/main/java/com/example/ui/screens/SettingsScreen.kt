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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    onSelectCompositionMode: (CompositionMode) -> Unit,
    onSelectAspectPreset: (AspectRatioPreset) -> Unit,
    onUpdateCustomDimensions: (Int, Int) -> Unit,
    onUpdateCropOffsets: (Float, Float) -> Unit,
    onUpdateCropZoom: (Float) -> Unit,
    onResetCrop: () -> Unit,
    onSelectFramingMode: (CameraFramingMode) -> Unit,
    onToggleFrontPreviewMirror: (Boolean) -> Unit,
    onToggleFrontRecordingMirror: (Boolean) -> Unit,
    onToggleBackPreviewMirror: (Boolean) -> Unit,
    onToggleBackRecordingMirror: (Boolean) -> Unit,
    onSelectCameraManualRotation: (Int) -> Unit,
    onToggleAutoPip: (Boolean) -> Unit,
    onSelectResolution: (VideoResolutionPreset) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectBitrate: (BitratePreset) -> Unit,
    onSelectAudioSource: (AudioSourceOption) -> Unit,
    onMicGainChange: (Float) -> Unit,
    onInternalAudioGainChange: (Float) -> Unit,
    onSelectPipCorner: (PipCorner) -> Unit,
    onSelectPipSizePercent: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isIdle = status == RecordingStatus.IDLE
    val scrollState = rememberScrollState()

    var customWText by remember(config.customWidth) { mutableStateOf(config.customWidth.toString()) }
    var customHText by remember(config.customHeight) { mutableStateOf(config.customHeight.toString()) }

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
                    text = "Encoder AVC: ${capabilities.encoderName} • Modo ${config.compositionMode.label} • Proporção ${config.aspectPreset.label}",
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

            // MODOS DE COMPOSIÇÃO
            SettingsSection(title = "MODO DE COMPOSIÇÃO") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Escolha como o conteúdo é adaptado ao quadro final de vídeo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioTextSecondary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CompositionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.compositionMode == mode,
                                onClick = { onSelectCompositionMode(mode) },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }
                    val modeHelp = when (config.compositionMode) {
                        CompositionMode.ORIGINAL -> "Mantém a proporção original da fonte sem esticar nem recortar."
                        CompositionMode.STRETCH -> "Estica e deforma a imagem para preencher 100% do quadro sem barras pretas e sem cortes (modo clássico)."
                        CompositionMode.CROP -> "Preenche o quadro cortando o excesso das bordas sem deformar. Permite ajuste manual de posição e zoom."
                        CompositionMode.PRESERVE -> "Mantém o conteúdo inteiro proporcional, inserindo bordas pretas nas áreas restantes."
                        CompositionMode.AUTO -> "Preserva a proporção original automaticamente, ou usa o recorte manual se você ajustar zoom ou posição."
                    }
                    Text(
                        text = modeHelp,
                        style = MaterialTheme.typography.bodySmall,
                        color = TelemetryCyan
                    )
                }
            }

            // PROPORÇÃO DO VÍDEO
            SettingsSection(title = "PROPORÇÃO DE VÍDEO (ASPECT RATIO)") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AspectRatioPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = config.aspectPreset == preset,
                                onClick = { onSelectAspectPreset(preset) },
                                label = { Text(preset.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }

                    if (config.aspectPreset == AspectRatioPreset.CUSTOM) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Dimensões Personalizadas (Pixels):",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioTextMuted
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = customWText,
                                    onValueChange = {
                                        customWText = it.filter { ch -> ch.isDigit() }
                                        val w = customWText.toIntOrNull() ?: 1920
                                        val h = customHText.toIntOrNull() ?: 1080
                                        onUpdateCustomDimensions(w, h)
                                    },
                                    label = { Text("Largura") },
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = customHText,
                                    onValueChange = {
                                        customHText = it.filter { ch -> ch.isDigit() }
                                        val w = customWText.toIntOrNull() ?: 1920
                                        val h = customHText.toIntOrNull() ?: 1080
                                        onUpdateCustomDimensions(w, h)
                                    },
                                    label = { Text("Altura") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "1920×1080" to (1920 to 1080),
                                    "1080×1920" to (1080 to 1920),
                                    "1440×1080" to (1440 to 1080),
                                    "1080×1080" to (1080 to 1080),
                                    "2560×1080" to (2560 to 1080)
                                ).forEach { (txt, dims) ->
                                    OutlinedButton(
                                        onClick = {
                                            customWText = dims.first.toString()
                                            customHText = dims.second.toString()
                                            onUpdateCustomDimensions(dims.first, dims.second)
                                        }
                                    ) {
                                        Text(txt, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // CONTROLES DE RECORTE (CROP MANUAL)
            if (config.compositionMode == CompositionMode.CROP || config.compositionMode == CompositionMode.AUTO) {
                SettingsSection(title = "AJUSTES DE ENQUADRAMENTO E RECORTE") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Posicione a área de corte ou amplie o enquadramento manualmente:",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )

                        // Offset X
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Posição Horizontal (Pan X)", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                Text(String.format(java.util.Locale.US, "%.2f", config.cropOffsetX), style = MaterialTheme.typography.bodyMedium, color = TelemetryCyan)
                            }
                            Slider(
                                value = config.cropOffsetX,
                                onValueChange = { onUpdateCropOffsets(it, config.cropOffsetY) },
                                valueRange = -1f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = TelemetryCyan,
                                    activeTrackColor = TelemetryCyan
                                )
                            )
                        }

                        // Offset Y
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Posição Vertical (Pan Y)", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                Text(String.format(java.util.Locale.US, "%.2f", config.cropOffsetY), style = MaterialTheme.typography.bodyMedium, color = TelemetryCyan)
                            }
                            Slider(
                                value = config.cropOffsetY,
                                onValueChange = { onUpdateCropOffsets(config.cropOffsetX, it) },
                                valueRange = -1f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = TelemetryCyan,
                                    activeTrackColor = TelemetryCyan
                                )
                            )
                        }

                        // Zoom
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Zoom do Recorte", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                Text(String.format(java.util.Locale.US, "%.2f×", config.cropZoom), style = MaterialTheme.typography.bodyMedium, color = TelemetryCyan)
                            }
                            Slider(
                                value = config.cropZoom,
                                onValueChange = { onUpdateCropZoom(it) },
                                valueRange = 1f..3f,
                                colors = SliderDefaults.colors(
                                    thumbColor = TelemetryCyan,
                                    activeTrackColor = TelemetryCyan
                                )
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onResetCrop,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = TelemetryCyanContainer,
                                    contentColor = TelemetryCyan
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = null)
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Centralizar Recorte")
                            }
                            OutlinedButton(
                                onClick = onResetCrop,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Restaurar")
                            }
                        }
                    }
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

            SettingsSection(title = "CÂMERA: ENQUADRAMENTO, ROTAÇÃO E ESPELHAMENTO") {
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

                    Text(
                        text = "Rotação Manual Adicional (0° = automático pelo sensor)",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioTextMuted
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0, 90, 180, 270).forEach { deg ->
                            FilterChip(
                                selected = config.cameraManualRotation == deg,
                                onClick = { onSelectCameraManualRotation(deg) },
                                label = { Text("${deg}°") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TelemetryCyanContainer,
                                    selectedLabelColor = TelemetryCyan
                                )
                            )
                        }
                    }

                    MirrorToggleRow(
                        title = "Espelhar Frontal no Preview",
                        subtitle = "Visão de espelho natural ao se olhar na tela",
                        checked = config.frontPreviewMirrored,
                        onCheckedChange = onToggleFrontPreviewMirror
                    )
                    MirrorToggleRow(
                        title = "Espelhar Frontal na Gravação",
                        subtitle = "Desative para salvar textos e camisas legíveis no MP4",
                        checked = config.frontRecordingMirrored,
                        onCheckedChange = onToggleFrontRecordingMirror
                    )
                    MirrorToggleRow(
                        title = "Espelhar Traseira no Preview",
                        subtitle = "Padrão desativado para manter o enquadramento fiel",
                        checked = config.backPreviewMirrored,
                        onCheckedChange = onToggleBackPreviewMirror
                    )
                    MirrorToggleRow(
                        title = "Espelhar Traseira na Gravação",
                        subtitle = "Padrão desativado para gravação normal sem inversão",
                        checked = config.backRecordingMirrored,
                        onCheckedChange = onToggleBackRecordingMirror
                    )

                    MirrorToggleRow(
                        title = "Mini janela automática ao sair do app",
                        subtitle = "Ativa apenas no modo Somente Câmera (evita câmera duplicada sobre a tela em Tela + Câmera)",
                        checked = config.autoPipWhenRecording,
                        onCheckedChange = onToggleAutoPip
                    )
                }
            }

            // 1. Resolução (Hardware-checked)
            val isVertical = config.orientation == VideoOrientation.VERTICAL
            SettingsSection(title = "RESOLUÇÃO DE EXPORTAÇÃO (${config.aspectPreset.label})") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    capabilities.resolutions.forEach { support ->
                        val supportedInOrientation = if (isVertical) support.supportsVertical else support.isSupported
                        val fpsInOrientation = if (isVertical) support.verticalSupportedFps else support.supportedFps
                        val selected = config.resolution == support.preset
                        val rowEnabled = isIdle && supportedInOrientation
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
                                        color = if (supportedInOrientation) StudioTextPrimary else StudioTextMuted,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    Text(
                                        text = if (supportedInOrientation && fpsInOrientation.isNotEmpty()) {
                                            "FPS reais suportados: ${fpsInOrientation.joinToString(", ")}"
                                        } else {
                                            "Não suportado pelo encoder de hardware nesta orientação"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (supportedInOrientation) StudioTextSecondary else StudioTextMuted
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
                val supportedFps = capabilities.supportedFpsFor(config.resolution, vertical = isVertical)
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

                    if (config.audioSource.usesMic) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Ganho do Microfone", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                Text("${(config.micGain * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = TelemetryCyan)
                            }
                            Slider(
                                value = config.micGain,
                                onValueChange = onMicGainChange,
                                valueRange = 0f..2f,
                                colors = SliderDefaults.colors(
                                    thumbColor = TelemetryCyan,
                                    activeTrackColor = TelemetryCyan
                                )
                            )
                        }
                    }

                    if (config.audioSource.usesInternal) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Ganho do Áudio Interno", style = MaterialTheme.typography.bodyMedium, color = StudioTextPrimary)
                                Text("${(config.internalAudioGain * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = TelemetryCyan)
                            }
                            Slider(
                                value = config.internalAudioGain,
                                onValueChange = onInternalAudioGainChange,
                                valueRange = 0f..2f,
                                colors = SliderDefaults.colors(
                                    thumbColor = TelemetryCyan,
                                    activeTrackColor = TelemetryCyan
                                )
                            )
                        }
                    }

                    if (config.audioSource == AudioSourceOption.MIC_AND_INTERNAL) {
                        Text(
                            text = "Captura em threads independentes com alinhamento por timestamp monotônico e limitador suave anti-clipping.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TelemetryCyan
                        )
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
                            text = "Tamanho da janela PiP: ${config.pipSizePercent}%",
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
                            text = "As texturas OES de VirtualDisplay e CameraX compartilham um relógio monotônico único com o mixer de áudio e respeitam o modo selecionado (Esticar clássico, Original, Recorte, Preservar ou Auto) de forma idêntica entre preview e MP4 final.",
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
private fun MirrorToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = StudioTextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TelemetryCyan,
                checkedTrackColor = TelemetryCyanContainer
            )
        )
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
