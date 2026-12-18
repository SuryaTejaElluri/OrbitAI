package com.orbitai.app.agent

import android.Manifest
import android.app.NotificationManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.OrbitError
import com.orbitai.app.data.api.PhoneStepRequest
import com.orbitai.app.data.api.ScreenElementDto
import com.orbitai.app.data.api.apiCall
import com.orbitai.app.device.ContactRanker
import com.orbitai.app.device.DeviceActions
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phase 6: OrbitAI acting inside the user's apps.
 * - Quick skills use each app's official shortcuts plus a tap or two: WhatsApp/SMS messages, YouTube
 *   search-and-play, Spotify/YouTube Music, Maps directions, alarms, timers, flashlight, Do Not Disturb.
 * - Everything else goes to the phone agent, which works the screen step by step (see PhoneAgent).
 * Anything that sends, posts, pays or deletes is confirmed with the user first.
 */
class AppActions(private val context: Context, private val api: OrbitApi, private val devices: DeviceActions) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var agentJob: Job? = null

  fun accessibilityOn(): Boolean = OrbitAgentService.instance != null

  // ---- messages ------------------------------------------------------------------------------------

  fun sendMessage(contactName: String, app: String, text: String) =
    scope.launch {
      val choices = devices.findContacts(contactName)
      if (!devices.canReadContacts()) return@launch say("Allow OrbitAI to read contacts first (Settings > Permissions).")
      if (choices.isEmpty()) return@launch say("I couldn't find \"$contactName\" in your contacts.")
      val person =
        ContactRanker.single(choices)
          ?: when (val pick = ConfirmActivity.ask(context, "Which $contactName?", choices.take(6).map { "${it.name} · ${it.number}" })) {
            is ConfirmActivity.Answer.Choice -> choices[pick.index]
            else -> return@launch
          }
      val appName = APP_NAMES[app] ?: app
      val answer = ConfirmActivity.ask(context, "Send \"$text\" to ${person.name} ${if (app == "sms") "by SMS" else "on $appName"}?", confirmLabel = "Send")
      if (answer != ConfirmActivity.Answer.Yes) return@launch say("Okay, I didn't send it.")
      when (app) {
        "sms" -> sendSms(person, text)
        "whatsapp" -> sendWhatsApp(person, text)
        else -> runAgent("Send a message to ${person.name} saying exactly: $text", appName, approved = "Send \"$text\" to ${person.name}")
      }
    }

  private fun sendSms(person: ContactRanker.Choice, text: String) {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
      // Without the permission, open the SMS app with everything filled in: one tap to send.
      start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${person.number}")).putExtra("sms_body", text))
      return say("Your messages app is open with the text ready. Tap Send.")
    }
    val sms = context.getSystemService(SmsManager::class.java)
    sms.sendMultipartTextMessage(person.number, null, sms.divideMessage(text), null, null)
    say("Sent to ${person.name} by SMS.")
  }

  private suspend fun sendWhatsApp(person: ContactRanker.Choice, text: String) {
    val phone = internationalDigits(person.number, countryIso()) ?: return say("${person.name}'s number doesn't look like a mobile number.")
    val url = "https://api.whatsapp.com/send?phone=$phone&text=" + URLEncoder.encode(text, "UTF-8")
    val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull(::installed) ?: return say("WhatsApp isn't installed.")
    start(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg))
    val service = OrbitAgentService.instance ?: return say("WhatsApp is open with your message ready. Tap Send. (Turn on OrbitAI app actions to send hands-free.)")
    val sendButton =
      service.waitFor(pkg) { n ->
        n.viewIdResourceName?.endsWith(":id/send") == true || n.contentDescription?.toString().equals("Send", ignoreCase = true)
      }
    if (sendButton == null) return say("WhatsApp is open with your message ready. Tap Send.")
    // Only send when the open chat really is this person.
    val texts = service.screenTexts()
    val first = person.name.substringBefore(' ')
    val rightChat = texts.any { it.contains(first, ignoreCase = true) || it.filter(Char::isDigit).endsWith(phone.takeLast(8)) }
    if (!rightChat) return say("The chat that opened doesn't look like ${person.name}'s, so I didn't send. Please check.")
    service.tap(sendButton)
    say("Sent to ${person.name} on WhatsApp.")
  }

  // ---- media, maps, phone controls ---------------------------------------------------------------------

  fun playMedia(query: String, app: String) =
    scope.launch {
      when (app) {
        "spotify", "youtube_music" -> {
          val pkg = if (app == "spotify") "com.spotify.music" else "com.google.android.apps.youtube.music"
          if (!installed(pkg)) return@launch say("${APP_NAMES[app]} isn't installed.")
          start(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, query))
        }
        else -> playOnYouTube(query)
      }
    }

  private suspend fun playOnYouTube(query: String) {
    val pkg = "com.google.android.youtube"
    if (!installed(pkg)) {
      start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8"))))
      return
    }
    // A fresh YouTube task, so the results page is what's on screen (not an earlier video's "related" list).
    start(Intent(Intent.ACTION_SEARCH).setPackage(pkg).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
    val service = OrbitAgentService.instance ?: return // results are showing; the user picks one
    val video = service.waitFor(pkg, timeoutMs = 10_000) { n -> YouTubeResults.isVideo(n.contentDescription?.toString().orEmpty()) }
    if (video != null) service.tap(video) else runAgent("Play the first video in the YouTube results for: $query", null)
  }

  fun navigate(destination: String, mode: String) {
    val travel = when (mode) { "walking" -> "walking"; "transit" -> "transit"; "bicycling" -> "bicycling"; else -> "driving" }
    val url = "https://www.google.com/maps/dir/?api=1&destination=${URLEncoder.encode(destination, "UTF-8")}&travelmode=$travel&dir_action=navigate"
    start(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { if (installed("com.google.android.apps.maps")) setPackage("com.google.android.apps.maps") })
  }

  fun phoneSetting(setting: String, value: String) {
    when (setting) {
      "alarm" -> {
        val (h, m) = PhoneControls.parseClock(value) ?: return say("I couldn't understand the alarm time \"$value\".")
        start(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        say("Alarm set for %02d:%02d.".format(h, m))
      }
      "timer" -> {
        val seconds = PhoneControls.parseSeconds(value) ?: return say("I couldn't understand the timer length \"$value\".")
        start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
        say("Timer started.")
      }
      "flashlight" -> {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
          ?: return say("This phone has no flashlight.")
        runCatching { cameras.setTorchMode(id, PhoneControls.isOn(value)) }.onFailure { say("The flashlight is busy right now.") }
      }
      "do_not_disturb" -> {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
          start(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
          return say("Allow OrbitAI under \"Do Not Disturb access\", then ask me again.")
        }
        nm.setInterruptionFilter(if (PhoneControls.isOn(value)) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        say(if (PhoneControls.isOn(value)) "Do Not Disturb is on." else "Do Not Disturb is off.")
      }
    }
  }

  // ---- the general phone agent ---------------------------------------------------------------------------

  fun startTask(goal: String, app: String?) = scope.launch { runAgent(goal, app) }

  private suspend fun runAgent(goal: String, app: String?, approved: String? = null) {
    val service = OrbitAgentService.instance
    if (service == null) {
      start(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
      return say("To do things inside apps, turn on \"OrbitAI app actions\" in Accessibility settings, then ask again.")
    }
    agentJob?.cancel()
    agentJob = scope.launch { PhoneAgent(service, api, devices, context).run(goal, app, approved) }
  }

  // ---- helpers ------------------------------------------------------------------------------------------

  private fun installed(pkg: String) = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

  private fun start(intent: Intent) {
    try {
      context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
      say("No app on this phone can do that.")
    }
  }

  private fun countryIso(): String {
    val tm = context.getSystemService(TelephonyManager::class.java)
    return (tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso?.takeIf { it.isNotBlank() } ?: Locale.getDefault().country).uppercase()
  }

  private fun say(message: String) {
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
  }

  companion object {
    val APP_NAMES = mapOf("whatsapp" to "WhatsApp", "sms" to "SMS", "telegram" to "Telegram", "instagram" to "Instagram", "spotify" to "Spotify", "youtube_music" to "YouTube Music", "youtube" to "YouTube")

    /** "098765 43210" in India -> "919876543210" (WhatsApp links need the country code, digits only). */
    fun internationalDigits(number: String, countryIso: String): String? {
      val e164 = PhoneNumberUtils.formatNumberToE164(number, countryIso)
      val digits = (e164 ?: number).filter(Char::isDigit)
      return when {
        e164 != null -> digits
        number.trim().startsWith("+") && digits.length >= 8 -> digits
        else -> PhoneControls.withCountryCode(digits, countryIso)
      }
    }
  }
}

/** Which YouTube search results are real videos (not ads or Shorts). Pure, for tests. */
object YouTubeResults {
  fun isVideo(description: String): Boolean {
    val d = description.trim()
    return d.length > 20 && d.endsWith("play video", ignoreCase = true) &&
      !d.startsWith("Sponsored", ignoreCase = true) && !d.contains(" - Ad - ") && !d.contains("Shorts", ignoreCase = true)
  }
}

/** Pure helpers for phone controls (unit-tested). */
object PhoneControls {
  private val callingCodes = mapOf("IN" to "91", "US" to "1", "GB" to "44", "AE" to "971", "SG" to "65", "AU" to "61", "CA" to "1")

  fun withCountryCode(digits: String, countryIso: String): String? {
    val local = digits.trimStart('0')
    val code = callingCodes[countryIso.uppercase()] ?: return null
    return if (local.length in 7..11) code + local else null
  }

  /** "06:30", "6:30", "0630", "6" -> (6, 30)/(6, 0). */
  fun parseClock(value: String): Pair<Int, Int>? {
    val m = Regex("^(\\d{1,2})(?::?(\\d{2}))?$").find(value.trim()) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].ifEmpty { "0" }.toInt()
    return if (h in 0..23 && min in 0..59) h to min else null
  }

  /** "600", "10 minutes", "1h 30m", "90s" -> seconds. */
  fun parseSeconds(value: String): Int? {
    val text = value.trim().lowercase()
    text.toIntOrNull()?.let { return it.takeIf { s -> s > 0 } }
    var total = 0
    Regex("(\\d+)\\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes|s|sec|secs|second|seconds)").findAll(text).forEach {
      val n = it.groupValues[1].toInt()
      total += when (it.groupValues[2].first()) { 'h' -> n * 3600; 'm' -> n * 60; else -> n }
    }
    return total.takeIf { it > 0 }
  }

  fun isOn(value: String): Boolean = value.trim().lowercase() !in setOf("off", "false", "0", "disable", "stop")
}

/**
 * The general phone agent: reads the screen, asks the server for one action, does it, repeats.
 * Shows a floating Stop bar; asks before anything irreversible; never touches payment/password apps.
 */
class PhoneAgent(
  private val service: OrbitAgentService,
  private val api: OrbitApi,
  private val devices: DeviceActions,
  private val context: Context,
) {
  @Volatile private var stopped = false

  suspend fun run(goal: String, app: String?, initiallyApproved: String? = null) {
    var runId: String? = null
    val history = mutableListOf<String>()
    var approved = initiallyApproved
    service.showOverlay("OrbitAI: $goal") { stopped = true }
    var outcome = "failed"
    var summary = "I couldn't finish that."
    try {
      if (!app.isNullOrBlank()) {
        val opened = devices.openApp(app)
        history += if (opened != null) "opened $opened" else "couldn't find app $app"
      }
      repeat(30) {
        if (stopped) {
          outcome = "stopped"
          summary = "Stopped."
          return
        }
        service.settle()
        val snap = service.snapshot()
        if (AgentSafety.isBlockedApp(snap.packageName)) {
          summary = "For your safety I don't operate payment, banking or password apps. Please do this part yourself."
          return
        }
        val step =
          withContext(Dispatchers.IO) {
            apiCall {
              api.phoneStep(
                PhoneStepRequest(
                  goal = goal, runId = runId, packageName = snap.packageName, history = history.takeLast(20), approved = approved,
                  screen = snap.elements.map { ScreenElementDto(it.id, it.role, it.label, it.flags) },
                )
              )
            }
          }
        runId = step.runId
        if (stopped) {
          outcome = "stopped"
          summary = "Stopped."
          return
        }
        val node: AccessibilityNodeInfo? = step.element?.let { snap.nodes[it]?.node }
        val label = step.element?.let { id -> snap.elements.firstOrNull { it.id == id }?.label }.orEmpty()
        when (step.action) {
          "tap" -> {
            if (node == null) return@repeat
            if (AgentSafety.isIrreversible(label) && approved == null) {
              // The phone's own guard: ask even if the server didn't.
              if (!confirm("Tap \"$label\"? This will go ahead for real.")) return
              approved = label
            }
            service.tap(node)
            history += "tapped \"$label\""
            if (AgentSafety.isIrreversible(label)) approved = null // one approval, one action
          }
          "type" -> {
            if (node == null) return@repeat
            if (!service.type(node, step.text.orEmpty())) {
              summary = "I can't type there (OrbitAI never fills in password fields)."
              return
            }
            history += "typed \"${step.text.orEmpty().take(80)}\" into \"$label\""
          }
          "scroll" -> {
            if (node != null) service.scroll(node, step.direction != "up")
            history += "scrolled ${step.direction ?: "down"} in \"$label\""
          }
          "back" -> {
            service.back()
            history += "pressed back"
          }
          "open_app" -> {
            val opened = withContext(Dispatchers.Main) { devices.openApp(step.text.orEmpty()) }
            history += if (opened != null) "opened $opened" else "couldn't find app ${step.text}"
          }
          "wait" -> {
            delay(800)
            history += "waited"
          }
          "confirm" -> {
            if (!confirm(step.message)) return
            approved = step.message
            history += "user approved: ${step.message}"
          }
          "done" -> {
            outcome = "done"
            summary = step.message.ifBlank { "Done." }
            return
          }
          "fail" -> {
            summary = step.message.ifBlank { summary }
            return
          }
        }
      }
      summary = "That took too many steps, so I stopped."
    } catch (e: OrbitError) {
      summary = e.message
    } finally {
      if (stopped && outcome != "done") {
        outcome = "stopped"
        summary = "Okay, I stopped there."
      }
      service.hideOverlay()
      runId?.let { id ->
        runCatching {
          withContext(Dispatchers.IO) {
            apiCall { api.phoneStep(PhoneStepRequest(goal = goal, runId = id, outcome = if (outcome == "done") "done" else outcome)) }
          }
        }
      }
      Toast.makeText(context, summary, Toast.LENGTH_LONG).show()
    }
  }

  private suspend fun confirm(question: String): Boolean {
    service.hideOverlay()
    val yes = ConfirmActivity.ask(context, question, confirmLabel = "Yes") == ConfirmActivity.Answer.Yes
    if (!yes) stopped = true else service.showOverlay("OrbitAI is working…") { stopped = true }
    delay(600) // let the app come back to the front
    return yes
  }
}
