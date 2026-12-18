package com.orbitai.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.orbitai.app.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

sealed interface CaptureResult {
  /** A WAV recording plus the name of the microphone used. */
  class Audio(val wav: ByteArray, val inputName: String?) : CaptureResult

  data object NoSpeech : CaptureResult

  /** The microphone delivered pure digital silence: Android or another app is blocking it. */
  data object MicBlocked : CaptureResult
}

/**
 * Decide what a finished recording means. A real microphone always has some noise; samples that are
 * exactly zero for a whole second mean the OS silenced the mic (e.g. over the lock screen).
 */
fun classifyCapture(peakLevel: Float, recordedMs: Int, heardSpeech: Boolean, finishedByUser: Boolean, timedOutWithoutSpeech: Boolean): String =
  when {
    peakLevel == 0f && recordedMs >= 1000 -> "blocked"
    peakLevel == 0f -> "no_speech" // too short to tell, and nothing to send anyway
    timedOutWithoutSpeech || (!heardSpeech && !finishedByUser) || recordedMs < 250 -> "no_speech"
    else -> "audio"
  }

/** Records one spoken request. */
interface SpeechCapture {
  /** Records until the user stops talking (or [finish] is called). [onLevel] gets 0..1 levels. */
  suspend fun capture(onLevel: (Float) -> Unit): CaptureResult

  /** End the recording now and use what was captured (push-to-talk release, "Send" tap). */
  fun finish()

  /** Push-to-talk held: don't stop on pauses. */
  fun setHold(hold: Boolean)
}

/** Speaks replies aloud. */
interface Speaker {
  suspend fun speak(text: String)

  fun stop()
}

class MicCapture(private val context: Context, private val router: AudioRouter) : SpeechCapture {
  @Volatile private var finishRequested = false
  @Volatile private var detector: EndpointDetector? = null
  @Volatile private var hold = false

  override fun finish() {
    finishRequested = true
  }

  override fun setHold(hold: Boolean) {
    this.hold = hold
    detector?.autoStop = !hold
  }

  @SuppressLint("MissingPermission") // checked below
  override suspend fun capture(onLevel: (Float) -> Unit): CaptureResult =
    withContext(Dispatchers.IO) {
      finishRequested = false
      check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
        "Microphone permission missing"
      }
      // Hold the mic with a foreground service for the length of this request (lock screen safe).
      VoiceCaptureService.start(context)
      try {
        debugSampleInput()?.let { return@withContext it }
        record(onLevel)
      } finally {
        VoiceCaptureService.stop(context)
      }
    }

  @SuppressLint("MissingPermission") // checked by capture()
  private suspend fun record(onLevel: (Float) -> Unit): CaptureResult =
    withContext(Dispatchers.IO) {
      val headset = router.routeMicToHeadset()
      val source = if (headset != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
      val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
      val recorder = AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, FRAME_SAMPLES * 2 * 4))
      val endpoint = EndpointDetector().also { it.autoStop = !hold; detector = it }
      val pcm = ByteArrayOutputStream()
      val frame = ShortArray(FRAME_SAMPLES)
      val bytes = ByteArray(FRAME_SAMPLES * 2)
      var outcome = EndpointDetector.Decision.Continue
      var peak = 0f
      try {
        recorder.startRecording()
        while (isActive && !finishRequested && outcome == EndpointDetector.Decision.Continue) {
          val read = recorder.read(frame, 0, frame.size)
          if (read <= 0) continue
          for (i in 0 until read) {
            bytes[2 * i] = (frame[i].toInt() and 0xff).toByte()
            bytes[2 * i + 1] = (frame[i].toInt() shr 8 and 0xff).toByte()
          }
          pcm.write(bytes, 0, read * 2)
          val level = rms(frame, read)
          peak = maxOf(peak, level)
          onLevel((level * 8f).coerceIn(0f, 1f))
          outcome = endpoint.push(level, read * 1000 / SAMPLE_RATE)
        }
      } finally {
        runCatching { recorder.stop() }
        recorder.release()
        router.releaseMic()
        detector = null
        hold = false
      }
      val recordedMs = pcm.size() / 2 * 1000 / SAMPLE_RATE
      when (classifyCapture(peak, recordedMs, endpoint.heardSpeech, finishRequested, outcome == EndpointDetector.Decision.NoSpeech)) {
        "blocked" -> CaptureResult.MicBlocked
        "no_speech" -> CaptureResult.NoSpeech
        else -> CaptureResult.Audio(pcm16ToWav(pcm.toByteArray()), headset)
      }
    }

  /**
   * Debug builds only: if files/test-input.wav exists, use it instead of the microphone. Lets the
   * full voice flow be tested on an emulator, which has no real microphone input.
   */
  private fun debugSampleInput(): CaptureResult? {
    if (!BuildConfig.DEBUG) return null
    val file = File(context.filesDir, "test-input.wav")
    if (!file.exists()) return null
    return CaptureResult.Audio(file.readBytes(), "Test audio file")
  }
}

class TtsSpeaker(context: Context) : Speaker {
  private val ready = CompletableDeferred<Boolean>()
  private val pending = mutableMapOf<String, (Unit) -> Unit>()
  private val tts: TextToSpeech =
    TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }

  init {
    tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
    tts.setOnUtteranceProgressListener(
      object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) = complete(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = complete(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = complete(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = complete(utteranceId)
      }
    )
  }

  private fun complete(id: String?) {
    val callback = synchronized(pending) { pending.remove(id) }
    callback?.invoke(Unit)
  }

  override suspend fun speak(text: String) {
    if (!ready.await()) return // no TTS engine on this device: the reply is still shown on screen
    if (!voiceChosen) {
      chooseBestVoice()
      voiceChosen = true
    }
    val id = UUID.randomUUID().toString()
    suspendCancellableCoroutine { cont ->
      synchronized(pending) { pending[id] = { if (cont.isActive) cont.resume(Unit) } }
      cont.invokeOnCancellation { tts.stop() }
      val result = tts.speak(spokenForm(text), TextToSpeech.QUEUE_FLUSH, Bundle(), id)
      if (result != TextToSpeech.SUCCESS) complete(id)
    }
  }

  override fun stop() {
    tts.stop()
  }

  fun shutdown() = tts.shutdown()

  @Volatile private var voiceChosen = false

  /**
   * Pick the most natural installed voice for the phone's language (highest quality, works offline),
   * instead of the engine's default. Falls back to the default language voice.
   */
  private fun chooseBestVoice() {
    val locale = Locale.getDefault()
    val best =
      runCatching { tts.voices }
        .getOrNull()
        .orEmpty()
        .filter { v ->
          v.locale.language == locale.language &&
            !v.isNetworkConnectionRequired &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features
        }
        .sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale.country == locale.country }.thenByDescending { it.quality }.thenBy { it.latency })
        .firstOrNull()
    if (best != null) tts.voice = best else tts.language = locale
  }
}

/** Strip Markdown symbols so they aren't read aloud. */
fun spokenForm(text: String): String =
  text
    .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
    .replace(Regex("""`([^`]+)`"""), "$1")
    .replace(Regex("""(?m)^\s*#{1,6}\s+"""), "")
    .replace(Regex("""(?m)^\s*[-*•]\s+"""), "")
    .trim()
