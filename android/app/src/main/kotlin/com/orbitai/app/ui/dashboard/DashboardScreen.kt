package com.orbitai.app.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.orbitai.app.AgentActivity
import com.orbitai.app.AppContainer
import com.orbitai.app.Devices
import com.orbitai.app.Memory
import com.orbitai.app.Tasks
import com.orbitai.app.Voice
import com.orbitai.app.SettingsKey
import com.orbitai.app.data.AuthRepository
import com.orbitai.app.data.ChatRepository
import com.orbitai.app.data.api.ConversationDto
import com.orbitai.app.data.api.OrbitError
import com.orbitai.app.ui.assistant.relativeTime
import com.orbitai.app.ui.components.ChipTone
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.components.StatusChip
import com.orbitai.app.ui.theme.Spacing
import java.time.LocalTime
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class DashboardUiState(
  val name: String? = null,
  val online: Boolean? = null, // null = checking
  val latencyMs: Long? = null,
  val serverVersion: String? = null,
  val recent: List<ConversationDto> = emptyList(),
)

class DashboardViewModel(private val auth: AuthRepository, private val chat: ChatRepository) : ViewModel() {
  private val _state = MutableStateFlow(DashboardUiState())
  val state: StateFlow<DashboardUiState> = _state

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      val started = System.nanoTime()
      val health = async { runCatching { auth.health() } }
      val me = async { runCatching { auth.me() } }
      val recent = async { runCatching { chat.conversations().take(3) } }
      val h = health.await()
      val latency = (System.nanoTime() - started) / 1_000_000
      _state.value =
        DashboardUiState(
          name = me.await().getOrNull()?.let { it.displayName ?: it.email.substringBefore("@") },
          online = h.isSuccess,
          latencyMs = if (h.isSuccess) latency else null,
          serverVersion = h.getOrNull()?.version,
          recent = recent.await().getOrElse { if (it is OrbitError) emptyList() else emptyList() },
        )
    }
  }
}

private fun greeting(): String =
  when (LocalTime.now().hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Hello"
  }

@Composable
fun DashboardScreen(container: AppContainer, onOpenChat: (String?) -> Unit, onOpen: (NavKey) -> Unit) {
  val vm: DashboardViewModel = viewModel { DashboardViewModel(container.authRepository, container.chatRepository) }
  val state by vm.state.collectAsStateWithLifecycle()

  Column(
    Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.screen),
    verticalArrangement = Arrangement.spacedBy(Spacing.lg),
  ) {
    Spacer(Modifier.height(Spacing.md))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(greeting() + (state.name?.let { ", $it" } ?: ""), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Text("Your personal AI operating system", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      OrbitOrb(56.dp)
    }

    // System status
    OrbitCard {
      SectionLabel("System")
      StatusRow(
        label = "OrbitAI brain",
        detail =
          when (state.online) {
            null -> "Checking…"
            true -> "Online · ${state.latencyMs} ms" + (state.serverVersion?.let { " · v$it" } ?: "")
            false -> "Can't reach the server"
          },
        chip =
          when (state.online) {
            null -> "…" to ChipTone.Planned
            true -> "Live" to ChipTone.Live
            false -> "Offline" to ChipTone.Danger
          },
      )
      StatusRow("This phone", "Signed in · tokens encrypted on device", "Ready" to ChipTone.Ready)
      StatusRow("Earbuds", "Say \"Hey Orbit\" or press and hold your earbud to talk", "Ready" to ChipTone.Ready)
      if (state.online == false) {
        TextButton(onClick = vm::refresh) { Text("Try again") }
      }
    }

    // Quick actions
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
      QuickAction(Icons.Outlined.AutoAwesome, "Ask OrbitAI", "Start a conversation", Modifier.weight(1f)) { onOpenChat(null) }
      QuickAction(Icons.Outlined.Mic, "Talk", "Hands-free voice", Modifier.weight(1f)) { onOpen(Voice) }
    }

    // Recent conversations
    if (state.recent.isNotEmpty()) {
      OrbitCard {
        SectionLabel("Recent conversations")
        state.recent.forEach { c ->
          Row(
            Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = Spacing.md))
            TextButton(onClick = { onOpenChat(c.id) }, modifier = Modifier.weight(1f)) {
              Column(Modifier.fillMaxWidth()) {
                Text(c.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(relativeTime(c.updatedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      }
    }

    // What OrbitAI can do now (Phases 1-6), and what's next.
    OrbitCard {
      SectionLabel("Capabilities")
      Capability(Icons.Outlined.AutoAwesome, "AI assistant · chat and voice", "Live" to ChipTone.Live) { onOpenChat(null) }
      Capability(Icons.Outlined.Psychology, "Memory and your documents", "Live" to ChipTone.Live) { onOpen(Memory) }
      Capability(Icons.Outlined.TaskAlt, "Tasks, reminders, call reminders", "Live" to ChipTone.Live) { onOpen(Tasks) }
      Capability(Icons.Outlined.Hub, "Agents, approvals, activity log", "Live" to ChipTone.Live) { onOpen(AgentActivity) }
      Capability(Icons.Outlined.Mic, "Calls, messages, YouTube, app actions", "Live" to ChipTone.Live) { onOpen(SettingsKey) }
      Capability(Icons.Outlined.Devices, "Live sync, laptop companion", "Live" to ChipTone.Live) { onOpen(Devices) }
      Capability(Icons.Outlined.Watch, "Smartwatch (Wear OS)", "Next" to ChipTone.Planned) { onOpen(Devices) }
    }
    Spacer(Modifier.height(Spacing.lg))
  }
}

@Composable
private fun StatusRow(label: String, detail: String, chip: Pair<String, ChipTone>) {
  Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
      Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StatusChip(chip.first, chip.second)
  }
}

@Composable
private fun QuickAction(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
  OrbitCard(modifier, onClick = onClick) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(Spacing.md))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun Capability(icon: ImageVector, title: String, chip: Pair<String, ChipTone>, onClick: () -> Unit) {
  TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
      StatusChip(chip.first, chip.second)
    }
  }
}
