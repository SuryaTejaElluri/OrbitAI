package com.orbitai.app.ui.assistant

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orbitai.app.AppContainer
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.MarkdownText
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.components.rememberReducedMotion
import com.orbitai.app.ui.theme.Spacing

private val suggestions =
  listOf("Plan my day", "Remember that I need to finish my AI project tomorrow", "Explain how you work", "Help me focus for an hour")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(container: AppContainer, conversationId: String?, onShowHistory: () -> Unit, onNewChat: () -> Unit) {
  val vm: AssistantViewModel = viewModel { AssistantViewModel(container.chatRepository, conversationId, container.workspace) { container.deviceActions.perform(it) } }
  val state by vm.state.collectAsStateWithLifecycle()
  val listState = rememberLazyListState()

  // Keep the newest message (or the thinking indicator) in view.
  val itemCount = state.messages.size + if (state.sending) 1 else 0
  LaunchedEffect(itemCount) { if (itemCount > 0) listState.animateScrollToItem(itemCount - 1) }

  Column(Modifier.fillMaxSize().imePadding()) {
    CenterAlignedTopAppBar(
      title = {
        Text(
          state.title ?: "New conversation",
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      },
      navigationIcon = {
        IconButton(onClick = onShowHistory) { Icon(Icons.Outlined.History, contentDescription = "Conversation history") }
      },
      actions = {
        IconButton(onClick = onNewChat, enabled = state.messages.isNotEmpty()) {
          Icon(Icons.Outlined.EditNote, contentDescription = "New conversation")
        }
      },
      colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )

    Box(Modifier.weight(1f).fillMaxWidth()) {
      when {
        state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
        state.messages.isEmpty() && !state.sending -> EmptyState(onPick = vm::send)
        else ->
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
          ) {
            items(state.messages, key = { it.id }) { message ->
              if (message.fromUser) UserBubble(message.content) else AssistantMessage(message.content)
            }
            if (state.actions.isNotEmpty() && !state.sending) {
              item(key = "actions") { ActionChips(state.actions) }
            }
            if (state.sending) item(key = "thinking") { Thinking() }
          }
      }
    }

    state.error?.let {
      ErrorBanner(
        it,
        modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs),
        actionLabel = "Dismiss",
        onAction = vm::dismissError,
      )
    }

    state.notice?.let {
      Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs))
    }
    state.approvals.forEach { approval ->
      com.orbitai.app.ui.components.OrbitCard(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.xs)) {
        Text("OrbitAI needs your OK", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(approval.summary, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.sm)) {
          androidx.compose.material3.Button(onClick = { vm.decide(approval, true) }) { Text("Approve") }
          androidx.compose.material3.OutlinedButton(onClick = { vm.decide(approval, false) }) { Text("Reject") }
        }
      }
    }

    Composer(value = state.input, onValueChange = vm::setInput, canSend = state.canSend, sending = state.sending, onSend = { vm.send() })
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyState(onPick: (String) -> Unit) {
  Column(
    Modifier.fillMaxSize().padding(horizontal = Spacing.xl),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    OrbitOrb(88.dp)
    Spacer(Modifier.height(Spacing.lg))
    Text("How can I help?", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
    Text(
      "Ask anything, or start with one of these.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.xl),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      suggestions.forEach { text ->
        SuggestionChip(
          onClick = { onPick(text) },
          label = { Text(text, maxLines = 2) },
          shape = MaterialTheme.shapes.medium,
          colors = SuggestionChipDefaults.suggestionChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        )
      }
    }
  }
}

@Composable
private fun UserBubble(text: String) {
  Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
    Text(
      text,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      modifier =
        Modifier.widthIn(max = 300.dp)
          .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
          .padding(horizontal = Spacing.lg, vertical = Spacing.md),
    )
  }
}

@Composable
private fun AssistantMessage(text: String) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
    OrbitOrb(28.dp, Modifier.padding(top = 2.dp))
    MarkdownText(text, Modifier.weight(1f))
  }
}

private val agentNames = mapOf("memory" to "Memory", "task" to "Tasks", "research" to "Research", "workflow" to "Workflow")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionChips(actions: List<com.orbitai.app.data.api.ActionDto>) {
  FlowRow(Modifier.padding(start = 40.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
    actions.filter { it.tool !in setOf("list_tasks", "search_memories") }.forEach { a ->
      com.orbitai.app.ui.components.StatusChip(
        "${agentNames[a.agent] ?: a.agent}: ${a.summary.ifBlank { a.tool }}".take(60),
        com.orbitai.app.ui.workspace.toneFor(a.status),
      )
    }
  }
}

@Composable
private fun Thinking() {
  val reduced = rememberReducedMotion()
  val transition = rememberInfiniteTransition(label = "thinking")
  val alpha by transition.animateFloat(0.4f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha")
  Row(
    Modifier.semantics { contentDescription = "OrbitAI is thinking" },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
  ) {
    OrbitOrb(28.dp, active = true)
    Text("Thinking…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.alpha(if (reduced) 1f else alpha))
  }
}

@Composable
private fun Composer(value: String, onValueChange: (String) -> Unit, canSend: Boolean, sending: Boolean, onSend: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.md),
    verticalAlignment = Alignment.Bottom,
    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
  ) {
    TextField(
      value = value,
      onValueChange = onValueChange,
      placeholder = { Text("Message OrbitAI") },
      modifier = Modifier.weight(1f),
      shape = RoundedCornerShape(24.dp),
      maxLines = 6,
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
      colors =
        TextFieldDefaults.colors(
          focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
          unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
        ),
    )
    FilledIconButton(
      onClick = onSend,
      enabled = canSend,
      modifier = Modifier.size(52.dp),
      shape = CircleShape,
      colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
      if (sending) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
      } else {
        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message")
      }
    }
  }
}
