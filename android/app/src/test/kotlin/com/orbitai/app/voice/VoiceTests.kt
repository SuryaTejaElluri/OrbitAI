package com.orbitai.app.voice

import com.orbitai.app.data.VoiceRepository
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.OrbitJson
import com.orbitai.app.data.auth.AuthInterceptor
import com.orbitai.app.data.auth.InMemoryTokenStore
import com.orbitai.app.data.auth.Session
import com.orbitai.app.ui.FakeOrbitApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class AudioCoreTest {
  @Test
  fun `wav header describes 16 kHz mono 16-bit PCM`() {
    val pcm = ByteArray(3200) { it.toByte() }
    val wav = pcm16ToWav(pcm)
    val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
    assertEquals("RIFF", String(wav, 0, 4))
    assertEquals(36 + pcm.size, b.getInt(4))
    assertEquals("WAVE", String(wav, 8, 4))
    assertEquals(1, b.getShort(22).toInt()) // mono
    assertEquals(16_000, b.getInt(24))
    assertEquals(16, b.getShort(34).toInt())
    assertEquals(pcm.size, b.getInt(40))
    assertEquals(44 + pcm.size, wav.size)
  }

  @Test
  fun `rms of silence and full scale`() {
    assertEquals(0f, rms(ShortArray(320)), 1e-6f)
    assertEquals(1f, rms(ShortArray(320) { Short.MIN_VALUE }), 1e-3f)
  }

  private fun EndpointDetector.feed(level: Float, ms: Int): EndpointDetector.Decision {
    var d = EndpointDetector.Decision.Continue
    repeat(ms / FRAME_MS) { if (d == EndpointDetector.Decision.Continue) d = push(level) }
    return d
  }

  @Test
  fun `ends after speech followed by silence`() {
    val vad = EndpointDetector()
    assertEquals(EndpointDetector.Decision.Continue, vad.feed(0.002f, 300)) // calibrate on room noise
    assertEquals(EndpointDetector.Decision.Continue, vad.feed(0.2f, 1500)) // talking
    assertEquals(EndpointDetector.Decision.Continue, vad.feed(0.002f, 1000)) // short pause keeps going
    assertEquals(EndpointDetector.Decision.Done, vad.feed(0.002f, 400))
    assertTrue(vad.heardSpeech)
  }

  @Test
  fun `gives up when nobody speaks`() {
    val vad = EndpointDetector()
    assertEquals(EndpointDetector.Decision.NoSpeech, vad.feed(0.002f, 7000))
    assertFalse(vad.heardSpeech)
  }

  @Test
  fun `noisy room raises the speech threshold`() {
    val vad = EndpointDetector()
    vad.feed(0.05f, 300) // loud background
    vad.feed(0.08f, 1000) // not clearly above 3x noise
    assertFalse(vad.heardSpeech)
  }

  @Test
  fun `push-to-talk hold ignores pauses until the hard limit`() {
    val vad = EndpointDetector(maxMs = 10_000).apply { autoStop = false }
    vad.feed(0.002f, 300)
    vad.feed(0.2f, 500)
    assertEquals(EndpointDetector.Decision.Continue, vad.feed(0.002f, 5000))
    assertEquals(EndpointDetector.Decision.Done, vad.feed(0.002f, 5000))
  }

  @Test
  fun `markdown symbols are not read aloud`() {
    assertEquals("Plan\nDefine scope\nShip it with code", spokenForm("## Plan\n- **Define scope**\n* Ship it with `code`"))
  }
}

private class FakeCapture(var result: CaptureResult = CaptureResult.Audio(ByteArray(100), "OnePlus Buds 3")) : SpeechCapture {
  var finished = false
  var held = false
  var gate: CompletableDeferred<Unit>? = null

  override suspend fun capture(onLevel: (Float) -> Unit): CaptureResult {
    onLevel(0.5f)
    gate?.await()
    return result
  }

  override fun finish() {
    finished = true
    gate?.complete(Unit)
  }

  override fun setHold(hold: Boolean) {
    held = hold
  }
}

private class FakeSpeaker : Speaker {
  val spoken = mutableListOf<String>()
  var stopped = 0

  override suspend fun speak(text: String) {
    spoken += text
  }

  override fun stop() {
    stopped++
  }
}

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceViewModelTest {
  private val api = FakeOrbitApiWithVoice()

  @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `a full turn shows what was heard and speaks the reply`() {
    val speaker = FakeSpeaker()
    val vm = VoiceViewModel(FakeCapture(), speaker, VoiceRepository(api))
    vm.start()

    val s = vm.state.value
    assertEquals(VoicePhase.Idle, s.phase)
    assertEquals("what did I ask you to remember", s.heard)
    assertEquals("You asked me to remember your AI project.", s.reply)
    assertEquals("OnePlus Buds 3", s.inputName)
    assertEquals(listOf("You asked me to remember your AI project."), speaker.spoken)
    assertEquals(1, s.turns)
  }

  @Test
  fun `follow-up questions stay in the same conversation`() {
    val vm = VoiceViewModel(FakeCapture(), FakeSpeaker(), VoiceRepository(api))
    vm.start()
    vm.start()
    assertEquals(listOf(null, "voice-conv"), api.voiceConversationIds)
  }

  @Test
  fun `no speech shows a hint and uploads nothing`() {
    val vm = VoiceViewModel(FakeCapture(CaptureResult.NoSpeech), FakeSpeaker(), VoiceRepository(api))
    vm.start()
    assertEquals(VoicePhase.Idle, vm.state.value.phase)
    assertNotNull(vm.state.value.error)
    assertTrue(api.voiceConversationIds.isEmpty())
  }

  @Test
  fun `server errors are shown, nothing is spoken`() {
    api.failVoice = true
    val speaker = FakeSpeaker()
    val vm = VoiceViewModel(FakeCapture(), speaker, VoiceRepository(api))
    vm.start()
    assertEquals(VoicePhase.Idle, vm.state.value.phase)
    assertNotNull(vm.state.value.error)
    assertTrue(speaker.spoken.isEmpty())
  }

  @Test
  fun `send ends listening and cancel stops everything`() = runTest {
    val capture = FakeCapture().apply { gate = CompletableDeferred() }
    val speaker = FakeSpeaker()
    val vm = VoiceViewModel(capture, speaker, VoiceRepository(api))
    vm.start()
    assertEquals(VoicePhase.Listening, vm.state.value.phase)
    vm.hold(true)
    assertTrue(capture.held)

    vm.cancel()
    assertTrue(capture.finished)
    assertEquals(VoicePhase.Idle, vm.state.value.phase)
    assertNull(vm.state.value.reply)
  }
}

/** FakeOrbitApi plus a scripted voice endpoint. */
private class FakeOrbitApiWithVoice(private val base: FakeOrbitApi = FakeOrbitApi()) : OrbitApi by base {
  var failVoice = false
  val voiceConversationIds = mutableListOf<String?>()

  override suspend fun voiceTurn(audio: okhttp3.MultipartBody.Part, conversationId: okhttp3.RequestBody?): com.orbitai.app.data.api.VoiceTurnDto {
    if (failVoice) throw java.io.IOException("offline")
    val buffer = okio.Buffer()
    conversationId?.writeTo(buffer)
    voiceConversationIds += conversationId?.let { buffer.readUtf8() }
    val msg = { id: String, role: String, text: String -> com.orbitai.app.data.api.MessageDto(id, role, text, "voice", "2026-12-18T10:00:00Z") }
    return com.orbitai.app.data.api.VoiceTurnDto(
      "what did I ask you to remember",
      "voice-conv",
      msg("u", "user", "what did I ask you to remember"),
      msg("a", "assistant", "You asked me to remember your AI project."),
    )
  }
}

class VoiceRepositoryHttpTest {
  private val server = MockWebServer()

  @Before fun setUp() = server.start()

  @After fun tearDown() = server.close()

  @Test
  fun `uploads the recording as multipart audio with the conversation id`() = runTest {
    val reply =
      """{"transcript":"hi","conversation_id":"c1","user_message":{"id":"u","role":"user","content":"hi","channel":"voice","created_at":"2026-12-18T10:00:00Z"},"assistant_message":{"id":"a","role":"assistant","content":"Hello!","channel":"voice","created_at":"2026-12-18T10:00:01Z"}}"""
    server.enqueue(MockResponse.Builder().code(200).body(reply).build())
    val api =
      Retrofit.Builder()
        .baseUrl(server.url("/api/v1/"))
        .client(OkHttpClient.Builder().addInterceptor(AuthInterceptor(InMemoryTokenStore(Session("acc", "ref")))).build())
        .addConverterFactory(OrbitJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(OrbitApi::class.java)

    val turn = VoiceRepository(api).turn(pcm16ToWav(ByteArray(320)), "c1")

    assertEquals("Hello!", turn.assistantMessage.content)
    val request = server.takeRequest()
    assertEquals("/api/v1/voice/turn", request.url.encodedPath)
    assertEquals("Bearer acc", request.headers["Authorization"])
    assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data"))
    val body = request.body!!.utf8()
    assertTrue(body.contains("""name="audio"; filename="speech.wav""""))
    assertTrue(body.contains("Content-Type: audio/wav"))
    assertTrue(body.contains("""name="conversation_id""""))
    assertTrue(body.contains("RIFF"))
  }

  @Test
  fun `device registration sends every required field, including defaults`() = runTest {
    server.enqueue(MockResponse.Builder().code(200).body("""{"id":"d1","name":"Pixel","platform":"android","last_seen_at":"2026-12-18T10:00:00Z"}""").build())
    val api =
      Retrofit.Builder()
        .baseUrl(server.url("/api/v1/"))
        .addConverterFactory(OrbitJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(OrbitApi::class.java)

    api.registerDevice(com.orbitai.app.data.api.DeviceRequest("inst-123456", "Pixel"))

    val sent = OrbitJson.parseToJsonElement(server.takeRequest().body!!.utf8()).toString()
    assertTrue(sent, sent.contains(""""platform":"android""""))
    assertTrue(sent, sent.contains(""""installation_id":"inst-123456""""))
    assertFalse(sent, sent.contains("null")) // nulls are still omitted
  }
}
