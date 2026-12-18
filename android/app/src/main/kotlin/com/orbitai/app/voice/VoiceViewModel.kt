package com.orbitai.app.voice

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbitai.app.data.VoiceRepository
import com.orbitai.app.data.api.VoiceTurnDto
import com.orbitai.app.data.api.OrbitError
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class VoicePhase { Idle, Listening, Thinking, Speaking }

data class VoiceUiState(
  val phase: VoicePhase = VoicePhase.Idle,
  val level: Float = 0f,
  val heard: String? = null,
  val reply: String? = null,
  val error: String? = null,
  val inputName: String? = null,
  val conversationId: String? = null,
  val turns: Int = 0,
) {
  val busy: Boolean
    get() = phase == VoicePhase.Listening || phase == VoicePhase.Thinking
}

/**
 * One spoken exchange: listen -> upload -> show + speak the reply. A session keeps its conversation,
 * so follow-up questions ("what did I ask you to remember?") have context.
 */
class VoiceViewModel(
  private val capture: SpeechCapture,
  private val speaker: Speaker,
  private val voice: VoiceRepository,
  private val focus: AudioFocus = AudioFocus.None,
  /** Called after each answered turn (e.g. to sync task reminders). */
  private val afterTurn: suspend (VoiceTurnDto) -> Unit = {},
) : ViewModel() {
  private val _state = MutableStateFlow(VoiceUiState())
  val state: StateFlow<VoiceUiState> = _state
  private var job: Job? = null

  fun start() {
    if (_state.value.busy) return
    speaker.stop()
    _state.update { it.copy(phase = VoicePhase.Listening, level = 0f, error = null) }
    job =
      viewModelScope.launch {
        focus.acquire()
        try {
          when (val result = capture.capture { level -> _state.update { it.copy(level = level) } }) {
            CaptureResult.NoSpeech ->
              _state.update { it.copy(phase = VoicePhase.Idle, level = 0f, error = "I didn't hear anything. Tap and speak, or hold while you talk.") }
            CaptureResult.MicBlocked ->
              _state.update {
                it.copy(
                  phase = VoicePhase.Idle,
                  level = 0f,
                  error = "Android blocked the microphone. Unlock the phone and try again, and check that OrbitAI's microphone permission is set to \"Allow\".",
                )
              }
            is CaptureResult.Audio -> answer(result)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: OrbitError) {
          _state.update { it.copy(phase = VoicePhase.Idle, level = 0f, error = e.message) }
        } catch (e: Exception) {
          _state.update { it.copy(phase = VoicePhase.Idle, level = 0f, error = "The microphone isn't available right now.") }
        } finally {
          focus.release()
        }
      }
  }

  private suspend fun answer(audio: CaptureResult.Audio) {
    _state.update { it.copy(phase = VoicePhase.Thinking, level = 0f, inputName = audio.inputName) }
    val turn = voice.turn(audio.wav, _state.value.conversationId)
    val reply = turn.assistantMessage.content
    _state.update {
      it.copy(phase = VoicePhase.Speaking, heard = turn.transcript, reply = reply, conversationId = turn.conversationId, turns = it.turns + 1)
    }
    runCatching { afterTurn(turn) } // e.g. open the app / start the call the user asked for
    speaker.speak(reply)
    _state.update { it.copy(phase = VoicePhase.Idle) }
  }

  /** Stop listening and send what was said (tap "Send" / release push-to-talk). */
  fun finishListening() = capture.finish()

  /** Push-to-talk held down: keep listening through pauses. */
  fun hold(held: Boolean) = capture.setHold(held)

  /** Stop everything (listening, waiting, or speaking). */
  fun cancel() {
    // Cancel first: finishing the recording first would let it be uploaded and answered.
    job?.cancel()
    capture.finish()
    speaker.stop()
    _state.update { it.copy(phase = VoicePhase.Idle, level = 0f) }
  }

  fun dismissError() = _state.update { it.copy(error = null) }

  override fun onCleared() {
    speaker.stop()
  }
}

/** Audio focus hook (pauses music while talking); a no-op in tests. */
interface AudioFocus {
  fun acquire()

  fun release()

  object None : AudioFocus {
    override fun acquire() {}

    override fun release() {}
  }
}

class RouterFocus(private val router: AudioRouter) : AudioFocus {
  override fun acquire() {
    com.orbitai.app.wake.MicArbiter.voiceStarted() // "Hey Orbit" lets go of the microphone
    router.requestFocus()
  }

  override fun release() {
    router.abandonFocus()
    com.orbitai.app.wake.MicArbiter.voiceEnded()
  }
}

/** Voice preferences (not secret). */
class VoicePrefs(context: Context) {
  private val prefs = context.getSharedPreferences("orbit_voice", Context.MODE_PRIVATE)

  /** Answer over the lock screen (earbud gesture with the phone in a pocket). */
  var allowOnLockScreen: Boolean
    get() = prefs.getBoolean("lock_screen", true)
    set(value) = prefs.edit { putBoolean("lock_screen", value) }

  /** Speak replies with OrbitAI's natural voice (streamed from the server) instead of the phone's voice. */
  var naturalVoice: Boolean
    get() = prefs.getBoolean("natural_voice", true)
    set(value) = prefs.edit { putBoolean("natural_voice", value) }

  /** Natural voice id (see NATURAL_VOICES). */
  var voiceName: String
    get() = prefs.getString("voice_name", "coral") ?: "coral"
    set(value) = prefs.edit { putString("voice_name", value) }

  /** "Hey Orbit" wake phrase while Bluetooth earbuds are connected. */
  var heyOrbit: Boolean
    get() = prefs.getBoolean("hey_orbit", false)
    set(value) = prefs.edit { putBoolean("hey_orbit", value) }

  /** Paused from the notification: stays off until the earbuds reconnect. */
  var heyOrbitPausedUntilReconnect: Boolean
    get() = prefs.getBoolean("hey_orbit_paused", false)
    set(value) = prefs.edit { putBoolean("hey_orbit_paused", value) }

  /** The first-run permissions screen was shown. */
  var permissionsIntroDone: Boolean
    get() = prefs.getBoolean("permissions_intro", false)
    set(value) = prefs.edit { putBoolean("permissions_intro", value) }

  /** Show a persistent "Talk to OrbitAI" notification. */
  var talkNotification: Boolean
    get() = prefs.getBoolean("talk_notification", false)
    set(value) = prefs.edit { putBoolean("talk_notification", value) }
}
