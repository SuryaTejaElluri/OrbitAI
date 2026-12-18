package com.orbitai.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orbitai.app.R

// ---- Digital assistant ---------------------------------------------------------------------------
// Being the default assistant is what lets the earbuds' "voice assistant" gesture, the assist key and
// the lock screen open OrbitAI. Android requires these three services for an assistant app.

class OrbitVoiceInteractionService : VoiceInteractionService() {
  override fun onReady() {
    super.onReady()
    instance = this
  }

  override fun onShutdown() {
    instance = null
    super.onShutdown()
  }

  companion object {
    @Volatile private var instance: OrbitVoiceInteractionService? = null

    /** Open the assistant (as the earbud gesture does). False when OrbitAI isn't the active assistant. */
    fun show(args: Bundle): Boolean =
      instance?.let { service -> runCatching { service.showSession(args, 0) }.isSuccess } ?: false
  }
}

class OrbitVoiceSessionService : VoiceInteractionSessionService() {
  override fun onNewSession(args: Bundle?): VoiceInteractionSession = OrbitVoiceSession(this)
}

class OrbitVoiceSession(context: Context) : VoiceInteractionSession(context) {
  override fun onShow(args: Bundle?, showFlags: Int) {
    super.onShow(args, showFlags)
    startAssistantActivity(VoiceActivity.intent(context, args?.getString("source") ?: "assistant"))
    hide()
  }
}

/**
 * Required by Android for assistant apps. OrbitAI does its own recognition (record -> server), so
 * other apps asking this service for speech recognition get a clean "not available" answer.
 */
class OrbitRecognitionService : RecognitionService() {
  override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
    listener?.error(SpeechRecognizer.ERROR_CLIENT)
  }

  override fun onCancel(listener: Callback?) {}

  override fun onStopListening(listener: Callback?) {}
}

// ---- Quick Settings tile -----------------------------------------------------------------------

class TalkTileService : TileService() {
  override fun onStartListening() {
    qsTile?.apply {
      state = Tile.STATE_INACTIVE
      label = getString(R.string.talk_to_orbit)
      updateTile()
    }
  }

  @SuppressLint("StartActivityAndCollapseDeprecated")
  override fun onClick() {
    val intent = VoiceActivity.intent(this, "tile")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE))
    } else {
      @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
  }
}

// ---- "Talk" notification ----------------------------------------------------------------------

object TalkNotification {
  private const val CHANNEL = "voice_shortcut"
  private const val ID = 4201

  fun canPost(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

  /** Show or remove the notification to match the user's setting. */
  fun sync(context: Context, enabled: Boolean) {
    if (enabled) show(context) else NotificationManagerCompat.from(context).cancel(ID)
  }

  @SuppressLint("MissingPermission") // checked by canPost
  private fun show(context: Context) {
    if (!canPost(context)) return
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, context.getString(R.string.talk_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
        description = context.getString(R.string.talk_channel_description)
        setShowBadge(false)
      }
    )
    val talk = PendingIntent.getActivity(context, 2, VoiceActivity.intent(context, "notification"), PendingIntent.FLAG_IMMUTABLE)
    val notification =
      NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_orbit)
        .setContentTitle(context.getString(R.string.talk_to_orbit))
        .setContentText(context.getString(R.string.talk_notification_text))
        .setContentIntent(talk)
        .addAction(R.drawable.ic_stat_orbit, context.getString(R.string.talk), talk)
        .setOngoing(true)
        .setSilent(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .build()
    NotificationManagerCompat.from(context).notify(ID, notification)
  }
}
