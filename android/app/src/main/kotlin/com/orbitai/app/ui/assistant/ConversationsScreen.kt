package com.orbitai.app.ui.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitai.app.AppContainer
import com.orbitai.app.data.ChatRepository
import com.orbitai.app.data.api.ConversationDto
import com.orbitai.app.data.api.OrbitError
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.theme.Spacing
import java.time.Duration
import java.time.OffsetDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConversationsUiState(val loading: Boolean = true, val items: List<ConversationDto> = emptyList(), val error: String? = null)

class ConversationsViewModel(private val chat: ChatRepository) : ViewModel() {
  private val _state = MutableStateFlow(ConversationsUiState())
  val state: StateFlow<ConversationsUiState> = _state

  init {
    refresh()
  }

  fun refresh() {
    _state.update { it.copy(loading = true, error = null) }
    viewModelScope.launch {
      try {
        _state.value = ConversationsUiState(loading = false, items = chat.conversations())
      } catch (e: OrbitError) {
        _state.update { it.copy(loading = false, error = e.message) }
      }
    }
  }

  fun delete(id: String) {
    viewModelScope.launch {
      try {
        chat.delete(id)
        _state.update { s -> s.copy(items = s.items.filterNot { it.id == id }) }
      } catch (e: OrbitError) {
        _state.update { it.copy(error = e.message) }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(container: AppContainer, onBack: () -> Unit, onOpen: (String) -> Unit) {
  val vm: ConversationsViewModel = viewModel { ConversationsViewModel(container.chatRepository) }
  val state by vm.state.collectAsStateWithLifecycle()
  var pendingDelete by remember { mutableStateOf<ConversationDto?>(null) }

  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text("Conversations") },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
      colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
    state.error?.let { ErrorBanner(it, Modifier.padding(horizontal = Spacing.screen), "Retry", vm::refresh) }
    Box(Modifier.fillMaxSize()) {
      when {
        state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
        state.items.isEmpty() ->
          Text(
            "No conversations yet. Start one from the Assistant tab.",
            Modifier.align(Alignment.Center).padding(Spacing.xl),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        else ->
          LazyColumn(
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
          ) {
            items(state.items, key = { it.id }) { c ->
              OrbitCard(onClick = { onOpen(c.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                      "${c.messageCount} messages · ${relativeTime(c.updatedAt)}",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  IconButton(onClick = { pendingDelete = c }) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete conversation", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }
          }
      }
    }
  }

  pendingDelete?.let { c ->
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text("Delete conversation?") },
      text = { Text("\"${c.title}\" and its messages will be permanently deleted.") },
      confirmButton = {
        TextButton(onClick = { vm.delete(c.id); pendingDelete = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
    )
  }
}

/** "just now", "5 min ago", "3 h ago", "2 d ago" from an ISO-8601 timestamp. */
fun relativeTime(iso: String, now: OffsetDateTime = OffsetDateTime.now()): String {
  val then = runCatching { OffsetDateTime.parse(iso) }.getOrNull() ?: return ""
  val d = Duration.between(then, now)
  return when {
    d.toMinutes() < 1 -> "just now"
    d.toHours() < 1 -> "${d.toMinutes()} min ago"
    d.toDays() < 1 -> "${d.toHours()} h ago"
    d.toDays() < 30 -> "${d.toDays()} d ago"
    else -> then.toLocalDate().toString()
  }
}
