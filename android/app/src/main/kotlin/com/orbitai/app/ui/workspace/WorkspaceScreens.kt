package com.orbitai.app.ui.workspace

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import com.orbitai.app.AppContainer
import com.orbitai.app.data.api.AgentRunDto
import com.orbitai.app.data.api.ApprovalDto
import com.orbitai.app.data.api.MemoryDto
import com.orbitai.app.data.api.OrbitError
import com.orbitai.app.data.api.SuggestionDto
import com.orbitai.app.data.api.TaskDto
import com.orbitai.app.ui.assistant.relativeTime
import com.orbitai.app.ui.components.ChipTone
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.components.StatusChip
import com.orbitai.app.ui.theme.Spacing
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Load-on-open state with a reload function and error message. */
@Composable
fun <T> rememberLoad(key: Any?, load: suspend () -> T): Triple<T?, String?, () -> Unit> {
  var data by remember { mutableStateOf<T?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var version by remember { mutableStateOf(0) }
  LaunchedEffect(key, version) {
    try {
      data = load()
      error = null
    } catch (e: OrbitError) {
      error = e.message
    }
  }
  return Triple(data, error) { version++ }
}

/** Reload when another device changes one of these topics (live sync). */
@Composable
fun LiveRefresh(container: AppContainer, vararg topics: String, reload: () -> Unit) {
  LaunchedEffect(Unit) { container.liveSync.changes.collect { changed -> if (topics.any { it in changed }) reload() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(title: String, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text(title) },
      navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
      colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
    content()
  }
}

// ---- Memory --------------------------------------------------------------------------------------

@Composable
fun MemoryScreen(container: AppContainer) {
  val repo = container.workspace
  val scope = rememberCoroutineScope()
  var query by remember { mutableStateOf("") }
  var draft by remember { mutableStateOf("") }
  var message by remember { mutableStateOf<String?>(null) }
  val (memories, error, reload) = rememberLoad(query) { repo.memories(query) }
  val (suggestions, _, reloadSuggestions) = rememberLoad(Unit) { repo.suggestions() }
  LiveRefresh(container, "memories") {
    reload()
    reloadSuggestions()
  }
  fun act(block: suspend () -> Unit) = scope.launch {
    try {
      block()
      reload()
      reloadSuggestions()
    } catch (e: OrbitError) {
      message = e.message
    }
  }

  Screen("Personal Memory", null) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      item {
        Text(
          "Only things you ask OrbitAI to remember (or accept below) are kept. Search finds them by meaning.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      item {
        OutlinedTextField(query, { query = it }, label = { Text("Search memories") }, singleLine = true, modifier = Modifier.fillMaxWidth())
      }
      (error ?: message)?.let { item { ErrorBanner(it) } }
      val pending: List<SuggestionDto> = suggestions.orEmpty()
      if (pending.isNotEmpty()) {
        item { SectionLabel("Suggested by OrbitAI") }
        items(pending, key = { "s" + it.id }) { s ->
          OrbitCard {
            Text(s.content, style = MaterialTheme.typography.bodyLarge)
            Row {
              TextButton(onClick = { act { repo.acceptSuggestion(s.id) } }) { Text("Remember") }
              TextButton(onClick = { act { repo.rejectSuggestion(s.id) } }) { Text("Dismiss") }
            }
          }
        }
      }
      item {
        Row(verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(draft, { draft = it }, label = { Text("Add a memory") }, singleLine = true, modifier = Modifier.weight(1f))
          Spacer(Modifier.width(Spacing.sm))
          Button(onClick = { if (draft.isNotBlank()) act { repo.addMemory(draft); draft = "" } }, enabled = draft.isNotBlank()) { Text("Save") }
        }
      }
      val list: List<MemoryDto> = memories.orEmpty()
      if (memories != null && list.isEmpty()) item { Text("Nothing remembered yet. Try saying \"Remember that…\"", color = MaterialTheme.colorScheme.onSurfaceVariant) }
      items(list, key = { it.id }) { m ->
        OrbitCard {
          Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
              Text(m.content, style = MaterialTheme.typography.bodyLarge)
              Text(
                "${m.kind} · saved ${relativeTime(m.createdAt)}" + (m.score?.let { " · match ${(it * 100).toInt()}%" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = { act { repo.setPinned(m.id, !m.pinned) } }) {
              Icon(Icons.Outlined.PushPin, contentDescription = if (m.pinned) "Unpin" else "Pin", tint = if (m.pinned) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { act { repo.deleteMemory(m.id) } }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Forget this", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    }
  }
}

// ---- Tasks ---------------------------------------------------------------------------------------

private val timeFormat = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

fun formatLocal(iso: String?): String? =
  iso?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(timeFormat) }.getOrNull() }

@Composable
fun TasksScreen(container: AppContainer, onBack: () -> Unit) {
  val repo = container.workspace
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var draft by remember { mutableStateOf("") }
  var time by remember { mutableStateOf("") }
  var message by remember { mutableStateOf<String?>(null) }
  val (tasks, error, reload) = rememberLoad(Unit) { repo.tasks() }
  LiveRefresh(container, "tasks", reload = reload)
  var canNotify by remember {
    mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
  }
  val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
  fun act(block: suspend () -> Unit) = scope.launch {
    try {
      block()
      reload()
    } catch (e: OrbitError) {
      message = e.message
    }
  }

  Screen("Tasks & Planning", onBack) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      item {
        Text("Tip: just say \"Remind me to call Priya tomorrow at 5\" in chat or voice.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (!canNotify) {
        item {
          OrbitCard {
            Text("Reminders need notification permission to ring on this phone.", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow reminders") }
          }
        }
      }
      (error ?: message)?.let { item { ErrorBanner(it) } }
      item {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          OutlinedTextField(draft, { draft = it }, label = { Text("New task") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(time, { time = it.take(5) }, label = { Text("Today at (HH:mm, optional)") }, singleLine = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(Spacing.sm))
            Button(
              onClick = {
                val due = runCatching { LocalTime.parse(time.trim()) }.getOrNull()?.let {
                  LocalDate.now().atTime(it).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
                }
                act { repo.addTask(draft, due); draft = ""; time = "" }
              },
              enabled = draft.isNotBlank(),
            ) { Text("Add") }
          }
        }
      }
      val list: List<TaskDto> = tasks.orEmpty()
      if (tasks != null && list.isEmpty()) item { Text("No open tasks.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
      items(list, key = { it.id }) { t ->
        OrbitCard {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { act { repo.complete(t.id) } }) {
              Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "Mark done", tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f)) {
              Text(t.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
              val due = formatLocal(t.dueAt)
              val details = listOfNotNull(due?.let { "Due $it" }, t.remindAt?.let { "🔔" }, t.priority.takeIf { it != "medium" }).joinToString(" · ")
              if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            t.callContact?.let { name ->
              IconButton(onClick = { context.startActivity(com.orbitai.app.device.CallActivity.intent(context, name)) }) {
                Icon(Icons.Outlined.Call, contentDescription = "Call $name", tint = MaterialTheme.colorScheme.secondary)
              }
            }
            IconButton(onClick = { act { repo.deleteTask(t.id) } }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete task", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    }
  }
}

// ---- Agent activity & approvals --------------------------------------------------------------------

@Composable
fun ActivityScreen(container: AppContainer, onBack: () -> Unit) {
  val repo = container.workspace
  val scope = rememberCoroutineScope()
  var message by remember { mutableStateOf<String?>(null) }
  val (approvals, _, reloadApprovals) = rememberLoad(Unit) { repo.approvals() }
  val (runs, error, reloadRuns) = rememberLoad(Unit) { repo.runs() }
  fun decide(a: ApprovalDto, approve: Boolean) = scope.launch {
    try {
      val result = if (approve) repo.approve(a.id) else repo.reject(a.id)
      message = if (approve) "Done: ${result.resultSummary ?: a.summary}" else "Rejected: ${a.summary}"
      reloadApprovals()
      reloadRuns()
    } catch (e: OrbitError) {
      message = e.message
    }
  }

  Screen("Agent Activity", onBack) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      message?.let { item { OrbitCard { Text(it, style = MaterialTheme.typography.bodyMedium) } } }
      error?.let { item { ErrorBanner(it) } }
      val pending = approvals.orEmpty()
      item { SectionLabel(if (pending.isEmpty()) "No actions waiting for you" else "Waiting for your approval") }
      items(pending, key = { "a" + it.id }) { a ->
        OrbitCard {
          Text(a.summary, style = MaterialTheme.typography.titleSmall)
          Text("Requested ${relativeTime(a.createdAt)} · can't be undone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.sm)) {
            Button(onClick = { decide(a, true) }) { Text("Approve") }
            OutlinedButton(onClick = { decide(a, false) }) { Text("Reject") }
          }
        }
      }
      item { SectionLabel("Recent agent runs") }
      val list: List<AgentRunDto> = runs.orEmpty()
      if (runs != null && list.isEmpty()) item { Text("Nothing yet. Ask OrbitAI to do something.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
      items(list, key = { it.id }) { r ->
        OrbitCard {
          Text(r.request, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(
            relativeTime(r.startedAt) + " · agents: " + r.agents.joinToString(", "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          r.tools.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Spacing.xs)) {
              Icon(Icons.Outlined.CheckCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
              Spacer(Modifier.width(Spacing.sm))
              Text("${t.agent}: ${t.toolName}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
              StatusChip(t.status.replace('_', ' '), toneFor(t.status))
            }
          }
        }
      }
    }
  }
}

fun toneFor(status: String): ChipTone =
  when (status) {
    "success" -> ChipTone.Live
    "awaiting_approval", "suggested" -> ChipTone.Ready
    "failed", "rejected" -> ChipTone.Danger
    else -> ChipTone.Planned
  }
