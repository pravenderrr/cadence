package com.cadence.music.player

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.cadence.music.CadenceApp
import com.cadence.music.config.AppConfig
import com.cadence.music.data.download.DownloadNotificationSnapshot
import com.cadence.music.data.download.formatDownloadRateAndEta
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Android 14/15+ compliant `dataSync` foreground service displaying live aggregate
 * progress, speed, MB, and ETA while coordinating non-reference-counted WakeLock
 * (finite 25-min timeout, refreshed while active) and WifiLock (Low-Latency on API 29+).
 */
class CadenceDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notificationManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var locksHeldCount = 0
    private var lastWakeLockRefreshMs = 0L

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
        val downloadManager = (application as CadenceApp).container.downloadManager
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    AppConfig.DOWNLOAD_NOTIFICATION_ID,
                    initial,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(AppConfig.DOWNLOAD_NOTIFICATION_ID, initial)
            }
            true
        } catch (e: Exception) {
            val isFgsStartBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            if (isFgsStartBlocked || e is SecurityException || e is IllegalStateException) {
                downloadManager.pauseAllActiveDownloadsAsync()
                releaseLocksIfHeld()
                stopSelf()
                false
            } else {
                throw e
            }
        }
        if (!started) return
        serviceScope.launch {
            downloadManager.notificationState.collectLatest { snapshot ->
                if (snapshot.activeCount <= 0) {
                    releaseLocksIfHeld()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    ensureLocksHeld()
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

    // API 35+ dataSync foreground service timeout safety handler:
    // Stop immediately without blocking on Room/cancellation to prevent
    // ForegroundServiceDidNotStopInTimeException, then pause active rows on IO.
    override fun onTimeout(startId: Int, fgsType: Int) {
        releaseLocksIfHeld()
        runCatching {
            notificationManager.cancel(AppConfig.DOWNLOAD_NOTIFICATION_ID)
        }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        serviceScope.cancel()
        stopSelf()
        (application as? CadenceApp)?.container?.downloadManager?.pauseAllActiveDownloadsAsync()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val downloadManager = (application as? CadenceApp)?.container?.downloadManager
        releaseLocksIfHeld()
        runCatching {
            notificationManager.cancel(AppConfig.DOWNLOAD_NOTIFICATION_ID)
        }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        serviceScope.cancel()
        stopSelf()
        downloadManager?.pauseAllActiveDownloadsAsync()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        releaseLocksIfHeld()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureLocksHeld() {
        val now = SystemClock.elapsedRealtime()
        if (locksHeldCount == 0) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "cadence:download_wakelock"
                    ).apply { setReferenceCounted(false) }
                }
                wakeLock?.acquire(AppConfig.DOWNLOAD_WAKELOCK_TIMEOUT_MS)
                lastWakeLockRefreshMs = now
            }
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                if (wifiLock == null && wm != null) {
                    @Suppress("DEPRECATION")
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(mode, "cadence:download_wifilock").apply {
                        setReferenceCounted(false)
                    }
                }
                if (wifiLock?.isHeld == false) {
                    wifiLock?.acquire()
                }
            }
            locksHeldCount = 1
        } else if (now - lastWakeLockRefreshMs >= AppConfig.DOWNLOAD_WAKELOCK_TIMEOUT_MS / 2L) {
            // Refresh finite WakeLock timeout while active downloads remain
            runCatching {
                wakeLock?.acquire(AppConfig.DOWNLOAD_WAKELOCK_TIMEOUT_MS)
                lastWakeLockRefreshMs = now
            }
        }
    }

    private fun releaseLocksIfHeld() {
        locksHeldCount = 0
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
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
        val telemetry = formatDownloadRateAndEta(
            downloadedBytes = snapshot.downloadedBytes,
            totalBytes = snapshot.totalBytes,
            speedBytesPerSec = snapshot.speedBytesPerSec,
            etaSeconds = snapshot.etaSeconds
        )
        val baseTitle = snapshot.currentTitle.ifBlank { "Saving for offline playback" }
        val content = if (telemetry.isNotBlank()) "$baseTitle · $telemetry" else baseTitle

        return NotificationCompat.Builder(this, AppConfig.DOWNLOAD_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setProgress(100, snapshot.progressPercent, snapshot.isIndeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
