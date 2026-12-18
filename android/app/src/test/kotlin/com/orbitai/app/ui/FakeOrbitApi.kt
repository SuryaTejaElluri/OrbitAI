package com.orbitai.app.ui

import com.orbitai.app.data.api.ChatRequest
import com.orbitai.app.data.api.ChatResponse
import com.orbitai.app.data.api.ConversationDetailDto
import com.orbitai.app.data.api.ConversationDto
import com.orbitai.app.data.api.ConversationListDto
import com.orbitai.app.data.api.HealthDto
import com.orbitai.app.data.api.LoginRequest
import com.orbitai.app.data.api.MessageDto
import com.orbitai.app.data.api.OrbitApi
import com.orbitai.app.data.api.RefreshRequest
import com.orbitai.app.data.api.RegisterRequest
import com.orbitai.app.data.api.RenameRequest
import com.orbitai.app.data.api.TokenPair
import com.orbitai.app.data.api.UserDto
import java.io.IOException
import retrofit2.Response

/** Scriptable in-memory backend for ViewModel tests. */
class FakeOrbitApi : OrbitApi {
  var failNextChat: Exception? = null
  var loginResult: () -> TokenPair = { TokenPair("a", "r") }
  val chatRequests = mutableListOf<ChatRequest>()
  private var counter = 0

  override suspend fun health() = HealthDto("ok", "0.1.0")

  override suspend fun register(body: RegisterRequest) = loginResult()

  override suspend fun login(body: LoginRequest) = loginResult()

  override suspend fun logout(body: RefreshRequest): Response<Unit> = Response.success(Unit)

  override suspend fun me() = UserDto("u1", "ada@example.com", "Ada", "2026-12-18T10:00:00Z")

  override suspend fun chat(body: ChatRequest): ChatResponse {
    chatRequests += body
    failNextChat?.let { failNextChat = null; throw it }
    val n = counter++
    val conversation = body.conversationId ?: "conv-1"
    return ChatResponse(
      conversation,
      MessageDto("u$n", "user", body.message, body.channel, "2026-12-18T10:00:00Z"),
      MessageDto("a$n", "assistant", "Echo: ${body.message}", body.channel, "2026-12-18T10:00:01Z"),
    )
  }

  override suspend fun conversations(limit: Int, offset: Int) = ConversationListDto(emptyList(), 0)

  override suspend fun conversation(id: String) =
    ConversationDetailDto(id, "Earlier chat", "2026-12-18T10:00:00Z", 1, listOf(MessageDto("m1", "user", "hi", "text", "2026-12-18T10:00:00Z")))

  override suspend fun renameConversation(id: String, body: RenameRequest) = ConversationDto(id, body.title, "", "", 0)

  override suspend fun deleteConversation(id: String): Response<Unit> = Response.success(Unit)

  override suspend fun voiceTurn(audio: okhttp3.MultipartBody.Part, conversationId: okhttp3.RequestBody?): com.orbitai.app.data.api.VoiceTurnDto =
    throw UnsupportedOperationException("not scripted")

  override suspend fun speak(body: com.orbitai.app.data.api.SpeakRequest): okhttp3.ResponseBody =
    throw UnsupportedOperationException("not scripted")

  override suspend fun phoneStep(body: com.orbitai.app.data.api.PhoneStepRequest): com.orbitai.app.data.api.PhoneStepDto =
    throw UnsupportedOperationException("not scripted")

  override suspend fun transcribe(audio: okhttp3.MultipartBody.Part): com.orbitai.app.data.api.TranscriptionDto =
    com.orbitai.app.data.api.TranscriptionDto("yes")

  override suspend fun devices(): List<com.orbitai.app.data.api.DeviceDto> = emptyList()

  override suspend fun deleteDevice(id: String): retrofit2.Response<Unit> = retrofit2.Response.success(Unit)

  override suspend fun documents(): List<com.orbitai.app.data.api.DocumentDto> = emptyList()

  override suspend fun uploadDocument(file: okhttp3.MultipartBody.Part): com.orbitai.app.data.api.DocumentDto =
    throw UnsupportedOperationException("not scripted")

  override suspend fun deleteDocument(id: String): retrofit2.Response<Unit> = retrofit2.Response.success(Unit)

  override suspend fun memories(query: String?, limit: Int) = com.orbitai.app.data.api.MemoryListDto(emptyList(), 0)

  override suspend fun createMemory(body: com.orbitai.app.data.api.MemoryCreate) = com.orbitai.app.data.api.MemoryDto("m", body.content, body.kind, createdAt = "2026-12-18T10:00:00Z")

  override suspend fun patchMemory(id: String, body: com.orbitai.app.data.api.MemoryPatch) = com.orbitai.app.data.api.MemoryDto(id, "x", "note", createdAt = "2026-12-18T10:00:00Z")

  override suspend fun deleteMemory(id: String): Response<Unit> = Response.success(Unit)

  override suspend fun suggestions() = emptyList<com.orbitai.app.data.api.SuggestionDto>()

  override suspend fun acceptSuggestion(id: String) = com.orbitai.app.data.api.MemoryDto(id, "x", "note", createdAt = "2026-12-18T10:00:00Z")

  override suspend fun rejectSuggestion(id: String): Response<Unit> = Response.success(Unit)

  var tasks = mutableListOf<com.orbitai.app.data.api.TaskDto>()

  override suspend fun tasks(status: String) = tasks.toList()

  override suspend fun createTask(body: com.orbitai.app.data.api.TaskCreate) =
    com.orbitai.app.data.api.TaskDto("t${tasks.size}", body.title, status = "todo", priority = body.priority, dueAt = body.dueAt, remindAt = body.remindAt).also { tasks += it }

  override suspend fun patchTask(id: String, body: com.orbitai.app.data.api.TaskPatch) = tasks.first { it.id == id }.copy(status = body.status ?: "todo")

  override suspend fun deleteTask(id: String): Response<Unit> = Response.success(Unit).also { tasks.removeAll { it.id == id } }

  override suspend fun agentRuns(limit: Int) = emptyList<com.orbitai.app.data.api.AgentRunDto>()

  override suspend fun approvals(status: String) = emptyList<com.orbitai.app.data.api.ApprovalDto>()

  override suspend fun approve(id: String) = com.orbitai.app.data.api.ApprovalDto(id, "delete_task", "Delete a task", "approved", "Deleted", "2026-12-18T10:00:00Z")

  override suspend fun reject(id: String) = com.orbitai.app.data.api.ApprovalDto(id, "delete_task", "Delete a task", "rejected", null, "2026-12-18T10:00:00Z")

  val registeredDevices = mutableListOf<com.orbitai.app.data.api.DeviceRequest>()

  override suspend fun registerDevice(body: com.orbitai.app.data.api.DeviceRequest): com.orbitai.app.data.api.DeviceDto {
    registeredDevices += body
    return com.orbitai.app.data.api.DeviceDto("d1", body.name, body.platform, body.appVersion, false, lastSeenAt = "2026-12-18T10:00:00Z")
  }

  companion object {
    fun offline() = IOException("no route to host")
  }
}
