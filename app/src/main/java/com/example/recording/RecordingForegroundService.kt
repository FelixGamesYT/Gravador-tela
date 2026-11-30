package com.example.recording

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.logging.AppLogger
import com.example.model.RecordingStatus

class RecordingForegroundService : Service() {

    private lateinit var coordinator: RecordingCoordinator
    private lateinit var notificationManager: NotificationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        coordinator = RecordingCoordinator.getInstance(applicationContext)
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_PAUSE -> {
                coordinator.pauseRecordingInternal()
                updateNotification(RecordingStatus.PAUSED)
            }
            ACTION_RESUME -> {
                coordinator.resumeRecordingInternal()
                updateNotification(RecordingStatus.RECORDING)
            }
            ACTION_STOP -> {
                coordinator.stopRecordingInternal {
                    mainHandler.post {
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val resultCode = if (intent.hasExtra(EXTRA_RESULT_CODE)) {
            intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        } else {
            null
        }
        @Suppress("DEPRECATION")
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        val notification = buildNotification(RecordingStatus.RECORDING)
        val fgsTypes = computeForegroundServiceTypes()

        try {
            // CRITICAL: Call startForeground immediately on main thread before MediaProjection
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsTypes)
        } catch (e: Throwable) {
            AppLogger.e("ForegroundService", "Falha em startForeground (types=$fgsTypes)", e)
            stopSelf()
            return
        }

        // Dispatch heavy initialization off Main Thread so onStartCommand returns immediately
        coordinator.startRecordingAsync(
            projectionResultCode = resultCode,
            projectionData = resultData,
            onStarted = {
                mainHandler.post { updateNotification(RecordingStatus.RECORDING) }
            },
            onFailed = {
                mainHandler.post {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        )
    }

    private fun computeForegroundServiceTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val config = coordinator.state.value.activeConfig
        var mask = 0

        if (config.captureMode.usesScreen) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (config.captureMode.usesCamera && hasPermission(Manifest.permission.CAMERA)) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if ((config.audioSource.usesMic || config.audioSource.usesInternal) &&
                hasPermission(Manifest.permission.RECORD_AUDIO)
            ) {
                mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
        }
        return mask
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateNotification(status: RecordingStatus) {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(status))
        }
    }

    private fun buildNotification(status: RecordingStatus): Notification {
        val config = coordinator.state.value.activeConfig
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseOrResumeAction = if (status == RecordingStatus.PAUSED) {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                getString(R.string.notif_action_resume),
                servicePendingIntent(ACTION_RESUME, 101)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                getString(R.string.notif_action_pause),
                servicePendingIntent(ACTION_PAUSE, 102)
            ).build()
        }

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(R.string.notif_action_stop),
            servicePendingIntent(ACTION_STOP, 103)
        ).build()

        val title = if (status == RecordingStatus.PAUSED) {
            getString(R.string.notif_title_paused)
        } else {
            getString(R.string.notif_title_recording)
        }

        val contentText = "${config.captureMode.label} • ${config.resolution.shortTag} (${config.fps} FPS)"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(status == RecordingStatus.RECORDING)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(pauseOrResumeAction)
            .addAction(stopAction)
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, RecordingForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_recording_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_recording_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_START = "com.example.recording.ACTION_START"
        const val ACTION_PAUSE = "com.example.recording.ACTION_PAUSE"
        const val ACTION_RESUME = "com.example.recording.ACTION_RESUME"
        const val ACTION_STOP = "com.example.recording.ACTION_STOP"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "stretchcast_recording_channel"
        private const val NOTIFICATION_ID = 4201
    }
}
