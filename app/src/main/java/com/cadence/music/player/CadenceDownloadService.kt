package com.cadence.music.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.cadence.music.CadenceApp
import com.example.MainActivity
import com.example.R
import com.cadence.music.config.AppConfig
import com.cadence.music.data.download.DownloadNotificationSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Android 14+ compliant `dataSync` foreground service displaying live aggregate
 * progress while [com.cadence.music.data.download.OfflineDownloadManager] saves
 * offline tracks, artwork, and synced lyrics to app-private storage.
 */
class CadenceDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()

        val initial = buildNotification(
            DownloadNotificationSnapshot(
                activeCount = 1,
                currentTitle = "Preparing download…",
                progressPercent = 0,
                isIndeterminate = true
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                AppConfig.DOWNLOAD_NOTIFICATION_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(AppConfig.DOWNLOAD_NOTIFICATION_ID, initial)
        }

        val downloadManager = (application as CadenceApp).container.downloadManager
        serviceScope.launch {
            downloadManager.notificationState.collectLatest { snapshot ->
                if (snapshot.activeCount <= 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    notificationManager.notify(
                        AppConfig.DOWNLOAD_NOTIFICATION_ID,
                        buildNotification(snapshot)
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AppConfig.DOWNLOAD_NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_downloads),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_downloads_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(snapshot: DownloadNotificationSnapshot): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = if (snapshot.activeCount > 1) {
            "Downloading ${snapshot.activeCount} songs"
        } else {
            "Downloading song"
        }
        val content = snapshot.currentTitle.ifBlank { "Saving for offline playback" }

        return NotificationCompat.Builder(this, AppConfig.DOWNLOAD_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle(title)
            .setContentText(content)
            .setProgress(100, snapshot.progressPercent, snapshot.isIndeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
