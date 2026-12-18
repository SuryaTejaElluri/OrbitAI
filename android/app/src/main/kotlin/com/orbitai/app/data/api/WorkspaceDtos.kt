package com.orbitai.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Phase 3/4: memory, tasks, agent actions, approvals (docs/API_CONTRACTS.md).

@Serializable
data class MemoryDto(
  val id: String,
  val content: String,
  val kind: String,
  val importance: Int = 3,
  val pinned: Boolean = false,
  val source: String = "manual",
  @SerialName("created_at") val createdAt: String,
  val score: Double? = null,
)

@Serializable data class MemoryListDto(val items: List<MemoryDto>, val total: Int)

@Serializable data class MemoryCreate(val content: String, val kind: String = "note")

@Serializable data class MemoryPatch(val content: String? = null, val pinned: Boolean? = null)

@Serializable
data class SuggestionDto(val id: String, val content: String, val kind: String, val reason: String? = null, @SerialName("created_at") val createdAt: String)

@Serializable
data class TaskDto(
  val id: String,
  val title: String,
  val notes: String? = null,
  val status: String,
  val priority: String,
  @SerialName("due_at") val dueAt: String? = null,
  @SerialName("remind_at") val remindAt: String? = null,
  val source: String = "manual",
  /** e.g. {"type": "call", "contact": "Priya"}: the reminder offers a Call button. */
  val action: TaskActionDto? = null,
) {
  val callContact: String?
    get() = action?.takeIf { it.type == "call" }?.contact
}

@Serializable data class TaskActionDto(val type: String, val contact: String? = null)

@Serializable
data class TaskCreate(val title: String, val priority: String = "medium", @SerialName("due_at") val dueAt: String? = null, @SerialName("remind_at") val remindAt: String? = null)

@Serializable data class TaskPatch(val status: String? = null)

@Serializable data class ActionDto(val tool: String, val agent: String, val status: String, val summary: String)

/**
 * Something this phone does itself: open_app, call, send_message (app, text), play_media (app),
 * navigate (value = mode), phone_setting (value), phone_task (target = goal, app).
 */
@Serializable
data class DeviceActionDto(val type: String, val target: String, val app: String? = null, val text: String? = null, val value: String? = null)

@Serializable data class ScreenElementDto(val id: Int, val role: String, val label: String, val flags: List<String> = emptyList())

@Serializable
data class PhoneStepRequest(
  val goal: String,
  @SerialName("run_id") val runId: String? = null,
  @SerialName("package") val packageName: String = "",
  val screen: List<ScreenElementDto> = emptyList(),
  val history: List<String> = emptyList(),
  val approved: String? = null,
  val outcome: String? = null,
)

@Serializable
data class PhoneStepDto(
  @SerialName("run_id") val runId: String,
  val action: String,
  val element: Int? = null,
  val text: String? = null,
  val direction: String? = null,
  val message: String = "",
)

@Serializable data class TranscriptionDto(val text: String)

@Serializable
data class DocumentDto(
  val id: String,
  val filename: String,
  @SerialName("mime_type") val mimeType: String,
  @SerialName("size_bytes") val sizeBytes: Long,
  @SerialName("chunk_count") val chunkCount: Int,
  @SerialName("created_at") val createdAt: String,
)

@Serializable data class PendingApprovalDto(val id: String, val tool: String, val agent: String, val summary: String, val risk: String)

@Serializable
data class ApprovalDto(
  val id: String,
  @SerialName("tool_name") val toolName: String,
  val summary: String,
  val status: String,
  @SerialName("result_summary") val resultSummary: String? = null,
  @SerialName("created_at") val createdAt: String,
)

@Serializable
data class ToolExecutionDto(
  val agent: String,
  @SerialName("tool_name") val toolName: String,
  val status: String,
  @SerialName("result_summary") val resultSummary: String? = null,
)

@Serializable
data class AgentRunDto(
  val id: String,
  val request: String,
  val agents: List<String>,
  val status: String,
  @SerialName("started_at") val startedAt: String,
  val tools: List<ToolExecutionDto> = emptyList(),
)
