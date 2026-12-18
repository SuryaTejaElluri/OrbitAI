package com.orbitai.app.voice

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

const val SAMPLE_RATE = 16_000 // what Bluetooth headset mics deliver (mSBC), and plenty for speech
const val FRAME_MS = 20
const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000

/** Wraps 16-bit mono PCM in a WAV container. */
fun pcm16ToWav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
  val header =
    ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
      put("RIFF".toByteArray())
      putInt(36 + pcm.size)
      put("WAVE".toByteArray())
      put("fmt ".toByteArray())
      putInt(16) // PCM chunk size
      putShort(1) // PCM
      putShort(1) // mono
      putInt(sampleRate)
      putInt(sampleRate * 2) // byte rate
      putShort(2) // block align
      putShort(16) // bits per sample
      put("data".toByteArray())
      putInt(pcm.size)
    }
  return ByteArrayOutputStream(44 + pcm.size).apply {
    write(header.array())
    write(pcm)
  }.toByteArray()
}

/** Root-mean-square level of 16-bit samples, 0.0 (silence) .. 1.0 (full scale). */
fun rms(samples: ShortArray, count: Int = samples.size): Float {
  if (count == 0) return 0f
  var sum = 0.0
  for (i in 0 until count) {
    val s = samples[i] / 32768.0
    sum += s * s
  }
  return sqrt(sum / count).toFloat()
}

/**
 * Decides when the user has finished speaking, from per-frame RMS levels.
 * - Learns the background noise level during the first [calibrationMs].
 * - Speech = a frame clearly above the noise floor.
 * - Ends [silenceMs] after the last speech, or gives up if nobody speaks within [noSpeechTimeoutMs].
 */
class EndpointDetector(
  private val calibrationMs: Int = 300,
  private val silenceMs: Int = 1200,
  private val noSpeechTimeoutMs: Int = 6000,
  private val maxMs: Int = 30_000,
  private val minLevel: Float = 0.012f,
) {
  enum class Decision { Continue, Done, NoSpeech }

  private var elapsed = 0
  private var noiseSum = 0f
  private var noiseFrames = 0
  private var speechSeen = false
  private var silentFor = 0

  val heardSpeech: Boolean
    get() = speechSeen

  /** When false (push-to-talk held), only the hard maximum ends the recording. */
  var autoStop: Boolean = true

  fun push(level: Float, frameMs: Int = FRAME_MS): Decision {
    elapsed += frameMs
    if (elapsed <= calibrationMs) {
      noiseSum += level
      noiseFrames++
      return Decision.Continue
    }
    val noise = if (noiseFrames > 0) noiseSum / noiseFrames else 0f
    val threshold = maxOf(minLevel, noise * 3f)
    if (level >= threshold) {
      speechSeen = true
      silentFor = 0
    } else {
      silentFor += frameMs
    }
    return when {
      elapsed >= maxMs -> if (speechSeen) Decision.Done else Decision.NoSpeech
      !autoStop -> Decision.Continue
      speechSeen && silentFor >= silenceMs -> Decision.Done
      !speechSeen && elapsed >= noSpeechTimeoutMs -> Decision.NoSpeech
      else -> Decision.Continue
    }
  }
}
