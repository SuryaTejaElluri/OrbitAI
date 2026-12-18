package com.orbitai.app.reminders

import com.orbitai.app.data.api.TaskDto
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderPlanTest {
  private val now = OffsetDateTime.parse("2026-12-18T12:00:00Z").toInstant().toEpochMilli()

  private fun task(id: String, remindAt: String?, status: String = "todo") = TaskDto(id, "Task $id", status = status, priority = "medium", remindAt = remindAt)

  @Test
  fun `only open tasks with a future reminder become phone alarms`() {
    val planned =
      ReminderScheduler.plan(
        listOf(
          task("future", "2026-12-19T11:30:00Z"),
          task("past", "2026-12-18T11:00:00Z"),
          task("none", null),
          task("done", "2026-12-19T11:30:00Z", status = "done"),
          task("offset", "2026-12-19T17:00:00+05:30"),
          task("garbage", "tomorrow-ish"),
        ),
        now,
      )
    assertEquals(listOf("future", "offset"), planned.map { it.id })
    assertEquals(OffsetDateTime.parse("2026-12-19T11:30:00Z").toInstant().toEpochMilli(), planned[1].atMillis) // 17:00 IST = 11:30 UTC
  }

  @Test
  fun `scheduled calls keep the contact for the reminder's Call button`() {
    val call = TaskDto("c", "Call Priya", status = "todo", priority = "medium", remindAt = "2026-12-19T11:30:00Z", action = com.orbitai.app.data.api.TaskActionDto("call", "Priya"))
    val planned = ReminderScheduler.plan(listOf(call, task("plain", "2026-12-19T11:30:00Z")), now)
    assertEquals(listOf("Priya", null), planned.map { it.callContact })
  }
}
