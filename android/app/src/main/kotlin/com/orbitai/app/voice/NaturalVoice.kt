package com.orbitai.app.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.SpeakRequest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

const val NATURAL_SAMPLE_RATE = 24_000 // the server streams 24 kHz 16-bit mono PCM

/** Voices offered in Settings (OpenAI voice ids). */
val NATURAL_VOICES = listOf("coral" to "Coral", "nova" to "Nova", "sage" to "Sage", "ash" to "Ash", "onyx" to "Onyx")

/**
 * Splits a byte stream into whole 16-bit samples: returns how many bytes of [buffer] to play now and
 * keeps a dangling odd byte for the next chunk.
 */
class SampleAligner {
  private var carry: Byte? = null

  /** Writes into [out] the aligned bytes from carry + [chunk] and returns their count. */
  fun align(chunk: ByteArray, length: Int, out: ByteArray): Int {
    var n = 0
    carry?.let {
      out[n++] = it
      carry = null
    }
    System.arraycopy(chunk, 0, out, n, length)
    n += length
    if (n % 2 == 1) {
      carry = out[n - 1]
      n--
    }
    return n
  }
}

/** Streams OrbitAI's natural voice from the server and plays it while it downloads. */
class NaturalSpeaker(private val api: OrbitApi, private val voice: () -> String) : Speaker {
  @Volatile private var track: AudioTrack? = null
  @Volatile private var stopped = false

  override suspend fun speak(text: String) =
    withContext(Dispatchers.IO) {
      stopped = false
      val body = api.speak(SpeakRequest(spokenForm(text).take(4000), voice()))
      body.use { response ->
        val minBuffer = AudioTrack.getMinBufferSize(NATURAL_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val audio =
          AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(NATURAL_SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuffer * 4, NATURAL_SAMPLE_RATE)) // ~0.5 s
            .build()
        track = audio
        val input = response.byteStream()
        val chunk = ByteArray(8192)
        val aligned = ByteArray(8194)
        val aligner = SampleAligner()
        var writtenBytes = 0L
        try {
          audio.play()
          while (isActive && !stopped) {
            val read = input.read(chunk)
            if (read < 0) break
            val n = aligner.align(chunk, read, aligned)
            if (n > 0) writtenBytes += audio.write(aligned, 0, n).coerceAtLeast(0)
          }
          // Let the last buffered audio finish before returning.
          val totalFrames = writtenBytes / 2
          while (isActive && !stopped && audio.playbackHeadPosition < totalFrames) delay(40)
        } finally {
          runCatching {
            audio.pause()
            audio.flush()
          }
          audio.release()
          track = null
        }
      }
    }

  override fun stop() {
    stopped = true
    track?.let { runCatching { it.pause(); it.flush() } }
  }
}

/** Natural voice when enabled and reachable; otherwise the phone's own voice (free, offline). */
class SmartSpeaker(private val natural: Speaker, private val phone: Speaker, private val useNatural: () -> Boolean) : Speaker {
  override suspend fun speak(text: String) {
    if (useNatural()) {
      try {
        natural.speak(text)
        return
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Server unreachable or natural voice unavailable: fall back below.
      }
    }
    phone.speak(text)
  }

  override fun stop() {
    natural.stop()
    phone.stop()
  }
}
