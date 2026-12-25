package dev.prism.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/** Keeps the process (and with it the Rust engine) alive while downloads run. */
class DownloadService : Service() {
  private external fun status(): String

  private val handler = Handler(Looper.getMainLooper())
  private var wake: PowerManager.WakeLock? = null
  private var wifi: WifiManager.WifiLock? = null

  private val tick = object : Runnable {
    override fun run() {
      val text = status()
      if (text.isEmpty()) {
        stopSelf()
        return
      }
      getSystemService(NotificationManager::class.java).notify(1, notification(text))
      handler.postDelayed(this, 2000)
    }
  }

  private fun notification(text: String): Notification =
    Notification.Builder(this, "downloads")
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle("Prism")
      .setContentText(text)
      .setOnlyAlertOnce(true)
      .setOngoing(true)
      .setContentIntent(PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
      .build()

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java).createNotificationChannel(
      NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW))
    wake = getSystemService(PowerManager::class.java)
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "prism:download").apply { acquire(6 * 3600_000L) }
    @Suppress("DEPRECATION")
    wifi = applicationContext.getSystemService(WifiManager::class.java)
      .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "prism:download").apply { acquire() }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (Build.VERSION.SDK_INT >= 29) {
      startForeground(1, notification("Downloading"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      startForeground(1, notification("Downloading"))
    }
    handler.removeCallbacks(tick)
    handler.post(tick)
    return START_NOT_STICKY
  }

  // Android 15+ limits dataSync services to a few hours a day.
  override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

  override fun onDestroy() {
    handler.removeCallbacks(tick)
    wake?.takeIf { it.isHeld }?.release()
    wifi?.takeIf { it.isHeld }?.release()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null
}
