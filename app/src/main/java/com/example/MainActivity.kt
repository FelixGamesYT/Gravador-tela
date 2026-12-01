package com.example

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.logging.AppLogger
import com.example.model.CaptureMode
import com.example.model.RecordingStatus
import com.example.model.VideoOrientation
import com.example.ui.components.StretchPreviewViewport
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioHomeScreen
import com.example.ui.theme.StretchCastTheme
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import com.example.ui.theme.TelemetryCyan
import com.example.ui.theme.TelemetryCyanContainer
import com.example.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.launch

const val ROUTE_STUDIO = "studio"
const val ROUTE_GALLERY = "gallery"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_LOGS = "logs"

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_SELF_VIEW = "extra_open_self_view"
    }

    private val isInPipState = mutableStateOf(false)
    private val openSelfViewTrigger = mutableStateOf(0)
    private var shouldAutoPipOnLeave: Boolean = false
    private var currentPipAspect: Rational = Rational(16, 9)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(StudioBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(StudioSurface.toArgb())
        )
        addOnPictureInPictureModeChangedListener(Consumer<PictureInPictureModeChangedInfo> { info ->
            isInPipState.value = info.isInPictureInPictureMode
        })
        if (intent?.getBooleanExtra(EXTRA_OPEN_SELF_VIEW, false) == true) {
            openSelfViewTrigger.value += 1
        }
        setContent {
            StretchCastTheme {
                StretchCastApp(
                    isInPipMode = isInPipState.value,
                    openSelfViewTrigger = openSelfViewTrigger.value,
                    onAutoPipStateChanged = { shouldAuto, ratio ->
                        shouldAutoPipOnLeave = shouldAuto
                        currentPipAspect = ratio
                    },
                    onRequestPipMode = { ratio ->
                        enterPipWithAspect(ratio)
                    }
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (shouldAutoPipOnLeave && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPipState.value) {
            enterPipWithAspect(currentPipAspect)
        }
    }

    private fun enterPipWithAspect(rawRatio: Rational) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Android requires PictureInPicture aspect ratio within [1/2.39, 2.39]
            val f = rawRatio.toFloat().coerceIn(0.45f, 2.25f)
            val safeRatio = Rational((f * 100f).toInt(), 100)
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(safeRatio)
                        .build()
                )
            }.onFailure {
                AppLogger.w("MainActivity", "PiP não suportado neste dispositivo: ${it.message}")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_SELF_VIEW, false)) {
            openSelfViewTrigger.value += 1
        }
    }
}

@Composable
fun StretchCastApp(
    isInPipMode: Boolean,
    openSelfViewTrigger: Int,
    onAutoPipStateChanged: (Boolean, Rational) -> Unit,
    onRequestPipMode: (Rational) -> Unit,
    viewModel: StudioViewModel = viewModel()
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_STUDIO

    val config by viewModel.config.collectAsStateWithLifecycle()
    val recorderState by viewModel.recorderState.collectAsStateWithLifecycle()
    val hardwareCapabilities by viewModel.hardwareCapabilities.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val thumbnails by viewModel.thumbnails.collectAsStateWithLifecycle()
    val isGalleryLoading by viewModel.isGalleryLoading.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.CAMERA))
    }
    var permissionDialogMessage by remember { mutableStateOf<String?>(null) }
    var pendingRecordAfterPermissions by remember { mutableStateOf(false) }
    var showBatteryOptDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                showBatteryOptDialog = true
            }
        }
    }

    val (pipW, pipH) = remember(config, recorderState.sourceWidth, recorderState.sourceHeight, recorderState.cameraSourceWidth, recorderState.cameraSourceHeight) {
        val srcW = if (config.captureMode == CaptureMode.CAMERA) recorderState.cameraSourceWidth else recorderState.sourceWidth
        val srcH = if (config.captureMode == CaptureMode.CAMERA) recorderState.cameraSourceHeight else recorderState.sourceHeight
        config.outputWidth(srcW, srcH) to config.outputHeight(srcW, srcH)
    }
    val currentPipRational = remember(pipW, pipH) {
        Rational(pipW.coerceAtLeast(16), pipH.coerceAtLeast(16))
    }

    LaunchedEffect(
        recorderState.status,
        config.captureMode,
        config.autoPipWhenRecording,
        currentPipRational,
        hasCameraPermission
    ) {
        val shouldAuto = recorderState.status == RecordingStatus.RECORDING &&
            config.captureMode.usesCamera &&
            config.autoPipWhenRecording &&
            hasCameraPermission
        onAutoPipStateChanged(shouldAuto, currentPipRational)
    }

    if (showBatteryOptDialog) {
        AlertDialog(
            onDismissRequest = { showBatteryOptDialog = false },
            containerColor = StudioSurfaceElevated,
            titleContentColor = StudioTextPrimary,
            textContentColor = StudioTextSecondary,
            title = { Text("Desligue a otimização de bateria desse app") },
            text = { Text("Desligue a otimização de bateria desse app para evitar interrupções, travamentos ou encerramentos inesperados em gravações longas.") },
            confirmButton = {
                Button(
                    onClick = {
                        showBatteryOptDialog = false
                        runCatching {
                            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }.onFailure {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null)
                                    )
                                )
                            }
                        }
                    }
                ) {
                    Text("Abrir Configurações")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatteryOptDialog = false }) {
                    Text("Depois", color = StudioTextSecondary)
                }
            }
        )
    }

    if (isInPipMode) {
        StretchPreviewViewport(
            coordinator = viewModel.coordinator,
            config = config,
            recorderState = recorderState,
            hasCameraPermission = hasCameraPermission,
            onRequestCameraPermission = {},
            isPipWindowMode = true
        )
        return
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            AppLogger.i("MainActivity", "Permissão MediaProjection concedida pelo usuário.")
            viewModel.startRecordingWithProjection(result.resultCode, result.data!!)
        } else {
            AppLogger.w("MainActivity", "Captura de tela cancelada no diálogo do sistema.")
            scope.launch {
                snackbarHostState.showSnackbar("Captura de tela cancelada pelo usuário.")
            }
        }
    }

    fun launchScreenCaptureOrCamera() {
        if (config.captureMode.usesScreen) {
            val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpManager.createScreenCaptureIntent())
        } else {
            viewModel.startCameraOnlyRecording()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasCameraPermission = hasPermission(context, Manifest.permission.CAMERA)
        if (hasCameraPermission) {
            viewModel.notifyCameraPermissionGranted()
        }

        val shouldStart = pendingRecordAfterPermissions
        pendingRecordAfterPermissions = false

        if (shouldStart) {
            val missingCritical = buildRequiredPermissions(
                config.captureMode,
                config.audioSource.usesMic || config.audioSource.usesInternal
            ).filter { perm ->
                perm != Manifest.permission.POST_NOTIFICATIONS && !hasPermission(context, perm)
            }
            if (missingCritical.isEmpty()) {
                launchScreenCaptureOrCamera()
            } else {
                AppLogger.w("Permissions", "Permissões críticas negadas: $missingCritical")
                permissionDialogMessage = "As permissões de Câmera e/ou Áudio são necessárias para gravar neste modo."
            }
        } else if (grants[Manifest.permission.CAMERA] == false) {
            AppLogger.w("Permissions", "Permissão CAMERA negada.")
            permissionDialogMessage = "Autorize o acesso à Câmera nas configurações para usar o modo Câmera ou Tela + Câmera."
        }
    }

    LaunchedEffect(config.captureMode) {
        if (config.captureMode.usesCamera) {
            hasCameraPermission = hasPermission(context, Manifest.permission.CAMERA)
            if (hasCameraPermission) {
                viewModel.notifyCameraPermissionGranted()
            } else {
                pendingRecordAfterPermissions = false
                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            }
        }
    }

    fun initiateRecordingFlow() {
        val needed = buildRequiredPermissions(
            mode = config.captureMode,
            needsAudio = config.audioSource.usesMic || config.audioSource.usesInternal
        ).filter { !hasPermission(context, it) }

        if (needed.isNotEmpty()) {
            pendingRecordAfterPermissions = true
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            launchScreenCaptureOrCamera()
        }
    }

    val navigateTab: (String) -> Unit = { route ->
        if (route == ROUTE_GALLERY) {
            viewModel.refreshGallery()
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(openSelfViewTrigger) {
        if (openSelfViewTrigger > 0 && currentRoute != ROUTE_STUDIO) {
            navigateTab(ROUTE_STUDIO)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = StudioBg,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    StudioBottomBar(
                        currentRoute = currentRoute,
                        onNavigate = navigateTab
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                if (useRail) {
                    StudioSideRail(
                        currentRoute = currentRoute,
                        onNavigate = navigateTab
                    )
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_STUDIO,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(ROUTE_STUDIO) {
                        StudioHomeScreen(
                            coordinator = viewModel.coordinator,
                            config = config,
                            recorderState = recorderState,
                            capabilities = hardwareCapabilities,
                            hasCameraPermission = hasCameraPermission,
                            recordingsCount = recordings.size,
                            onSelectMode = { viewModel.setCaptureMode(it) },
                            onSelectOrientation = { viewModel.setOrientation(it) },
                            onSelectCompositionMode = { viewModel.setCompositionMode(it) },
                            onSelectAspectPreset = { viewModel.setAspectPreset(it) },
                            onUpdateCropOffsets = { x, y -> viewModel.setCropOffsets(x, y) },
                            onUpdateCropZoom = { viewModel.setCropZoom(it) },
                            onResetCrop = { viewModel.resetCrop() },
                            onToggleCameraLens = { viewModel.toggleCameraLens() },
                            onCycleAudioSource = { viewModel.cycleAudioSource() },
                            onSelectFramingMode = { viewModel.setFramingMode(it) },
                            onTogglePreviewMirror = { viewModel.toggleActiveLensPreviewMirror() },
                            onToggleRecordingMirror = { viewModel.toggleActiveLensRecordingMirror() },
                            onRotateCamera90 = { viewModel.rotateCamera90Degrees() },
                            onCameraZoomChange = { viewModel.setCameraZoom(it) },
                            onToggleTorch = { viewModel.toggleTorch() },
                            onSelectPipCorner = { viewModel.setPipCorner(it) },
                            onEnterCameraPipWindow = { onRequestPipMode(currentPipRational) },
                            onStartRecording = { initiateRecordingFlow() },
                            onPauseOrResume = { viewModel.pauseOrResumeRecording() },
                            onStopRecording = { viewModel.stopRecording() },
                            onRequestCameraPermission = {
                                pendingRecordAfterPermissions = false
                                permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                            },
                            onNavigateGallery = { navigateTab(ROUTE_GALLERY) },
                            onNavigateSettings = { navigateTab(ROUTE_SETTINGS) },
                            onDismissMessage = { viewModel.clearMessage() }
                        )
                    }

                    composable(ROUTE_GALLERY) {
                        GalleryScreen(
                            recordings = recordings,
                            thumbnails = thumbnails,
                            isLoading = isGalleryLoading,
                            onRefresh = { viewModel.refreshGallery() },
                            onShare = { item ->
                                val shareIntent = viewModel.buildShareIntent(item)
                                context.startActivity(
                                    Intent.createChooser(shareIntent, "Compartilhar vídeo")
                                )
                            },
                            onRename = { item, newName -> viewModel.renameRecording(item, newName) },
                            onDelete = { item -> viewModel.deleteRecording(item) }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            config = config,
                            status = recorderState.status,
                            capabilities = hardwareCapabilities,
                            onSelectOrientation = { viewModel.setOrientation(it) },
                            onSelectCompositionMode = { viewModel.setCompositionMode(it) },
                            onSelectAspectPreset = { viewModel.setAspectPreset(it) },
                            onUpdateCustomDimensions = { w, h -> viewModel.setCustomDimensions(w, h) },
                            onUpdateCropOffsets = { x, y -> viewModel.setCropOffsets(x, y) },
                            onUpdateCropZoom = { viewModel.setCropZoom(it) },
                            onResetCrop = { viewModel.resetCrop() },
                            onSelectFramingMode = { viewModel.setFramingMode(it) },
                            onToggleFrontPreviewMirror = { viewModel.setFrontPreviewMirrored(it) },
                            onToggleFrontRecordingMirror = { viewModel.setFrontRecordingMirrored(it) },
                            onToggleBackPreviewMirror = { viewModel.setBackPreviewMirrored(it) },
                            onToggleBackRecordingMirror = { viewModel.setBackRecordingMirrored(it) },
                            onSelectCameraManualRotation = { viewModel.setCameraManualRotation(it) },
                            onToggleAutoPip = { viewModel.setAutoPipWhenRecording(it) },
                            onSelectResolution = { viewModel.setResolution(it) },
                            onSelectFps = { viewModel.setFps(it) },
                            onSelectBitrate = { viewModel.setBitrate(it) },
                            onSelectAudioSource = { viewModel.setAudioSource(it) },
                            onMicGainChange = { viewModel.setMicGain(it) },
                            onInternalAudioGainChange = { viewModel.setInternalAudioGain(it) },
                            onSelectPipCorner = { viewModel.setPipCorner(it) },
                            onSelectPipSizePercent = { viewModel.setPipSizePercent(it) }
                        )
                    }

                    composable(ROUTE_LOGS) {
                        LogsScreen(
                            logs = logs,
                            capabilities = hardwareCapabilities,
                            onGenerateSnapshot = {
                                viewModel.runDiagnosticSnapshot()
                                scope.launch {
                                    snackbarHostState.showSnackbar("Diagnóstico de hardware e estado gerado no log.")
                                }
                            },
                            onExportShareLog = {
                                val intent = viewModel.buildLogShareIntent()
                                if (intent != null) {
                                    context.startActivity(
                                        Intent.createChooser(intent, "Exportar relatório de diagnóstico (.txt)")
                                    )
                                } else {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Não foi possível gerar o arquivo de log.")
                                    }
                                }
                            },
                            onCopyLogs = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("StretchCast Logs", viewModel.buildLogClipboardText()))
                                scope.launch {
                                    snackbarHostState.showSnackbar("Logs copiados para a área de transferência.")
                                }
                            },
                            onClearLogs = {
                                viewModel.clearLogs()
                            }
                        )
                    }
                }
            }
        }
    }

    permissionDialogMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { permissionDialogMessage = null },
            containerColor = StudioSurfaceElevated,
            titleContentColor = StudioTextPrimary,
            textContentColor = StudioTextSecondary,
            title = { Text("Permissão necessária") },
            text = { Text(msg) },
            confirmButton = {
                Button(
                    onClick = {
                        permissionDialogMessage = null
                        val settingsIntent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        context.startActivity(settingsIntent)
                    }
                ) {
                    Text("Abrir Configurações")
                }
            },
            dismissButton = {
                TextButton(onClick = { permissionDialogMessage = null }) {
                    Text("Fechar", color = StudioTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun StudioBottomBar(
    currentRoute: String,
    onNavigate: (String) -> Unit
) {
    NavigationBar(
        containerColor = StudioSurface,
        contentColor = StudioTextPrimary,
        windowInsets = WindowInsets.navigationBars
    ) {
        val itemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = TelemetryCyan,
            selectedTextColor = TelemetryCyan,
            indicatorColor = TelemetryCyanContainer,
            unselectedIconColor = StudioTextSecondary,
            unselectedTextColor = StudioTextSecondary
        )
        NavigationBarItem(
            selected = currentRoute == ROUTE_STUDIO,
            onClick = { onNavigate(ROUTE_STUDIO) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_STUDIO) Icons.Filled.Videocam else Icons.Outlined.Videocam,
                    contentDescription = "Estúdio"
                )
            },
            label = { Text("Estúdio") },
            colors = itemColors,
            modifier = Modifier.testTag("nav_studio")
        )
        NavigationBarItem(
            selected = currentRoute == ROUTE_GALLERY,
            onClick = { onNavigate(ROUTE_GALLERY) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_GALLERY) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary,
                    contentDescription = "Galeria"
                )
            },
            label = { Text("Galeria") },
            colors = itemColors,
            modifier = Modifier.testTag("nav_gallery")
        )
        NavigationBarItem(
            selected = currentRoute == ROUTE_SETTINGS,
            onClick = { onNavigate(ROUTE_SETTINGS) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                    contentDescription = "Configurações"
                )
            },
            label = { Text("Config.") },
            colors = itemColors,
            modifier = Modifier.testTag("nav_settings")
        )
        NavigationBarItem(
            selected = currentRoute == ROUTE_LOGS,
            onClick = { onNavigate(ROUTE_LOGS) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_LOGS) Icons.Filled.BugReport else Icons.Outlined.BugReport,
                    contentDescription = "Logs"
                )
            },
            label = { Text("Logs") },
            colors = itemColors,
            modifier = Modifier.testTag("nav_logs")
        )
    }
}

@Composable
private fun StudioSideRail(
    currentRoute: String,
    onNavigate: (String) -> Unit
) {
    NavigationRail(
        containerColor = StudioSurface,
        contentColor = StudioTextPrimary,
        modifier = Modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        val itemColors = NavigationRailItemDefaults.colors(
            selectedIconColor = TelemetryCyan,
            selectedTextColor = TelemetryCyan,
            indicatorColor = TelemetryCyanContainer,
            unselectedIconColor = StudioTextSecondary,
            unselectedTextColor = StudioTextSecondary
        )
        NavigationRailItem(
            selected = currentRoute == ROUTE_STUDIO,
            onClick = { onNavigate(ROUTE_STUDIO) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_STUDIO) Icons.Filled.Videocam else Icons.Outlined.Videocam,
                    contentDescription = "Estúdio"
                )
            },
            label = { Text("Estúdio") },
            colors = itemColors
        )
        NavigationRailItem(
            selected = currentRoute == ROUTE_GALLERY,
            onClick = { onNavigate(ROUTE_GALLERY) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_GALLERY) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary,
                    contentDescription = "Galeria"
                )
            },
            label = { Text("Galeria") },
            colors = itemColors
        )
        NavigationRailItem(
            selected = currentRoute == ROUTE_SETTINGS,
            onClick = { onNavigate(ROUTE_SETTINGS) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                    contentDescription = "Configurações"
                )
            },
            label = { Text("Config.") },
            colors = itemColors
        )
        NavigationRailItem(
            selected = currentRoute == ROUTE_LOGS,
            onClick = { onNavigate(ROUTE_LOGS) },
            icon = {
                Icon(
                    imageVector = if (currentRoute == ROUTE_LOGS) Icons.Filled.BugReport else Icons.Outlined.BugReport,
                    contentDescription = "Logs"
                )
            },
            label = { Text("Logs") },
            colors = itemColors
        )
    }
}

private fun hasPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun buildRequiredPermissions(mode: CaptureMode, needsAudio: Boolean): List<String> {
    val list = mutableListOf<String>()
    if (mode.usesCamera) {
        list += Manifest.permission.CAMERA
    }
    if (needsAudio) {
        list += Manifest.permission.RECORD_AUDIO
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list += Manifest.permission.POST_NOTIFICATIONS
    }
    return list
}
