package com.orbitai.app.device

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.orbitai.app.appContainer
import com.orbitai.app.data.api.DeviceActionDto
import java.lang.ref.WeakReference
import java.text.Normalizer

/**
 * What OrbitAI does on the phone itself when the assistant asks: open an installed app, or call a
 * contact. Contacts are read on the phone only; names and numbers never go to the server.
 */
class DeviceActions(private val context: Context) {

  data class AppEntry(val label: String, val packageName: String)

  /** Launchable apps (the manifest's <queries> makes them visible on Android 11+). */
  fun installedApps(): List<AppEntry> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
      .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
      .filter { it.packageName != context.packageName }
      .distinctBy { it.packageName }
  }

  /** Opens the best match for [name]; returns its label, or null when no app matches. */
  fun openApp(name: String, from: Activity? = ForegroundActivity.current): String? {
    val app = AppMatcher.best(name, installedApps()) ?: return null
    val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return null
    runAfterUnlock(from) { (from ?: context).startActivity(intent) }
    return app.label
  }

  fun canReadContacts(): Boolean = granted(Manifest.permission.READ_CONTACTS)

  fun canCall(): Boolean = granted(Manifest.permission.CALL_PHONE)

  /** People whose name matches, best first (one entry per person, with their best number). */
  fun findContacts(name: String): List<ContactRanker.Choice> {
    if (!canReadContacts()) return emptyList()
    val rows = mutableListOf<ContactRanker.Row>()
    val projection =
      arrayOf(
        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
        ContactsContract.CommonDataKinds.Phone.NUMBER,
        ContactsContract.CommonDataKinds.Phone.TYPE,
        ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
        ContactsContract.CommonDataKinds.Phone.STARRED,
      )
    val firstWord = ContactRanker.normalize(name).substringBefore(' ')
    context.contentResolver
      .query(
        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
        projection,
        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} LIKE ?",
        arrayOf("%$firstWord%"),
        null,
      )
      ?.use { c ->
        while (c.moveToNext()) {
          rows +=
            ContactRanker.Row(
              contactId = c.getLong(0),
              name = c.getString(1) ?: continue,
              number = c.getString(2) ?: continue,
              mobile = c.getInt(3) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
              primary = c.getInt(4) != 0,
              starred = c.getInt(5) != 0,
            )
        }
      }
    return ContactRanker.rank(name, rows)
  }

  /** Places the call (or opens the dialer with the number when calling isn't allowed). */
  fun call(number: String, from: Activity? = ForegroundActivity.current) {
    val uri = Uri.fromParts("tel", number, null)
    val intent = Intent(if (canCall()) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    (from ?: context).startActivity(intent)
  }

  /**
   * Carry out what the assistant asked for. Opening apps happens at once; calls go through
   * [CallActivity] (cancel countdown, or a choice when several people match). Returns a short note
   * for the user when something couldn't be done.
   */
  fun perform(actions: List<DeviceActionDto>, from: Activity? = ForegroundActivity.current): String? {
    var note: String? = null
    for (action in actions) {
      when (action.type) {
        "open_app" -> if (openApp(action.target, from) == null) note = "I couldn't find an app called \"${action.target}\" on this phone."
        "call" -> (from ?: context).startActivity(CallActivity.intent(context, action.target))
        "send_message" -> appActions().sendMessage(action.target, action.app ?: "whatsapp", action.text.orEmpty())
        "play_media" -> appActions().playMedia(action.target, action.app ?: "youtube")
        "navigate" -> appActions().navigate(action.target, action.value ?: "driving")
        "phone_setting" -> appActions().phoneSetting(action.target, action.value.orEmpty())
        "phone_task" -> appActions().startTask(action.target, action.app)
      }
    }
    return note
  }

  private fun appActions() = context.appContainer.appActions

  private fun runAfterUnlock(activity: Activity?, block: () -> Unit) {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    if (activity != null && keyguard.isKeyguardLocked) {
      keyguard.requestDismissKeyguard(
        activity,
        object : KeyguardManager.KeyguardDismissCallback() {
          override fun onDismissSucceeded() = block()
        },
      )
    } else block()
  }

  private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

/** The activity on screen right now (set by OrbitApp), so actions can start from it and unlock first. */
object ForegroundActivity {
  private var ref: WeakReference<Activity>? = null
  val current: Activity?
    get() = ref?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

  fun set(activity: Activity?) {
    ref = activity?.let { WeakReference(it) }
  }
}

/** Picks the installed app the user meant ("open youtube", "launch the camera app"). Pure, for tests. */
object AppMatcher {
  private val filler = Regex("\\b(app|application|the|my|please)\\b")

  fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(filler, " ").replace(Regex("[^a-z0-9]+"), "")

  fun score(query: String, label: String): Int {
    val q = normalize(query)
    val l = normalize(label)
    if (q.isEmpty() || l.isEmpty()) return 0
    return when {
      q == l -> 100
      l.startsWith(q) -> 85 - (l.length - q.length).coerceAtMost(20)
      q.startsWith(l) && l.length >= 3 -> 70
      l.contains(q) && q.length >= 3 -> 60
      q.length >= 5 && editDistance(q, l) <= (if (q.length >= 8) 2 else 1) -> 55
      else -> 0
    }
  }

  fun best(query: String, apps: List<DeviceActions.AppEntry>): DeviceActions.AppEntry? =
    apps.map { it to score(query, it.label) }.filter { it.second > 0 }.maxWithOrNull(compareBy({ it.second }, { -it.first.label.length }))?.first

  internal fun editDistance(a: String, b: String): Int {
    val dp = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
      var prev = dp[0]
      dp[0] = i
      for (j in 1..b.length) {
        val temp = dp[j]
        dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
        prev = temp
      }
    }
    return dp[b.length]
  }
}

/** Chooses who "Priya" is among the phone's contacts, and their best number. Pure, for tests. */
object ContactRanker {
  data class Row(val contactId: Long, val name: String, val number: String, val mobile: Boolean, val primary: Boolean, val starred: Boolean)

  data class Choice(val contactId: Long, val name: String, val number: String, val score: Int)

  fun normalize(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9 ]+"), " ").trim().replace(Regex("\\s+"), " ")

  fun score(query: String, name: String): Int {
    val q = normalize(query)
    val n = normalize(name)
    if (q.isEmpty() || n.isEmpty()) return 0
    val words = n.split(' ')
    return when {
      q == n -> 100
      words.first() == q -> 90
      n.startsWith("$q ") || words.contains(q) -> 80
      words.any { it.startsWith(q) } && q.length >= 3 -> 60
      else -> 0
    }
  }

  /** One choice per person (best number: primary, then mobile), best match first. */
  fun rank(query: String, rows: List<Row>): List<Choice> =
    rows
      .groupBy { it.contactId }
      .mapNotNull { (id, numbers) ->
        val s = score(query, numbers.first().name)
        if (s == 0) return@mapNotNull null
        val best = numbers.maxWith(compareBy({ it.primary }, { it.mobile }))
        Choice(id, best.name, best.number, s + if (numbers.any { it.starred }) 5 else 0)
      }
      .sortedByDescending { it.score }

  /** The one person meant, or null when it's ambiguous (the user picks) or nobody matches. */
  fun single(choices: List<Choice>): Choice? =
    when {
      choices.isEmpty() -> null
      choices.size == 1 -> choices[0]
      choices[0].score - choices[1].score >= 15 -> choices[0]
      else -> null
    }
}
