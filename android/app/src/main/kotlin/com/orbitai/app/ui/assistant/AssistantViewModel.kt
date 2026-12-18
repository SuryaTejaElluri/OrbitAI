package com.orbitai.app.ui.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbitai.app.data.ChatRepository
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
) {
  val canSend: Boolean
    get() = input.isNotBlank() && !sending && !loading
}

class AssistantViewModel(private val chat: ChatRepository, conversationId: String?) : ViewModel() {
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
          )
        }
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

  companion object {
    const val MAX_LENGTH = 8000
  }
}

private fun MessageDto.toUi() = ChatMessage(id, role, content)
