package com.orbitai.app.data

import com.orbitai.app.data.api.AgentRunDto
import com.orbitai.app.data.api.ApprovalDto
import com.orbitai.app.data.api.MemoryCreate
import com.orbitai.app.data.api.MemoryDto
import com.orbitai.app.data.api.MemoryPatch
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.SuggestionDto
import com.orbitai.app.data.api.TaskCreate
import com.orbitai.app.data.api.TaskDto
import com.orbitai.app.data.api.TaskPatch
import com.orbitai.app.data.api.apiCall
import com.orbitai.app.reminders.ReminderScheduler

/** Memory, tasks (+ phone reminders) and agent activity. */
class WorkspaceRepository(private val api: OrbitApi, private val reminders: ReminderScheduler) {
  suspend fun memories(query: String? = null): List<MemoryDto> = apiCall { api.memories(query?.ifBlank { null }).items }

  suspend fun addMemory(content: String): MemoryDto = apiCall { api.createMemory(MemoryCreate(content.trim())) }

  suspend fun setPinned(id: String, pinned: Boolean): MemoryDto = apiCall { api.patchMemory(id, MemoryPatch(pinned = pinned)) }

  suspend fun deleteMemory(id: String) {
    apiCall { api.deleteMemory(id) }
  }

  suspend fun suggestions(): List<SuggestionDto> = apiCall { api.suggestions() }

  suspend fun acceptSuggestion(id: String) {
    apiCall { api.acceptSuggestion(id) }
  }

  suspend fun rejectSuggestion(id: String) {
    apiCall { api.rejectSuggestion(id) }
  }

  /** Open tasks; also (re)schedules their reminders on this phone. */
  suspend fun tasks(): List<TaskDto> = apiCall { api.tasks("todo") }.also { reminders.sync(it) }

  suspend fun addTask(title: String, dueAtIso: String?): TaskDto =
    apiCall { api.createTask(TaskCreate(title.trim(), dueAt = dueAtIso, remindAt = dueAtIso)) }.also { syncReminders() }

  suspend fun complete(id: String) {
    apiCall { api.patchTask(id, TaskPatch(status = "done")) }
    syncReminders()
  }

  suspend fun deleteTask(id: String) {
    apiCall { api.deleteTask(id) }
    syncReminders()
  }

  /** Best effort: keep phone alarms in line with the server's open tasks. */
  suspend fun syncReminders() {
    runCatching { reminders.sync(apiCall { api.tasks("todo") }) }
  }

  suspend fun documents(): List<com.orbitai.app.data.api.DocumentDto> = apiCall { api.documents() }

  suspend fun uploadDocument(name: String, mime: String, bytes: ByteArray): com.orbitai.app.data.api.DocumentDto {
    val body = okhttp3.RequestBody.Companion.run { bytes.toRequestBody(okhttp3.MediaType.Companion.run { mime.toMediaTypeOrNull() }) }
    return apiCall { api.uploadDocument(okhttp3.MultipartBody.Part.createFormData("file", name, body)) }
  }

  suspend fun deleteDocument(id: String) {
    apiCall { api.deleteDocument(id) }
  }

  suspend fun devices(): List<com.orbitai.app.data.api.DeviceDto> = apiCall { api.devices() }

  suspend fun removeDevice(id: String) {
    apiCall { api.deleteDevice(id) }
  }

  suspend fun runs(): List<AgentRunDto> = apiCall { api.agentRuns() }

  suspend fun approvals(): List<ApprovalDto> = apiCall { api.approvals("pending") }

  suspend fun approve(id: String): ApprovalDto = apiCall { api.approve(id) }.also { syncReminders() }

  suspend fun reject(id: String): ApprovalDto = apiCall { api.reject(id) }
}
