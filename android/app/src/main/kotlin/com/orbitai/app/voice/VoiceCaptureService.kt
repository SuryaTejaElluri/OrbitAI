package com.orbitai.app.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.orbitai.app.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs only while OrbitAI is recording a spoken request ("OrbitAI is listening" notification).
 *
 * Over the lock screen Android (and OnePlus power management in particular) may not treat the
 * voice overlay as "in use" and silences its microphone. A microphone foreground service is the
 * standard way for assistant apps to keep the mic for the duration of a request. It is started
 * from the visible overlay (allowed) and stopped as soon as recording ends.
 */
class VoiceCaptureService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, getString(R.string.listening_channel_name), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
    )
    val notification =
      NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_orbit)
        .setContentTitle(getString(R.string.listening_title))
        .setOngoing(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()
    val ok =
      runCatching {
          val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
          ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        }
        .isSuccess
    pending?.complete(ok)
    pending = null
    if (!ok) stopSelf()
    return START_NOT_STICKY
  }

  companion object {
    private const val CHANNEL = "voice_listening"
    private const val NOTIFICATION_ID = 4202
    @Volatile private var pending: CompletableDeferred<Boolean>? = null

    /** Start and wait (briefly) until the service holds the microphone. False if Android refused. */
    suspend fun start(context: Context): Boolean {
      val started = CompletableDeferred<Boolean>()
      pending = started
      val launched = runCatching { ContextCompat.startForegroundService(context, Intent(context, VoiceCaptureService::class.java)) }.isSuccess
      if (!launched) return false
      return withTimeoutOrNull(1500) { started.await() } ?: false
    }

    fun stop(context: Context) {
      runCatching { context.stopService(Intent(context, VoiceCaptureService::class.java)) }
    }
  }
}
