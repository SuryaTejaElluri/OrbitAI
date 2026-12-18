package com.orbitai.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.delay

/**
 * Uses Android's own audio routing to send the microphone through Bluetooth earbuds when they're
 * connected (no custom Bluetooth code). Falls back to the phone's microphone otherwise.
 */
class AudioRouter(context: Context) {
  private val audio = context.getSystemService(AudioManager::class.java)
  private var focus: AudioFocusRequest? = null
  private var legacySco = false

  private val headsetTypes = buildSet {
    add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
  }

  /** Name of the connected Bluetooth earbuds/headset, if any (for the UI). */
  fun connectedHeadset(): String? {
    val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val bt = outputs.firstOrNull { it.type in headsetTypes || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    return bt?.productName?.toString()?.takeIf { it.isNotBlank() }
  }

  /**
   * Route the microphone to the Bluetooth headset. Returns the device name when routed, null when
   * the phone's own microphone will be used.
   */
  suspend fun routeMicToHeadset(): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val device = audio.availableCommunicationDevices.firstOrNull { it.type in headsetTypes } ?: return null
      if (!audio.setCommunicationDevice(device)) return null
      // The Bluetooth voice link takes a moment to open; recording before it's up loses the first words.
      repeat(16) {
        if (audio.communicationDevice?.id == device.id) return device.productName?.toString() ?: "Bluetooth headset"
        delay(50)
      }
      return device.productName?.toString() ?: "Bluetooth headset"
    }
    // Android 10-11: classic Bluetooth SCO.
    @Suppress("DEPRECATION")
    if (!audio.isBluetoothScoAvailableOffCall || connectedHeadset() == null) return null
    audio.mode = AudioManager.MODE_IN_COMMUNICATION
    @Suppress("DEPRECATION") audio.startBluetoothSco()
    @Suppress("DEPRECATION") audio.isBluetoothScoOn = true
    legacySco = true
    repeat(20) {
      @Suppress("DEPRECATION") if (audio.isBluetoothScoOn) return connectedHeadset() ?: "Bluetooth headset"
      delay(100)
    }
    releaseMic()
    return null
  }

  /** Give the microphone route back (replies then play over high-quality media audio). */
  fun releaseMic() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      audio.clearCommunicationDevice()
    } else if (legacySco) {
      @Suppress("DEPRECATION") audio.stopBluetoothSco()
      @Suppress("DEPRECATION") audio.isBluetoothScoOn = false
      audio.mode = AudioManager.MODE_NORMAL
      legacySco = false
    }
  }

  /** Pause music/podcasts while the user talks and OrbitAI answers. */
  fun requestFocus() {
    if (focus != null) return
    val request =
      AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .build()
    audio.requestAudioFocus(request)
    focus = request
  }

  fun abandonFocus() {
    focus?.let { audio.abandonAudioFocusRequest(it) }
    focus = null
  }
}
