package com.orbitai.app.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.orbitai.app.appContainer
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.theme.OrbitAITheme
import com.orbitai.app.ui.theme.Spacing
import com.orbitai.app.voice.CaptureResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Send 'Hi' to Priya Sharma on WhatsApp?": asks before anything that sends, posts, pays or deletes.
 * Reads the question aloud and listens once for "yes"/"no"; the buttons always work too. Can also
 * offer choices ("Which Priya?"). Shows over other apps and over the lock screen.
 */
class ConfirmActivity : ComponentActivity() {
  private var requestId = ""

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    setShowWhenLocked(true)
    setTurnScreenOn(true)
    requestId = intent.getStringExtra(EXTRA_ID).orEmpty()
    val question = intent.getStringExtra(EXTRA_QUESTION).orEmpty()
    val choices = intent.getStringArrayListExtra(EXTRA_CHOICES).orEmpty()
    val confirmLabel = intent.getStringExtra(EXTRA_CONFIRM) ?: "Yes"
    val container = appContainer

    setContent {
      OrbitAITheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          var hint by remember { mutableStateOf(if (choices.isEmpty()) "Say \"yes\" or \"no\"" else "") }
          LaunchedEffect(Unit) {
            runCatching { container.speaker.speak(question) }
            if (choices.isEmpty()) {
              hint = "Listening…"
              val heard = listenForYesNo(container)
              when (heard) {
                true -> answer(Answer.Yes)
                false -> answer(Answer.No)
                null -> hint = "Tap to answer"
              }
            }
          }
          Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(Spacing.screen),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            OrbitOrb(64.dp, active = hint == "Listening…")
            Spacer(Modifier.height(Spacing.lg))
            Text(question, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            if (hint.isNotEmpty()) {
              Spacer(Modifier.height(Spacing.sm))
              Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Spacing.xl))
            if (choices.isEmpty()) {
              Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                OutlinedButton(onClick = { answer(Answer.No) }) { Text("Cancel") }
                Button(onClick = { answer(Answer.Yes) }) { Text(confirmLabel) }
              }
            } else {
              choices.forEachIndexed { i, choice ->
                OrbitCard(Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = { answer(Answer.Choice(i)) }) {
                  Text(choice, style = MaterialTheme.typography.titleMedium)
                }
              }
              Spacer(Modifier.height(Spacing.md))
              OutlinedButton(onClick = { answer(Answer.No) }) { Text("Cancel") }
            }
          }
        }
      }
    }
  }

  private suspend fun listenForYesNo(container: com.orbitai.app.AppContainer): Boolean? {
    val capture = container.newCapture()
    container.audioRouter.requestFocus()
    return try {
      val audio = withTimeoutOrNull(8_000) { capture.capture {} } as? CaptureResult.Audio ?: return null
      val text = runCatching { container.voiceRepository.transcribe(audio.wav) }.getOrNull() ?: return null
      YesNo.parse(text)
    } finally {
      capture.finish()
      container.audioRouter.abandonFocus()
    }
  }

  private fun answer(answer: Answer) {
    pending.remove(requestId)?.complete(answer)
    appContainer.speaker.stop()
    finish()
  }

  override fun onDestroy() {
    // Closed without answering (Back, swiped away): that's a "no".
    if (isFinishing) pending.remove(requestId)?.complete(Answer.No)
    super.onDestroy()
  }

  sealed interface Answer {
    data object Yes : Answer

    data object No : Answer

    data class Choice(val index: Int) : Answer
  }

  companion object {
    private const val EXTRA_ID = "id"
    private const val EXTRA_QUESTION = "question"
    private const val EXTRA_CHOICES = "choices"
    private const val EXTRA_CONFIRM = "confirm"
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Answer>>()

    /** Ask the user; suspends until they answer (or close the screen, which counts as No). */
    suspend fun ask(context: Context, question: String, choices: List<String> = emptyList(), confirmLabel: String = "Yes"): Answer {
      val id = java.util.UUID.randomUUID().toString()
      val result = CompletableDeferred<Answer>()
      pending[id] = result
      context.startActivity(
        Intent(context, ConfirmActivity::class.java)
          .putExtra(EXTRA_ID, id)
          .putExtra(EXTRA_QUESTION, question)
          .putStringArrayListExtra(EXTRA_CHOICES, ArrayList(choices))
          .putExtra(EXTRA_CONFIRM, confirmLabel)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
      )
      return withTimeoutOrNull(120_000) { result.await() } ?: Answer.No.also { pending.remove(id) }
    }
  }
}
