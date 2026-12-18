package com.orbitai.app.voice

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.orbitai.app.MainActivity
import com.orbitai.app.appContainer
import com.orbitai.app.ui.theme.OrbitAITheme

/**
 * Voice entry point when OrbitAI isn't open: the assistant gesture (earbud press-and-hold, assist key),
 * VOICE_COMMAND from a Bluetooth headset, the Quick Settings tile, the notification and the app
 * shortcut. Shows over the lock screen when the user allows it (Settings > Answer on lock screen).
 */
class VoiceActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    val container = appContainer
    val keyguard = getSystemService(KeyguardManager::class.java)

    if (container.voicePrefs.allowOnLockScreen) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else if (keyguard.isKeyguardLocked) {
      // Privacy choice: unlock first, then talk.
      keyguard.requestDismissKeyguard(
        this,
        object : KeyguardManager.KeyguardDismissCallback() {
          override fun onDismissCancelled() = finish()

          override fun onDismissError() = finish()
        },
      )
    }

    setContent {
      OrbitAITheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          VoiceOverlay(
            container = container,
            onClose = ::finish,
            onOpenApp = {
              startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
              finish()
            },
          )
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    com.orbitai.app.wake.ForegroundVoice.active++
  }

  override fun onStop() {
    com.orbitai.app.wake.ForegroundVoice.active--
    super.onStop()
  }

  companion object {
    fun intent(context: Context, source: String): Intent =
      Intent(context, VoiceActivity::class.java)
        .putExtra("source", source)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
  }
}
