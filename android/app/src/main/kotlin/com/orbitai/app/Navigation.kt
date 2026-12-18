package com.orbitai.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.SpaceDashboard
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.orbitai.app.ui.assistant.AssistantScreen
import com.orbitai.app.ui.assistant.ConversationsScreen
import com.orbitai.app.ui.auth.AuthScreen
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.dashboard.DashboardScreen
import com.orbitai.app.ui.more.ComingSoonScreen
import com.orbitai.app.ui.more.MoreScreen
import com.orbitai.app.ui.settings.SettingsScreen

/** Signed out -> sign-in screen; signed in -> the OrbitAI shell. Switches automatically when the session changes. */
@Composable
fun OrbitRoot(container: AppContainer) {
  val state by container.tokenStore.state.collectAsState()
  when {
    !state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { OrbitOrb(96.dp) }
    state.session == null -> AuthScreen(container)
    else -> AppShell(container)
  }
}

private data class Tab(val key: NavKey, val label: String, val icon: ImageVector)

private val tabs =
  listOf(
    Tab(Dashboard, "Home", Icons.Outlined.SpaceDashboard),
    Tab(Assistant(), "Assistant", Icons.Outlined.AutoAwesome),
    Tab(Voice, "Voice", Icons.Outlined.Mic),
    Tab(Memory, "Memory", Icons.Outlined.Psychology),
    Tab(More, "More", Icons.Outlined.MoreHoriz),
  )

private fun tabOf(key: NavKey?): Int =
  when (key) {
    is Assistant, Conversations -> 1
    Voice -> 2
    Memory -> 3
    More, Tasks, Research, Devices, AgentActivity, SettingsKey -> 4
    else -> 0
  }

/** Switch to a top-level destination: Home stays at the bottom of the stack so Back returns there. */
private fun NavBackStack<NavKey>.goTo(key: NavKey) {
  clear()
  add(Dashboard)
  if (key != Dashboard) add(key)
}

@Composable
fun AppShell(container: AppContainer) {
  val backStack = rememberNavBackStack(Dashboard)
  val selected = tabOf(backStack.lastOrNull())
  val openChat: (String?) -> Unit = { id -> backStack.goTo(Assistant(id, System.nanoTime())) }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets(0.dp),
    bottomBar = {
      NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        tabs.forEachIndexed { index, tab ->
          NavigationBarItem(
            selected = selected == index,
            onClick = { if (index == 1) openChat(null) else backStack.goTo(tab.key) },
            icon = { Icon(tab.icon, contentDescription = null) },
            label = { Text(tab.label) },
            colors =
              NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.primary,
                selectedTextColor = MaterialTheme.colorScheme.primary,
                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
              ),
          )
        }
      }
    },
  ) { padding ->
    NavDisplay(
      backStack = backStack,
      // consumeWindowInsets: screens using imePadding() then don't add the bottom bar height twice.
      modifier = Modifier.padding(padding).consumeWindowInsets(padding),
      onBack = { backStack.removeLastOrNull() },
      entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
      entryProvider =
        entryProvider {
          entry<Dashboard> {
            DashboardScreen(
              container = container,
              onOpenChat = openChat,
              onOpen = { key -> backStack.add(key) },
            )
          }
          entry<Assistant> { key ->
            AssistantScreen(
              container = container,
              conversationId = key.conversationId,
              onShowHistory = { backStack.add(Conversations) },
              onNewChat = { openChat(null) },
            )
          }
          entry<Conversations> {
            ConversationsScreen(container = container, onBack = { backStack.removeLastOrNull() }, onOpen = { id -> openChat(id) })
          }
          entry<Voice> {
            ComingSoonScreen(
              title = "Voice Assistant",
              icon = Icons.Outlined.Mic,
              phase = "Phase 2",
              summary = "Hold to talk through your earbuds, even with OrbitAI closed or your phone locked.",
              points = listOf("Push-to-talk with OnePlus Buds 3", "Spoken replies in your ears", "Earbud gesture wakes OrbitAI as your assistant", "Reminders read aloud"),
            )
          }
          entry<Memory> {
            ComingSoonScreen(
              title = "Personal Memory",
              icon = Icons.Outlined.Psychology,
              phase = "Phase 3",
              summary = "Things you ask OrbitAI to remember, searchable by meaning and fully under your control.",
              points = listOf("\"Remember that…\" saves a memory", "Semantic search across memories and documents", "Edit or delete anything", "Nothing is stored without your intent"),
            )
          }
          entry<More> { MoreScreen(onOpen = { key -> backStack.add(key) }) }
          entry<Tasks> {
            ComingSoonScreen(
              title = "Tasks & Planning",
              icon = Icons.Outlined.TaskAlt,
              phase = "Phase 4",
              summary = "Tasks created from natural language, with deadlines, priorities and daily plans.",
              points = listOf("\"Finish the AI project tomorrow\" becomes a task", "Daily plan every morning", "Reminders on every device"),
              onBack = { backStack.removeLastOrNull() },
            )
          }
          entry<Research> {
            ComingSoonScreen(
              title = "Research & Documents",
              icon = Icons.Outlined.TravelExplore,
              phase = "Phase 3",
              summary = "Upload documents and ask questions answered from your own knowledge.",
              points = listOf("PDF, Markdown and text uploads", "Answers that cite your documents", "Saved research references"),
              onBack = { backStack.removeLastOrNull() },
            )
          }
          entry<Devices> {
            ComingSoonScreen(
              title = "Connected Devices",
              icon = Icons.Outlined.Devices,
              phase = "Phase 5",
              summary = "Your phone, earbuds, laptop and watch sharing one live context.",
              points = listOf("Live sync over WebSockets", "Windows desktop companion", "Wear OS watch (Phase 6)"),
              onBack = { backStack.removeLastOrNull() },
            )
          }
          entry<AgentActivity> {
            ComingSoonScreen(
              title = "Agent Activity",
              icon = Icons.Outlined.Hub,
              phase = "Phase 4",
              summary = "See what each agent did, which tools it used, and approve sensitive actions.",
              points = listOf("Memory, Task, Research, Workflow and Context agents", "Approval requests for sensitive actions", "Full audit log"),
              onBack = { backStack.removeLastOrNull() },
            )
          }
          entry<SettingsKey> { SettingsScreen(container = container, onBack = { backStack.removeLastOrNull() }) }
        },
    )
  }
}
