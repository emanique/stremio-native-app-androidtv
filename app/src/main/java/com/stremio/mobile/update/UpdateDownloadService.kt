package com.stremio.mobile.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.stremio.mobile.MainApplication
import com.stremio.mobile.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/** Keeps the device and the network awake while an update downloads, also with the screen locked. */
class UpdateDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.update_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stremio:update")
            .apply { acquire(MAX_AWAKE_MS) }
        @Suppress("DEPRECATION") // The mode that replaces it only works with the screen on.
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "stremio:update")
            ?.apply { acquire() }

        val updates = (application as MainApplication).container.updateRepository
        scope.launch {
            updates.downloadProgress
                .map { (read, total) -> total?.let { (read * 100 / it).toInt() } }
                .distinctUntilChanged()
                .collect { percent -> manager.notify(NOTIFICATION_ID, notification(percent)) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(null), type) }
            .onFailure { Timber.w(it, "The update downloads without a notification") }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun notification(percent: Int?): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.update_notification_title))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, percent ?: 0, percent == null)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

    companion object {
        private const val CHANNEL_ID = "app_update"
        private const val NOTIFICATION_ID = 11471
        private const val MAX_AWAKE_MS = 60 * 60 * 1000L

        /** Without it, as when Android refuses it in the background, the download still runs. */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, UpdateDownloadService::class.java)) }
                .onFailure { Timber.w(it, "The update downloads without its service") }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UpdateDownloadService::class.java))
        }
    }
}
