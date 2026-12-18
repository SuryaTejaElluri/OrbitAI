package com.orbitai.app.ui.workspace

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.content.Intent
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.TouchApp
import com.orbitai.app.agent.OrbitAgentService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.orbitai.app.AppContainer
import com.orbitai.app.data.api.OrbitError
import com.orbitai.app.ui.assistant.relativeTime
import com.orbitai.app.ui.components.ChipTone
import com.orbitai.app.ui.components.ErrorBanner
import com.orbitai.app.ui.components.OrbitCard
import com.orbitai.app.ui.components.OrbitOrb
import com.orbitai.app.ui.components.SectionLabel
import com.orbitai.app.ui.components.StatusChip
import com.orbitai.app.ui.theme.Spacing
import com.orbitai.app.wake.Earbuds
import com.orbitai.app.wake.WakeController
import kotlinx.coroutines.launch

// ---- First-run permissions ---------------------------------------------------------------------

data class PermissionItem(val permissions: List<String>, val icon: ImageVector, val title: String, val why: String)

/** What OrbitAI asks for on first launch, and why (only what this Android version needs). */
fun permissionItems(): List<PermissionItem> =
  buildList {
    add(PermissionItem(listOf(Manifest.permission.READ_CONTACTS), Icons.Outlined.Contacts, "Contacts", "\"Call Priya\" finds her in your contacts. Contacts stay on this phone."))
    add(PermissionItem(listOf(Manifest.permission.CALL_PHONE), Icons.Outlined.Call, "Phone calls", "Lets OrbitAI place the call after a 3-second countdown you can cancel."))
    add(PermissionItem(listOf(Manifest.permission.SEND_SMS), Icons.Outlined.Sms, "Text messages", "\"Text Ravi I'm running late\" sends the SMS after you say yes."))
    add(PermissionItem(listOf(Manifest.permission.RECORD_AUDIO), Icons.Outlined.Mic, "Microphone", "To hear your requests, and \"Hey Orbit\" when you turn it on."))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      add(PermissionItem(listOf(Manifest.permission.POST_NOTIFICATIONS), Icons.Outlined.Notifications, "Notifications", "Reminders ring on time, with a Call button for scheduled calls."))
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      add(PermissionItem(listOf(Manifest.permission.BLUETOOTH_CONNECT), Icons.Outlined.Bluetooth, "Nearby devices", "Notices when your earbuds connect, so \"Hey Orbit\" listens only then."))
    }
  }

fun isGranted(context: Context, item: PermissionItem) =
  item.permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

/** Shown once after signing in: one tap to allow everything, each item explained. */
@Composable
fun PermissionsScreen(container: AppContainer, onDone: () -> Unit) {
  val context = LocalContext.current
  val items = remember { permissionItems() }
  var granted by remember { mutableStateOf(items.map { isGranted(context, it) }) }
  val ask =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      granted = items.map { item -> isGranted(context, item) }
    }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = items.map { isGranted(context, it) } }

  Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { OrbitOrb(72.dp) }
    Text("Let OrbitAI help hands-free", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Text(
      "OrbitAI can open apps, call people and remind you. Allow what you'd like it to do; you can change this any time in Android settings.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    items.forEachIndexed { i, item ->
      OrbitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(item.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(Spacing.md))
          Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            Text(item.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          if (granted[i]) Icon(Icons.Outlined.CheckCircle, contentDescription = "Allowed", tint = MaterialTheme.colorScheme.secondary)
        }
      }
    }
    AppActionsCard()
    HeyOrbitCard(container)
    Spacer(Modifier.height(Spacing.sm))
    if (granted.any { !it }) {
      Button(onClick = { ask.launch(items.filterIndexed { i, _ -> !granted[i] }.flatMap { it.permissions }.toTypedArray()) }, modifier = Modifier.fillMaxWidth()) {
        Text("Allow all")
      }
    }
    OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(if (granted.all { it }) "Continue" else "Not now") }
  }
}

// ---- App actions (accessibility) -----------------------------------------------------------------

/** Turn on "OrbitAI app actions" so OrbitAI can send messages, play videos and do tasks in apps. */
@Composable
fun AppActionsCard(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  var on by remember { mutableStateOf(OrbitAgentService.isEnabled(context)) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { on = OrbitAgentService.isEnabled(context) }
  OrbitCard(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text("App actions", style = MaterialTheme.typography.titleMedium)
        Text(
          "\"WhatsApp Priya I'm on my way\", \"play lo-fi on YouTube\", \"add batteries to my Amazon cart\". OrbitAI asks before sending, posting, paying or deleting, " +
            "never touches payment or password apps, and shows a Stop button while it works.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (on) Icon(Icons.Outlined.CheckCircle, contentDescription = "On", tint = MaterialTheme.colorScheme.secondary)
    }
    if (!on) {
      Spacer(Modifier.height(Spacing.sm))
      Text(
        "Turn on \"OrbitAI app actions\" in Accessibility. If the switch is greyed out: App info › ⋮ › Allow restricted settings, then try again.",
        style = MaterialTheme.typography.bodySmall,
      )
      Row {
        TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Turn on") }
        TextButton(onClick = {
          context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text("App info") }
      }
    }
  }
}

// ---- "Hey Orbit" ---------------------------------------------------------------------------------

/** Switch + one-time model download for the "Hey Orbit" wake phrase (earbuds connected only). */
@Composable
fun HeyOrbitCard(container: AppContainer, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var enabled by remember { mutableStateOf(container.voicePrefs.heyOrbit) }
  var ready by remember { mutableStateOf(container.wakeModel.isReady()) }
  var progress by remember { mutableFloatStateOf(-1f) }
  var error by remember { mutableStateOf<String?>(null) }
  var earbuds by remember { mutableStateOf(Earbuds.connectedName(context)) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { earbuds = Earbuds.connectedName(context) }
  val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { WakeController.refresh(context) }

  fun turnOn() {
    enabled = true
    container.voicePrefs.heyOrbit = true
    val needed = buildList {
      add(Manifest.permission.RECORD_AUDIO)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
    }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
    if (needed.isNotEmpty()) askMic.launch(needed.toTypedArray())
    if (!ready) {
      error = null
      progress = 0f
      scope.launch {
        try {
          container.wakeModel.download { progress = it }
          ready = true
          WakeController.refresh(context)
        } catch (e: Exception) {
          error = "Couldn't download the speech model. Check your connection and try again."
        } finally {
          progress = -1f
        }
      }
    } else WakeController.refresh(context)
  }

  OrbitCard(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.Hearing, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text("\"Hey Orbit\"", style = MaterialTheme.typography.titleMedium)
        Text(
          "Say \"Hey Orbit\" to talk, only while your earbuds are connected. Detection runs on this phone; nothing is recorded or sent until you say it.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(
        checked = enabled,
        onCheckedChange = { on ->
          if (on) turnOn()
          else {
            enabled = false
            container.voicePrefs.heyOrbit = false
            WakeController.refresh(context)
          }
        },
      )
    }
    if (progress >= 0f) {
      Spacer(Modifier.height(Spacing.sm))
      Text("Downloading the offline speech model (about 40 MB, once)…", style = MaterialTheme.typography.bodySmall)
      LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    } else if (enabled && ready) {
      Spacer(Modifier.height(Spacing.sm))
      StatusChip(
        if (earbuds != null) "Listening while $earbuds is connected" else "Waiting for your earbuds to connect",
        if (earbuds != null) ChipTone.Live else ChipTone.Planned,
      )
    }
    error?.let {
      Spacer(Modifier.height(Spacing.sm))
      ErrorBanner(it)
      TextButton(onClick = ::turnOn) { Text("Try again") }
    }
  }
}

// ---- Documents -------------------------------------------------------------------------------------

private fun displayName(context: Context, uri: Uri): String =
  context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
    if (c.moveToFirst()) c.getString(0) else null
  } ?: "document"

@Composable
fun DocumentsScreen(container: AppContainer, onBack: () -> Unit) {
  val repo = container.workspace
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var message by remember { mutableStateOf<String?>(null) }
  var uploading by remember { mutableStateOf<String?>(null) }
  val (documents, error, reload) = rememberLoad(Unit) { repo.documents() }
  LiveRefresh(container, "documents", reload = reload)
  val pick =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri == null) return@rememberLauncherForActivityResult
      val name = displayName(context, uri)
      uploading = name
      message = null
      scope.launch {
        try {
          val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("unreadable")
          if (bytes.size > 10 * 1024 * 1024) throw OrbitError.Api(413, "too_large", "Documents must be at most 10 MB.")
          repo.uploadDocument(name, context.contentResolver.getType(uri) ?: "application/octet-stream", bytes)
          reload()
        } catch (e: OrbitError) {
          message = e.message
        } catch (e: Exception) {
          message = "Couldn't read that file."
        } finally {
          uploading = null
        }
      }
    }

  Screen("Research & Documents", onBack) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      item {
        Text(
          "Add PDFs (scanned ones too), Word files and notes. Then ask OrbitAI about them by chat or voice; answers name the document.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      item {
        Button(
          onClick = {
            pick.launch(
              arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain", "text/markdown", "text/*")
            )
          },
          enabled = uploading == null,
          modifier = Modifier.fillMaxWidth(),
        ) { Text(uploading?.let { "Reading $it…" } ?: "Upload a document") }
      }
      if (uploading != null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
      (error ?: message)?.let { item { ErrorBanner(it) } }
      val list = documents.orEmpty()
      if (documents != null && list.isEmpty()) item { Text("No documents yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
      items(list, key = { it.id }) { d ->
        OrbitCard {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
              Text(d.filename, style = MaterialTheme.typography.bodyLarge)
              Text(
                "${d.chunkCount} parts · ${d.sizeBytes / 1024} KB · added ${relativeTime(d.createdAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            IconButton(onClick = {
              scope.launch {
                try {
                  repo.deleteDocument(d.id)
                  reload()
                } catch (e: OrbitError) {
                  message = e.message
                }
              }
            }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete document", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
      }
    }
  }
}

// ---- Devices ----------------------------------------------------------------------------------------

@Composable
fun DevicesScreen(container: AppContainer, onBack: () -> Unit) {
  val repo = container.workspace
  val scope = rememberCoroutineScope()
  var message by remember { mutableStateOf<String?>(null) }
  val (devices, error, reload) = rememberLoad(Unit) { repo.devices() }
  LiveRefresh(container, "devices", reload = reload)

  Screen("Connected Devices", onBack) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Spacing.screen, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
      item {
        Text(
          "Everything stays in sync: a task added on one device shows up on the others right away. " +
            "On your Windows laptop, the OrbitAI companion shows reminders and can open apps you approve (\"open Notepad on my laptop\").",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      (error ?: message)?.let { item { ErrorBanner(it) } }
      items(devices.orEmpty(), key = { it.id }) { d ->
        OrbitCard {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              when (d.platform) {
                "android" -> Icons.Outlined.PhoneAndroid
                "windows" -> Icons.Outlined.Laptop
                "web" -> Icons.Outlined.Language
                else -> Icons.Outlined.Devices
              },
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(Spacing.md))
            Column(Modifier.weight(1f)) {
              Text(d.name, style = MaterialTheme.typography.bodyLarge)
              Text("${d.platform} · last seen ${relativeTime(d.lastSeenAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusChip(if (d.online) "Online" else "Offline", if (d.online) ChipTone.Live else ChipTone.Planned)
            IconButton(onClick = {
              scope.launch {
                try {
                  repo.removeDevice(d.id)
                  reload()
                } catch (e: OrbitError) {
                  message = e.message
                }
              }
            }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove device", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
      }
      item { SectionLabel("Earbuds") }
      item { HeyOrbitCard(container) }
    }
  }
}
