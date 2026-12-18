package com.orbitai.app.ui.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbitai.app.data.ChatRepository
import com.orbitai.app.data.WorkspaceRepository
import com.orbitai.app.data.api.ActionDto
import com.orbitai.app.data.api.PendingApprovalDto
import com.orbitai.app.data.api.MessageDto
import com.orbitai.app.data.api.OrbitError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(val id: String, val role: String, val content: String) {
  val fromUser: Boolean
    get() = role == "user"
}

data class ChatUiState(
  val conversationId: String? = null,
  val title: String? = null,
  val messages: List<ChatMessage> = emptyList(),
  val input: String = "",
  val loading: Boolean = false,
  val sending: Boolean = false,
  val error: String? = null,
  /** What the agents did for the latest reply (chips under it). */
  val actions: List<ActionDto> = emptyList(),
  /** Actions waiting for the user's OK. */
  val approvals: List<PendingApprovalDto> = emptyList(),
  val notice: String? = null,
) {
  val canSend: Boolean
    get() = input.isNotBlank() && !sending && !loading
}

class AssistantViewModel(
  private val chat: ChatRepository,
  conversationId: String?,
  private val workspace: WorkspaceRepository? = null,
  /** Opens apps / starts calls on this phone; returns a note when something couldn't be done. */
  private val onDeviceActions: (List<com.orbitai.app.data.api.DeviceActionDto>) -> String? = { null },
) : ViewModel() {
  private val _state = MutableStateFlow(ChatUiState(conversationId = conversationId))
  val state: StateFlow<ChatUiState> = _state
  private var localIds = 0

  init {
    if (conversationId != null) load(conversationId)
  }

  fun load(id: String) {
    _state.update { it.copy(loading = true, error = null) }
    viewModelScope.launch {
      try {
        val detail = chat.conversation(id)
        _state.update { it.copy(loading = false, title = detail.title, messages = detail.messages.map(MessageDto::toUi)) }
      } catch (e: OrbitError) {
        _state.update { it.copy(loading = false, error = e.message) }
      }
    }
  }

  fun setInput(value: String) = _state.update { it.copy(input = value.take(MAX_LENGTH)) }

  fun send(text: String = _state.value.input) {
    val message = text.trim()
    val current = _state.value
    if (message.isEmpty() || current.sending || current.loading) return

    val pending = ChatMessage("local-${localIds++}", "user", message)
    _state.update { it.copy(messages = it.messages + pending, input = "", sending = true, error = null) }

    viewModelScope.launch {
      try {
        val reply = chat.send(message, current.conversationId)
        _state.update { s ->
          s.copy(
            conversationId = reply.conversationId,
            title = s.title ?: message.take(60),
            messages = s.messages.map { if (it.id == pending.id) reply.userMessage.toUi() else it } + reply.assistantMessage.toUi(),
            sending = false,
            actions = reply.actions,
            approvals = s.approvals + reply.pendingApprovals,
            notice = null,
          )
        }
        if (reply.deviceActions.isNotEmpty()) {
          onDeviceActions(reply.deviceActions)?.let { note -> _state.update { it.copy(notice = note) } }
        }
        // A task may have been created or changed: keep this phone's reminder alarms in sync.
        if (reply.actions.any { it.agent == "task" }) workspace?.syncReminders()
      } catch (e: OrbitError) {
        // Nothing was stored on the server: drop the optimistic message and give the text back for a retry.
        _state.update { s ->
          s.copy(
            messages = s.messages.filterNot { it.id == pending.id },
            input = if (s.input.isEmpty()) message else s.input,
            sending = false,
            error = e.message,
          )
        }
      }
    }
  }

  fun dismissError() = _state.update { it.copy(error = null) }

  /** Approve or reject an action an agent asked permission for. */
  fun decide(approval: PendingApprovalDto, approve: Boolean) {
    val repo = workspace ?: return
    viewModelScope.launch {
      try {
        val result = if (approve) repo.approve(approval.id) else repo.reject(approval.id)
        _state.update { s ->
          s.copy(
            approvals = s.approvals.filterNot { it.id == approval.id },
            notice = if (approve) "Done: ${result.resultSummary ?: approval.summary}" else "Cancelled: ${approval.summary}",
          )
        }
      } catch (e: OrbitError) {
        _state.update { s -> s.copy(approvals = s.approvals.filterNot { it.id == approval.id }, error = e.message) }
      }
    }
  }

  companion object {
    const val MAX_LENGTH = 8000
  }
}

private fun MessageDto.toUi() = ChatMessage(id, role, content)
