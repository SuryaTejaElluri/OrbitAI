package com.orbitai.app.wake

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.orbitai.app.R
import com.orbitai.app.appContainer
import com.orbitai.app.voice.OrbitVoiceInteractionService
import com.orbitai.app.voice.VoiceActivity
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/*
 * "Hey Orbit": hands-free wake phrase, only while Bluetooth earbuds/headphones are connected.
 *
 * - Detection is fully on the phone (Vosk, offline speech model limited to a few phrases). No audio is
 *   stored or sent anywhere; nothing leaves the phone until the wake phrase starts a normal voice turn.
 * - Listens on the phone's microphone: keeping the earbud mic open all the time would switch the
 *   earbuds to low-quality call audio and spoil music. The request itself is then recorded through the
 *   earbuds as usual.
 * - A notification shows whenever it listens; it stops when the earbuds disconnect, during calls and
 *   while OrbitAI is already listening.
 */

/** Mic coordination: when a voice turn is in progress the wake listener lets go of the microphone. */
object MicArbiter {
  private val _voiceBusy = MutableStateFlow(false)
  val voiceBusy: StateFlow<Boolean> = _voiceBusy

  fun voiceStarted() {
    _voiceBusy.value = true
  }

  fun voiceEnded() {
    _voiceBusy.value = false
  }
}

/** Pure: does a recognizer result (JSON) contain the wake phrase? */
object WakePhrase {
  val GRAMMAR = """["hey orbit", "okay orbit", "ok orbit", "orbit", "[unk]"]"""
  private val phrase = Regex("\\b(hey|okay|ok) orbit\\b")

  fun matches(json: String): Boolean {
    val text = runCatching { JSONObject(json).let { it.optString("text").ifEmpty { it.optString("partial") } } }.getOrDefault("")
    return phrase.containsMatchIn(text.lowercase())
  }
}

/** Is any Bluetooth audio output (earbuds, headphones, hearing aids) connected right now? */
object Earbuds {
  private val types =
    buildSet {
      add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
      add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
      add(AudioDeviceInfo.TYPE_HEARING_AID)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

  fun connectedName(context: Context): String? =
    context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in types }?.productName?.toString()?.ifBlank { "Bluetooth earbuds" }

  fun connected(context: Context): Boolean = connectedName(context) != null
}

/** The offline speech model (~40 MB), downloaded once from the Vosk project when "Hey Orbit" is turned on. */
class WakeModel(private val context: Context) {
  val dir: File
    get() = File(context.filesDir, "wake/$NAME")

  fun isReady(): Boolean = File(dir, "am/final.mdl").isFile && File(dir, "conf/model.conf").isFile

  /** Downloads and unpacks the model; [progress] gets 0..1. Safe to call again after a failure. */
  suspend fun download(progress: (Float) -> Unit = {}) =
    withContext(Dispatchers.IO) {
      if (isReady()) return@withContext
      val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
      val zip = File(context.cacheDir, "$NAME.zip")
      client.newCall(Request.Builder().url(URL).build()).execute().use { response ->
        check(response.isSuccessful) { "Download failed (HTTP ${response.code})" }
        val total = response.body.contentLength().takeIf { it > 0 } ?: EXPECTED_BYTES
        response.body.byteStream().use { input ->
          zip.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
              val n = input.read(buffer)
              if (n < 0) break
              out.write(buffer, 0, n)
              done += n
              progress((done.toFloat() / total).coerceIn(0f, 0.97f))
            }
          }
        }
      }
      val staging = File(context.filesDir, "wake/staging").apply { deleteRecursively(); mkdirs() }
      ZipInputStream(zip.inputStream().buffered()).use { zin ->
        while (true) {
          val entry = zin.nextEntry ?: break
          val target = File(staging, entry.name).canonicalFile
          check(target.path.startsWith(staging.canonicalPath)) { "Bad archive entry" } // no path traversal
          if (entry.isDirectory) target.mkdirs() else target.also { it.parentFile?.mkdirs() }.outputStream().use { zin.copyTo(it) }
        }
      }
      zip.delete()
      dir.deleteRecursively()
      check(File(staging, NAME).renameTo(dir)) { "Couldn't install the speech model" }
      staging.deleteRecursively()
      check(isReady()) { "The speech model is incomplete" }
      progress(1f)
    }

  fun delete() {
    File(context.filesDir, "wake").deleteRecursively()
  }

  companion object {
    const val NAME = "vosk-model-small-en-us-0.15"
    const val URL = "https://alphacephei.com/vosk/models/$NAME.zip"
    const val EXPECTED_BYTES = 41_205_931L
  }
}

/** Decides whether the wake listener should run, and starts or stops it. */
object WakeController {
  fun shouldListen(context: Context): Boolean {
    val c = context.appContainer
    if (!Earbuds.connected(context)) c.voicePrefs.heyOrbitPausedUntilReconnect = false // a fresh connection resumes
    return c.voicePrefs.heyOrbit &&
      !c.voicePrefs.heyOrbitPausedUntilReconnect &&
      c.tokenStore.current() != null &&
      WakeModel(context).isReady() &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
      Earbuds.connected(context)
  }

  fun refresh(context: Context) {
    val intent = Intent(context, WakeWordService::class.java)
    if (shouldListen(context)) {
      runCatching { ContextCompat.startForegroundService(context, intent) }
    } else {
      context.stopService(intent)
    }
  }
}

/** Earbuds connected/disconnected (these Bluetooth broadcasts may start the listener from the background). */
class EarbudsReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
    val relevant =
      when (intent.action) {
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED ->
          state == BluetoothProfile.STATE_CONNECTED || state == BluetoothProfile.STATE_DISCONNECTED
        BluetoothDevice.ACTION_ACL_DISCONNECTED -> true
        else -> false
      }
    if (!relevant) return
    val pending = goAsync()
    thread(name = "orbit-earbuds") {
      try {
        // The audio route appears a moment after the Bluetooth profile connects.
        repeat(6) {
          if (Earbuds.connected(context) == (state == BluetoothProfile.STATE_CONNECTED)) return@repeat
          Thread.sleep(500)
        }
        WakeController.refresh(context)
      } finally {
        pending.finish()
      }
    }
  }
}

class WakeWordService : Service() {
  @Volatile private var running = false
  private var worker: Thread? = null
  private val devices =
    object : AudioDeviceCallback() {
      override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
        if (!Earbuds.connected(this@WakeWordService)) stopSelf()
      }
    }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_PAUSE) {
      appContainer.voicePrefs.heyOrbitPausedUntilReconnect = true
      stopSelf()
      return START_NOT_STICKY
    }
    try {
      val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
    } catch (e: Exception) {
      // Android refused to let us hold the mic from the background (OrbitAI isn't the default
      // assistant): offer a one-tap start instead.
      offerTapToStart(this)
      stopSelf()
      return START_NOT_STICKY
    }
    if (!WakeController.shouldListen(this)) {
      stopSelf()
      return START_NOT_STICKY
    }
    if (!running) {
      running = true
      getSystemService(AudioManager::class.java).registerAudioDeviceCallback(devices, null)
      worker = thread(name = "orbit-wake") { listen() }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    running = false
    worker?.interrupt()
    runCatching { getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(devices) }
    super.onDestroy()
  }

  @SuppressLint("MissingPermission") // checked in shouldListen()
  private fun listen() {
    LibVosk.setLogLevel(LogLevel.WARNINGS)
    val model = runCatching { loadedModel ?: Model(WakeModel(this).dir.absolutePath).also { loadedModel = it } }.getOrNull()
    if (model == null) {
      stopSelf()
      return
    }
    val audio = getSystemService(AudioManager::class.java)
    val frame = ShortArray(SAMPLE_RATE / 10) // 100 ms
    val preRoll = ArrayDeque<ShortArray>()
    var lastTrigger = 0L
    while (running) {
      // Let go of the mic while OrbitAI itself is listening/answering, or during a call.
      if (MicArbiter.voiceBusy.value || audio.mode != AudioManager.MODE_NORMAL) {
        sleepQuietly(300)
        continue
      }
      val record =
        runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, SAMPLE_RATE * 2)
          }
          .getOrNull()
      if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
        record?.release()
        sleepQuietly(2000)
        continue
      }
      val recognizer = Recognizer(model, SAMPLE_RATE.toFloat(), WakePhrase.GRAMMAR)
      var loudUntil = 0L
      try {
        record.startRecording()
        while (running && !MicArbiter.voiceBusy.value && audio.mode == AudioManager.MODE_NORMAL) {
          val n = record.read(frame, 0, frame.size)
          if (n <= 0) break
          val now = System.currentTimeMillis()
          val chunk = frame.copyOf(n)
          if (rms(chunk) > SPEECH_RMS) {
            if (now > loudUntil) preRoll.forEach { recognizer.acceptWaveForm(it, it.size) } // include the start of the word
            loudUntil = now + 1500
          }
          if (now <= loudUntil) {
            val final = recognizer.acceptWaveForm(chunk, n)
            val heard = if (final) recognizer.result else recognizer.partialResult
            if (WakePhrase.matches(heard) && now - lastTrigger > 4000) {
              lastTrigger = now
              recognizer.reset()
              MicArbiter.voiceStarted() // hand the mic to the voice turn straight away
              record.stop()
              wake()
              break
            }
          } else {
            preRoll.addLast(chunk)
            while (preRoll.size > 4) preRoll.removeFirst()
          }
        }
      } catch (_: Exception) {
        sleepQuietly(1000)
      } finally {
        runCatching { record.stop() }
        record.release()
        recognizer.close()
      }
    }
  }

  /** Start a voice turn: through the assistant session when OrbitAI is the default assistant. */
  private fun wake() {
    val viaAssistant = OrbitVoiceInteractionService.show(Bundle().apply { putString("source", "wake") })
    if (!viaAssistant) {
      val started = runCatching { startActivity(VoiceActivity.intent(this, "wake")) }.isSuccess
      if (!started) offerTapToStart(this, heard = true)
    }
    // If no voice turn actually starts (e.g. the phone blocked it), listen again after a while.
    thread {
      sleepQuietly(8000)
      if (ForegroundVoice.active == 0) MicArbiter.voiceEnded()
    }
  }

  private fun notification(): Notification {
    ensureChannel(this)
    val pause = PendingIntent.getService(this, 7, Intent(this, WakeWordService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
    val talk = PendingIntent.getActivity(this, 8, VoiceActivity.intent(this, "notification"), PendingIntent.FLAG_IMMUTABLE)
    return NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_orbit)
      .setContentTitle(getString(R.string.wake_listening_title))
      .setContentText(getString(R.string.wake_listening_text))
      .setContentIntent(talk)
      .addAction(R.drawable.ic_stat_orbit, getString(R.string.wake_pause), pause)
      .setOngoing(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .build()
  }

  companion object {
    const val SAMPLE_RATE = 16_000
    private const val SPEECH_RMS = 350.0
    private const val NOTIFICATION_ID = 4310
    private const val CHANNEL = "hey_orbit"
    private const val ACTION_PAUSE = "com.orbitai.app.WAKE_PAUSE"
    @Volatile private var loadedModel: Model? = null

    private fun rms(samples: ShortArray): Double {
      var sum = 0.0
      for (s in samples) sum += s * s.toDouble()
      return sqrt(sum / samples.size.coerceAtLeast(1))
    }

    private fun sleepQuietly(ms: Long) {
      try {
        Thread.sleep(ms)
      } catch (_: InterruptedException) {}
    }

    private fun ensureChannel(context: Context) {
      context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, context.getString(R.string.wake_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
      )
    }

    /** When Android won't let OrbitAI start listening by itself, a tap (always allowed) does. */
    @SuppressLint("MissingPermission")
    fun offerTapToStart(context: Context, heard: Boolean = false) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) return
      ensureChannel(context)
      val intent =
        if (heard) PendingIntent.getActivity(context, 9, VoiceActivity.intent(context, "wake"), PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getForegroundService(context, 10, Intent(context, WakeWordService::class.java), PendingIntent.FLAG_IMMUTABLE)
      val notification =
        NotificationCompat.Builder(context, CHANNEL)
          .setSmallIcon(R.drawable.ic_stat_orbit)
          .setContentTitle(context.getString(if (heard) R.string.wake_heard_title else R.string.wake_tap_title))
          .setContentText(context.getString(if (heard) R.string.wake_heard_text else R.string.wake_tap_text))
          .setContentIntent(intent)
          .setAutoCancel(true)
          .build()
      context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID + 1, notification)
    }
  }
}

/** How many voice screens are open (set by VoiceActivity), so the listener knows a turn really started. */
object ForegroundVoice {
  @Volatile var active = 0
}
