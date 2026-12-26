package dev.prism.manager

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.system.Os
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import kotlin.concurrent.thread

class MainActivity : TauriActivity() {
  private external fun initTls(context: Context)

  override fun onCreate(savedInstanceState: Bundle?) {
    System.loadLibrary("prism_android_lib")
    initTls(applicationContext)
    setupVideoTools()
    super.onCreate(savedInstanceState)
    if (Build.VERSION.SDK_INT >= 33) {
      requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }
  }

  // Still in the foreground here, so the service may start; it stops itself when idle.
  override fun onPause() {
    super.onPause()
    try {
      startForegroundService(Intent(this, DownloadService::class.java))
    } catch (e: Exception) {
      Log.w("Prism", "background service not started", e)
    }
  }

  // youtubedl-android unpacks yt-dlp, Python and ffmpeg; Prism's engine then runs them.
  private fun setupVideoTools() {
    try {
      YoutubeDL.getInstance().init(applicationContext)
      FFmpeg.getInstance().init(applicationContext)
      val base = File(noBackupFilesDir, "youtubedl-android")
      val packages = File(base, "packages")
      val python = File(packages, "python/usr")
      val native = applicationInfo.nativeLibraryDir
      val bin = File(filesDir, "bin").apply { mkdirs() }
      mapOf(
        "yt-dlp" to File(base, "yt-dlp/yt-dlp").path,
        "ffmpeg" to "$native/libffmpeg.so",
        "ffprobe" to "$native/libffprobe.so",
      ).forEach { (name, target) ->
        val link = File(bin, name)
        link.delete() // the native library path changes with each install
        Os.symlink(target, link.path)
      }
      mapOf(
        "LD_LIBRARY_PATH" to "$python/lib:$packages/ffmpeg/usr/lib",
        "SSL_CERT_FILE" to "$python/etc/tls/cert.pem",
        "PYTHONHOME" to python.path,
        "HOME" to python.path,
        "TMPDIR" to cacheDir.path,
        "PRISM_PYTHON" to "$native/libpython.so",
        "PRISM_QJS" to "$native/libqjs.so",
        "PRISM_BIN" to bin.path,
      ).forEach { (key, value) -> Os.setenv(key, value, true) }
      thread {
        try {
          assets.open("ytdlp-public.asc").use { YtDlpUpdater.update(File(base, "yt-dlp/yt-dlp"), it) }
        } catch (e: Exception) {
          Log.w("Prism", "yt-dlp update failed", e)
        }
      }
    } catch (e: Exception) {
      Log.e("Prism", "video tools unavailable", e)
    }
  }
}
