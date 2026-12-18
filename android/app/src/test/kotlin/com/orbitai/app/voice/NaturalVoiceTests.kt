package com.orbitai.app.voice

import com.orbitai.app.data.VoiceRepository
import com.orbitai.app.ui.FakeOrbitApi
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CaptureClassificationTest {
  @Test
  fun `digital silence for a second means the OS blocked the mic`() {
    assertEquals("blocked", classifyCapture(peakLevel = 0f, recordedMs = 6000, heardSpeech = false, finishedByUser = false, timedOutWithoutSpeech = true))
    assertEquals("blocked", classifyCapture(0f, 1200, heardSpeech = false, finishedByUser = true, timedOutWithoutSpeech = false))
  }

  @Test
  fun `a quiet room is no speech, not a blocked mic`() {
    assertEquals("no_speech", classifyCapture(0.002f, 6000, heardSpeech = false, finishedByUser = false, timedOutWithoutSpeech = true))
    assertEquals("no_speech", classifyCapture(0f, 400, heardSpeech = false, finishedByUser = true, timedOutWithoutSpeech = false)) // too short to judge
  }

  @Test
  fun `speech is sent`() {
    assertEquals("audio", classifyCapture(0.3f, 3000, heardSpeech = true, finishedByUser = false, timedOutWithoutSpeech = false))
    assertEquals("audio", classifyCapture(0.01f, 3000, heardSpeech = false, finishedByUser = true, timedOutWithoutSpeech = false)) // push-to-talk release
  }
}

class SampleAlignerTest {
  @Test
  fun `odd-sized network chunks are re-joined into whole 16-bit samples`() {
    val aligner = SampleAligner()
    val out = ByteArray(16)

    assertEquals(2, aligner.align(byteArrayOf(1, 2, 3), 3, out)) // keeps byte 3 for later
    assertArrayEquals(byteArrayOf(1, 2), out.copyOf(2))

    assertEquals(4, aligner.align(byteArrayOf(4, 5, 6), 3, out)) // 3 + 4,5,6
    assertArrayEquals(byteArrayOf(3, 4, 5, 6), out.copyOf(4))

    assertEquals(0, aligner.align(byteArrayOf(7), 1, out))
    assertEquals(2, aligner.align(byteArrayOf(8), 1, out))
    assertArrayEquals(byteArrayOf(7, 8), out.copyOf(2))
  }
}

private class RecordingSpeaker(private val fail: Boolean = false) : Speaker {
  val spoken = mutableListOf<String>()
  var stops = 0

  override suspend fun speak(text: String) {
    if (fail) throw IOException("server unreachable")
    spoken += text
  }

  override fun stop() {
    stops++
  }
}

class SmartSpeakerTest {
  @Test
  fun `natural voice when enabled`() = runTest {
    val natural = RecordingSpeaker()
    val phone = RecordingSpeaker()
    SmartSpeaker(natural, phone) { true }.speak("hello")
    assertEquals(listOf("hello"), natural.spoken)
    assertTrue(phone.spoken.isEmpty())
  }

  @Test
  fun `falls back to the phone voice when the natural voice fails`() = runTest {
    val phone = RecordingSpeaker()
    SmartSpeaker(RecordingSpeaker(fail = true), phone) { true }.speak("hello")
    assertEquals(listOf("hello"), phone.spoken)
  }

  @Test
  fun `phone voice only when natural voice is switched off`() = runTest {
    val natural = RecordingSpeaker()
    val phone = RecordingSpeaker()
    val speaker = SmartSpeaker(natural, phone) { false }
    speaker.speak("hello")
    speaker.stop()
    assertTrue(natural.spoken.isEmpty())
    assertEquals(listOf("hello"), phone.spoken)
    assertEquals(1, natural.stops) // stop silences both
    assertEquals(1, phone.stops)
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class BlockedMicViewModelTest {
  @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `a blocked mic explains what to do`() {
    val capture =
      object : SpeechCapture {
        override suspend fun capture(onLevel: (Float) -> Unit) = CaptureResult.MicBlocked

        override fun finish() {}

        override fun setHold(hold: Boolean) {}
      }
    val vm = VoiceViewModel(capture, RecordingSpeaker(), VoiceRepository(FakeOrbitApi()))
    vm.start()
    assertEquals(VoicePhase.Idle, vm.state.value.phase)
    assertTrue(vm.state.value.error!!.contains("blocked the microphone"))
  }
}
