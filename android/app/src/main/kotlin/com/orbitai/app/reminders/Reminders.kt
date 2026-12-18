package com.orbitai.app.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.orbitai.app.MainActivity
import com.orbitai.app.R
import com.orbitai.app.data.api.TaskDto
import com.orbitai.app.device.CallActivity
import java.time.OffsetDateTime

/**
 * Task reminders scheduled on the phone itself (no push server needed): every open task with a future
 * remind_at becomes an alarm that shows a notification. Kept in sync whenever tasks are loaded, and
 * restored after a reboot.
 */
class ReminderScheduler(private val context: Context) {
  private val alarms = context.getSystemService(AlarmManager::class.java)
  private val prefs = context.getSharedPreferences("orbit_reminders", Context.MODE_PRIVATE)

  /** [callContact]: the reminder offers a "Call <name>" button. */
  data class Planned(val id: String, val title: String, val atMillis: Long, val callContact: String? = null)

  /** Pure: which reminders should exist now. */
  companion object {
    fun plan(tasks: List<TaskDto>, nowMillis: Long): List<Planned> =
      tasks.mapNotNull { t ->
        val at = t.remindAt?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
        if (t.status == "todo" && at != null && at > nowMillis) Planned(t.id, t.title, at, t.callContact) else null
      }

    const val CHANNEL = "task_reminders"
  }

  fun sync(tasks: List<TaskDto>) {
    val wanted = plan(tasks, System.currentTimeMillis()).associateBy { it.id }
    val previous = prefs.getStringSet("ids", emptySet()).orEmpty()
    (previous - wanted.keys).forEach { cancel(it) }
    wanted.values.forEach { schedule(it) }
    prefs.edit {
      putStringSet("ids", wanted.keys)
      wanted.values.forEach {
        putString("r_${it.id}", "${it.atMillis}|${it.title}")
        if (it.callContact != null) putString("c_${it.id}", it.callContact) else remove("c_${it.id}")
      }
      (previous - wanted.keys).forEach {
        remove("r_$it")
        remove("c_$it")
      }
    }
  }

  /** After a reboot, alarms are gone: put back the saved ones. */
  fun restore() {
    val now = System.currentTimeMillis()
    prefs.getStringSet("ids", emptySet()).orEmpty().forEach { id ->
      val (at, title) = prefs.getString("r_$id", null)?.split("|", limit = 2) ?: return@forEach
      at.toLongOrNull()?.takeIf { it > now }?.let { schedule(Planned(id, title, it, prefs.getString("c_$id", null))) }
    }
  }

  private fun intent(id: String, title: String?, callContact: String? = null): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      id.hashCode(),
      Intent(context, ReminderReceiver::class.java).setAction("com.orbitai.app.REMINDER").putExtra("id", id).putExtra("title", title).putExtra("call", callContact),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

  @SuppressLint("ScheduleExactAlarm") // checked with canScheduleExactAlarms()
  private fun schedule(r: Planned) {
    val pi = intent(r.id, r.title, r.callContact)
    val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
    if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.atMillis, pi)
    else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.atMillis, pi) // within a few minutes
  }

  private fun cancel(id: String) = alarms.cancel(intent(id, null))
}

class ReminderReceiver : BroadcastReceiver() {
  @SuppressLint("MissingPermission") // checked below
  override fun onReceive(context: Context, intent: Intent) {
    val title = intent.getStringExtra("title") ?: return
    val id = intent.getStringExtra("id") ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
      NotificationChannel(ReminderScheduler.CHANNEL, context.getString(R.string.reminders_channel), NotificationManager.IMPORTANCE_HIGH)
    )
    val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
    val notification =
      NotificationCompat.Builder(context, ReminderScheduler.CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_orbit)
        .setContentTitle(context.getString(R.string.reminder_title))
        .setContentText(title)
        .setContentIntent(open)
        .setAutoCancel(true)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .apply {
          intent.getStringExtra("call")?.let { name ->
            // Tapping "Call" is the confirmation: it calls straight away (contact looked up on the phone).
            val call = PendingIntent.getActivity(context, id.hashCode() + 1, CallActivity.intent(context, name, immediate = true), PendingIntent.FLAG_IMMUTABLE)
            addAction(R.drawable.ic_stat_orbit, context.getString(R.string.reminder_call, name), call)
          }
        }
        .build()
    NotificationManagerCompat.from(context).notify(id.hashCode(), notification)
  }
}

class BootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
      ReminderScheduler(context).restore()
    }
  }
}
